//! End-to-end encryption for LFly chat (wire format v1, shared with Android `chat/crypto/E2eCodec.kt`).
//!
//! Per message: random content key `K` + nonce `n`, `ct = AES-256-GCM(K, n, plaintext, aad = "lfly-e2e-v1")`.
//! `K` is wrapped for every recipient device with an ephemeral X25519 key `epk`:
//! `wk = HKDF-SHA256(ikm = X25519(eph, device_pub), salt = epk, info = "lfly-wrap-v1")`,
//! `keys[device] = AES-256-GCM(wk, zero nonce, K)` (each `wk` is used once).
//! The sender device signs `"lfly-sig-v1" || epk || n || ct` with Ed25519.

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::STANDARD as B64;
use base64::Engine;
use ed25519_dalek::{Signature, Signer, SigningKey, VerifyingKey};
use hkdf::Hkdf;
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::Sha256;
use std::collections::BTreeMap;
use x25519_dalek::{PublicKey, StaticSecret};

pub const VERSION: u32 = 1;
const AAD: &[u8] = b"lfly-e2e-v1";
const WRAP_INFO: &[u8] = b"lfly-wrap-v1";
const SIG_PREFIX: &[u8] = b"lfly-sig-v1";

/// Private keys of this device (never leave the device).
#[derive(Clone)]
pub struct DeviceKeys {
    pub x: StaticSecret,
    pub sign: SigningKey,
}

/// Public keys published in `users/{uid}/devices/{deviceId}`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct DevicePublic {
    pub x25519: String,
    pub ed25519: String,
}

impl DeviceKeys {
    pub fn generate() -> Self {
        let mut x = [0u8; 32];
        OsRng.fill_bytes(&mut x);
        let mut s = [0u8; 32];
        OsRng.fill_bytes(&mut s);
        Self::from_bytes(&x, &s)
    }

    pub fn from_bytes(x: &[u8; 32], sign: &[u8; 32]) -> Self {
        Self { x: StaticSecret::from(*x), sign: SigningKey::from_bytes(sign) }
    }

    /// 64 bytes: X25519 private || Ed25519 seed.
    pub fn to_bytes(&self) -> [u8; 64] {
        let mut out = [0u8; 64];
        out[..32].copy_from_slice(&self.x.to_bytes());
        out[32..].copy_from_slice(&self.sign.to_bytes());
        out
    }

    pub fn public(&self) -> DevicePublic {
        DevicePublic {
            x25519: B64.encode(PublicKey::from(&self.x).as_bytes()),
            ed25519: B64.encode(self.sign.verifying_key().as_bytes()),
        }
    }
}

/// Encrypted payload stored in Firestore (`e2e` map of a message / note / moment).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Envelope {
    pub v: u32,
    /// Sender device id.
    pub dev: String,
    pub epk: String,
    pub n: String,
    pub ct: String,
    /// deviceId -> wrapped content key.
    pub keys: BTreeMap<String, String>,
    pub sig: String,
}

#[derive(Debug, PartialEq, Eq)]
pub enum E2eError {
    BadEncoding,
    NotForThisDevice,
    BadSignature,
    Decrypt,
    UnsupportedVersion,
}

impl std::fmt::Display for E2eError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{self:?}")
    }
}
impl std::error::Error for E2eError {}

fn b32(s: &str) -> Result<[u8; 32], E2eError> {
    B64.decode(s).ok().and_then(|v| v.try_into().ok()).ok_or(E2eError::BadEncoding)
}

/// u32 big-endian length prefix + bytes (unambiguous framing for transcripts).
fn lp(out: &mut Vec<u8>, b: &[u8]) {
    out.extend_from_slice(&(b.len() as u32).to_be_bytes());
    out.extend_from_slice(b);
}

/// ctx (conversation id) || sender device || epk || nonce.
/// What a chat message is bound to: its chat, its sender and its id. A copy posted under another
/// sender, in another chat or as another message fails the signature check.
pub fn message_context(chat_id: &str, from: &str, message_id: &str) -> String {
    format!("lfly-msg|{chat_id}|{from}|{message_id}")
}

fn header(ctx: &str, dev: &str, epk: &[u8; 32], n: &[u8]) -> Vec<u8> {
    let mut h = Vec::new();
    lp(&mut h, ctx.as_bytes());
    lp(&mut h, dev.as_bytes());
    h.extend_from_slice(epk);
    h.extend_from_slice(n);
    h
}

fn wrap_key(eph_or_mine: &StaticSecret, their: &[u8; 32], epk: &[u8; 32], recipient_dev: &str, recipient_x: &[u8; 32]) -> Result<[u8; 32], E2eError> {
    let shared = eph_or_mine.diffie_hellman(&PublicKey::from(*their));
    if !shared.was_contributory() {
        return Err(E2eError::BadEncoding);
    }
    let mut info = WRAP_INFO.to_vec();
    lp(&mut info, recipient_dev.as_bytes());
    info.extend_from_slice(recipient_x);
    let mut wk = [0u8; 32];
    Hkdf::<Sha256>::new(Some(epk), shared.as_bytes())
        .expand(&info, &mut wk)
        .expect("32 bytes is a valid HKDF length");
    Ok(wk)
}

/// Signed transcript: header, ciphertext and every wrapped key (sorted by device id).
fn sig_message(header: &[u8], ct: &[u8], keys: &BTreeMap<String, Vec<u8>>) -> Vec<u8> {
    let mut m = SIG_PREFIX.to_vec();
    m.extend_from_slice(header);
    lp(&mut m, ct);
    m.extend_from_slice(&(keys.len() as u32).to_be_bytes());
    for (dev, w) in keys {
        lp(&mut m, dev.as_bytes());
        lp(&mut m, w);
    }
    m
}

/// Encrypts `plaintext` in conversation `ctx` for every `(deviceId, public)` in `recipients`
/// (include the sender's own devices). Device ids must be unique.
pub fn seal(
    ctx: &str,
    plaintext: &[u8],
    sender: &DeviceKeys,
    sender_dev: &str,
    recipients: &[(String, DevicePublic)],
) -> Result<Envelope, E2eError> {
    let mut k = [0u8; 32];
    let mut n = [0u8; 12];
    let mut eph = [0u8; 32];
    OsRng.fill_bytes(&mut k);
    OsRng.fill_bytes(&mut n);
    OsRng.fill_bytes(&mut eph);
    seal_with(ctx, plaintext, sender, sender_dev, recipients, k, n, eph)
}

/// Deterministic core of [`seal`]: private, only the test vectors call it with fixed randomness.
#[allow(clippy::too_many_arguments)]
fn seal_with(
    ctx: &str,
    plaintext: &[u8],
    sender: &DeviceKeys,
    sender_dev: &str,
    recipients: &[(String, DevicePublic)],
    k: [u8; 32],
    n: [u8; 12],
    eph: [u8; 32],
) -> Result<Envelope, E2eError> {
    let eph = StaticSecret::from(eph);
    let epk = *PublicKey::from(&eph).as_bytes();
    let header = header(ctx, sender_dev, &epk, &n);
    let aad = [AAD, header.as_slice()].concat();
    let ct = Aes256Gcm::new_from_slice(&k)
        .map_err(|_| E2eError::Decrypt)?
        .encrypt(Nonce::from_slice(&n), Payload { msg: plaintext, aad: &aad })
        .map_err(|_| E2eError::Decrypt)?;
    let mut wrapped = BTreeMap::new();
    for (dev, public) in recipients {
        let x = b32(&public.x25519)?;
        let wk = wrap_key(&eph, &x, &epk, dev, &x)?;
        let w = Aes256Gcm::new_from_slice(&wk)
            .map_err(|_| E2eError::Decrypt)?
            .encrypt(Nonce::from_slice(&[0u8; 12]), k.as_slice())
            .map_err(|_| E2eError::Decrypt)?;
        if wrapped.insert(dev.clone(), w).is_some() {
            return Err(E2eError::BadEncoding);
        }
    }
    let sig = sender.sign.sign(&sig_message(&header, &ct, &wrapped));
    Ok(Envelope {
        v: VERSION,
        dev: sender_dev.to_string(),
        epk: B64.encode(epk),
        n: B64.encode(n),
        ct: B64.encode(ct),
        keys: wrapped.into_iter().map(|(d, w)| (d, B64.encode(w))).collect(),
        sig: B64.encode(sig.to_bytes()),
    })
}

/// Decrypts an envelope of conversation `ctx` addressed to `my_dev`, after checking the whole
/// envelope against the Ed25519 key of the sender device `env.dev` (the caller looks it up among
/// the devices of the message author).
pub fn open(
    ctx: &str,
    env: &Envelope,
    my_dev: &str,
    mine: &DeviceKeys,
    sender_ed25519: &str,
) -> Result<Vec<u8>, E2eError> {
    if env.v != VERSION {
        return Err(E2eError::UnsupportedVersion);
    }
    let epk = b32(&env.epk)?;
    let n = B64.decode(&env.n).map_err(|_| E2eError::BadEncoding)?;
    let ct = B64.decode(&env.ct).map_err(|_| E2eError::BadEncoding)?;
    if n.len() != 12 {
        return Err(E2eError::BadEncoding);
    }
    let wrapped: BTreeMap<String, Vec<u8>> = env
        .keys
        .iter()
        .map(|(d, w)| B64.decode(w).map(|w| (d.clone(), w)).map_err(|_| E2eError::BadEncoding))
        .collect::<Result<_, _>>()?;
    let vk = VerifyingKey::from_bytes(&b32(sender_ed25519)?).map_err(|_| E2eError::BadEncoding)?;
    let sig_bytes: [u8; 64] = B64
        .decode(&env.sig)
        .ok()
        .and_then(|v| v.try_into().ok())
        .ok_or(E2eError::BadEncoding)?;
    let header = header(ctx, &env.dev, &epk, &n);
    vk.verify_strict(&sig_message(&header, &ct, &wrapped), &Signature::from_bytes(&sig_bytes))
        .map_err(|_| E2eError::BadSignature)?;
    let w = wrapped.get(my_dev).ok_or(E2eError::NotForThisDevice)?;
    let my_x = *PublicKey::from(&mine.x).as_bytes();
    let wk = wrap_key(&mine.x, &epk, &epk, my_dev, &my_x)?;
    let k = Aes256Gcm::new_from_slice(&wk)
        .map_err(|_| E2eError::Decrypt)?
        .decrypt(Nonce::from_slice(&[0u8; 12]), w.as_slice())
        .map_err(|_| E2eError::Decrypt)?;
    let aad = [AAD, header.as_slice()].concat();
    Aes256Gcm::new_from_slice(&k)
        .map_err(|_| E2eError::Decrypt)?
        .decrypt(Nonce::from_slice(&n), Payload { msg: &ct, aad: &aad })
        .map_err(|_| E2eError::Decrypt)
}

/// Safety code of a conversation, the same on both sides: SHA-256 over every device's X25519 and
/// Ed25519 keys (sorted, length-framed), shown as 24 digits in groups of 4.
pub fn safety_code(devices: &[DevicePublic]) -> String {
    use sha2::Digest;
    let mut entries: Vec<Vec<u8>> = devices
        .iter()
        .map(|d| {
            let mut e = Vec::new();
            lp(&mut e, d.x25519.as_bytes());
            lp(&mut e, d.ed25519.as_bytes());
            e
        })
        .collect();
    entries.sort();
    entries.dedup();
    let mut buf = Vec::new();
    for e in &entries {
        lp(&mut buf, e);
    }
    let h = Sha256::digest(&buf);
    let num = u128::from_be_bytes(h[..16].try_into().unwrap()) % 1_000_000_000_000_000_000_000_000u128;
    let s = format!("{num:024}");
    s.as_bytes().chunks(4).map(|c| std::str::from_utf8(c).unwrap()).collect::<Vec<_>>().join(" ")
}

impl DevicePublic {
    /// Both keys decode to 32 bytes, the X25519 one is not a small-order point and the Ed25519
    /// one is a valid point: anything else is skipped instead of breaking a whole conversation.
    pub fn is_valid(&self) -> bool {
        let (Ok(x), Ok(e)) = (b32(&self.x25519), b32(&self.ed25519)) else { return false };
        let probe = StaticSecret::from([0x42u8; 32]);
        probe.diffie_hellman(&PublicKey::from(x)).was_contributory()
            && VerifyingKey::from_bytes(&e).map(|k| !k.is_weak()).unwrap_or(false)
    }
}

/// Removes this computer's private keys for `uid` (its account was deleted).
pub fn forget_device(uid: &str) {
    super::secret_store::delete(&format!("e2e-device-{uid}"));
}

/// This computer's device id and keys for `uid`, created once and kept in the system keyring.
/// `Err` when the keyring cannot be read right now: never replace keys that may still exist.
pub fn load_or_create_device(uid: &str) -> Result<(String, DeviceKeys), String> {
    let name = format!("e2e-device-{uid}");
    if let Some(v) = super::secret_store::get(&name)? {
        let parsed = v.split_once(':').and_then(|(id, b)| {
            let bytes: [u8; 64] = B64.decode(b).ok()?.try_into().ok()?;
            Some((id.to_string(), bytes))
        });
        let (id, b) = parsed.ok_or("e2e keys unreadable")?;
        let x: [u8; 32] = b[..32].try_into().unwrap();
        let s: [u8; 32] = b[32..].try_into().unwrap();
        return Ok((id, DeviceKeys::from_bytes(&x, &s)));
    }
    let id = uuid::Uuid::new_v4().to_string();
    let keys = DeviceKeys::generate();
    super::secret_store::set(&name, &format!("{id}:{}", B64.encode(keys.to_bytes())))?;
    Ok((id, keys))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixed(seed: u8) -> DeviceKeys {
        DeviceKeys::from_bytes(&[seed; 32], &[seed.wrapping_add(100); 32])
    }

    #[test]
    fn roundtrip_multi_device() {
        let alice_phone = DeviceKeys::generate();
        let alice_pc = DeviceKeys::generate();
        let bob = DeviceKeys::generate();
        let rec = vec![
            ("a1".to_string(), alice_phone.public()),
            ("a2".to_string(), alice_pc.public()),
            ("b1".to_string(), bob.public()),
        ];
        let env = seal("chat", b"ciao", &alice_phone, "a1", &rec).unwrap();
        let sp = alice_phone.public().ed25519;
        assert_eq!(open("chat", &env, "b1", &bob, &sp).unwrap(), b"ciao");
        assert_eq!(open("chat", &env, "a2", &alice_pc, &sp).unwrap(), b"ciao");
        let eve = DeviceKeys::generate();
        assert_eq!(open("chat", &env, "e1", &eve, &sp), Err(E2eError::NotForThisDevice));
        assert_eq!(open("chat", &env, "b1", &eve, &sp), Err(E2eError::Decrypt));
    }

    #[test]
    fn everything_is_bound_to_the_signature() {
        let a = DeviceKeys::generate();
        let b = DeviceKeys::generate();
        let c = DeviceKeys::generate();
        let env = seal("chat", b"x", &a, "a", &[("b".into(), b.public()), ("c".into(), c.public())]).unwrap();
        let sp = a.public().ed25519;
        // Wrong sender key, another conversation, a dropped recipient, a changed device id or ciphertext.
        assert_eq!(open("chat", &env, "b", &b, &b.public().ed25519), Err(E2eError::BadSignature));
        assert_eq!(open("other", &env, "b", &b, &sp), Err(E2eError::BadSignature));
        let mut e = env.clone();
        e.keys.remove("c");
        assert_eq!(open("chat", &e, "b", &b, &sp), Err(E2eError::BadSignature));
        let mut e = env.clone();
        e.dev = "z".into();
        assert_eq!(open("chat", &e, "b", &b, &sp), Err(E2eError::BadSignature));
        let mut e = env.clone();
        e.ct = B64.encode(b"tampered-ciphertext!");
        assert_eq!(open("chat", &e, "b", &b, &sp), Err(E2eError::BadSignature));
        assert_eq!(open("chat", &env, "b", &b, &sp).unwrap(), b"x");
    }

    #[test]
    fn small_order_and_duplicate_keys_refused() {
        let a = DeviceKeys::generate();
        let zero = DevicePublic { x25519: B64.encode([0u8; 32]), ed25519: a.public().ed25519 };
        assert_eq!(seal("c", b"x", &a, "a", &[("z".into(), zero)]).unwrap_err(), E2eError::BadEncoding);
        let p = a.public();
        assert_eq!(
            seal("c", b"x", &a, "a", &[("d".into(), p.clone()), ("d".into(), p)]).unwrap_err(),
            E2eError::BadEncoding
        );
    }

    #[test]
    fn keys_roundtrip_bytes() {
        let k = DeviceKeys::generate();
        let b = k.to_bytes();
        let x: [u8; 32] = b[..32].try_into().unwrap();
        let s: [u8; 32] = b[32..].try_into().unwrap();
        assert_eq!(DeviceKeys::from_bytes(&x, &s).public(), k.public());
    }

    /// Fixed vector shared with Android `E2eCodecTest` — must stay byte-identical on both sides.
    #[test]
    fn cross_platform_vector() {
        let a = fixed(1);
        let b = fixed(2);
        let env = seal_with(
            "uidA_uidB",
            "ciao 👋".as_bytes(),
            &a,
            "devA",
            &[("devB".into(), b.public()), ("devA".into(), a.public())],
            [7; 32],
            [9; 12],
            [3; 32],
        )
        .unwrap();
        assert_eq!(open("uidA_uidB", &env, "devB", &b, &a.public().ed25519).unwrap(), "ciao 👋".as_bytes());
        assert_eq!(env.ct, VECTOR_CT);
        assert_eq!(env.keys["devB"], VECTOR_WRAP);
        assert_eq!(env.sig, VECTOR_SIG);
        assert_eq!(safety_code(&[b.public(), a.public()]), VECTOR_SAFETY);
        assert_eq!(safety_code(&[a.public(), b.public()]), VECTOR_SAFETY);
    }

    const VECTOR_CT: &str = "ROzl+54AXvArkxj9gVFxoW1omC4Hnr6k1w==";
    const VECTOR_WRAP: &str = "mdQgvlInH4kx/rBKyZhFClGnmHOKlD9EC0gFqsaoWPOQOwuc00WXc+07AttkumD7";
    const VECTOR_SIG: &str =
        "kWe8OQzLOASRqgMuaCgTVmruQ/2wsnx8SJHmNnPzdbItQM/9TL+2eL5eGTcjGR90+GkyFDr3Y++NDkrZQmv8Bg==";
    const VECTOR_SAFETY: &str = "6532 9871 9891 4121 1705 8283";
}
