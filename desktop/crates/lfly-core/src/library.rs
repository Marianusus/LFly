//! The listener's library on this computer, in the phone's own file format (Gson's JSON of
//! `List<Track>` and `List<Playlist>`), so a phone backup (.lfly) imports as it is.
//!
//! Tracks stay JSON values here: fields this version does not know (a newer phone's) survive.
//!
//! The window, the sync with the phones and the one with Google Drive all change these files: each
//! reads, changes and writes them in one go ([edit], [edit_all]), so none writes over another.

use std::io::{ErrorKind, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};
use std::time::SystemTime;

use serde::Serialize;
use serde_json::Value;

pub const FAVORITES: &str = "favorites.json";
pub const PLAYLISTS: &str = "playlists.json";
pub const HISTORY: &str = "history.json";
const FILES: [&str; 3] = [FAVORITES, PLAYLISTS, HISTORY];
/// Which library the folder holds ([id]).
const ID: &str = "library-id";
/// How the id of a library starts that was here before LFly gave them one.
pub const FOUND: &str = "found-";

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

/// Held from the reading of a list to the writing of its change.
static LOCK: Mutex<()> = Mutex::new(());

fn exclusive() -> MutexGuard<'static, ()> {
    LOCK.lock().unwrap_or_else(|e| e.into_inner())
}

/// Which library `dir` holds: a word of its own, a new one whenever the library starts over (first
/// start, a backup put in its place, a list lost). What was agreed with the other devices about
/// another library no longer counts, so the next sync joins the two instead of taking what is
/// missing here for deleted.
fn id(dir: &Path) -> String {
    match std::fs::read_to_string(dir.join(ID)) {
        Ok(id) if !id.is_empty() => id,
        _ => renew(dir, if FILES.iter().any(|f| dir.join(f).exists()) { FOUND } else { "" }),
    }
}

fn renew(dir: &Path, prefix: &str) -> String {
    let id = format!("{prefix}{}", uuid::Uuid::new_v4().simple());
    if let Err(e) = put(&dir.join(ID), id.as_bytes()) {
        log::warn!("{ID}: {e}");
    }
    id
}

/// Replaces a file, whole on disk before it takes the place of the one before.
fn put(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    let tmp = path.with_extension("tmp");
    let mut file = std::fs::File::create(&tmp)?;
    file.write_all(bytes)?;
    file.sync_all()?;
    drop(file);
    std::fs::rename(&tmp, path)
}

/// One list as saved; none was saved yet: empty. A list that does not read is not an empty one:
/// its copy takes its place, the damaged file is put aside and the library starts over ([id]).
fn read(dir: &Path, name: &str) -> Result<Vec<Value>, String> {
    let path = dir.join(name);
    let bytes = match std::fs::read(&path) {
        Ok(b) => b,
        Err(e) if e.kind() == ErrorKind::NotFound => return Ok(Vec::new()),
        Err(e) => return Err(format!("{name}: {e}")),
    };
    let damage = match serde_json::from_slice::<Vec<Value>>(&bytes) {
        Ok(list) => return Ok(list),
        Err(e) => e,
    };
    let copy: Option<Vec<Value>> = std::fs::read(path.with_extension("json.bak")).ok().and_then(|b| serde_json::from_slice(&b).ok());
    log::error!("{name} does not read ({damage}): {}", if copy.is_some() { "back to its last copy" } else { "starting over" });
    // First, or a stop halfway would leave a shorter library under the id of the whole one.
    renew(dir, "");
    std::fs::rename(&path, path.with_extension("json.damaged")).map_err(|e| format!("{name}: {e}"))?;
    let list = copy.unwrap_or_default();
    write(dir, name, &list)?;
    Ok(list)
}

/// Replaces one list; the one before stays as a copy.
fn write(dir: &Path, name: &str, list: &[Value]) -> Result<(), String> {
    let path = dir.join(name);
    let bytes = serde_json::to_vec(list).map_err(|e| e.to_string())?;
    let copy = if path.exists() { std::fs::copy(&path, path.with_extension("json.bak")).map(|_| ()) } else { Ok(()) };
    copy.and_then(|()| put(&path, &bytes)).map_err(|e| format!("{name}: {e}"))
}

/// The library as saved, to show it; a list that cannot be read is shown empty, never saved so.
pub fn load(dir: &Path) -> Library {
    let _one = exclusive();
    let list = |name| {
        Value::Array(read(dir, name).unwrap_or_else(|e| {
            log::warn!("{e}");
            Vec::new()
        }))
    };
    Library { favorites: list(FAVORITES), playlists: list(PLAYLISTS), history: list(HISTORY) }
}

/// Replaces one list; only the three library files, and only JSON arrays.
pub fn save(dir: &Path, name: &str, value: &Value) -> Result<(), String> {
    if !FILES.contains(&name) {
        return Err(format!("File sconosciuto: {name}"));
    }
    let list = value.as_array().ok_or_else(|| crate::lang::pick("Serve un elenco", "A list is needed", "Este nevoie de o listă"))?;
    let _one = exclusive();
    write(dir, name, list)
}

/// Changes one list: as it is on disk now, `change`d and saved. Returns what `change` returned and
/// the list; after an error nothing was written.
pub fn edit<R>(dir: &Path, name: &str, change: impl FnOnce(&mut Vec<Value>) -> R) -> Result<(R, Vec<Value>), String> {
    let _one = exclusive();
    let mut list = read(dir, name)?;
    let r = change(&mut list);
    write(dir, name, &list)?;
    Ok((r, list))
}

/// The three lists, with which library they are.
#[derive(Clone, Default, PartialEq)]
pub struct Lists {
    pub id: String,
    pub favorites: Vec<Value>,
    pub playlists: Vec<Value>,
    pub history: Vec<Value>,
}

fn read_all(dir: &Path) -> Result<Lists, String> {
    let (favorites, playlists, history) = (read(dir, FAVORITES)?, read(dir, PLAYLISTS)?, read(dir, HISTORY)?);
    // Last: reading a damaged list starts the library over.
    Ok(Lists { id: id(dir), favorites, playlists, history })
}

/// The library as saved, for a sync: an error rather than a list that looks empty.
pub fn lists(dir: &Path) -> Result<Lists, String> {
    let _one = exclusive();
    read_all(dir)
}

/// When the library files were last written: the same as before means that nothing changed.
pub type Stamp = [Option<(SystemTime, u64)>; 3];

/// Changes the whole library at once, as [edit]; only the lists that changed are written. Returns
/// what `change` returned, whether anything changed, and the [Stamp] of the files after it.
pub fn edit_all<R>(dir: &Path, change: impl FnOnce(&mut Lists) -> R) -> Result<(R, bool, Stamp), String> {
    let _one = exclusive();
    let before = read_all(dir)?;
    let mut after = before.clone();
    let r = change(&mut after);
    let mut changed = false;
    for (name, old, new) in [(FAVORITES, &before.favorites, &after.favorites), (PLAYLISTS, &before.playlists, &after.playlists), (HISTORY, &before.history, &after.history)] {
        if old != new {
            write(dir, name, new)?;
            changed = true;
        }
    }
    Ok((r, changed, stamp(dir)))
}

pub fn stamp(dir: &Path) -> Stamp {
    FILES.map(|f| std::fs::metadata(dir.join(f)).ok().and_then(|m| Some((m.modified().ok()?, m.len()))))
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
    let _one = exclusive();
    // Not the library the other devices know: what it lacks was not deleted.
    renew(dir, "");
    for (name, value) in &found {
        write(dir, name, value.as_array().map_or(&[], Vec::as_slice))?;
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

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("lfly-lib-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn songs(ids: &[&str]) -> Value {
        ids.iter().map(|id| serde_json::json!({ "id": id })).collect()
    }

    fn hearts(dir: &Path) -> Vec<String> {
        lists(dir).unwrap().favorites.iter().map(|t| t["id"].as_str().unwrap().to_string()).collect()
    }

    #[test]
    fn a_damaged_list_goes_back_to_its_copy_and_is_another_library() {
        let dir = folder("damaged");
        save(&dir, FAVORITES, &songs(&["a", "b"])).unwrap();
        save(&dir, FAVORITES, &songs(&["new", "a", "b"])).unwrap();
        let before = lists(&dir).unwrap().id;
        std::fs::write(dir.join(FAVORITES), b"[{\"id\":\"new\"},{\"i").unwrap();

        let after = lists(&dir).unwrap();
        assert_eq!(hearts(&dir), ["a", "b"], "the version before");
        // "new" was lost, not unliked: what was agreed with the phone no longer counts.
        assert_ne!(after.id, before);
        assert_eq!(lists(&dir).unwrap().id, after.id, "once");
        assert!(dir.join("favorites.json.damaged").exists(), "kept aside");
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn a_list_that_cannot_be_opened_is_an_error_not_an_empty_one() {
        let dir = folder("unopened");
        // A folder in its place: there, and not to be read.
        std::fs::create_dir(dir.join(FAVORITES)).unwrap();
        assert!(lists(&dir).is_err());
        assert!(edit(&dir, FAVORITES, |l| l.push(serde_json::json!({ "id": "x" }))).is_err());
        assert!(dir.join(FAVORITES).is_dir(), "nothing was written over it");
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn changes_made_at_the_same_time_are_all_kept() {
        let dir = folder("together");
        std::thread::scope(|scope| {
            for i in 0..8 {
                let dir = &dir;
                scope.spawn(move || {
                    for j in 0..10 {
                        edit(dir, FAVORITES, |l| l.insert(0, serde_json::json!({ "id": format!("{i}-{j}") }))).unwrap();
                        edit_all(dir, |l| l.playlists.push(serde_json::json!({ "id": format!("{i}-{j}") }))).unwrap();
                    }
                });
            }
        });
        let all = lists(&dir).unwrap();
        assert_eq!((all.favorites.len(), all.playlists.len()), (80, 80));
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn a_library_that_starts_over_is_another_one() {
        let dir = folder("which");
        let new = lists(&dir).unwrap().id;
        assert!(!new.is_empty() && !new.starts_with(FOUND));
        save(&dir, FAVORITES, &songs(&["a"])).unwrap();
        assert_eq!(lists(&dir).unwrap().id, new, "the same through its changes");
        // A backup takes its place.
        let file = dir.join("b.lfly");
        backup(&file, true);
        import_backup(&file, &dir).unwrap();
        let restored = lists(&dir).unwrap().id;
        assert_ne!(restored, new);
        // One from before LFly gave them an id: what was agreed about it still counts.
        std::fs::remove_file(dir.join(ID)).unwrap();
        let found = lists(&dir).unwrap().id;
        assert!(found.starts_with(FOUND));
        assert_eq!(lists(&dir).unwrap().id, found);
        // The folder was emptied.
        for f in FILES {
            let _ = std::fs::remove_file(dir.join(f));
        }
        std::fs::remove_file(dir.join(ID)).unwrap();
        assert!(!lists(&dir).unwrap().id.starts_with(FOUND));
        std::fs::remove_dir_all(&dir).ok();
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
