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
    found(ask(name), fallback_path(name).as_deref())
}

fn ask(name: &str) -> keyring::Result<String> {
    keyring::Entry::new(SERVICE, name).and_then(|e| e.get_password())
}

fn found(asked: keyring::Result<String>, file: Option<&Path>) -> Result<Option<String>, String> {
    let from_file = || file.and_then(|p| std::fs::read_to_string(p).ok());
    match asked {
        Ok(v) => Ok(Some(v)),
        Err(keyring::Error::NoEntry) => Ok(from_file()),
        Err(e) => from_file().map(Some).ok_or_else(|| e.to_string()),
    }
}

/// The secret [name], made with [make] the first time.
pub fn get_or_make(name: &str, make: impl FnOnce() -> String) -> Result<String, String> {
    if no_keyring() {
        return Ok(make());
    }
    found_or_made(ask(name), fallback_path(name).as_deref(), make, |v| set(name, v))
}

/// Where the keyring cannot be asked (a computer that has none never can) a new secret goes to the
/// private file, and the keyring is not written: it may hold an older one, which is used again as
/// soon as it can be read.
fn found_or_made(
    asked: keyring::Result<String>,
    file: Option<&Path>,
    make: impl FnOnce() -> String,
    set: impl FnOnce(&str) -> Result<(), String>,
) -> Result<String, String> {
    match found(asked, file) {
        Ok(Some(v)) => Ok(v),
        Ok(None) => {
            let v = make();
            set(&v)?;
            Ok(v)
        }
        Err(e) => {
            log::warn!("keyring unavailable ({e}): a new secret is kept in a private file");
            let v = make();
            write_private(file.ok_or("Nessuna cartella di configurazione")?, &v)?;
            Ok(v)
        }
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

#[cfg(test)]
mod tests {
    use super::*;

    fn silent() -> keyring::Error {
        keyring::Error::PlatformFailure("no Secret Service".into())
    }

    #[test]
    fn a_computer_without_a_keyring_keeps_its_secret_in_the_file() {
        let dir = std::env::temp_dir().join(format!("lfly-core-test-secret-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let file = dir.join("lfly").join("secret-x");
        let never = |_: &str| -> Result<(), String> { panic!("the keyring may hold an older one") };

        assert_eq!(found_or_made(Err(silent()), Some(&file), || "new".into(), never), Ok("new".into()));
        // The same at the next start, and also once there is a keyring that knows nothing of it.
        assert_eq!(found_or_made(Err(silent()), Some(&file), || "other".into(), never), Ok("new".into()));
        assert_eq!(found_or_made(Err(keyring::Error::NoEntry), Some(&file), || "other".into(), never), Ok("new".into()));
        // What a keyring holds comes first.
        assert_eq!(found_or_made(Ok("old".into()), Some(&file), || "other".into(), never), Ok("old".into()));
        // Asked and empty: the new one goes there.
        std::fs::remove_file(&file).unwrap();
        let mut kept = None;
        assert_eq!(found_or_made(Err(keyring::Error::NoEntry), Some(&file), || "first".into(), |v| { kept = Some(v.to_string()); Ok(()) }), Ok("first".into()));
        assert_eq!(kept.as_deref(), Some("first"));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
