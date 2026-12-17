//! Small secrets (LFly refresh token, end-to-end device keys) in the system keyring:
//! Secret Service on Linux, Credential Manager on Windows, Keychain on macOS.
//! When no keyring is available (a bare window manager without a Secret Service) it falls back to a
//! `0600` file in the config folder, as before, and says so in the log.
//!
//! Keep values small: Windows Credential Manager refuses more than 2560 bytes.

use std::io::Write;
use std::path::{Path, PathBuf};

const SERVICE: &str = "org.sonora.lfly";

fn entry(name: &str) -> Result<keyring::Entry, String> {
    keyring::Entry::new(SERVICE, name).map_err(|e| e.to_string())
}

fn no_keyring() -> bool {
    std::env::var_os("LFLY_NO_KEYRING").is_some()
}

fn fallback_path(name: &str) -> Option<PathBuf> {
    crate::config_dir().map(|d| d.join("lfly").join(format!("secret-{name}")))
}

/// `Ok(None)` only when the secret really does not exist; `Err` when the keyring could not be
/// asked (locked, D-Bus down): callers must then not create a new secret over the old one.
pub fn get(name: &str) -> Result<Option<String>, String> {
    if no_keyring() {
        return Ok(None);
    }
    let from_file = || fallback_path(name).and_then(|p| std::fs::read_to_string(p).ok());
    let asked = keyring::Entry::new(SERVICE, name).and_then(|e| e.get_password());
    match asked {
        Ok(v) => Ok(Some(v)),
        Err(keyring::Error::NoEntry) => Ok(from_file()),
        Err(e) => from_file().map(Some).ok_or_else(|| e.to_string()),
    }
}

pub fn set(name: &str, value: &str) -> Result<(), String> {
    if no_keyring() {
        return Ok(());
    }
    match entry(name).and_then(|e| e.set_password(value).map_err(|e| e.to_string())) {
        Ok(()) => {
            if let Some(p) = fallback_path(name) {
                let _ = std::fs::remove_file(p);
            }
            Ok(())
        }
        Err(err) => {
            log::warn!("keyring unavailable ({err}); keeping {name} in a private file");
            // A stale keyring copy would win over the file on the next read.
            if let Ok(e) = entry(name) {
                let _ = e.delete_credential();
            }
            write_private(&fallback_path(name).ok_or("Nessuna cartella di configurazione")?, value)
        }
    }
}

pub fn delete(name: &str) {
    if no_keyring() {
        return;
    }
    if let Ok(e) = entry(name) {
        let _ = e.delete_credential();
    }
    if let Some(p) = fallback_path(name) {
        let _ = std::fs::remove_file(p);
    }
}

/// Atomic write of a private file: a unique temp file created `0600` from the start, then renamed.
pub(crate) fn write_private(path: &Path, value: &str) -> Result<(), String> {
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    let tmp = path.with_extension(format!("tmp-{}", uuid::Uuid::new_v4().simple()));
    let mut opts = std::fs::OpenOptions::new();
    opts.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    let res = opts
        .open(&tmp)
        .and_then(|mut f| f.write_all(value.as_bytes()).and_then(|_| f.sync_all()))
        .and_then(|_| std::fs::rename(&tmp, path));
    if res.is_err() {
        let _ = std::fs::remove_file(&tmp);
    }
    res.map_err(|e| e.to_string())
}
