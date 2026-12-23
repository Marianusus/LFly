//! The LFly Connect wire format, field for field as `ConnectProtocol.kt` writes it.
//!
//! Every message is one JSON object with a `type`. Optional fields are left out when empty (as Gson
//! does with nulls); everything else is always written, because the Kotlin side reads a missing
//! field as null even where it has a default.

use hmac::{Hmac, Mac};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

/// 2: every link is end-to-end encrypted and both ends prove who they are (see `Ephemeral`).
pub const VERSION: i32 = 2;

/// DNS-SD service type, as Android's NSD announces it (mDNS adds `.local.`).
pub const SERVICE_TYPE: &str = "_lfly-connect._tcp.local.";

/// The port a computer serves Connect on when it is free (fixed, for firewall rules).
pub const DEFAULT_PORT: u16 = 45780;

pub const TXT_ID: &str = "id";
pub const TXT_NAME: &str = "name";
pub const TXT_KIND: &str = "kind";
pub const TXT_OWNER: &str = "owner";

pub const KIND_PHONE: &str = "phone";
pub const KIND_TABLET: &str = "tablet";
pub const KIND_DESKTOP: &str = "desktop";
pub const KIND_TV: &str = "tv";
pub const KIND_WATCH: &str = "watch";

pub const CMD_PLAY: &str = "play";
pub const CMD_PAUSE: &str = "pause";
pub const CMD_TOGGLE: &str = "toggle";
pub const CMD_NEXT: &str = "next";
pub const CMD_PREVIOUS: &str = "previous";
/// Value: position in ms.
pub const CMD_SEEK: &str = "seek";
/// Value: absolute queue index.
pub const CMD_SKIP_TO: &str = "skip_to";
/// Value: volume 0..100.
pub const CMD_VOLUME: &str = "volume";
/// Value: +1 or -1, one step of the host's own volume scale.
pub const CMD_VOLUME_STEP: &str = "volume_step";
/// Stop playing here: another device takes over.
pub const CMD_RELEASE: &str = "release";
/// Value: 1 on, 0 off.
pub const CMD_SHUFFLE: &str = "shuffle";
/// Value: [REPEAT_OFF], [REPEAT_ONE] or [REPEAT_ALL].
pub const CMD_REPEAT: &str = "repeat";

pub const REPEAT_OFF: i64 = 0;
pub const REPEAT_ONE: i64 = 1;
pub const REPEAT_ALL: i64 = 2;

pub const EDIT_ADD: &str = "add";
pub const EDIT_NEXT: &str = "next";
pub const EDIT_REMOVE: &str = "remove";
pub const EDIT_MOVE: &str = "move";
pub const EDIT_CLEAR: &str = "clear";

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Device {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub kind: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub owner: Option<String>,
}

/// A track as the wire carries it: enough for any LFly to find and stream it itself.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackRef {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub album: Option<String>,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub cover_url: Option<String>,
    #[serde(default = "unknown")]
    pub provider: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub artist_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub album_id: Option<String>,
    #[serde(default)]
    pub is_video: bool,
    /// Only on hand-overs, for the playing track: the stream the old device already resolved.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stream_url: Option<String>,
}

/// What the host is playing. Sent on change and every few seconds while playing.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct State {
    #[serde(default)]
    pub device_id: String,
    #[serde(default)]
    pub active: bool,
    #[serde(default)]
    pub playing: bool,
    #[serde(default)]
    pub position_ms: i64,
    /// Host clock when `position_ms` was read.
    #[serde(default)]
    pub at: i64,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default)]
    pub index: i32,
    #[serde(default)]
    pub queue: Vec<TrackRef>,
    #[serde(default)]
    pub shuffle: bool,
    #[serde(default = "repeat_off")]
    pub repeat: String,
    #[serde(default = "minus_one")]
    pub volume: i32,
    /// Set when the host stopped because the music moved to that device.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub handed_to: Option<String>,
}

/// Play this queue here, from `index` at `position_ms`: the music moves to the receiving device.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Transfer {
    #[serde(default)]
    pub queue: Vec<TrackRef>,
    #[serde(default)]
    pub index: i32,
    #[serde(default)]
    pub position_ms: i64,
    #[serde(default)]
    pub playing: bool,
    #[serde(default)]
    pub from_device_id: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case", rename_all_fields = "camelCase")]
pub enum Message {
    /// First message from the controller.
    Hello {
        device: Device,
        #[serde(default = "version")]
        protocol: i32,
        /// The controller's one-link X25519 key, in hex.
        #[serde(default, skip_serializing_if = "Option::is_none")]
        epk: Option<String>,
    },
    /// Host's answer to `Hello`: its one-link key, and proofs of its account (`acct`) and of an
    /// earlier pairing with this controller (`pair`), each bound to this link.
    Challenge {
        device: Device,
        nonce: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        epk: Option<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        acct: Option<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        pair: Option<String>,
    },
    /// The controller's proofs, bound to this link: of the account (`hmac`) and of an earlier
    /// pairing with this host (`pair`). None when it has neither.
    Proof {
        #[serde(default, skip_serializing_if = "Option::is_none")]
        hmac: Option<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        pair: Option<String>,
    },
    /// Any message after `Welcome`, encrypted for this link (`Channel`).
    Sealed { c: String },
    /// The host waits for its owner to accept; the code shows on both screens.
    PairPending { code: String },
    /// The session is open, or refused.
    Welcome { accepted: bool },
    State(State),
    Command {
        action: String,
        #[serde(default)]
        value: i64,
    },
    QueueEdit {
        op: String,
        #[serde(default)]
        tracks: Vec<TrackRef>,
        #[serde(default = "minus_one")]
        index: i32,
        #[serde(default = "minus_one")]
        to: i32,
    },
    Transfer(Transfer),
    /// The library (favorites, playlists, history, in the phone's own JSON), to merge with the
    /// receiver's; the receiver answers with the merged one (`reply`). Same account only.
    Library {
        library: serde_json::Value,
        #[serde(default)]
        reply: bool,
    },
}

impl Message {
    pub fn command(action: &str, value: i64) -> Self {
        Message::Command { action: action.to_string(), value }
    }

    pub fn encode(&self) -> String {
        serde_json::to_string(self).expect("Connect messages always serialize")
    }

    /// None for anything this version does not understand: newer peers may send more.
    pub fn decode(text: &str) -> Option<Self> {
        serde_json::from_str(text).ok()
    }
}

fn version() -> i32 {
    VERSION
}
fn minus_one() -> i32 {
    -1
}
fn repeat_off() -> String {
    "off".into()
}
fn unknown() -> String {
    "Unknown".into()
}

// ---- Account proof ----

/// The key every device signed into the same account derives alike. Never sent.
pub fn account_key(account_secret: &str) -> [u8; 32] {
    Sha256::digest(format!("lfly-connect-key:{account_secret}")).into()
}

/// Public tag of the account for the `owner` TXT key: says "same account", proves nothing.
pub fn owner_tag(account_secret: &str) -> String {
    hex::encode(Sha256::digest(format!("lfly-connect-owner:{account_secret}")))[..12].to_string()
}

// ---- Link security (protocol 2) ----
//
// Each link runs an X25519 exchange between two one-link keys. Its `base` (hash of the transcript
// and of the shared secret) is known only to the two ends: proofs are HMACs over it (so a proof
// cannot be replayed or relayed to another link), the pairing code and the secret remembered after
// a pairing come from it (a device in the middle would make the two screens show different codes),
// and every message after `Welcome` is AES-256-GCM under keys derived from it.

/// This end's key for one link.
pub struct Ephemeral {
    secret: x25519_dalek::StaticSecret,
    /// Public key in hex, for `Hello.epk` / `Challenge.epk`.
    pub public: String,
}

impl Ephemeral {
    pub fn new() -> Self {
        Self::from_bytes(rand::random())
    }

    pub fn from_bytes(bytes: [u8; 32]) -> Self {
        let secret = x25519_dalek::StaticSecret::from(bytes);
        let public = hex::encode(x25519_dalek::PublicKey::from(&secret).as_bytes());
        Self { secret, public }
    }

    /// The link's shared `base`, or None for a malformed or weak peer key.
    pub fn agree(&self, peer: &str, host_id: &str, client_id: &str, i_am_host: bool) -> Option<[u8; 32]> {
        let bytes: [u8; 32] = hex::decode(peer).ok()?.try_into().ok()?;
        let shared = self.secret.diffie_hellman(&x25519_dalek::PublicKey::from(bytes));
        if !shared.was_contributory() {
            return None;
        }
        let (host_epk, client_epk) = if i_am_host { (self.public.as_str(), peer) } else { (peer, self.public.as_str()) };
        let mut h = Sha256::new();
        h.update(format!("lfly-connect-v2|{host_id}|{client_id}|{host_epk}|{client_epk}|"));
        h.update(shared.as_bytes());
        Some(h.finalize().into())
    }
}

impl Default for Ephemeral {
    fn default() -> Self {
        Self::new()
    }
}

pub const ROLE_HOST: &str = "host";
pub const ROLE_CLIENT: &str = "client";

fn auth_mac(key: &[u8], role: &str, base: &[u8; 32]) -> Hmac<Sha256> {
    let mut mac = Hmac::<Sha256>::new_from_slice(key).expect("HMAC takes any key length");
    mac.update(format!("lfly-connect-auth|{role}|").as_bytes());
    mac.update(base);
    mac
}

/// Proof that `role` holds `key` (account key or pairing secret), bound to this link.
pub fn auth(key: &[u8], role: &str, base: &[u8; 32]) -> String {
    hex::encode(auth_mac(key, role, base).finalize().into_bytes())
}

/// Checks a proof in constant time.
pub fn verify_auth(key: &[u8], role: &str, base: &[u8; 32], given: Option<&str>) -> bool {
    let Some(bytes) = given.and_then(|g| hex::decode(g).ok()) else { return false };
    auth_mac(key, role, base).verify_slice(&bytes).is_ok()
}

/// The secret both ends remember after the owner accepted a pairing on this link.
pub fn pair_secret(base: &[u8; 32]) -> [u8; 32] {
    let mut h = Sha256::new();
    h.update(b"lfly-connect-pair|");
    h.update(base);
    h.finalize().into()
}

/// The four digits both screens show while pairing.
pub fn pairing_code(base: &[u8; 32]) -> String {
    let mut h = Sha256::new();
    h.update(b"lfly-connect-code|");
    h.update(base);
    let d = h.finalize();
    let n = ((u32::from(d[0]) << 8) | u32::from(d[1])) % 10_000;
    format!("{n:04}")
}

fn direction_key(base: &[u8; 32], dir: &str) -> aes_gcm::Aes256Gcm {
    use aes_gcm::KeyInit;
    let mut h = Sha256::new();
    h.update(format!("lfly-connect-{dir}|").as_bytes());
    h.update(base);
    aes_gcm::Aes256Gcm::new_from_slice(&h.finalize()).expect("32-byte key")
}

/// Sends one direction of a link: AES-256-GCM, nonce = direction byte and a counter.
pub struct Sealer {
    key: aes_gcm::Aes256Gcm,
    dir: u8,
    count: u64,
}

/// Reads the other direction; a message out of order or altered is refused.
pub struct Opener {
    key: aes_gcm::Aes256Gcm,
    dir: u8,
    count: u64,
}

fn frame_nonce(dir: u8, count: u64) -> [u8; 12] {
    let mut n = [0u8; 12];
    n[0] = dir;
    n[4..].copy_from_slice(&count.to_be_bytes());
    n
}

/// The two halves of a link's encryption for this end.
pub fn channel(base: &[u8; 32], i_am_host: bool) -> (Sealer, Opener) {
    let c2h = (direction_key(base, "c2h"), 1u8);
    let h2c = (direction_key(base, "h2c"), 2u8);
    let ((tk, td), (rk, rd)) = if i_am_host { (h2c, c2h) } else { (c2h, h2c) };
    (Sealer { key: tk, dir: td, count: 0 }, Opener { key: rk, dir: rd, count: 0 })
}

impl Sealer {
    /// `message` (encoded) as the `Sealed` message to send.
    pub fn seal(&mut self, message: &str) -> String {
        use aes_gcm::aead::Aead;
        use base64::Engine;
        let nonce = frame_nonce(self.dir, self.count);
        self.count += 1;
        let ct = self.key.encrypt(&nonce.into(), message.as_bytes()).expect("AES-GCM encrypts any length");
        Message::Sealed { c: base64::engine::general_purpose::STANDARD.encode(ct) }.encode()
    }
}

impl Opener {
    /// The message inside a `Sealed` one, or None (the link should then be closed).
    pub fn open(&mut self, c: &str) -> Option<String> {
        use aes_gcm::aead::Aead;
        use base64::Engine;
        let ct = base64::engine::general_purpose::STANDARD.decode(c).ok()?;
        let nonce = frame_nonce(self.dir, self.count);
        let plain = self.key.decrypt(&nonce.into(), ct.as_slice()).ok()?;
        self.count += 1;
        String::from_utf8(plain).ok()
    }
}

/// A fresh random nonce, 16 bytes in hex, like the phone's.
pub fn new_nonce() -> String {
    hex::encode(rand::random::<[u8; 16]>())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    fn vectors() -> Value {
        let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../../connect/fixtures/connect-vectors.json");
        serde_json::from_str(&std::fs::read_to_string(path).expect("shared vectors")).unwrap()
    }

    /// Every value of the link vectors, computed here (Kotlin checks the same file).
    fn link_values(c: &Value) -> Vec<(&'static str, String)> {
        let s = |k: &str| c[k].as_str().unwrap().to_string();
        let key = account_key(&s("accountSecret"));
        let host = Ephemeral::from_bytes([0x11; 32]);
        let client = Ephemeral::from_bytes([0x22; 32]);
        let (h, cl) = (s("hostId"), s("clientId"));
        let base = host.agree(&client.public, &h, &cl, true).unwrap();
        assert_eq!(Some(base), client.agree(&host.public, &h, &cl, false));
        let (mut client_tx, _) = channel(&base, false);
        let (mut host_tx, _) = channel(&base, true);
        let frame = s("frame");
        vec![
            ("accountKeyHex", hex::encode(key)),
            ("ownerTag", owner_tag(&s("accountSecret"))),
            ("hostEpk", host.public.clone()),
            ("clientEpk", client.public.clone()),
            ("base", hex::encode(base)),
            ("hostAcct", auth(&key, ROLE_HOST, &base)),
            ("clientAcct", auth(&key, ROLE_CLIENT, &base)),
            ("pairSecret", hex::encode(pair_secret(&base))),
            ("pairingCode", pairing_code(&base)),
            ("clientFirstSealed", client_tx.seal(&frame)),
            ("hostFirstSealed", host_tx.seal(&frame)),
        ]
    }

    #[test]
    fn link_security_matches_the_vectors() {
        let v = vectors();
        let c = &v["crypto"];
        if std::env::var("LFLY_PRINT_VECTORS").is_ok() {
            for (k, val) in link_values(c) {
                println!("VECTOR {k} {val}");
            }
            return;
        }
        for (k, val) in link_values(c) {
            assert_eq!(c[k].as_str().unwrap_or(""), val, "{k}");
        }
    }

    #[test]
    fn links_refuse_tampering_replay_and_weak_keys() {
        let host = Ephemeral::new();
        let client = Ephemeral::new();
        let base = host.agree(&client.public, "h", "c", true).unwrap();
        let (mut ctx, mut crx) = channel(&base, false);
        let (mut htx, mut hrx) = channel(&base, true);
        let sealed = |m: String| match Message::decode(&m) {
            Some(Message::Sealed { c }) => c,
            _ => panic!(),
        };
        let one = sealed(ctx.seal("one"));
        let two = sealed(ctx.seal("two"));
        assert_eq!(hrx.open(&one).as_deref(), Some("one"));
        assert_eq!(hrx.open(&one), None, "replayed");
        assert_eq!(hrx.open(&two).as_deref(), Some("two"));
        assert_eq!(crx.open(&sealed(htx.seal("back"))).as_deref(), Some("back"));
        // A message sealed by the client cannot be reflected back to it.
        assert_eq!(crx.open(&sealed(ctx.seal("mirror"))), None);
        // Another link, same names: nothing opens.
        let other = Ephemeral::new().agree(&client.public, "h", "c", true).unwrap();
        assert_ne!(other, base);
        // Proofs: role- and link-bound.
        let key = [7u8; 32];
        let p = auth(&key, ROLE_CLIENT, &base);
        assert!(verify_auth(&key, ROLE_CLIENT, &base, Some(&p)));
        assert!(!verify_auth(&key, ROLE_HOST, &base, Some(&p)));
        assert!(!verify_auth(&key, ROLE_CLIENT, &other, Some(&p)));
        assert!(!verify_auth(&[8u8; 32], ROLE_CLIENT, &base, Some(&p)));
        assert!(!verify_auth(&key, ROLE_CLIENT, &base, None));
        // Weak and malformed keys.
        assert_eq!(host.agree(&"00".repeat(32), "h", "c", true), None);
        assert_eq!(host.agree("zz", "h", "c", true), None);
    }

    #[test]
    fn every_message_reads_and_writes_back_the_same() {
        for m in vectors()["messages"].as_array().unwrap() {
            let text = m.to_string();
            let message = Message::decode(&text).unwrap_or_else(|| panic!("not understood: {text}"));
            let written: Value = serde_json::from_str(&message.encode()).unwrap();
            assert_eq!(&written, m, "{text}");
        }
    }

    #[test]
    fn unknown_messages_are_ignored() {
        assert_eq!(Message::decode(r#"{"type":"from_the_future","x":1}"#), None);
    }

    #[test]
    fn nonces_are_32_hex_digits() {
        let n = new_nonce();
        assert_eq!(n.len(), 32);
        assert!(n.chars().all(|c| c.is_ascii_hexdigit()));
    }
}
