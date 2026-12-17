//! Who this computer is on LFly Connect: a stable id, its name and kind.

use std::collections::BTreeMap;
use std::path::PathBuf;

use lfly_connect::protocol::{self, Device};
use serde::{Deserialize, Serialize};

#[derive(Default, Serialize, Deserialize)]
struct Saved {
    device_id: Option<String>,
    /// Before protocol 2: ids only, which anyone on the network could claim. No longer used:
    /// those devices pair again once.
    #[serde(default, skip_serializing)]
    #[allow(dead_code)]
    trusted: Vec<String>,
    /// Devices of other accounts the owner accepted, with the secret each must prove (hex).
    #[serde(default)]
    trusted_keys: BTreeMap<String, String>,
    /// Hosts that accepted this computer with a code, with the secret shared with each (hex).
    #[serde(default)]
    hosts: BTreeMap<String, String>,
    /// The name the listener gave this computer (the system's host name otherwise).
    #[serde(default)]
    name: Option<String>,
}

/// One change at a time: two pairings at once must not lose each other's secret.
static LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());

/// The saved identity; a missing file is an empty one. None when the file exists but cannot be
/// read: then nothing is written over it (the device id and the secrets would be lost).
fn load() -> Option<Saved> {
    let Some(p) = file() else { return Some(Saved::default()) };
    match std::fs::read_to_string(&p) {
        Ok(text) => serde_json::from_str(&text).map_err(|e| log::warn!("{}: {e}", p.display())).ok(),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Some(Saved::default()),
        Err(e) => {
            log::warn!("{}: {e}", p.display());
            None
        }
    }
}

fn read() -> Saved {
    load().unwrap_or_default()
}

/// Reads, changes and writes back under [LOCK]; does nothing when the file is unreadable.
fn update<T>(change: impl FnOnce(&mut Saved) -> T) -> Option<T> {
    let _guard = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let mut saved = load()?;
    let out = change(&mut saved);
    write(&saved);
    Some(out)
}

fn write(saved: &Saved) {
    if let Some(p) = file() {
        if let Some(dir) = p.parent() {
            let _ = std::fs::create_dir_all(dir);
        }
        // Holds pairing secrets: readable by this user only.
        let _ = crate::social::secret_store::write_private(&p, &serde_json::to_string_pretty(saved).unwrap_or_default());
    }
}

fn keys(map: &BTreeMap<String, String>) -> Vec<(String, [u8; 32])> {
    map.iter()
        .filter_map(|(id, hex_key)| Some((id.clone(), hex::decode(hex_key).ok()?.try_into().ok()?)))
        .collect()
}

/// The devices of other accounts allowed to control this computer, with their secrets.
pub fn trusted() -> Vec<(String, [u8; 32])> {
    keys(&read().trusted_keys)
}

/// The hosts that accepted this computer with a code, with their secrets.
pub fn paired_hosts() -> Vec<(String, [u8; 32])> {
    keys(&read().hosts)
}

/// Forgets every pairing made with a code, both ways: they will ask again.
pub fn forget_trusted() {
    update(|saved| {
        saved.trusted_keys.clear();
        saved.hosts.clear();
    });
}

/// Renames this computer; an empty name goes back to the host name.
pub fn set_name(name: &str) -> String {
    let name = name.trim().chars().take(40).collect::<String>();
    let name = (!name.is_empty()).then_some(name);
    update(|saved| saved.name = name.clone());
    name.unwrap_or_else(lfly_connect::discovery::hostname)
}

/// The owner accepted [id]: it gets in with [secret] (hex) from now on.
pub fn trust(id: &str, secret: &str) {
    update(|saved| saved.trusted_keys.insert(id.to_string(), secret.to_string()));
}

/// The host [id] accepted this computer: prove [secret] (hex) to it from now on.
pub fn remember_host(id: &str, secret: &str) {
    update(|saved| saved.hosts.insert(id.to_string(), secret.to_string()));
}

fn file() -> Option<PathBuf> {
    Some(crate::config_dir()?.join("lfly").join("connect.json"))
}

/// This computer as the other devices see it. The id is made once and kept.
pub fn me() -> Device {
    let saved = read();
    let id = match &saved.device_id {
        Some(id) => id.clone(),
        None => {
            let id = uuid::Uuid::new_v4().to_string();
            // Kept only if no other call saved one first (and the file is readable).
            update(|saved| saved.device_id.get_or_insert_with(|| id.clone()).clone()).unwrap_or(id)
        }
    };
    Device {
        id,
        name: saved.name.clone().unwrap_or_else(lfly_connect::discovery::hostname),
        kind: protocol::KIND_DESKTOP.to_string(),
        // No YouTube Music account on the desktop yet: other devices pair with a code.
        owner: None,
    }
}
