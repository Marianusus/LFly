//! Deletes the LFly account: its documents, in the order the rules (`firebase/firestore.rules`)
//! allow and that lets a run that stopped half way be repeated, then the sign-in itself.
//!
//! Every step looks at what is still there, so what a previous run deleted is simply not found.
//! What names other documents goes after them: the friend code and the @username are read from
//! `private/meta` and the profile, which go last. In a conversation (it stays, it is the
//! friend's too) the own traces are cleared before the messages, because the messages tell whose
//! the last-message preview is.

use std::collections::BTreeSet;
use std::time::Duration;

use futures_util::future::try_join_all;
use serde_json::{json, Map, Value};

use super::auth::{self, AuthError, SavedAccount};
use super::firestore::{doc_name, fs_str, val_str, val_timestamp_ms, write_update, FsDoc};
use super::http::Http;
use super::{normalize_friend_code, normalize_username};

/// Documents asked for at a time.
const PAGE: usize = 200;
/// The rules of a message look the conversation up, and Firestore allows 20 such look-ups in one
/// commit.
const MESSAGES_PER_COMMIT: usize = 20;
const DOCS_PER_COMMIT: usize = 100;
/// A preview is written right after its message; one much later than the newest message belongs
/// to a message no longer there.
const PREVIEW_DELAY_MS: i64 = 60_000;
/// The waits before asking again a server that does not answer.
const RETRY_MS: [u64; 2] = if cfg!(test) { [1, 1] } else { [700, 2500] };

/// What the deletion is doing, for the window.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Step {
    /// The conversations: how many are done, of how many.
    Chats { done: usize, of: usize },
    /// The profile and everything under it, the friend code and the @username.
    Profile,
    /// The Google-Firebase sign-in.
    SignIn,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum DeleteError {
    /// The Google account just signed in is not the one of this LFly account.
    OtherAccount,
    /// The server did not answer.
    Offline,
    /// The fresh sign-in is no longer fresh enough: sign in and go on.
    TooOld,
    /// The server refused, with its status or code.
    Refused(String),
}

impl From<AuthError> for DeleteError {
    fn from(e: AuthError) -> Self {
        log::warn!("delete account: {e:?}");
        match e {
            AuthError::Offline(_) => DeleteError::Offline,
            e if e.is(&["CREDENTIAL_TOO_OLD_LOGIN_AGAIN", "TOKEN_EXPIRED", "INVALID_ID_TOKEN"]) => DeleteError::TooOld,
            AuthError::Refused(code) => DeleteError::Refused(code),
        }
    }
}

type Done<T = ()> = Result<T, DeleteError>;

/// One run of the deletion, with the session of the sign-in made for it. It does not pass by the
/// gate of [Http], which is closed meanwhile.
pub(super) struct Eraser<'a> {
    pub http: &'a Http,
    pub account: SavedAccount,
    pub said: &'a (dyn Fn(Step) + Send + Sync),
}

impl Eraser<'_> {
    pub async fn run(&mut self) -> Done {
        let me = self.account.uid.clone();
        let (user, meta) = (format!("users/{me}"), format!("users/{me}/private/meta"));
        let profile = self.get(&user).await?;
        let private = self.get(&meta).await?;
        let code_in = |d: &Option<FsDoc>| d.as_ref().and_then(|d| d.get_str("code"));
        let codes: BTreeSet<String> = [code_in(&private), code_in(&profile), Some(self.account.friend_code.clone())]
            .into_iter()
            .flatten()
            .filter_map(|c| normalize_friend_code(&c))
            .collect();
        let username = profile.and_then(|p| p.get_str("username")).and_then(|n| normalize_username(&n).ok()).filter(|n| !n.is_empty());

        self.chats(&me, &codes).await?;

        (self.said)(Step::Profile);
        self.shared(&me).await?;
        self.clear(&user, "moments", None, DOCS_PER_COMMIT).await?;
        self.clear(&user, "devices", None, DOCS_PER_COMMIT).await?;
        for code in &codes {
            self.release(&me, format!("codes/{code}")).await?;
        }
        if let Some(name) = username {
            self.release(&me, format!("usernames/{name}")).await?;
        }
        self.clear(&user, "private", None, DOCS_PER_COMMIT).await?;
        self.delete(&[user]).await?;
        // Another device of the account may have published again meanwhile.
        self.shared(&me).await?;

        (self.said)(Step::SignIn);
        let token = self.token().await?;
        Ok(auth::delete(self.http, &token).await?)
    }

    async fn shared(&mut self, me: &str) -> Done {
        self.delete(&["now", "card", "friends", "note", "presence"].map(|d| format!("users/{me}/shared/{d}"))).await
    }

    async fn chats(&mut self, me: &str, codes: &BTreeSet<String>) -> Done {
        let mine = json!({ "fieldFilter": { "field": { "fieldPath": "members" }, "op": "ARRAY_CONTAINS", "value": fs_str(me) } });
        let chats = self.query("", json!({ "from": [{ "collectionId": "chats" }], "where": mine })).await?;
        let of = chats.len();
        for (done, chat) in chats.iter().enumerate() {
            (self.said)(Step::Chats { done, of });
            let path = format!("chats/{}", chat.id);
            self.traces(&path, chat, me, codes).await?;
            let sent = json!({ "fieldFilter": { "field": { "fieldPath": "from" }, "op": "EQUAL", "value": fs_str(me) } });
            self.clear(&path, "messages", Some(sent), MESSAGES_PER_COMMIT).await?;
            let call = format!("{path}/live/call");
            self.clear(&call, "callerCandidates", None, MESSAGES_PER_COMMIT).await?;
            self.clear(&call, "calleeCandidates", None, MESSAGES_PER_COMMIT).await?;
            self.delete(&[format!("{path}/live/jam"), format!("{path}/live/jam_cmd"), call]).await?;
        }
        Ok(())
    }

    /// Clears what a conversation says of [me]: typing, read, the name, the friend code it was
    /// opened with and the preview of the last message when it is theirs.
    async fn traces(&mut self, path: &str, chat: &FsDoc, me: &str, codes: &BTreeSet<String>) -> Done {
        let mut fields: Vec<String> = ["typing", "read", "names"]
            .into_iter()
            .filter(|f| chat.get_map(f).is_some_and(|m| m.contains_key(me)))
            // Quoted: a uid may start with a digit.
            .map(|f| format!("{f}.`{me}`"))
            .collect();
        if chat.get_str("inviteCode").is_some_and(|c| codes.contains(&c)) {
            fields.push("inviteCode".into());
        }
        if let Some(last) = chat.get_map("last") {
            if self.preview_is_mine(path, me, last.get("at")).await? {
                fields.push("last".into());
            }
        }
        if fields.is_empty() {
            return Ok(());
        }
        let mask: Vec<&str> = fields.iter().map(String::as_str).collect();
        self.commit(vec![write_update(path, Map::new(), Some(&mask), &[], Some(true))]).await
    }

    /// The preview does not say who wrote it: the newest message of its moment does.
    async fn preview_is_mine(&mut self, path: &str, me: &str, at: Option<&Value>) -> Done<bool> {
        let mut query = json!({
            "from": [{ "collectionId": "messages" }],
            "select": { "fields": [{ "fieldPath": "from" }, { "fieldPath": "sentAt" }] },
            "orderBy": [{ "field": { "fieldPath": "sentAt" }, "direction": "DESCENDING" }],
            "limit": 1,
        });
        if let Some(at) = at {
            query["where"] = json!({ "fieldFilter": { "field": { "fieldPath": "sentAt" }, "op": "LESS_THAN_OR_EQUAL", "value": at } });
        }
        let newest = self.query(path, query).await?;
        let Some(m) = newest.first() else { return Ok(true) };
        let later = at.and_then(val_timestamp_ms).zip(m.get_timestamp_ms("sentAt")).map_or(0, |(at, sent)| at - sent);
        Ok(m.fields.get("from").and_then(val_str).as_deref() == Some(me) || later > PREVIEW_DELAY_MS)
    }

    /// Deletes every document of `parent/collection` that matches [filter], a page at a time.
    async fn clear(&mut self, parent: &str, collection: &str, filter: Option<Value>, per_commit: usize) -> Done {
        let mut query = json!({
            "from": [{ "collectionId": collection }],
            "select": { "fields": [{ "fieldPath": "__name__" }] },
            "limit": PAGE,
        });
        if let Some(f) = filter {
            query["where"] = f;
        }
        let mut refused = 0;
        loop {
            let paths: Vec<String> = self.query(parent, query.clone()).await?.iter().map(|d| format!("{parent}/{collection}/{}", d.id)).collect();
            if paths.is_empty() {
                return Ok(());
            }
            let token = self.token().await?;
            let this = &*self;
            match try_join_all(paths.chunks(per_commit).map(|some| this.commit_with(&token, deletes(some)))).await {
                Ok(_) => refused = 0,
                // One that another device deleted meanwhile is refused with its whole commit: the
                // next page no longer has it.
                Err(DeleteError::Refused(_)) if refused < 2 => refused += 1,
                Err(e) => return Err(e),
            }
        }
    }

    /// Deletes `codes/…` or `usernames/…`, if it still is [me]'s.
    async fn release(&mut self, me: &str, path: String) -> Done {
        match self.get(&path).await? {
            Some(d) if d.get_str("uid").as_deref() == Some(me) => self.delete(&[path]).await,
            _ => Ok(()),
        }
    }

    async fn delete(&mut self, paths: &[String]) -> Done {
        self.commit(deletes(paths)).await
    }

    // ── The requests ────────────────────────────────────────────────────────

    async fn token(&mut self) -> Done<String> {
        if !self.account.token_valid(super::now_ms()) {
            auth::refresh_id_token(self.http, &mut self.account).await?;
        }
        Ok(self.account.id_token.clone())
    }

    async fn get(&mut self, path: &str) -> Done<Option<FsDoc>> {
        let token = self.token().await?;
        let v = self.ask(self.http.get(format!("{}/{path}", self.http.documents())).bearer_auth(token)).await?;
        Ok(v.as_ref().and_then(FsDoc::from_value))
    }

    async fn query(&mut self, parent: &str, query: Value) -> Done<Vec<FsDoc>> {
        let token = self.token().await?;
        let at = if parent.is_empty() { String::new() } else { format!("/{parent}") };
        let v = self
            .ask(self.http.post(format!("{}{at}:runQuery", self.http.documents())).bearer_auth(token).json(&json!({ "structuredQuery": query })))
            .await?;
        // An error may also come inside the answer of a query, after its first documents.
        let rows = v.as_ref().and_then(Value::as_array).ok_or(DeleteError::Offline)?;
        if rows.iter().any(|r| r.get("error").is_some()) {
            return Err(DeleteError::Offline);
        }
        Ok(rows.iter().filter_map(|r| r.get("document").and_then(FsDoc::from_value)).collect())
    }

    async fn commit(&mut self, writes: Vec<Value>) -> Done {
        let token = self.token().await?;
        self.commit_with(&token, writes).await
    }

    async fn commit_with(&self, token: &str, writes: Vec<Value>) -> Done {
        self.ask(self.http.post(format!("{}:commit", self.http.documents())).bearer_auth(token).json(&json!({ "writes": writes }))).await.map(|_| ())
    }

    /// The answer to [request], None when what it is about does not exist. Asked again when the
    /// server does not answer: every request here can be repeated.
    async fn ask(&self, request: reqwest::RequestBuilder) -> Done<Option<Value>> {
        let mut waits = RETRY_MS.iter();
        loop {
            let why = match request.try_clone().ok_or(DeleteError::Offline)?.send().await {
                Ok(r) if r.status().is_success() => match r.json().await {
                    Ok(v) => return Ok(Some(v)),
                    Err(e) => e.without_url().to_string(),
                },
                Ok(r) if r.status().as_u16() == 404 => return Ok(None),
                // 409: someone else was writing the same document (the friend typing in the chat).
                Ok(r) if r.status().is_server_error() || matches!(r.status().as_u16(), 409 | 429) => r.status().to_string(),
                Ok(r) => {
                    let status = r.status();
                    log::warn!("delete account: {status} {}", r.text().await.unwrap_or_default());
                    return Err(if status.as_u16() == 401 { DeleteError::TooOld } else { DeleteError::Refused(status.as_u16().to_string()) });
                }
                Err(e) => e.without_url().to_string(),
            };
            log::warn!("delete account: {why}");
            match waits.next() {
                Some(ms) => tokio::time::sleep(Duration::from_millis(*ms)).await,
                None => return Err(DeleteError::Offline),
            }
        }
    }
}

fn deletes(paths: &[String]) -> Vec<Value> {
    paths.iter().map(|p| json!({ "delete": doc_name(p) })).collect()
}
