//! High-level Firestore Chat, Profiles, Notes, Moments, Now Listening, Presence & Chat Jam client.
//!
//! 1:1 protocol parity with Android's `FirestoreChatBackend.kt`, `ProfileStore.kt`,
//! `ChatJamManager.kt` and `firebase/firestore.rules`.

use std::collections::HashMap;
use std::future::Future;
use std::time::Instant;

use futures_util::StreamExt;
use lfly_connect::protocol::TrackRef;
use rand::Rng;
use serde_json::{json, Map, Value};
use tokio::sync::Mutex;

use super::auth::{self, SavedAccount};
use super::delete::{DeleteError, Eraser, Step};
use super::e2e::{self, DeviceKeys, DevicePublic, Envelope};
use super::http::Http;
use super::seen::{self, Ask, Friend, Seen};
use crate::lang::pick;
use std::collections::BTreeMap;
use super::firestore::{
    self, fs_array, fs_bool, fs_i64, fs_map, fs_str, val_array, val_bool, val_i64, val_map,
    val_str, val_timestamp_ms, FsDoc,
};
use super::{
    chat_id_with, normalize_friend_code, normalize_username, now_ms, ChatFriend, ChatMessage,
    ChatReply, ChatThread, FriendEntry, FriendNote, FriendPresence, JamCommand, JamSnapshot,
    LFlyProfile, Moment, NoteTag, NowListening, PhotoChange, ProfileCard, RemoteJamPreview,
    SharedPlaylist, SocialUser, TaggedArtist, ACCOUNT_GONE, JAM_MAX_QUEUE_WINDOW,
    MOMENT_MAX_CAPTION, NOTE_MAX_CHARS, NOTE_MAX_TAGS,
};

const CODE_ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

pub struct SocialClient {
    http: Http,
    /// Whether the account is kept on this computer (not in the tests).
    kept: bool,
    account: Mutex<Option<SavedAccount>>,
    /// This computer's end-to-end keys for the signed-in uid: (uid, deviceId, keys, published).
    device: Mutex<Option<(String, String, DeviceKeys, bool)>>,
    /// uid -> (fetched at, deviceId -> public keys).
    devices: Mutex<HashMap<String, CachedDevices>>,
    /// Decrypted payloads by (chat, message); None = never readable here. Bounded.
    opened: Mutex<OpenedCache>,
    /// The conversations of this uid as last read, by chat.
    seen: Mutex<(String, HashMap<String, Seen>)>,
}

#[derive(Default)]
struct OpenedCache {
    map: HashMap<(String, String), Option<Map<String, Value>>>,
    order: std::collections::VecDeque<(String, String)>,
}

impl OpenedCache {
    const MAX: usize = 400;
    fn get(&self, k: &(String, String)) -> Option<&Option<Map<String, Value>>> {
        self.map.get(k)
    }
    fn put(&mut self, k: (String, String), v: Option<Map<String, Value>>) {
        if self.map.insert(k.clone(), v).is_none() {
            self.order.push_back(k);
            while self.order.len() > Self::MAX {
                if let Some(old) = self.order.pop_front() {
                    self.map.remove(&old);
                }
            }
        }
    }
}

/// The sign-in made to delete the account (None: Google says it is already gone).
pub struct Fresh(Option<SavedAccount>);

/// Message fields that travel only inside the end-to-end envelope (same as Android).
const SECRET_FIELDS: [&str; 7] = ["text", "track", "image", "playlist", "audio", "audioMs", "replyTo"];
const LOCKED_TEXT: &str = "🔒 Messaggio cifrato end-to-end: aggiorna LFly per leggerlo";
const DEVICES_TTL_MS: i64 = 60_000;
/// Asked again for a device that is missing, no sooner than this: many messages in a row can be of
/// one that is gone for good.
const DEVICES_AGAIN_MS: i64 = 3_000;
type CachedDevices = (i64, BTreeMap<String, DevicePublic>);

fn unreadable_text() -> &'static str {
    pick(
        "🔒 Messaggio cifrato non leggibile su questo dispositivo",
        "🔒 Encrypted message, not readable on this device",
        "🔒 Mesaj criptat, nu poate fi citit pe acest dispozitiv",
    )
}

/// [ask]'s answer when it is [due] and there is one.
async fn when<T>(due: bool, ask: impl Future<Output = Result<T, String>>) -> Option<T> {
    if !due {
        return None;
    }
    ask.await.map_err(|e| log::debug!("LFly Social: {e}")).ok()
}

impl Default for SocialClient {
    fn default() -> Self {
        Self::new()
    }
}

impl SocialClient {
    pub fn new() -> Self {
        Self::with(Http::default(), auth::load(), true)
    }

    pub(super) fn with(http: Http, account: Option<SavedAccount>, kept: bool) -> Self {
        // A deletion that stopped half way: still nothing is published.
        let pending = account.as_ref().is_some_and(|a| a.deletion_pending);
        Self {
            http: if pending { http.shut() } else { http },
            kept,
            account: Mutex::new(account),
            device: Mutex::new(None),
            devices: Mutex::new(HashMap::new()),
            opened: Mutex::new(OpenedCache::default()),
            seen: Mutex::default(),
        }
    }

    fn keep(&self, account: &SavedAccount) -> Result<(), String> {
        if self.kept { auth::save(account) } else { Ok(()) }
    }

    /// This computer's keys for `uid` (keyring read off the async workers); None if unavailable.
    async fn device(&self, uid: &str) -> Option<(String, DeviceKeys)> {
        let mut guard = self.device.lock().await;
        if let Some((u, id, keys, _)) = guard.as_ref() {
            if u == uid {
                return Some((id.clone(), keys.clone()));
            }
        }
        // Never new keys for an account that is going or gone.
        if self.http.closed().await || self.account.lock().await.as_ref().is_none_or(|a| a.uid != uid) {
            return None;
        }
        if !self.kept {
            let (id, keys) = (uuid::Uuid::new_v4().to_string(), DeviceKeys::generate());
            *guard = Some((uid.to_string(), id.clone(), keys.clone(), false));
            return Some((id, keys));
        }
        let owner = uid.to_string();
        match tokio::task::spawn_blocking(move || e2e::load_or_create_device(&owner)).await {
            Ok(Ok((id, keys))) => {
                *guard = Some((uid.to_string(), id.clone(), keys.clone(), false));
                Some((id, keys))
            }
            Ok(Err(e)) => {
                log::warn!("e2e keys unavailable: {e}");
                None
            }
            Err(e) => {
                log::warn!("e2e keys task: {e}");
                None
            }
        }
    }

    /// This computer's keys, once the public ones are on the server: what they sign can be read
    /// only with those. Published once per session, tried again until it succeeds.
    async fn published_device(&self, token: &str, uid: &str) -> Result<(String, DeviceKeys), String> {
        let dev = self.device(uid).await.ok_or_else(|| {
            pick(
                "Messaggio non inviato: le chiavi di cifratura di questo computer non sono disponibili",
                "Message not sent: this computer's encryption keys are not available",
                "Mesajul nu a fost trimis: cheile de criptare ale acestui computer nu sunt disponibile",
            )
        })?;
        let published = self.device.lock().await.as_ref().is_some_and(|d| d.3);
        if !published {
            self.publish_device(token, uid, &dev.0, &dev.1).await?;
            if let Some(d) = self.device.lock().await.as_mut() {
                d.3 = true;
            }
        }
        Ok(dev)
    }

    /// Publishes this computer's public keys in `users/{uid}/devices/{deviceId}`.
    async fn publish_device(&self, token: &str, uid: &str, id: &str, keys: &DeviceKeys) -> Result<(), String> {
        let pub_keys = keys.public();
        let rel = format!("users/{uid}/devices/{id}");
        if let Ok(Some(doc)) = firestore::get_doc(&self.http, token, &rel).await {
            if doc.get_str("x25519").as_deref() == Some(pub_keys.x25519.as_str())
                && doc.get_str("ed25519").as_deref() == Some(pub_keys.ed25519.as_str())
            {
                return Ok(());
            }
        }
        let host = std::env::var("HOSTNAME")
            .or_else(|_| std::env::var("COMPUTERNAME"))
            .unwrap_or_else(|_| "PC".into());
        let mut f = Map::new();
        f.insert("x25519".into(), fs_str(pub_keys.x25519));
        f.insert("ed25519".into(), fs_str(pub_keys.ed25519));
        f.insert("name".into(), fs_str(format!("LFly {host}").chars().take(60).collect::<String>()));
        f.insert("platform".into(), fs_str("desktop"));
        let w = firestore::write_update(&rel, f, None, &["addedAt"], None);
        firestore::commit(&self.http, token, vec![w]).await
    }

    /// Public keys of every valid device of `uid` (cached for a minute, or a moment with `force`).
    async fn devices_of(&self, token: &str, uid: &str, force: bool) -> Result<BTreeMap<String, DevicePublic>, String> {
        let good_for = if force { DEVICES_AGAIN_MS } else { DEVICES_TTL_MS };
        if let Some((at, map)) = self.devices.lock().await.get(uid) {
            if (0..good_for).contains(&(now_ms() - at)) {
                return Ok(map.clone());
            }
        }
        let query = json!({ "from": [{ "collectionId": "devices" }] });
        let docs = firestore::run_query(&self.http, token, &format!("users/{uid}"), query).await?;
        let map: BTreeMap<String, DevicePublic> = docs
            .iter()
            .filter_map(|d| {
                let p = DevicePublic { x25519: d.get_str("x25519")?, ed25519: d.get_str("ed25519")? };
                p.is_valid().then(|| (d.id.clone(), p))
            })
            .collect();
        self.devices.lock().await.insert(uid.to_string(), (now_ms(), map.clone()));
        Ok(map)
    }

    #[cfg(test)]
    pub(super) async fn forget_devices(&self) {
        self.devices.lock().await.clear();
    }

    /// Whether [uid] was ever seen with device keys.
    async fn has_keys(&self, uid: &str) -> bool {
        self.account.lock().await.as_ref().is_some_and(|a| a.e2e_friends.contains(uid))
    }

    async fn seen_with_keys(&self, uid: &str) {
        if let Some(a) = self.account.lock().await.as_mut() {
            if a.e2e_friends.insert(uid.to_string()) {
                if let Err(e) = self.keep(a) {
                    log::warn!("e2e friends: {e}");
                }
            }
        }
    }

    /// Safety code of a conversation (same on both sides), or None before the friend has keys.
    pub async fn safety_code(&self, other_uid: &str) -> Option<String> {
        let (me, _, token) = self.session().await.ok()?;
        let theirs = self.devices_of(&token, other_uid, false).await.ok()?;
        if theirs.is_empty() {
            return None;
        }
        let mine = self.devices_of(&token, &me, false).await.ok()?;
        let own = self.device(&me).await?.1.public();
        Some(e2e::safety_code(&mine.values().chain(theirs.values()).cloned().chain([own]).collect::<Vec<_>>()))
    }

    /// Replaces the `e2e` envelope of a message document with its decrypted fields
    /// (only the secret fields: never `from`, `sentAt`, hearts or reactions from inside).
    /// True: it cannot be read now, and may be later.
    async fn open_message(&self, token: &str, me: &str, chat_id: &str, doc: &mut FsDoc) -> bool {
        let Some(sealed) = doc.fields.get("e2e").map(firestore::fs_to_plain) else { return false };
        let from = doc.get_str("from").unwrap_or_default();
        for k in SECRET_FIELDS {
            doc.fields.remove(k);
        }
        let key = (chat_id.to_string(), doc.id.clone());
        let cached = self.opened.lock().await.get(&key).cloned();
        let mut later = false;
        let result = match cached {
            Some(r) => r,
            None => {
                let ctx = e2e::message_context(chat_id, &from, &doc.id);
                let r = self.decrypt_payload(token, me, &ctx, &from, sealed).await;
                match &r {
                    Ok(fields) => self.opened.lock().await.put(key, Some(fields.clone())),
                    Err(true) => self.opened.lock().await.put(key, None),
                    Err(false) => later = true,
                }
                r.ok()
            }
        };
        match result {
            Some(fields) => doc.fields.extend(fields),
            None => {
                doc.fields.insert("text".into(), fs_str(unreadable_text()));
            }
        }
        later
    }

    /// `Err(true)`: can never be read on this device; `Err(false)`: maybe later (keys not loaded).
    async fn decrypt_payload(
        &self,
        token: &str,
        me: &str,
        ctx: &str,
        from: &str,
        sealed: Value,
    ) -> Result<Map<String, Value>, bool> {
        let env: Envelope = serde_json::from_value(sealed).map_err(|_| true)?;
        let (my_dev, keys) = self.device(me).await.ok_or(false)?;
        if !env.keys.contains_key(&my_dev) {
            return Err(true);
        }
        let sender = if from == me && env.dev == my_dev {
            keys.public()
        } else {
            let mut found = self.devices_of(token, from, false).await.ok().and_then(|m| m.get(&env.dev).cloned());
            if found.is_none() {
                // A device added after the last fetch: ask again once.
                found = self.devices_of(token, from, true).await.ok().and_then(|m| m.get(&env.dev).cloned());
            }
            found.ok_or(false)?
        };
        let bytes = e2e::open(ctx, &env, &my_dev, &keys, &sender.ed25519).map_err(|e| {
            log::warn!("e2e open: {e}");
            matches!(e, e2e::E2eError::NotForThisDevice | e2e::E2eError::UnsupportedVersion | e2e::E2eError::BadEncoding)
        })?;
        if from != me {
            self.seen_with_keys(from).await;
        }
        let v: Value = serde_json::from_slice(&bytes).map_err(|_| true)?;
        Ok(v.as_object()
            .ok_or(true)?
            .iter()
            .filter(|(k, _)| SECRET_FIELDS.contains(&k.as_str()))
            .map(|(k, v)| (k.clone(), firestore::plain_to_fs(v)))
            .collect())
    }

    pub async fn current_user(&self) -> Option<SocialUser> {
        let guard = self.account.lock().await;
        guard.as_ref().map(|a| SocialUser {
            uid: a.uid.clone(),
            email: a.email.clone(),
            display_name: a.display_name.clone(),
            photo_url: a.photo_url.clone(),
            friend_code: a.friend_code.clone(),
        })
    }

    pub async fn sign_in_with_google_token(&self, google_id_token: &str) -> Result<SocialUser, String> {
        let saved = auth::exchange_google_id_token(&self.http, google_id_token, true).await?;
        self.keep(&saved)?;
        {
            let mut guard = self.account.lock().await;
            *guard = Some(saved);
        }
        self.http.open().await;
        self.ensure_profile().await
    }

    pub async fn sign_out(&self) {
        let _ = self.publish_presence("away").await;
        self.forget(false).await;
    }

    /// Forgets the account on this computer. [deleted]: also what lets it read the chats again
    /// after another sign-in, its end-to-end keys and the voice notes listened to here.
    async fn forget(&self, deleted: bool) {
        // Out of memory first: a session being refreshed must not save it again.
        let account = self.account.lock().await.take();
        if self.kept {
            auth::forget();
        }
        *self.device.lock().await = None;
        self.devices.lock().await.clear();
        *self.opened.lock().await = OpenedCache::default();
        *self.seen.lock().await = Default::default();
        if let (true, true, Some(a)) = (deleted, self.kept, account) {
            e2e::forget_device(&a.uid);
            if let Some(voice) = crate::cache_dir().map(|d| d.join("lfly").join("voice")) {
                let _ = std::fs::remove_dir_all(voice);
            }
        }
    }

    // ── Deleting the account (delete.rs) ────────────────────────────────────

    /// The Google sign-in that comes before anything is deleted: it must be of this account.
    /// Nothing has changed after it, whatever it answers.
    pub async fn reauthenticate(&self, google_id_token: &str) -> Result<Fresh, DeleteError> {
        let me = self.current_user().await.ok_or(DeleteError::OtherAccount)?.uid;
        match auth::exchange_google_id_token(&self.http, google_id_token, false).await {
            Ok(a) if a.uid == me => Ok(Fresh(Some(a))),
            Err(e) if !e.is(&["USER_NOT_FOUND", "EMAIL_NOT_FOUND"]) => Err(e.into()),
            // Another LFly account, or none: the wrong Google account, or a previous run did finish
            // (and the person may have signed in anew elsewhere since).
            _ => if self.deleted().await? { Ok(Fresh(None)) } else { Err(DeleteError::OtherAccount) },
        }
    }

    /// Whether the sign-in account of this computer no longer exists.
    async fn deleted(&self) -> Result<bool, auth::AuthError> {
        let token = {
            let mut guard = self.account.lock().await;
            let Some(acc) = guard.as_mut() else { return Ok(false) };
            if !acc.token_valid(now_ms()) {
                match auth::refresh_id_token(&self.http, acc).await {
                    Err(e) if e.is(&["USER_NOT_FOUND"]) => return Ok(true),
                    r => r?,
                };
                let _ = self.keep(acc);
            }
            acc.id_token.clone()
        };
        auth::is_deleted(&self.http, &token).await
    }

    /// Deletes the account of [fresh] and forgets it here. After an error the person is still
    /// signed in, nothing else is published, and the same two calls go on from there.
    pub async fn delete_account(&self, fresh: Fresh, said: impl Fn(Step) + Send + Sync) -> Result<(), DeleteError> {
        self.http.close().await;
        if let Some(mut fresh) = fresh.0 {
            {
                let mut guard = self.account.lock().await;
                let acc = guard.as_mut().filter(|a| a.uid == fresh.uid).ok_or(DeleteError::OtherAccount)?;
                fresh.friend_code = acc.friend_code.clone();
                acc.refresh_token = fresh.refresh_token.clone();
                acc.id_token = fresh.id_token.clone();
                acc.expires_at_ms = fresh.expires_at_ms;
                acc.deletion_pending = true;
                if let Err(e) = self.keep(acc) {
                    log::warn!("delete account, not marked: {e}");
                }
            }
            Eraser { http: &self.http, account: fresh, said: &said }.run().await?;
        }
        self.forget(true).await;
        Ok(())
    }

    /// Err([ACCOUNT_GONE]) when the profile this account had is no longer there: another device
    /// deleted it, or is at it.
    pub async fn check_profile(&self) -> Result<(), String> {
        let (uid, _, token) = self.session().await?;
        let there = firestore::find_doc(&self.http, &token, &format!("users/{uid}")).await?.is_some();
        if there || !self.had_profile().await { Ok(()) } else { Err(ACCOUNT_GONE.into()) }
    }

    async fn had_profile(&self) -> bool {
        self.account.lock().await.as_ref().is_some_and(|a| a.profile_seen)
    }

    /// After [ACCOUNT_GONE]: forgets the account here, writing nothing. True when the account is
    /// deleted for good; else it may still sign in (and keeps the keys to read its chats).
    pub async fn left_elsewhere(&self) -> bool {
        self.http.close().await;
        let deleted = matches!(self.deleted().await, Ok(true));
        self.forget(deleted).await;
        deleted
    }

    /// Returns `(uid, display_name, valid_id_token)`, refreshing via Firebase if expired.
    async fn session(&self) -> Result<(String, String, String), String> {
        let mut guard = self.account.lock().await;
        let acc = guard.as_mut().ok_or_else(|| pick("Accedi a LFly per usare la chat", "Sign in to LFly to use the chat", "Conectează-te la LFly ca să folosești chatul"))?;
        if !acc.token_valid(now_ms()) {
            match auth::refresh_id_token(&self.http, acc).await {
                // Deleted, or its session ended by Google: it cannot be used again.
                Err(e) if e.is(&["USER_NOT_FOUND", "TOKEN_EXPIRED"]) => return Err(ACCOUNT_GONE.into()),
                r => r?,
            };
            let _ = self.keep(acc);
        }
        Ok((
            acc.uid.clone(),
            acc.display_name.clone(),
            acc.id_token.clone(),
        ))
    }

    /// Ensures `users/{uid}` profile metadata and `users/{uid}/private/meta` + `codes/{code}`
    /// exist without clobbering any fields set from Android (`bio`, `username`, `photoCustom`).
    pub async fn ensure_profile(&self) -> Result<SocialUser, String> {
        let (uid, mut display_name, token) = self.session().await?;
        let existing_user = firestore::find_doc(&self.http, &token, &format!("users/{uid}")).await?;
        if existing_user.is_none() && self.had_profile().await {
            return Err(ACCOUNT_GONE.into());
        }
        if let Err(e) = self.published_device(&token, &uid).await {
            log::warn!("e2e publish device: {e}");
        }
        let mut photo_url = {
            let guard = self.account.lock().await;
            guard.as_ref().and_then(|a| a.photo_url.clone())
        };

        let mut profile_seen = existing_user.is_some();
        if let Some(ref doc) = existing_user {
            if let Some(n) = doc.get_str("name").filter(|s| !s.trim().is_empty()) {
                display_name = n;
            }
            if let Some(p) = photo_of_doc(doc) {
                photo_url = Some(p);
            }
        } else {
            let mut fields = Map::new();
            fields.insert(
                "name".into(),
                fs_str(display_name.chars().take(60).collect::<String>()),
            );
            if let Some(ref p) = photo_url {
                if p.starts_with("http") {
                    fields.insert("photo".into(), fs_str(p.clone()));
                }
            }
            let write = firestore::write_update(
                &format!("users/{uid}"),
                fields,
                None,
                &["updatedAt"],
                Some(false),
            );
            profile_seen = firestore::commit(&self.http, &token, vec![write]).await.is_ok();
        }

        // Read or create private friend code (`users/{uid}/private/meta` + `codes/{code}`).
        let meta =
            firestore::get_doc(&self.http, &token, &format!("users/{uid}/private/meta")).await?;
        let mut code = meta
            .as_ref()
            .and_then(|d| d.get_str("code"))
            .and_then(|c| normalize_friend_code(&c))
            .or_else(|| {
                existing_user
                    .as_ref()
                    .and_then(|d| d.get_str("code"))
                    .and_then(|c| normalize_friend_code(&c))
            })
            .unwrap_or_default();

        if code.is_empty() {
            for _ in 0..5 {
                let candidate = generate_friend_code();
                let mut code_fields = Map::new();
                code_fields.insert("uid".into(), fs_str(uid.clone()));
                let mut meta_fields = Map::new();
                meta_fields.insert("code".into(), fs_str(candidate.clone()));
                let writes = vec![
                    firestore::write_update(
                        &format!("codes/{candidate}"),
                        code_fields,
                        None,
                        &[],
                        Some(false),
                    ),
                    firestore::write_update(
                        &format!("users/{uid}/private/meta"),
                        meta_fields,
                        Some(&["code"]),
                        &[],
                        None,
                    ),
                ];
                if firestore::commit(&self.http, &token, writes).await.is_ok() {
                    code = candidate;
                    break;
                }
            }
        } else {
            let existing_code =
                firestore::get_doc(&self.http, &token, &format!("codes/{code}")).await?;
            if existing_code.is_none() {
                let mut code_fields = Map::new();
                code_fields.insert("uid".into(), fs_str(uid.clone()));
                let write = firestore::write_update(
                    &format!("codes/{code}"),
                    code_fields,
                    None,
                    &[],
                    Some(false),
                );
                let _ = firestore::commit(&self.http, &token, vec![write]).await;
            }
        }

        // An old profile kept the friend code in the public document, where anyone signed in
        // could read it and use it to become a "friend": move it to private/meta and remove it.
        let legacy_public = existing_user.as_ref().and_then(|d| d.get_str("code")).is_some();
        if legacy_public && !code.is_empty() {
            let mut meta_fields = Map::new();
            meta_fields.insert("code".into(), fs_str(code.clone()));
            let writes = vec![
                firestore::write_update(&format!("users/{uid}/private/meta"), meta_fields, Some(&["code"]), &[], None),
                firestore::write_update(&format!("users/{uid}"), Map::new(), Some(&["code"]), &[], Some(true)),
            ];
            if let Err(e) = firestore::commit(&self.http, &token, writes).await {
                log::warn!("friend code migration: {e}");
            }
        }

        let user = {
            let mut guard = self.account.lock().await;
            if let Some(acc) = guard.as_mut() {
                acc.display_name = display_name.clone();
                acc.photo_url = photo_url.clone();
                acc.friend_code = code.clone();
                acc.profile_seen = profile_seen;
                let _ = self.keep(acc);
                SocialUser {
                    uid: acc.uid.clone(),
                    email: acc.email.clone(),
                    display_name: acc.display_name.clone(),
                    photo_url: acc.photo_url.clone(),
                    friend_code: acc.friend_code.clone(),
                }
            } else {
                return Err(pick("Account LFly scollegato", "Signed out of LFly", "Deconectat de la LFly").into());
            }
        };
        Ok(user)
    }

    // ── Profiles, Notes, Moments, Cards & Friends lists ─────────────────────

    pub async fn fetch_my_profile(&self) -> Result<LFlyProfile, String> {
        let (uid, fallback_name, token) = self.session().await?;
        let user_path = format!("users/{uid}");
        let meta_path = format!("users/{uid}/private/meta");
        let (doc_opt, meta_opt) = tokio::join!(
            firestore::get_doc(&self.http, &token, &user_path),
            firestore::get_doc(&self.http, &token, &meta_path),
        );
        let mut prof = doc_opt
            .ok()
            .flatten()
            .map(|d| parse_profile(&d))
            .unwrap_or_else(|| LFlyProfile {
                uid: uid.clone(),
                name: fallback_name,
                ..Default::default()
            });
        if let Some(code) = meta_opt
            .ok()
            .flatten()
            .and_then(|d| d.get_str("code"))
            .filter(|s| !s.is_empty())
        {
            prof.code = code;
        }
        if prof.photo_url.is_none() {
            let guard = self.account.lock().await;
            prof.photo_url = guard.as_ref().and_then(|a| a.photo_url.clone());
        }
        Ok(prof)
    }

    pub async fn fetch_profile(&self, uid: &str) -> Result<Option<LFlyProfile>, String> {
        let (_, _, token) = self.session().await?;
        let doc = firestore::get_doc(&self.http, &token, &format!("users/{uid}")).await?;
        Ok(doc.map(|d| parse_profile(&d)))
    }

    /// Saves profile name, `@username`, bio, tagged artists and optional custom photo.
    /// Claims `usernames/{new}` and releases `usernames/{old}` atomically inside one commit,
    /// matching `ProfileStore.save()` and `firebase/firestore.rules`.
    pub async fn save_profile(
        &self,
        name: &str,
        username: &str,
        bio: &str,
        artists: &[TaggedArtist],
        photo: PhotoChange,
    ) -> Result<LFlyProfile, String> {
        let (uid, _, token) = self.session().await?;
        let wanted = normalize_username(username)?;
        let clean_name: String = name.trim().chars().take(40).collect();
        let clean_bio: String = bio.trim().chars().take(150).collect();

        let existing = firestore::find_doc(&self.http, &token, &format!("users/{uid}")).await?;
        if existing.is_none() && self.had_profile().await {
            return Err(ACCOUNT_GONE.into());
        }
        let old_username = existing
            .as_ref()
            .and_then(|d| d.get_str("username"))
            .unwrap_or_default();

        let mut writes = Vec::new();
        if !wanted.is_empty() && wanted != old_username {
            if let Some(taken) =
                firestore::get_doc(&self.http, &token, &format!("usernames/{wanted}")).await?
            {
                if taken.get_str("uid").as_deref() != Some(uid.as_str()) {
                    return Err(pick("Questo @username è già preso", "That @username is taken", "Acest @username este deja luat").into());
                }
            } else {
                let mut uf = Map::new();
                uf.insert("uid".into(), fs_str(uid.clone()));
                writes.push(firestore::write_update(
                    &format!("usernames/{wanted}"),
                    uf,
                    None,
                    &[],
                    Some(false),
                ));
            }
        }
        if !old_username.is_empty() && old_username != wanted {
            writes.push(json!({
                "delete": firestore::doc_name(&format!("usernames/{old_username}"))
            }));
        }

        let mut fields = Map::new();
        fields.insert("name".into(), fs_str(clean_name.clone()));
        fields.insert("username".into(), fs_str(wanted.clone()));
        fields.insert("bio".into(), fs_str(clean_bio.clone()));
        fields.insert(
            "artists".into(),
            fs_array(
                artists
                    .iter()
                    .take(10)
                    .map(|a| {
                        let mut m = Map::new();
                        m.insert("id".into(), fs_str(a.id.clone()));
                        m.insert("name".into(), fs_str(a.name.clone()));
                        if let Some(ref img) = a.image {
                            if img.starts_with("http") {
                                m.insert("image".into(), fs_str(img.clone()));
                            }
                        }
                        fs_map(m)
                    })
                    .collect(),
            ),
        );

        let mut mask = vec!["name", "username", "bio", "artists"];
        match photo {
            PhotoChange::Keep => {}
            PhotoChange::Remove => {
                mask.push("photoCustom");
            }
            PhotoChange::Set(ref data_uri) => {
                if data_uri.len() > 120_000 {
                    return Err(pick("Foto del profilo troppo grande", "Profile photo too large", "Fotografia de profil este prea mare").into());
                }
                fields.insert("photoCustom".into(), fs_str(data_uri.clone()));
                mask.push("photoCustom");
            }
        }

        writes.push(firestore::write_update(
            &format!("users/{uid}"),
            fields,
            Some(&mask),
            &["updatedAt"],
            None,
        ));
        firestore::commit(&self.http, &token, writes).await?;

        let updated = self.fetch_my_profile().await?;
        {
            let mut guard = self.account.lock().await;
            if let Some(acc) = guard.as_mut() {
                if !updated.name.is_empty() {
                    acc.display_name = updated.name.clone();
                }
                acc.photo_url = updated.photo_url.clone();
                let _ = self.keep(acc);
            }
        }
        Ok(updated)
    }

    pub async fn fetch_card(&self, uid: &str) -> Result<Option<ProfileCard>, String> {
        let (me, _, token) = self.session().await?;
        // Own profile: the phone's private copy first (written even when sharing is off).
        if uid == me {
            if let Ok(Some(doc)) = firestore::get_doc(&self.http, &token, &format!("users/{me}/private/card")).await {
                return Ok(Some(parse_card(&doc)));
            }
        }
        let doc = firestore::get_doc(&self.http, &token, &format!("users/{uid}/shared/card")).await?;
        Ok(doc.map(|d| parse_card(&d)))
    }

    pub async fn publish_card(&self, card: &ProfileCard) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let mut fields = Map::new();
        fields.insert(
            "top".into(),
            fs_array(card.top.iter().take(9).map(track_to_fs).collect()),
        );
        fields.insert("friends".into(), fs_i64(card.friends as i64));
        fields.insert("shared".into(), fs_i64(card.shared as i64));
        fields.insert("hours".into(), fs_i64(card.hours as i64));
        let w = firestore::write_update(
            &format!("users/{me}/shared/card"),
            fields,
            None,
            &["at"],
            None,
        );
        firestore::commit(&self.http, &token, vec![w]).await
    }

    pub async fn delete_shared_doc(&self, doc_name: &str) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        firestore::delete_doc(&self.http, &token, &format!("users/{me}/shared/{doc_name}")).await
    }

    pub async fn fetch_friends_of(&self, uid: &str) -> Result<Option<Vec<FriendEntry>>, String> {
        let (_, _, token) = self.session().await?;
        let Some(doc) =
            firestore::get_doc(&self.http, &token, &format!("users/{uid}/shared/friends")).await?
        else {
            return Ok(None);
        };
        let list = doc
            .get_array("list")
            .unwrap_or_default()
            .iter()
            .filter_map(val_map)
            .filter_map(|m| {
                let uid = m.get("uid").and_then(val_str)?;
                let name = m.get("name").and_then(val_str).unwrap_or_default();
                let username = m.get("username").and_then(val_str).unwrap_or_default();
                Some(FriendEntry { uid, name, username })
            })
            .collect();
        Ok(Some(list))
    }

    pub async fn publish_friends(&self, list: &[FriendEntry]) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let mut fields = Map::new();
        fields.insert(
            "list".into(),
            fs_array(
                list.iter()
                    .take(500)
                    .map(|e| {
                        let mut m = Map::new();
                        m.insert("uid".into(), fs_str(e.uid.clone()));
                        m.insert("name".into(), fs_str(e.name.clone()));
                        m.insert("username".into(), fs_str(e.username.clone()));
                        fs_map(m)
                    })
                    .collect(),
            ),
        );
        let w = firestore::write_update(
            &format!("users/{me}/shared/friends"),
            fields,
            None,
            &["at"],
            None,
        );
        firestore::commit(&self.http, &token, vec![w]).await
    }

    pub async fn fetch_my_note(&self) -> Result<Option<FriendNote>, String> {
        let (me, _, token) = self.session().await?;
        let Some(doc) =
            firestore::get_doc(&self.http, &token, &format!("users/{me}/shared/note")).await?
        else {
            return Ok(None);
        };
        let Some(note) = parse_note(&doc) else {
            return Ok(None);
        };
        if !note.is_fresh(now_ms()) {
            let _ = firestore::delete_doc(&self.http, &token, &format!("users/{me}/shared/note")).await;
            return Ok(None);
        }
        Ok(Some(note))
    }

    pub async fn post_note(
        &self,
        text: &str,
        track: Option<&TrackRef>,
        tags: &[NoteTag],
    ) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let words: String = text.trim().chars().take(NOTE_MAX_CHARS).collect();
        if words.is_empty() && track.is_none() {
            return Err(pick("Scrivi una nota o scegli un brano", "Write a note or choose a song", "Scrie o notă sau alege o melodie").into());
        }
        let mut fields = Map::new();
        fields.insert("text".into(), fs_str(words));
        if let Some(t) = track {
            fields.insert("track".into(), track_to_fs(t));
        }
        if !tags.is_empty() {
            let tag_vals: Vec<Value> = tags
                .iter()
                .take(NOTE_MAX_TAGS)
                .map(|t| {
                    let mut m = Map::new();
                    m.insert("uid".into(), fs_str(t.uid.clone()));
                    m.insert("name".into(), fs_str(t.name.chars().take(40).collect::<String>()));
                    fs_map(m)
                })
                .collect();
            fields.insert("tags".into(), fs_array(tag_vals));
        }
        let w = firestore::write_update(
            &format!("users/{me}/shared/note"),
            fields,
            None,
            &["at"],
            None,
        );
        firestore::commit(&self.http, &token, vec![w]).await
    }

    pub async fn delete_note(&self) -> Result<(), String> {
        self.delete_shared_doc("note").await
    }

    pub async fn fetch_moments(&self, owner_uid: &str) -> Result<Vec<Moment>, String> {
        let (_, _, token) = self.session().await?;
        let query = json!({
            "from": [{ "collectionId": "moments" }],
            "orderBy": [{
                "field": { "fieldPath": "at" },
                "direction": "DESCENDING",
            }],
            "limit": 60,
        });
        let docs =
            firestore::run_query(&self.http, &token, &format!("users/{owner_uid}"), query).await?;
        Ok(docs.iter().filter_map(parse_moment).collect())
    }

    pub async fn post_moment(
        &self,
        image_data_uri: &str,
        track: Option<&TrackRef>,
        caption: &str,
    ) -> Result<String, String> {
        let (me, _, token) = self.session().await?;
        if !image_data_uri.starts_with("data:image/") || image_data_uri.len() > 400_000 {
            return Err(pick("Foto non valida o troppo grande", "Photo not valid or too large", "Fotografie nevalidă sau prea mare").into());
        }
        let id = uuid::Uuid::new_v4().to_string().replace('-', "");
        let mut fields = Map::new();
        fields.insert("image".into(), fs_str(image_data_uri.to_string()));
        fields.insert(
            "caption".into(),
            fs_str(caption.trim().chars().take(MOMENT_MAX_CAPTION).collect::<String>()),
        );
        if let Some(t) = track {
            fields.insert("track".into(), track_to_fs(t));
        }
        let w = firestore::write_update(
            &format!("users/{me}/moments/{id}"),
            fields,
            None,
            &["at"],
            Some(false),
        );
        firestore::commit(&self.http, &token, vec![w]).await?;
        Ok(id)
    }

    pub async fn delete_moment(&self, moment_id: &str) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        firestore::delete_doc(&self.http, &token, &format!("users/{me}/moments/{moment_id}")).await
    }

    // ── Conversations & Messages ────────────────────────────────────────────

    /// Every conversation of the signed-in user, with its friend's profile, presence, Now
    /// Listening, 24h note and Jam, and the messages of those that were opened.
    ///
    /// [on_screen]: the chats are being looked at, [active_chat_id] is the open one. Else only what
    /// tells how much is new is asked. Either way, only what may have changed ([Seen]).
    pub async fn fetch_threads(&self, active_chat_id: Option<&str>, on_screen: bool) -> Result<Vec<ChatThread>, String> {
        self.look(active_chat_id, on_screen, Instant::now()).await
    }

    pub(super) async fn look(&self, active_chat_id: Option<&str>, on_screen: bool, at: Instant) -> Result<Vec<ChatThread>, String> {
        // One at a time: a second look finds what the first has just read.
        let mut seen = self.seen.lock().await;
        let (me, _, token) = self.session().await?;
        if seen.0 != me {
            *seen = (me.clone(), HashMap::new());
        }
        let query = json!({
            "from": [{ "collectionId": "chats" }],
            "where": {
                "fieldFilter": {
                    "field": { "fieldPath": "members" },
                    "op": "ARRAY_CONTAINS",
                    "value": fs_str(me.clone()),
                }
            }
        });
        let chats = firestore::run_query(&self.http, &token, "", query).await?;
        // Those no longer listed are forgotten.
        let mut before = std::mem::take(&mut seen.1);
        let looks: Vec<_> = chats
            .iter()
            .filter_map(|doc| {
                let members = doc.get_array("members").unwrap_or_default();
                let other = members.iter().filter_map(val_str).find(|u| *u != me)?;
                let mut known = before.remove(&doc.id).unwrap_or_default();
                let open = on_screen && active_chat_id == Some(doc.id.as_str());
                let (me, token) = (me.as_str(), token.as_str());
                Some(async move {
                    self.refresh(token, me, &other, doc, &mut known, open, on_screen, at).await;
                    (thread_of(doc, me, other, &known), known)
                })
            })
            .collect();
        let looked: Vec<_> = futures_util::stream::iter(looks).buffered(6).collect().await;
        let mut threads = Vec::with_capacity(looked.len());
        for (thread, known) in looked {
            seen.1.insert(thread.friend.chat_id.clone(), known);
            threads.push(thread);
        }
        threads.sort_by_key(|t| std::cmp::Reverse(t.last_activity_ms()));
        Ok(threads)
    }

    /// Asks what is due of one conversation; what does not answer stays as it was, and is asked
    /// again at the next look.
    #[allow(clippy::too_many_arguments)]
    async fn refresh(&self, token: &str, me: &str, other: &str, chat: &FsDoc, known: &mut Seen, open: bool, on_screen: bool, at: Instant) {
        let http = &self.http;
        let shared = |what: &str| format!("users/{other}/shared/{what}");
        let (user, now, presence, note) = (format!("users/{other}"), shared("now"), shared("presence"), shared("note"));
        let jam = format!("chats/{}/live/jam", chat.id);
        let jam_every = if open { seen::OPEN_JAM_EVERY } else { seen::JAM_EVERY };
        let (friend, now, presence, note, jam, ()) = tokio::join!(
            // The name and the photo are there from the start, for when the chats open.
            when(known.friend.never() || (on_screen && known.friend.due(at, seen::FRIEND_EVERY)), firestore::find_doc(http, token, &user)),
            when(on_screen && known.listening.due(at, seen::LISTENING_EVERY), firestore::get_doc(http, token, &now)),
            when(on_screen && known.presence.due(at, seen::PRESENCE_EVERY), firestore::get_doc(http, token, &presence)),
            when(on_screen && known.note.due(at, seen::NOTE_EVERY), firestore::get_doc(http, token, &note)),
            when(on_screen && known.jam.due(at, jam_every), firestore::get_doc(http, token, &jam)),
            async {
                let mark = seen::mark_of(chat);
                let mut ask = known.messages.ask(mark, open, on_screen, at);
                while ask != Ask::Nothing {
                    let (fresh, locked) = match self.fetch_messages(token, me, other, &chat.id, ask).await {
                        Ok(answer) => answer,
                        Err(e) => return log::debug!("LFly Social: {e}"),
                    };
                    ask = if known.messages.take(ask, fresh, locked, mark, at) { Ask::Nothing } else { Ask::Recent };
                }
            },
        );
        if let Some(doc) = friend {
            let friend = doc.map_or(Friend::Gone, |d| {
                let text = |field: &str| d.get_str(field).filter(|s| !s.trim().is_empty());
                Friend::There { name: text("name"), photo: photo_of_doc(&d), username: text("username") }
            });
            known.friend.put(friend, at);
        }
        if let Some(doc) = now {
            known.listening.put(doc.as_ref().and_then(parse_now_listening), at);
        }
        if let Some(doc) = presence {
            let presence = doc.map(|d| FriendPresence {
                state: d.get_str("state").unwrap_or_else(|| "away".into()),
                at_ms: d.get_timestamp_ms("at").unwrap_or(0),
            });
            known.presence.put(presence, at);
        }
        if let Some(doc) = note {
            known.note.put(doc.as_ref().and_then(parse_note), at);
        }
        if let Some(doc) = jam {
            known.jam.put(doc.as_ref().and_then(|d| parse_jam_preview(&chat.id, d)), at);
        }
    }

    /// The messages of [ask], oldest first, and whether one of them may be readable only later.
    async fn fetch_messages(&self, token: &str, me: &str, other_uid: &str, chat_id: &str, ask: Ask) -> Result<(Vec<ChatMessage>, bool), String> {
        let limit = match ask {
            Ask::Nothing => return Ok((Vec::new(), false)),
            Ask::Newest => 1,
            Ask::Recent => seen::RECENT,
            Ask::Since(_) | Ask::History => seen::HISTORY,
        };
        let mut query = json!({
            "from": [{ "collectionId": "messages" }],
            "orderBy": [{
                "field": { "fieldPath": "sentAt" },
                "direction": "DESCENDING",
            }],
            "limit": limit,
        });
        if let Ask::Since(ms) = ask {
            query["where"] = json!({ "fieldFilter": { "field": { "fieldPath": "sentAt" }, "op": "GREATER_THAN", "value": firestore::fs_timestamp(ms) } });
        }
        let mut docs = firestore::run_query(&self.http, token, &format!("chats/{chat_id}"), query).await?;
        let mut locked = false;
        for d in docs.iter_mut() {
            locked |= self.open_message(token, me, chat_id, d).await;
        }
        let mut msgs: Vec<ChatMessage> = docs.iter().filter_map(|d| parse_message(chat_id, me, other_uid, d)).collect();
        msgs.reverse();
        Ok((msgs, locked))
    }

    /// Adds a friend by their `XXXX-XXXX` invite code (or `lfly://...` link).
    pub async fn add_friend(&self, nickname: Option<&str>, raw_code: &str) -> Result<String, String> {
        let (me, my_name, token) = self.session().await?;
        let code = normalize_friend_code(raw_code)
            .ok_or_else(|| pick("Codice non valido: è fatto così, XXXX-XXXX", "Not a valid code: it looks like XXXX-XXXX", "Cod nevalid: arată așa, XXXX-XXXX"))?;
        let code_doc = firestore::get_doc(&self.http, &token, &format!("codes/{code}"))
            .await?
            .ok_or_else(|| pick("Nessun account LFly con questo codice.", "No LFly account has this code.", "Niciun cont LFly nu are acest cod."))?;
        let other_uid = code_doc
            .get_str("uid")
            .filter(|s| !s.is_empty())
            .ok_or_else(|| pick("Nessun account LFly con questo codice.", "No LFly account has this code.", "Niciun cont LFly nu are acest cod."))?;
        if other_uid == me {
            return Err(pick("Questo è il tuo codice: serve quello del tuo amico", "This is your own code: you need your friend's", "Acesta este codul tău: ai nevoie de al prietenului").into());
        }

        let chat_id = chat_id_with(&me, &other_uid);
        if firestore::get_doc(&self.http, &token, &format!("chats/{chat_id}"))
            .await?
            .is_some()
        {
            if let Some(nick) = nickname.map(str::trim).filter(|s| !s.is_empty()) {
                let _ = self.set_nickname(&chat_id, &other_uid, nick).await;
            }
            return Ok(chat_id);
        }

        let mut members = vec![me.clone(), other_uid.clone()];
        members.sort();

        let mut names = Map::new();
        names.insert(me.clone(), fs_str(my_name.chars().take(40).collect::<String>()));
        if let Some(nick) = nickname.map(str::trim).filter(|s| !s.is_empty()) {
            names.insert(other_uid.clone(), fs_str(nick.chars().take(40).collect::<String>()));
        }

        let mut fields = Map::new();
        fields.insert(
            "members".into(),
            fs_array(members.into_iter().map(fs_str).collect()),
        );
        fields.insert("inviteCode".into(), fs_str(code));
        fields.insert("names".into(), fs_map(names));

        let w = firestore::write_update(
            &format!("chats/{chat_id}"),
            fields,
            None,
            &["createdAt"],
            Some(false),
        );
        firestore::commit(&self.http, &token, vec![w]).await?;
        Ok(chat_id)
    }

    pub async fn set_nickname(
        &self,
        chat_id: &str,
        other_uid: &str,
        nickname: &str,
    ) -> Result<(), String> {
        let (_, _, token) = self.session().await?;
        let clean: String = nickname.trim().chars().take(40).collect();
        let mut names = Map::new();
        names.insert(other_uid.to_string(), fs_str(clean));
        let mut fields = Map::new();
        fields.insert("names".into(), fs_map(names));
        let mask_path = firestore::field_of("names", other_uid);
        let w = firestore::write_update(
            &format!("chats/{chat_id}"),
            fields,
            Some(&[mask_path.as_str()]),
            &[],
            Some(true),
        );
        firestore::commit(&self.http, &token, vec![w]).await
    }

    pub async fn set_typing(&self, chat_id: &str, typing: bool) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let typing_path = firestore::field_of("typing", &me);
        let w = if typing {
            firestore::write_update(
                &format!("chats/{chat_id}"),
                Map::new(),
                Some(&[]),
                &[typing_path.as_str()],
                Some(true),
            )
        } else {
            firestore::write_update(
                &format!("chats/{chat_id}"),
                Map::new(),
                Some(&[typing_path.as_str()]),
                &[],
                Some(true),
            )
        };
        firestore::commit(&self.http, &token, vec![w]).await
    }

    /// Sends a message (text, optional shared track, optional shared playlist, optional image, optional reply).
    #[allow(clippy::too_many_arguments)]
    pub async fn send_message(
        &self,
        chat_id: &str,
        text: &str,
        track: Option<&TrackRef>,
        playlist: Option<&SharedPlaylist>,
        image: Option<&str>,
        reply_to: Option<&ChatReply>,
    ) -> Result<String, String> {
        let (me, _, token) = self.session().await?;
        let trimmed: String = text.trim().chars().take(4000).collect();
        let valid_img = image.filter(|s| s.starts_with("data:image/") && s.len() <= 400_000);
        if trimmed.is_empty() && track.is_none() && playlist.is_none() && valid_img.is_none() {
            return Err(pick("Messaggio vuoto", "Empty message", "Mesaj gol").into());
        }
        let msg_id = uuid::Uuid::new_v4().to_string().replace('-', "");
        let mut fields = Map::new();
        fields.insert("from".into(), fs_str(me.clone()));
        fields.insert("text".into(), fs_str(trimmed));
        if let Some(t) = track {
            fields.insert("track".into(), track_to_fs(t));
        }
        if let Some(p) = playlist {
            fields.insert("playlist".into(), playlist_to_fs(p));
        }
        if let Some(img) = valid_img {
            fields.insert("image".into(), fs_str(img.to_string()));
        }
        let other_uid = chat_id
            .strip_prefix(&format!("{me}_"))
            .or_else(|| chat_id.strip_suffix(&format!("_{me}")))
            .ok_or_else(|| pick("Chat non valida", "Not a valid chat", "Chat nevalid"))?
            .to_string();
        if let Some(r) = reply_to {
            let mut rm = Map::new();
            rm.insert("id".into(), fs_str(r.id.clone()));
            rm.insert("text".into(), fs_str(r.text.chars().take(120).collect::<String>()));
            rm.insert(
                "from".into(),
                fs_str(if r.from_me { me.clone() } else { other_uid.clone() }),
            );
            fields.insert("replyTo".into(), fs_map(rm));
        }
        // End-to-end: when the friend has device keys, the content travels only encrypted.
        // A failure never falls back to plain text: only a friend who has none is written to in clear.
        let known_e2e = self.has_keys(&other_uid).await;
        let theirs = match self.devices_of(&token, &other_uid, false).await {
            Ok(t) => t,
            // Rules older than the keys: nobody has any yet. (No answer says nothing about that.)
            Err(e) if !known_e2e && e.contains("(403") => {
                log::warn!("e2e devices of {other_uid}: {e}");
                BTreeMap::new()
            }
            Err(e) => return Err(e),
        };
        if !theirs.is_empty() || known_e2e {
            if theirs.is_empty() {
                return Err(pick(
                    "Messaggio non inviato: le chiavi del tuo amico non ci sono ancora. Riprova tra poco.",
                    "Message not sent: your friend's keys are not there yet. Try again in a moment.",
                    "Mesajul nu a fost trimis: cheile prietenului nu sunt încă disponibile. Încearcă din nou imediat.",
                )
                .into());
            }
            self.seen_with_keys(&other_uid).await;
            let (my_dev, keys) = self.published_device(&token, &me).await?;
            let mut recipients: BTreeMap<String, DevicePublic> = theirs;
            // Without them it could never be read on this person's phone.
            recipients.extend(self.devices_of(&token, &me, false).await?);
            recipients.insert(my_dev.clone(), keys.public());
            let recipients: Vec<(String, DevicePublic)> = recipients.into_iter().collect();
            let secret: Map<String, Value> = SECRET_FIELDS
                .iter()
                .filter_map(|k| fields.remove(*k).map(|v| (k.to_string(), firestore::fs_to_plain(&v))))
                .collect();
            let plain = serde_json::to_vec(&Value::Object(secret)).map_err(|e| e.to_string())?;
            let ctx = e2e::message_context(chat_id, &me, &msg_id);
            let env = e2e::seal(&ctx, &plain, &keys, &my_dev, &recipients).map_err(|e| e.to_string())?;
            fields.insert("text".into(), fs_str(LOCKED_TEXT));
            fields.insert(
                "e2e".into(),
                firestore::plain_to_fs(&serde_json::to_value(&env).map_err(|e| e.to_string())?),
            );
        }
        // NOTE: Never include `hearts` or `reactions` on create (`firebase/firestore.rules` L134-135).
        let msg_write = firestore::write_update(
            &format!("chats/{chat_id}/messages/{msg_id}"),
            fields,
            None,
            &["sentAt"],
            Some(false),
        );

        let read_mask = firestore::field_of("read", &me);
        let typing_mask = firestore::field_of("typing", &me);
        let chat_write = firestore::write_update(
            &format!("chats/{chat_id}"),
            Map::new(),
            Some(&[typing_mask.as_str()]),
            &["lastAt", read_mask.as_str()],
            Some(true),
        );

        let writes = vec![msg_write, chat_write];
        match firestore::commit(&self.http, &token, writes.clone()).await {
            // No answer: it may have arrived all the same. Asked once more, with the same id, it
            // either arrives now or is found there: never twice.
            Err(e) if !e.starts_with("Firestore commit (") => match firestore::commit(&self.http, &token, writes).await {
                Err(e) if e.contains("ALREADY_EXISTS") => {}
                r => r?,
            },
            r => r?,
        }
        Ok(msg_id)
    }

    pub async fn set_reaction(
        &self,
        chat_id: &str,
        message_id: &str,
        emoji: Option<&str>,
    ) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let clean = emoji
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(16).collect::<String>());
        let rel = format!("chats/{chat_id}/messages/{message_id}");

        let heart_transform = if clean.as_deref() == Some("❤️") {
            json!({
                "fieldPath": "hearts",
                "appendMissingElements": { "values": [fs_str(me.clone())] }
            })
        } else {
            json!({
                "fieldPath": "hearts",
                "removeAllFromArray": { "values": [fs_str(me.clone())] }
            })
        };

        let reaction_mask = firestore::field_of("reactions", &me);
        let mut fields = Map::new();
        if let Some(ref e) = clean {
            let mut rmap = Map::new();
            rmap.insert(me.clone(), fs_str(e.clone()));
            fields.insert("reactions".into(), fs_map(rmap));
        }
        let write = json!({
            "update": {
                "name": firestore::doc_name(&rel),
                "fields": fields,
            },
            "updateMask": { "fieldPaths": [reaction_mask] },
            "updateTransforms": [heart_transform],
            "currentDocument": { "exists": true },
        });
        firestore::commit(&self.http, &token, vec![write]).await?;
        if let Some(s) = self.seen.lock().await.1.get_mut(chat_id) {
            s.messages.edit(message_id, |m| {
                m.heart_by_me = clean.as_deref() == Some("❤️");
                m.my_reaction = clean;
            });
        }
        Ok(())
    }

    pub async fn delete_message(&self, chat_id: &str, message_id: &str) -> Result<(), String> {
        let (_, _, token) = self.session().await?;
        firestore::delete_doc(&self.http, &token, &format!("chats/{chat_id}/messages/{message_id}")).await?;
        if let Some(s) = self.seen.lock().await.1.get_mut(chat_id) {
            s.messages.remove(message_id);
        }
        Ok(())
    }

    pub async fn mark_read(&self, chat_id: &str) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let read_path = firestore::field_of("read", &me);
        let write = firestore::write_update(
            &format!("chats/{chat_id}"),
            Map::new(),
            Some(&[]),
            &[read_path.as_str()],
            Some(true),
        );
        firestore::commit(&self.http, &token, vec![write]).await
    }

    pub async fn publish_now_listening(
        &self,
        track: Option<&TrackRef>,
        playing: bool,
    ) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let path = format!("users/{me}/shared/now");
        let Some(t) = track else {
            return firestore::delete_doc(&self.http, &token, &path).await;
        };
        let mut fields = Map::new();
        fields.insert("track".into(), track_to_fs(t));
        fields.insert("playing".into(), fs_bool(playing));
        let write = firestore::write_update(&path, fields, None, &["at"], None);
        firestore::commit(&self.http, &token, vec![write]).await
    }

    pub async fn publish_presence(&self, state: &str) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let valid = match state {
            "app" | "music" | "away" => state,
            _ => "away",
        };
        let mut fields = Map::new();
        fields.insert("state".into(), fs_str(valid));
        let write = firestore::write_update(
            &format!("users/{me}/shared/presence"),
            fields,
            None,
            &["at"],
            None,
        );
        firestore::commit(&self.http, &token, vec![write]).await
    }

    // ── Chat Jam (chats/{id}/live/jam & live/jam_cmd) ───────────────────────

    pub async fn fetch_jam(&self, chat_id: &str) -> Result<Option<JamSnapshot>, String> {
        let (_, _, token) = self.session().await?;
        let Some(doc) =
            firestore::get_doc(&self.http, &token, &format!("chats/{chat_id}/live/jam")).await?
        else {
            return Ok(None);
        };
        Ok(parse_jam_snapshot(&doc))
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn push_jam_host(
        &self,
        chat_id: &str,
        allow_guest_control: bool,
        is_playing: bool,
        position_ms: i64,
        seq: i64,
        track: Option<&TrackRef>,
        queue: &[TrackRef],
        current_index: usize,
    ) -> Result<(), String> {
        let (me, my_name, token) = self.session().await?;
        let (window_queue, window_idx) = build_queue_window(queue, current_index);
        let mut fields = Map::new();
        fields.insert("active".into(), fs_bool(true));
        fields.insert("hostUid".into(), fs_str(me));
        fields.insert("hostName".into(), fs_str(my_name));
        fields.insert("allowGuestControl".into(), fs_bool(allow_guest_control));
        fields.insert("isPlaying".into(), fs_bool(is_playing));
        fields.insert("positionMs".into(), fs_i64(position_ms.max(0)));
        fields.insert("seq".into(), fs_i64(seq));
        fields.insert("currentIndex".into(), fs_i64(window_idx as i64));
        fields.insert(
            "queue".into(),
            fs_array(window_queue.iter().map(track_to_fs).collect()),
        );
        if let Some(t) = track {
            fields.insert("track".into(), track_to_fs(t));
        }
        let write = firestore::write_update(
            &format!("chats/{chat_id}/live/jam"),
            fields,
            None,
            &["updatedAt"],
            None,
        );
        firestore::commit(&self.http, &token, vec![write]).await
    }

    pub async fn end_jam(&self, chat_id: &str) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let mut fields = Map::new();
        fields.insert("active".into(), fs_bool(false));
        fields.insert("hostUid".into(), fs_str(me));
        let write = firestore::write_update(
            &format!("chats/{chat_id}/live/jam"),
            fields,
            None,
            &["updatedAt"],
            None,
        );
        firestore::commit(&self.http, &token, vec![write]).await
    }

    pub async fn fetch_jam_cmd(&self, chat_id: &str) -> Result<Option<JamCommand>, String> {
        let (_, _, token) = self.session().await?;
        let Some(doc) =
            firestore::get_doc(&self.http, &token, &format!("chats/{chat_id}/live/jam_cmd"))
                .await?
        else {
            return Ok(None);
        };
        let Some(id) = doc.get_str("id") else {
            return Ok(None);
        };
        let Some(from) = doc.get_str("from") else {
            return Ok(None);
        };
        let Some(action) = doc.get_str("action") else {
            return Ok(None);
        };
        let position_ms = doc.get_i64("positionMs").unwrap_or(0);
        let track = doc.get_map("track").and_then(fs_to_track);
        let at_ms = doc.get_timestamp_ms("at").unwrap_or(0);
        Ok(Some(JamCommand {
            id,
            from,
            action,
            position_ms,
            track,
            at_ms,
        }))
    }

    pub async fn send_jam_cmd(
        &self,
        chat_id: &str,
        action: &str,
        position_ms: i64,
        track: Option<&TrackRef>,
    ) -> Result<(), String> {
        let (me, _, token) = self.session().await?;
        let mut fields = Map::new();
        fields.insert("id".into(), fs_str(uuid::Uuid::new_v4().to_string()));
        fields.insert("from".into(), fs_str(me));
        fields.insert("action".into(), fs_str(action));
        fields.insert("positionMs".into(), fs_i64(position_ms.max(0)));
        if let Some(t) = track {
            fields.insert("track".into(), track_to_fs(t));
        }
        let write = firestore::write_update(
            &format!("chats/{chat_id}/live/jam_cmd"),
            fields,
            None,
            &["at"],
            None,
        );
        firestore::commit(&self.http, &token, vec![write]).await
    }
}

/// The conversation of [chat] with [other] as it is shown now, from what is [known] of it.
fn thread_of(chat: &FsDoc, me: &str, other: String, known: &Seen) -> ChatThread {
    let now = now_ms();
    let entry = |map: &str, uid: &str| chat.get_map(map).and_then(|m| m.get(uid)).cloned();
    let time = |map: &str, uid: &str| entry(map, uid).as_ref().and_then(val_timestamp_ms).unwrap_or(0);
    let nickname = entry("names", &other).as_ref().and_then(val_str).filter(|s| !s.trim().is_empty());
    let deleted = known.friend.value == Friend::Gone;
    let (own_name, photo_url, username) = match &known.friend.value {
        Friend::There { name, photo, username } => (name.clone(), photo.clone(), username.clone()),
        Friend::Unknown | Friend::Gone => (None, None, None),
    };
    let name = if deleted {
        pick("Account eliminato", "Deleted account", "Cont șters").into()
    } else {
        nickname.or_else(|| own_name.clone()).unwrap_or_else(|| pick("Amico", "Friend", "Prieten").into())
    };
    let created_at_ms = chat.get_timestamp_ms("createdAt").unwrap_or(0);
    ChatThread {
        messages: known.messages.history().cloned().unwrap_or_default(),
        last_message: known.messages.newest().cloned(),
        created_at_ms,
        my_read_at_ms: time("read", me),
        friend_read_at_ms: time("read", &other),
        friend_typing_at_ms: time("typing", &other),
        listening: known.listening.value.clone().filter(|l| l.is_fresh(now)),
        note: known.note.value.clone().filter(|n| n.is_fresh(now)),
        presence: known.presence.value.clone(),
        jam: known.jam.value.clone().filter(|j| j.is_live(now)),
        friend: ChatFriend {
            chat_id: chat.id.clone(),
            uid: other,
            name,
            own_name,
            photo_url,
            username,
            added_at_ms: created_at_ms,
            deleted,
        },
    }
}

// ── Schema mappers (1:1 with FirestoreChatBackend.kt & ProfileStore.kt) ─────

/// Mirrors `ProfileStore.photoOf(doc)`: prefers custom JPEG data URI (`photoCustom`),
/// then `photo` (Google URL written by Android), then legacy `photoUrl`.
fn photo_of_doc(doc: &FsDoc) -> Option<String> {
    use super::media::{is_allowed_image_url, is_acceptable_photo};
    doc.get_str("photoCustom")
        .filter(|s| s.starts_with("data:image/jpeg;base64,") && is_acceptable_photo(s))
        .or_else(|| doc.get_str("photo").filter(|s| is_allowed_image_url(s)))
        .or_else(|| doc.get_str("photoUrl").filter(|s| is_allowed_image_url(s)))
}

fn parse_profile(doc: &FsDoc) -> LFlyProfile {
    let artists = doc
        .get_array("artists")
        .unwrap_or_default()
        .iter()
        .filter_map(val_map)
        .filter_map(|m| {
            let id = m.get("id").and_then(val_str)?;
            let name = m.get("name").and_then(val_str)?;
            let image = m
                .get("image")
                .and_then(val_str)
                .filter(|u| super::media::is_allowed_image_url(u));
            Some(TaggedArtist { id, name, image })
        })
        .collect();
    let own_photo = doc
        .get_str("photoCustom")
        .is_some_and(|s| s.starts_with("data:image/jpeg;base64,"));
    LFlyProfile {
        uid: doc.id.clone(),
        name: doc.get_str("name").unwrap_or_default(),
        username: doc.get_str("username").unwrap_or_default(),
        bio: doc.get_str("bio").unwrap_or_default(),
        photo_url: photo_of_doc(doc),
        code: doc.get_str("code").unwrap_or_default(),
        artists,
        own_photo,
    }
}

fn parse_card(doc: &FsDoc) -> ProfileCard {
    let top = doc
        .get_array("top")
        .unwrap_or_default()
        .iter()
        .filter_map(val_map)
        .filter_map(fs_to_track)
        .collect();
    ProfileCard {
        top,
        friends: doc.get_i64("friends").unwrap_or(0).max(0) as usize,
        shared: doc.get_i64("shared").unwrap_or(0).max(0) as usize,
        hours: doc.get_i64("hours").unwrap_or(0).max(0) as usize,
    }
}

fn parse_note(doc: &FsDoc) -> Option<FriendNote> {
    let text: String = doc
        .get_str("text")
        .unwrap_or_default()
        .chars()
        .take(NOTE_MAX_CHARS)
        .collect();
    let track = doc.get_map("track").and_then(fs_to_track);
    if text.trim().is_empty() && track.is_none() {
        return None;
    }
    let tags = doc
        .get_array("tags")
        .unwrap_or_default()
        .iter()
        .filter_map(val_map)
        .filter_map(|m| {
            let uid = m.get("uid").and_then(val_str)?;
            let name: String = m
                .get("name")
                .and_then(val_str)
                .unwrap_or_default()
                .chars()
                .take(40)
                .collect();
            Some(NoteTag { uid, name })
        })
        .take(NOTE_MAX_TAGS)
        .collect();
    let at_ms = doc.get_timestamp_ms("at").unwrap_or_else(now_ms);
    Some(FriendNote {
        text,
        track,
        at_ms,
        tags,
    })
}

fn parse_moment(doc: &FsDoc) -> Option<Moment> {
    let image = doc
        .get_str("image")
        .filter(|s| s.starts_with("data:image/jpeg;base64,"))?;
    let track = doc.get_map("track").and_then(fs_to_track);
    let caption = doc.get_str("caption").unwrap_or_default();
    let at_ms = doc.get_timestamp_ms("at").unwrap_or_else(now_ms);
    Some(Moment {
        id: doc.id.clone(),
        image,
        track,
        caption,
        at_ms,
    })
}

fn generate_friend_code() -> String {
    let mut rng = rand::thread_rng();
    let mut out = String::with_capacity(9);
    for i in 0..8 {
        if i == 4 {
            out.push('-');
        }
        let idx = rng.gen_range(0..CODE_ALPHABET.len());
        out.push(CODE_ALPHABET[idx] as char);
    }
    out
}

pub fn build_queue_window(queue: &[TrackRef], current_index: usize) -> (Vec<TrackRef>, usize) {
    if queue.is_empty() {
        return (Vec::new(), 0);
    }
    let idx = current_index.min(queue.len() - 1);
    let start = idx.saturating_sub(3);
    let end = (start + JAM_MAX_QUEUE_WINDOW).min(queue.len());
    (queue[start..end].to_vec(), idx - start)
}

pub fn track_to_fs(t: &TrackRef) -> Value {
    let mut m = Map::new();
    m.insert("id".into(), fs_str(t.id.clone()));
    m.insert("title".into(), fs_str(t.title.clone()));
    m.insert("artist".into(), fs_str(t.artist.clone()));
    if let Some(ref album) = t.album {
        m.insert("album".into(), fs_str(album.clone()));
    }
    m.insert("durationMs".into(), fs_i64(t.duration_ms.max(0)));
    if let Some(ref cover) = t.cover_url {
        if cover.starts_with("http") {
            m.insert("coverUrl".into(), fs_str(cover.clone()));
        }
    }
    let provider = if t.provider.is_empty() {
        "YouTube"
    } else {
        t.provider.as_str()
    };
    m.insert("provider".into(), fs_str(provider));
    if let Some(ref aid) = t.artist_id {
        m.insert("artistId".into(), fs_str(aid.clone()));
    }
    m.insert("isVideo".into(), fs_bool(t.is_video));
    fs_map(m)
}

pub fn fs_to_track(m: &Map<String, Value>) -> Option<TrackRef> {
    let id = m.get("id").and_then(val_str)?;
    let title = m.get("title").and_then(val_str)?;
    let artist = m.get("artist").and_then(val_str).unwrap_or_default();
    let album = m.get("album").and_then(val_str);
    let duration_ms = m.get("durationMs").and_then(val_i64).unwrap_or(0);
    let cover_url = m
        .get("coverUrl")
        .and_then(val_str)
        .filter(|u| super::media::is_allowed_image_url(u));
    let provider = m
        .get("provider")
        .and_then(val_str)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "YouTube".into());
    let artist_id = m.get("artistId").and_then(val_str);
    let is_video = m.get("isVideo").and_then(val_bool).unwrap_or(false);
    Some(TrackRef {
        id,
        title,
        artist,
        album,
        duration_ms,
        cover_url,
        provider,
        artist_id,
        album_id: None,
        is_video,
        stream_url: None,
    })
}

fn playlist_to_fs(p: &SharedPlaylist) -> Value {
    let mut m = Map::new();
    m.insert("name".into(), fs_str(p.name.clone()));
    if let Some(ref c) = p.cover {
        if c.starts_with("http") {
            m.insert("cover".into(), fs_str(c.clone()));
        }
    }
    m.insert(
        "tracks".into(),
        fs_array(p.tracks.iter().take(200).map(track_to_fs).collect()),
    );
    fs_map(m)
}

fn fs_to_playlist(m: &Map<String, Value>) -> Option<SharedPlaylist> {
    let name = m.get("name").and_then(val_str)?;
    let cover = m.get("cover").and_then(val_str).filter(|c| super::media::is_acceptable_photo(c));
    let tracks = m
        .get("tracks")
        .and_then(val_array)
        .unwrap_or_default()
        .iter()
        .filter_map(val_map)
        .filter_map(fs_to_track)
        .collect();
    Some(SharedPlaylist {
        name,
        cover,
        tracks,
    })
}

fn parse_now_listening(doc: &FsDoc) -> Option<NowListening> {
    let track = doc.get_map("track").and_then(fs_to_track)?;
    let playing = doc.get_bool("playing").unwrap_or(false);
    let at_ms = doc.get_timestamp_ms("at").unwrap_or(0);
    Some(NowListening {
        track,
        playing,
        at_ms,
    })
}

fn parse_jam_preview(chat_id: &str, doc: &FsDoc) -> Option<RemoteJamPreview> {
    if doc.get_bool("active") != Some(true) {
        return None;
    }
    let host_uid = doc.get_str("hostUid")?;
    let host_name = doc.get_str("hostName").unwrap_or_default();
    let track = doc.get_map("track").and_then(fs_to_track);
    let is_playing = doc.get_bool("isPlaying").unwrap_or(false);
    let updated_at_ms = doc.get_timestamp_ms("updatedAt").unwrap_or(0);
    let allow_guest_control = doc.get_bool("allowGuestControl").unwrap_or(true);
    Some(RemoteJamPreview {
        chat_id: chat_id.to_string(),
        host_uid,
        host_name,
        track,
        is_playing,
        updated_at_ms,
        allow_guest_control,
    })
}

fn parse_jam_snapshot(doc: &FsDoc) -> Option<JamSnapshot> {
    let active = doc.get_bool("active").unwrap_or(false);
    let host_uid = doc.get_str("hostUid").unwrap_or_default();
    let host_name = doc.get_str("hostName").unwrap_or_default();
    let allow_guest_control = doc.get_bool("allowGuestControl").unwrap_or(true);
    let is_playing = doc.get_bool("isPlaying").unwrap_or(false);
    let position_ms = doc.get_i64("positionMs").unwrap_or(0);
    let seq = doc.get_i64("seq").unwrap_or(0);
    let current_index = doc.get_i64("currentIndex").unwrap_or(0).max(0) as usize;
    let track = doc.get_map("track").and_then(fs_to_track);
    let queue = doc
        .get_array("queue")
        .unwrap_or_default()
        .iter()
        .filter_map(val_map)
        .filter_map(fs_to_track)
        .collect();
    let updated_at_ms = doc.get_timestamp_ms("updatedAt").unwrap_or(0);
    let stale = super::jam_host_gone(is_playing, now_ms() - updated_at_ms);
    Some(JamSnapshot {
        active: active && !stale,
        host_uid,
        host_name,
        allow_guest_control,
        is_playing,
        position_ms,
        seq,
        current_index,
        track,
        queue,
        updated_at_ms,
    })
}

fn parse_message(chat_id: &str, me: &str, other_uid: &str, doc: &FsDoc) -> Option<ChatMessage> {
    let from = doc.get_str("from")?;
    let text = doc.get_str("text").unwrap_or_default();
    let track = doc.get_map("track").and_then(fs_to_track);
    let playlist = doc.get_map("playlist").and_then(fs_to_playlist);
    let image = doc
        .get_str("image")
        .filter(|s| s.starts_with("data:image/jpeg;base64,"));
    let audio = doc
        .get_str("audio")
        .filter(|s| s.starts_with("data:audio/"));
    let audio_duration_ms = doc.get_i64("audioMs").unwrap_or(0).max(0);
    let reply_to = doc.get_map("replyTo").and_then(|rm| {
        let rid = rm.get("id").and_then(val_str)?;
        let rtext = rm.get("text").and_then(val_str).unwrap_or_default();
        let rfrom = rm.get("from").and_then(val_str).unwrap_or_default();
        Some(ChatReply {
            id: rid,
            text: rtext,
            from_me: rfrom == me,
        })
    });
    let hearts: Vec<String> = doc
        .get_array("hearts")
        .unwrap_or_default()
        .iter()
        .filter_map(val_str)
        .collect();
    let reactions: HashMap<String, String> = doc
        .get_map("reactions")
        .map(|rm| {
            rm.iter()
                .filter_map(|(k, v)| val_str(v).filter(|s| !s.is_empty()).map(|s| (k.clone(), s)))
                .collect()
        })
        .unwrap_or_default();

    let sent_at_ms = doc.get_timestamp_ms("sentAt").unwrap_or_else(now_ms);
    Some(ChatMessage {
        id: doc.id.clone(),
        chat_id: chat_id.to_string(),
        from_me: from == me,
        text,
        track,
        playlist,
        image,
        audio,
        audio_duration_ms,
        reply_to,
        sent_at_ms,
        my_reaction: reactions.get(me).cloned(),
        friend_reaction: reactions.get(other_uid).cloned(),
        heart_by_me: hearts.iter().any(|u| u == me),
        heart_by_friend: hearts.iter().any(|u| u == other_uid),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn track_roundtrip_matches_android_schema() {
        let t = TrackRef {
            id: "dQw4w9WgXcQ".into(),
            title: "Never Gonna Give You Up".into(),
            artist: "Rick Astley".into(),
            album: Some("Whenever You Need Somebody".into()),
            duration_ms: 213_000,
            cover_url: Some("https://lh3.googleusercontent.com/test".into()),
            provider: "YouTube".into(),
            artist_id: Some("UC123".into()),
            album_id: None,
            is_video: false,
            stream_url: None,
        };
        let encoded = track_to_fs(&t);
        let map = val_map(&encoded).expect("map");
        assert_eq!(val_str(map.get("provider").unwrap()), Some("YouTube".into()));
        assert_eq!(val_bool(map.get("isVideo").unwrap()), Some(false));
        let decoded = fs_to_track(map).expect("track");
        assert_eq!(decoded, t);
    }

    #[test]
    fn photo_of_prefers_custom_then_photo_then_photo_url() {
        let mut fields = Map::new();
        fields.insert("photo".into(), fs_str("https://lh3.googleusercontent.com/a/google"));
        let doc = FsDoc { id: "u1".into(), fields: fields.clone() };
        assert_eq!(photo_of_doc(&doc).as_deref(), Some("https://lh3.googleusercontent.com/a/google"));

        fields.insert("photoCustom".into(), fs_str("data:image/jpeg;base64,AAAA"));
        let doc2 = FsDoc { id: "u1".into(), fields };
        assert_eq!(photo_of_doc(&doc2).as_deref(), Some("data:image/jpeg;base64,AAAA"));
    }

    #[test]
    fn generated_friend_codes_pass_normalization() {
        for _ in 0..30 {
            let code = generate_friend_code();
            assert_eq!(normalize_friend_code(&code), Some(code));
        }
    }

    #[test]
    fn queue_window_keeps_three_tracks_before_current() {
        let tracks: Vec<TrackRef> = (0..50)
            .map(|i| TrackRef {
                id: format!("id_{i}"),
                title: format!("T{i}"),
                artist: "A".into(),
                album: None,
                duration_ms: 1000,
                cover_url: None,
                provider: "YouTube".into(),
                artist_id: None,
                album_id: None,
                is_video: false,
                stream_url: None,
            })
            .collect();
        let (win, idx) = build_queue_window(&tracks, 10);
        assert_eq!(win.len(), JAM_MAX_QUEUE_WINDOW);
        assert_eq!(idx, 3);
        assert_eq!(win[idx].id, "id_10");
    }
}
