//! The listener's library on this computer, in the phone's own file format (Gson's JSON of
//! `List<Track>` and `List<Playlist>`), so a phone backup (.lfly) imports as it is.
//!
//! Tracks stay JSON values here: fields this version does not know (a newer phone's) survive.

use std::io::{Read, Write};
use std::path::{Path, PathBuf};

use serde::Serialize;
use serde_json::Value;

pub const FAVORITES: &str = "favorites.json";
pub const PLAYLISTS: &str = "playlists.json";
pub const HISTORY: &str = "history.json";
const FILES: [&str; 3] = [FAVORITES, PLAYLISTS, HISTORY];

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Library {
    pub favorites: Value,
    pub playlists: Value,
    pub history: Value,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportSummary {
    pub favorites: usize,
    pub playlists: usize,
    pub history: usize,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportSummary {
    pub favorites: usize,
    pub playlists: usize,
    pub history: usize,
    pub files: usize,
}

pub fn dir() -> Result<PathBuf, String> {
    let dir = crate::data_dir().ok_or("Nessuna cartella dati")?.join("lfly").join("library");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

fn read_list(dir: &Path, name: &str) -> Value {
    std::fs::read_to_string(dir.join(name))
        .ok()
        .and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .filter(Value::is_array)
        .unwrap_or_else(|| Value::Array(vec![]))
}

pub fn load(dir: &Path) -> Library {
    Library {
        favorites: read_list(dir, FAVORITES),
        playlists: read_list(dir, PLAYLISTS),
        history: read_list(dir, HISTORY),
    }
}

/// Replaces one list; only the three library files, and only JSON arrays.
pub fn save(dir: &Path, name: &str, value: &Value) -> Result<(), String> {
    if !FILES.contains(&name) {
        return Err(format!("File sconosciuto: {name}"));
    }
    if !value.is_array() {
        return Err(crate::lang::pick("Serve un elenco", "A list is needed", "Este nevoie de o listă").into());
    }
    let path = dir.join(name);
    let tmp = path.with_extension("json.tmp");
    std::fs::write(&tmp, serde_json::to_vec(value).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, &path).map_err(|e| e.to_string())
}

/// Takes the library out of a phone backup. Nothing is written unless it is an LFly backup and
/// every list in it reads.
pub fn import_backup(backup: &Path, dir: &Path) -> Result<ImportSummary, String> {
    let file = std::fs::File::open(backup).map_err(|e| e.to_string())?;
    let mut zip = zip::ZipArchive::new(file).map_err(|_| crate::lang::pick("Non è un backup di LFly", "This is not an LFly backup", "Nu este un backup LFly").to_string())?;
    if zip.by_name("lfly-backup.json").is_err() {
        return Err(crate::lang::pick("Non è un backup di LFly", "This is not an LFly backup", "Nu este un backup LFly").into());
    }
    let mut found: Vec<(&str, Value)> = Vec::new();
    for name in FILES {
        let Ok(mut entry) = zip.by_name(&format!("files/{name}")) else { continue };
        // A library list is never this big; a bigger entry is not one.
        if entry.size() > 200 * 1024 * 1024 {
            return Err(format!("{name} è troppo grande"));
        }
        let mut text = String::new();
        entry.read_to_string(&mut text).map_err(|e| format!("{name}: {e}"))?;
        let value: Value = serde_json::from_str(&text).map_err(|e| format!("{name}: {e}"))?;
        if !value.is_array() {
            return Err(crate::lang::pick("{} non è un elenco", "{} is not a list", "{} nu este o listă").replacen("{}", name, 1));
        }
        found.push((name, value));
    }
    // Optional Playlist Mix configuration (phone BackupManager includes files/playlist_mixes.json).
    let mixes: Option<Value> = match zip.by_name(&format!("files/{}", crate::playlist_mix::FILE)) {
        Ok(mut entry) if entry.size() <= 50 * 1024 * 1024 => {
            let mut text = String::new();
            entry.read_to_string(&mut text).ok().and_then(|_| serde_json::from_str::<Value>(&text).ok()).filter(Value::is_object)
        }
        _ => None,
    };
    if found.is_empty() {
        return Err(crate::lang::pick("Il backup non contiene una libreria", "The backup holds no library", "Backupul nu conține o bibliotecă").into());
    }
    let count = |n: &str| found.iter().find(|(f, _)| *f == n).and_then(|(_, v)| v.as_array()).map_or(0, Vec::len);
    let summary = ImportSummary { favorites: count(FAVORITES), playlists: count(PLAYLISTS), history: count(HISTORY) };
    for (name, value) in &found {
        save(dir, name, value)?;
    }
    if let Some(mix_val) = mixes {
        let p = crate::playlist_mix::path(dir);
        let tmp = p.with_extension("json.tmp");
        if let Ok(bytes) = serde_json::to_vec(&mix_val) {
            if std::fs::write(&tmp, bytes).is_ok() {
                let _ = std::fs::rename(&tmp, &p);
            }
        }
    }
    Ok(summary)
}

/// Writes an `.lfly` backup archive compatible with the phone's `BackupManager.kt`
/// (`lfly-backup.json` + `files/{favorites,playlists,history,playlist_mixes}.json`).
pub fn export_backup(dest: &Path, dir: &Path, app_version: &str) -> Result<ExportSummary, String> {
    let lib = load(dir);
    let fav_n = lib.favorites.as_array().map_or(0, Vec::len);
    let pl_n = lib.playlists.as_array().map_or(0, Vec::len);
    let hist_n = lib.history.as_array().map_or(0, Vec::len);
    let tmp = dest.with_extension("lfly.tmp");
    let file = std::fs::File::create(&tmp).map_err(|e| e.to_string())?;
    let mut zip = zip::ZipWriter::new(file);
    let opts = zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
    let created_at = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
    let meta = serde_json::json!({ "format": 1, "appVersion": app_version, "createdAt": created_at });
    zip.start_file("lfly-backup.json", opts).map_err(|e| e.to_string())?;
    zip.write_all(&serde_json::to_vec(&meta).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?;
    let mut files = 0usize;
    for (name, val) in [(FAVORITES, &lib.favorites), (PLAYLISTS, &lib.playlists), (HISTORY, &lib.history)] {
        zip.start_file(format!("files/{name}"), opts).map_err(|e| e.to_string())?;
        zip.write_all(&serde_json::to_vec(val).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?;
        files += 1;
    }
    let mixes_path = crate::playlist_mix::path(dir);
    if let Ok(bytes) = std::fs::read(&mixes_path) {
        if serde_json::from_slice::<Value>(&bytes).ok().is_some_and(|v| v.is_object()) {
            zip.start_file(format!("files/{}", crate::playlist_mix::FILE), opts).map_err(|e| e.to_string())?;
            zip.write_all(&bytes).map_err(|e| e.to_string())?;
            files += 1;
        }
    }
    zip.finish().map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, dest).map_err(|e| {
        let _ = std::fs::remove_file(&tmp);
        e.to_string()
    })?;
    Ok(ExportSummary { favorites: fav_n, playlists: pl_n, history: hist_n, files })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn backup(path: &Path, with_meta: bool) {
        let mut w = zip::ZipWriter::new(std::fs::File::create(path).unwrap());
        let opts = zip::write::SimpleFileOptions::default();
        if with_meta {
            w.start_file("lfly-backup.json", opts).unwrap();
            w.write_all(br#"{"format":1}"#).unwrap();
        }
        w.start_file("files/favorites.json", opts).unwrap();
        w.write_all(br#"[{"id":"yt_a","title":"A","artist":"X","durationMs":1000,"futureField":7}]"#).unwrap();
        w.start_file("files/playlists.json", opts).unwrap();
        w.write_all(br#"[{"id":"p1","name":"Mix","tracks":[]}]"#).unwrap();
        w.start_file("shared_prefs/x.xml", opts).unwrap();
        w.write_all(b"<map/>").unwrap();
        w.finish().unwrap();
    }

    #[test]
    fn a_phone_backup_imports_and_unknown_fields_survive() {
        let tmp = std::env::temp_dir().join(format!("lfly-lib-{}", std::process::id()));
        std::fs::create_dir_all(&tmp).unwrap();
        let file = tmp.join("b.lfly");
        backup(&file, true);
        let s = import_backup(&file, &tmp).unwrap();
        assert_eq!((s.favorites, s.playlists, s.history), (1, 1, 0));
        let lib = load(&tmp);
        assert_eq!(lib.favorites[0]["futureField"], 7);
        assert_eq!(lib.playlists[0]["name"], "Mix");
        assert!(lib.history.as_array().unwrap().is_empty());
        std::fs::remove_dir_all(&tmp).ok();
    }

    #[test]
    fn other_zips_are_refused_and_nothing_is_written() {
        let tmp = std::env::temp_dir().join(format!("lfly-lib-no-{}", std::process::id()));
        std::fs::create_dir_all(&tmp).unwrap();
        let file = tmp.join("b.zip");
        backup(&file, false);
        assert!(import_backup(&file, &tmp).is_err());
        assert!(!tmp.join(FAVORITES).exists());
        std::fs::remove_dir_all(&tmp).ok();
    }

    #[test]
    fn only_library_files_are_saved() {
        let tmp = std::env::temp_dir();
        assert!(save(&tmp, "../evil.json", &Value::Array(vec![])).is_err());
        assert!(save(&tmp, "settings.json", &Value::Array(vec![])).is_err());
    }

    #[test]
    fn export_backup_round_trips_including_playlist_mixes() {
        let src = std::env::temp_dir().join(format!("lfly-lib-exp-src-{}", std::process::id()));
        let dst = std::env::temp_dir().join(format!("lfly-lib-exp-dst-{}", std::process::id()));
        std::fs::create_dir_all(&src).unwrap();
        std::fs::create_dir_all(&dst).unwrap();
        save(&src, FAVORITES, &serde_json::json!([{"id":"yt_1","title":"Song","artist":"Art"}])).unwrap();
        save(&src, PLAYLISTS, &serde_json::json!([{"id":"p1","name":"Mix","tracks":[]}])).unwrap();
        save(&src, HISTORY, &serde_json::json!([])).unwrap();
        std::fs::write(crate::playlist_mix::path(&src), br#"{"p1":{"enabled":true,"transitions":{}}}"#).unwrap();
        let archive = src.join("out.lfly");
        let exp = export_backup(&archive, &src, "0.3.0").unwrap();
        assert_eq!((exp.favorites, exp.playlists, exp.history, exp.files), (1, 1, 0, 4));
        let imp = import_backup(&archive, &dst).unwrap();
        assert_eq!((imp.favorites, imp.playlists, imp.history), (1, 1, 0));
        let restored_mix = std::fs::read_to_string(crate::playlist_mix::path(&dst)).unwrap();
        assert!(restored_mix.contains("\"enabled\":true"));
        std::fs::remove_dir_all(&src).ok();
        std::fs::remove_dir_all(&dst).ok();
    }
}
