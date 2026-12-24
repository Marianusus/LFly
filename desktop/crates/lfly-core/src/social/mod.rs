//! LFly Social: Firebase Auth, Firestore 1-to-1 Chat, Profiles, Notes, Moments, Now Listening,
//! Presence and Chat Jam.
//!
//! Shares the exact same Firebase project (`lfly-c6a50`) and Firestore document schemas as the
//! Android app (`FirestoreChatBackend.kt`, `ProfileStore.kt`, `ChatJamManager.kt`,
//! `firebase/firestore.rules`), so phone and desktop stay seamlessly in sync.

pub mod auth;
pub mod chat;
pub mod delete;
#[cfg(test)]
mod chat_tests;
#[cfg(test)]
mod delete_tests;
pub mod e2e;
pub mod http;
pub mod media;
pub mod secret_store;
pub mod firestore;
mod seen;

use lfly_connect::protocol::TrackRef;
use serde::{Deserialize, Serialize};

use crate::lang::pick;

pub const FIREBASE_PROJECT_ID: &str = "lfly-c6a50";
pub const FIREBASE_API_KEY: &str = "AIzaSyCG42luL38U0xSbSbcJ8V3F3V0JYNZ6f2Q";
pub const GOOGLE_WEB_CLIENT_ID: &str =
    "301589786583-6puupucj29plp9ramifbj7s0rhldrp1s.apps.googleusercontent.com";
pub const FIREBASE_AUTH_HANDLER_URL: &str = "https://lfly-c6a50.firebaseapp.com/__/auth/handler";

/// The error of an account that no longer exists, or is being deleted from another device: the
/// window then forgets it (`SocialClient::left_elsewhere`) instead of writing it anew.
pub const ACCOUNT_GONE: &str = "LFly: account gone";

/// The host of a Jam that says nothing for this long is gone: while it plays, it tells its place
/// every few seconds; paused, its phone may be asleep (`ChatJamManager.STALE_MS`, `PAUSED_STALE_MS`).
pub const JAM_STALE_MS: i64 = 90_000;
pub const JAM_PAUSED_STALE_MS: i64 = 10 * 60_000;

pub fn jam_host_gone(playing: bool, silent_ms: i64) -> bool {
    silent_ms > if playing { JAM_STALE_MS } else { JAM_PAUSED_STALE_MS }
}

/// Maximum number of tracks pushed in a Jam queue window (mirrors `ChatJamManager.MAX_QUEUE_WINDOW`).
pub const JAM_MAX_QUEUE_WINDOW: usize = 30;
/// A shared song still appears as a note above the friend's avatar for 12 hours (`ChatParts.NOTE_FRESH_MS`).
pub const NOW_LISTENING_STALE_MS: i64 = 12 * 60 * 60 * 1000;
/// Playing live right now if updated within the last 15 minutes (`ChatParts.NowListening.live`).
pub const NOW_LISTENING_LIVE_MS: i64 = 15 * 60 * 1000;
/// Presence heartbeat timeout: 5 minutes (`ChatStore.Presence.STALE_MS`).
pub const PRESENCE_STALE_MS: i64 = 5 * 60 * 1000;
/// Friend typing window: 7 seconds (`ChatStore.ChatThread.TYPING_MS`).
pub const TYPING_FRESH_MS: i64 = 7_000;
/// Note lifetime: 24 hours (`ChatStore.FriendNote.LIFE_MS`).
pub const NOTE_LIFE_MS: i64 = 24 * 60 * 60 * 1000;
pub const NOTE_MAX_CHARS: usize = 60;
pub const NOTE_MAX_TAGS: usize = 5;
pub const MOMENT_MAX_CAPTION: usize = 120;

/// Public identity of the signed-in LFly account.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SocialUser {
    pub uid: String,
    pub email: String,
    pub display_name: String,
    pub photo_url: Option<String>,
    pub friend_code: String,
}

/// An artist tagged on a listener's profile (`ProfileStore.TaggedArtist`).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TaggedArtist {
    pub id: String,
    pub name: String,
    pub image: Option<String>,
}

/// Full LFly social profile (`ProfileStore.LFlyProfile`).
/// `photo_url` is either the listener's custom JPEG data URI (`photoCustom`) or their Google photo (`photo`).
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LFlyProfile {
    pub uid: String,
    pub name: String,
    pub username: String,
    pub bio: String,
    pub photo_url: Option<String>,
    pub code: String,
    pub artists: Vec<TaggedArtist>,
    pub own_photo: bool,
}

/// Listening stats & top songs shown on a profile (`ProfileStore.ProfileCard`).
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProfileCard {
    pub top: Vec<TrackRef>,
    pub friends: usize,
    pub shared: usize,
    pub hours: usize,
}

/// One entry in a listener's shared friends list (`ProfileStore.FriendEntry`).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FriendEntry {
    pub uid: String,
    pub name: String,
    pub username: String,
}

/// A photo moment posted while listening (`ProfileStore.Moment`).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Moment {
    pub id: String,
    /// `data:image/jpeg;base64,...`
    pub image: String,
    pub track: Option<TrackRef>,
    pub caption: String,
    pub at_ms: i64,
}

/// A friend tagged inside a 24h note (`ChatStore.NoteTag`).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NoteTag {
    pub uid: String,
    pub name: String,
}

/// An Instagram-style 24h musical note (`ChatStore.FriendNote`).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FriendNote {
    pub text: String,
    pub track: Option<TrackRef>,
    pub at_ms: i64,
    pub tags: Vec<NoteTag>,
}

impl FriendNote {
    pub fn is_fresh(&self, now: i64) -> bool {
        let diff = now - self.at_ms;
        (-NOTE_LIFE_MS..=NOTE_LIFE_MS).contains(&diff)
    }

    pub fn tags_uid(&self, uid: &str) -> bool {
        !uid.is_empty() && self.tags.iter().any(|t| t.uid == uid)
    }
}

/// How to change `photoCustom` when saving the profile.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PhotoChange {
    Keep,
    Remove,
    Set(String),
}

/// Privacy preferences mirroring mobile `ProfileStore`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct PrivacyPrefs {
    pub share_listening: bool,
    pub share_presence: bool,
    pub share_friends: bool,
}

impl Default for PrivacyPrefs {
    fn default() -> Self {
        Self {
            share_listening: true,
            share_presence: true,
            share_friends: false,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatFriend {
    /// Chat document ID (`min(uidA, uidB)_max(uidA, uidB)`).
    pub chat_id: String,
    pub uid: String,
    pub name: String,
    /// The name the friend chose on their own profile (when `name` is our local nickname).
    pub own_name: Option<String>,
    /// Either `photoCustom` (data URI) or `photo` (Google URL).
    pub photo_url: Option<String>,
    pub username: Option<String>,
    pub added_at_ms: i64,
    /// Their profile no longer exists: the account was deleted.
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatReply {
    pub id: String,
    pub text: String,
    pub from_me: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SharedPlaylist {
    pub name: String,
    pub cover: Option<String>,
    pub tracks: Vec<TrackRef>,
}

impl SharedPlaylist {
    pub fn shown_cover(&self) -> Option<&str> {
        self.cover
            .as_deref()
            .filter(|c| c.starts_with("http"))
            .or_else(|| {
                self.tracks
                    .iter()
                    .find_map(|t| t.cover_url.as_deref().filter(|c| c.starts_with("http")))
            })
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatMessage {
    pub id: String,
    pub chat_id: String,
    pub from_me: bool,
    pub text: String,
    pub track: Option<TrackRef>,
    pub playlist: Option<SharedPlaylist>,
    pub image: Option<String>,
    pub audio: Option<String>,
    pub audio_duration_ms: i64,
    pub reply_to: Option<ChatReply>,
    pub sent_at_ms: i64,
    pub my_reaction: Option<String>,
    pub friend_reaction: Option<String>,
    pub heart_by_me: bool,
    pub heart_by_friend: bool,
}

impl ChatMessage {
    pub fn effective_my_reaction(&self) -> Option<&str> {
        self.my_reaction
            .as_deref()
            .or(if self.heart_by_me { Some("❤️") } else { None })
    }

    pub fn effective_friend_reaction(&self) -> Option<&str> {
        self.friend_reaction
            .as_deref()
            .or(if self.heart_by_friend { Some("❤️") } else { None })
    }

    pub fn reactions_summary(&self) -> Vec<(String, usize)> {
        match (self.effective_my_reaction(), self.effective_friend_reaction()) {
            (None, None) => Vec::new(),
            (Some(a), None) => vec![(a.to_string(), 1)],
            (None, Some(b)) => vec![(b.to_string(), 1)],
            (Some(a), Some(b)) if a == b => vec![(a.to_string(), 2)],
            (Some(a), Some(b)) => vec![(a.to_string(), 1), (b.to_string(), 1)],
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NowListening {
    pub track: TrackRef,
    pub playing: bool,
    pub at_ms: i64,
}

impl NowListening {
    pub fn is_live(&self, now: i64) -> bool {
        self.playing && (now - self.at_ms) < NOW_LISTENING_LIVE_MS
    }

    pub fn is_fresh(&self, now: i64) -> bool {
        (now - self.at_ms) < NOW_LISTENING_STALE_MS
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FriendPresence {
    /// `"app"`, `"music"`, or `"away"`.
    pub state: String,
    pub at_ms: i64,
}

impl FriendPresence {
    pub fn is_online(&self, now: i64) -> bool {
        self.state == "app" && (now - self.at_ms) < PRESENCE_STALE_MS
    }

    pub fn is_listening_bg(&self, now: i64) -> bool {
        self.state == "music" && (now - self.at_ms) < PRESENCE_STALE_MS
    }

    pub fn is_active(&self, now: i64) -> bool {
        self.is_online(now) || self.is_listening_bg(now)
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteJamPreview {
    pub chat_id: String,
    pub host_uid: String,
    pub host_name: String,
    pub track: Option<TrackRef>,
    pub is_playing: bool,
    pub updated_at_ms: i64,
    pub allow_guest_control: bool,
}

impl RemoteJamPreview {
    pub fn is_live(&self, now: i64) -> bool {
        !jam_host_gone(self.is_playing, now - self.updated_at_ms)
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct JamSnapshot {
    pub active: bool,
    pub host_uid: String,
    pub host_name: String,
    pub allow_guest_control: bool,
    pub is_playing: bool,
    pub position_ms: i64,
    pub seq: i64,
    pub current_index: usize,
    pub track: Option<TrackRef>,
    pub queue: Vec<TrackRef>,
    pub updated_at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct JamCommand {
    pub id: String,
    pub from: String,
    /// `"play"`, `"pause"`, `"next"`, `"previous"`, `"seek"`, `"queue_add"`, `"queue_next"`, `"play_track"`.
    pub action: String,
    pub position_ms: i64,
    pub track: Option<TrackRef>,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq)]
pub struct ChatThread {
    pub friend: ChatFriend,
    /// Of a conversation that was opened; shared with the client, which reads only what is new.
    pub messages: std::sync::Arc<Vec<ChatMessage>>,
    pub last_message: Option<ChatMessage>,
    pub created_at_ms: i64,
    pub my_read_at_ms: i64,
    pub friend_read_at_ms: i64,
    pub friend_typing_at_ms: i64,
    pub listening: Option<NowListening>,
    pub note: Option<FriendNote>,
    pub presence: Option<FriendPresence>,
    pub jam: Option<RemoteJamPreview>,
}

impl ChatThread {
    pub fn last_activity_ms(&self) -> i64 {
        self.last_message
            .as_ref()
            .or_else(|| self.messages.last())
            .map_or(self.created_at_ms, |m| m.sent_at_ms)
    }

    pub fn unread_count(&self) -> usize {
        if !self.messages.is_empty() {
            self.messages
                .iter()
                .filter(|m| !m.from_me && m.sent_at_ms > self.my_read_at_ms)
                .count()
        } else {
            usize::from(self.unread())
        }
    }

    pub fn unread(&self) -> bool {
        let last = self.last_message.as_ref().or_else(|| self.messages.last());
        last.is_some_and(|m| !m.from_me && m.sent_at_ms > self.my_read_at_ms)
    }

    pub fn is_typing(&self, now: i64) -> bool {
        self.friend_typing_at_ms > 0
            && (-TYPING_FRESH_MS..=TYPING_FRESH_MS).contains(&(now - self.friend_typing_at_ms))
    }

    pub fn fresh_note(&self, now: i64) -> Option<&FriendNote> {
        self.note.as_ref().filter(|n| n.is_fresh(now))
    }
}

/// Deterministic conversation ID between two UIDs (matches `FirestoreChatBackend.chatIdWith`).
pub fn chat_id_with(a: &str, b: &str) -> String {
    if a < b {
        format!("{a}_{b}")
    } else {
        format!("{b}_{a}")
    }
}

/// Normalizes a friend code typed by the user into `XXXX-XXXX` if valid.
pub fn normalize_friend_code(raw: &str) -> Option<String> {
    // Also supports pasting `lfly://friend/XXXX-XXXX` or `https://.../XXXX-XXXX` links, and what
    // the profile's QR code holds: `lfly://friend?code=XXXXXXXX&name=Ana`.
    let raw = raw.trim();
    let candidate = match raw.split_once("code=") {
        Some((_, code)) => code.split('&').next().unwrap_or(code),
        None => raw.rsplit('/').next().unwrap_or(raw).trim(),
    };
    let cleaned: String = candidate
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .map(|c| c.to_ascii_uppercase())
        .collect();
    if cleaned.len() != 8 {
        return None;
    }
    if !cleaned
        .chars()
        .all(|c| matches!(c, 'A'..='Z' | '2'..='9'))
    {
        return None;
    }
    Some(format!("{}-{}", &cleaned[..4], &cleaned[4..]))
}

/// Validates a `@username` matching `firebase/firestore.rules` (`^[a-z0-9._]{3,24}$`).
pub fn normalize_username(raw: &str) -> Result<String, String> {
    let cleaned = raw.trim().trim_start_matches('@').to_ascii_lowercase();
    if cleaned.is_empty() {
        return Ok(String::new());
    }
    if !(3..=24).contains(&cleaned.len())
        || !cleaned
            .chars()
            .all(|c| matches!(c, 'a'..='z' | '0'..='9' | '.' | '_'))
    {
        return Err(pick(
            "Lo @username deve avere da 3 a 24 caratteri: lettere, numeri, punto o trattino basso",
            "The @username must be 3 to 24 characters: letters, numbers, dot or underscore",
            "@username trebuie să aibă între 3 și 24 de caractere: litere, cifre, punct sau underscore",
        )
        .into());
    }
    Ok(cleaned)
}

/// What to tell a person about [error]. What the network or the server says (addresses, codes)
/// goes to the log, and stands for one thing: it did not get there.
pub fn told(error: &str) -> String {
    if !["Firestore ", "Firebase Auth: "].iter().any(|p| error.starts_with(p)) {
        return error.to_string();
    }
    log::warn!("LFly Social: {error}");
    pick(
        "Non riuscito. Controlla la connessione e riprova.",
        "It didn't work. Check your connection and try again.",
        "Nu a reușit. Verifică conexiunea și încearcă din nou.",
    )
    .into()
}

pub fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64)
}

/// Decodes a `data:<mime>;base64,<payload>` URI into raw bytes.
pub fn decode_data_uri(uri: &str) -> Option<Vec<u8>> {
    use base64::Engine;
    let payload = uri.split_once(',')?.1.trim();
    base64::engine::general_purpose::STANDARD
        .decode(payload)
        .ok()
        .or_else(|| {
            let compact: String = payload.chars().filter(|c| !c.is_whitespace()).collect();
            base64::engine::general_purpose::STANDARD.decode(compact).ok()
        })
}

/// Encodes JPEG bytes as a `data:image/jpeg;base64,...` URI (compatible with Android `ChatParts.kt`).
pub fn encode_jpeg_data_uri(bytes: &[u8]) -> String {
    use base64::Engine;
    format!(
        "data:image/jpeg;base64,{}",
        base64::engine::general_purpose::STANDARD.encode(bytes)
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chat_id_is_sorted_and_symmetric() {
        assert_eq!(chat_id_with("uid_b", "uid_a"), "uid_a_uid_b");
        assert_eq!(chat_id_with("uid_a", "uid_b"), "uid_a_uid_b");
    }

    #[test]
    fn friend_code_normalization_matches_firestore_rule_and_links() {
        assert_eq!(normalize_friend_code("ab23-cd45"), Some("AB23-CD45".into()));
        assert_eq!(normalize_friend_code("  ab23cd45 "), Some("AB23-CD45".into()));
        assert_eq!(
            normalize_friend_code("lfly://add/ab23-cd45"),
            Some("AB23-CD45".into())
        );
        assert_eq!(normalize_friend_code("lfly://friend?code=AB23CD45&name=Ana%20Maria"), Some("AB23-CD45".into()));
        assert_eq!(normalize_friend_code("lfly://friend?code=AB23CD45"), Some("AB23-CD45".into()));
        assert_eq!(normalize_friend_code("lfly://friend?name=Ana&code="), None);
        assert_eq!(normalize_friend_code("AB01-CD45"), None);
        assert_eq!(normalize_friend_code("SHORT"), None);
    }

    #[test]
    fn a_person_is_not_told_addresses_and_codes() {
        for technical in ["Firestore commit: error sending request for url (https://x/y)", "Firestore GET a (503): {}", "Firebase Auth: 500"] {
            assert_eq!(told(technical), "Non riuscito. Controlla la connessione e riprova.");
        }
        assert_eq!(told("Nessun account LFly con questo codice."), "Nessun account LFly con questo codice.");
    }

    #[test]
    fn username_validation_matches_firestore_rule() {
        assert_eq!(normalize_username("@Marian.01"), Ok("marian.01".into()));
        assert_eq!(normalize_username(""), Ok(String::new()));
        assert!(normalize_username("ab").is_err());
        assert!(normalize_username("bad name!").is_err());
    }
}
