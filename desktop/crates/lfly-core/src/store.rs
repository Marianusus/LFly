//! Small JSON documents the window keeps (settings, themes), one file each under the config dir.

use std::io::Write;
use std::path::{Path, PathBuf};

use serde_json::Value;

fn dir() -> Result<PathBuf, String> {
    let dir = crate::config_dir().ok_or("Nessuna cartella di configurazione")?.join("lfly").join("state");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

/// Only plain names: a key never reaches outside the state folder.
fn file(key: &str) -> Result<PathBuf, String> {
    if key.is_empty() || key.len() > 64 || !key.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_') {
        return Err(format!("Nome non valido: {key}"));
    }
    Ok(dir()?.join(format!("{key}.json")))
}

pub fn get(key: &str) -> Result<Option<Value>, String> {
    let path = file(key)?;
    match std::fs::read_to_string(&path) {
        Ok(text) => Ok(serde_json::from_str(&text).ok()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.to_string()),
    }
}

pub fn set(key: &str, value: &Value) -> Result<(), String> {
    put(&file(key)?, &serde_json::to_vec_pretty(value).map_err(|e| e.to_string())?).map_err(|e| e.to_string())
}

/// Replaces a file, whole on disk before it takes the place of the one before: neither a crash nor
/// the power going leaves half a file.
pub(crate) fn put(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    let tmp = path.with_extension("tmp");
    let mut file = std::fs::File::create(&tmp)?;
    file.write_all(bytes)?;
    file.sync_all()?;
    drop(file);
    std::fs::rename(&tmp, path)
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
    #[test]
    fn keys_cannot_leave_the_folder() {
        assert!(super::file("../x").is_err());
        assert!(super::file("a/b").is_err());
        assert!(super::file("").is_err());
        assert!(super::file("settings").is_ok());
    }
}
