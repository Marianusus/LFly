//! In-app update checker and installer for LFly desktop (mirrors Android's `AppUpdates.kt`).
//!
//! Looks through LFly's GitHub releases for a newer `desktop-v<version>` that has the package this
//! LFly was installed from ([Package]), downloads it and puts it in place of this one, or opens it
//! where the system wants the listener to do that.

use std::cmp::Ordering;
use std::fs::File;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use regex::Regex;
use serde_json::Value;
use sha2::{Digest, Sha256};

use crate::lang::{no_answer, pick};

const RELEASES_URL: &str = "https://api.github.com/repos/Marianusus/LFly/releases?per_page=30";
const STORE_LAST_CHECK: &str = "updater-last-check";
pub const CHECK_EVERY_SECS: u64 = 5 * 60;
/// Failures in a row before a download gives up.
const ATTEMPTS: u32 = 5;

/// What this LFly was installed from, and so what it is updated with.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Package {
    WindowsSetup,
    LinuxAppImage,
    LinuxArchive,
    MacDmg,
}

impl Package {
    /// None: LFly publishes nothing that runs here.
    pub fn current() -> Option<Self> {
        if cfg!(all(target_os = "windows", target_arch = "x86_64")) {
            Some(Package::WindowsSetup)
        } else if cfg!(all(target_os = "macos", target_arch = "aarch64")) {
            Some(Package::MacDmg)
        } else if cfg!(all(target_os = "linux", target_arch = "x86_64")) {
            Some(if std::env::var_os("APPIMAGE").is_some() { Package::LinuxAppImage } else { Package::LinuxArchive })
        } else {
            None
        }
    }

    /// Its file's name ends so, after LFly's name. With the version in it: the classic app's
    /// workflow has put its own, older installers on a release too.
    fn ending(self, version: &str) -> String {
        match self {
            Package::WindowsSetup => format!("-{version}-windows-x64-setup.exe"),
            Package::LinuxAppImage => format!("-{version}-x86_64.AppImage"),
            Package::LinuxArchive => format!("-{version}-linux-x86_64.tar.gz"),
            Package::MacDmg => format!("-{version}-macos-arm64.dmg"),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AppUpdate {
    pub version: String,
    pub notes: String,
    pub package: Package,
    pub asset_url: String,
    pub asset_name: String,
    /// In bytes; 0: GitHub did not say.
    pub asset_size: u64,
    /// Of the file, in hex; empty: GitHub did not say.
    pub asset_sha256: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ApplyOutcome {
    /// This LFly was replaced: close it and, once it is closed, start this file.
    Restart(PathBuf),
    /// The installer is open and needs LFly closed.
    QuitNow,
    /// The package is here, for the listener to install.
    Opened(PathBuf),
}

fn now_secs() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs())
}

pub fn check_is_due() -> bool {
    let last = crate::store::get(STORE_LAST_CHECK).ok().flatten().and_then(|v| v.as_u64()).unwrap_or(0);
    is_due(last, now_secs())
}

/// A last check in the future: the clock was set back since.
fn is_due(last: u64, now: u64) -> bool {
    last > now || now - last >= CHECK_EVERY_SECS
}

pub fn mark_checked() {
    let _ = crate::store::set(STORE_LAST_CHECK, &Value::from(now_secs()));
}

/// `"0.3.0" > "0.2.1" > "0.2.0"`, numeric segment by segment (same rules as Android `AppUpdates.kt`).
pub fn compare_versions(a: &str, b: &str) -> Ordering {
    let parse = |s: &str| -> Vec<u64> { s.split(['.', '-']).filter_map(|p| p.parse::<u64>().ok()).collect() };
    let (x, y) = (parse(a), parse(b));
    let n = x.len().max(y.len());
    for i in 0..n {
        let ord = x.get(i).copied().unwrap_or(0).cmp(&y.get(i).copied().unwrap_or(0));
        if ord != Ordering::Equal {
            return ord;
        }
    }
    Ordering::Equal
}

/// The newest `desktop-v*` release after `current` that has `package`: one still without it (the
/// Mac's came days later once) is no update yet. Drafts and pre-releases are not offered.
pub fn pick_update(releases: &[Value], current: &str, package: Package) -> Option<AppUpdate> {
    let re = Regex::new(r"^desktop-v(\d+(?:\.\d+)*)$").ok()?;
    let text = |v: &Value, key: &str| v.get(key).and_then(Value::as_str).unwrap_or_default().to_string();
    releases
        .iter()
        .filter(|r| !["draft", "prerelease"].iter().any(|k| r.get(*k).and_then(Value::as_bool) == Some(true)))
        .filter_map(|r| {
            let version = re.captures(r.get("tag_name")?.as_str()?)?[1].to_string();
            if compare_versions(&version, current) != Ordering::Greater {
                return None;
            }
            let ending = package.ending(&version);
            let asset = r.get("assets")?.as_array()?.iter().find(|a| text(a, "name").ends_with(&ending))?;
            Some(AppUpdate {
                notes: text(r, "body").trim().to_string(),
                package,
                asset_url: asset.get("browser_download_url")?.as_str()?.to_string(),
                asset_name: text(asset, "name"),
                asset_size: asset.get("size").and_then(Value::as_u64).unwrap_or(0),
                asset_sha256: text(asset, "digest").strip_prefix("sha256:").unwrap_or_default().to_string(),
                version,
            })
        })
        .max_by(|a, b| compare_versions(&a.version, &b.version))
}

/// Checks GitHub Releases for a desktop update newer than [current].
pub async fn check(current: &str) -> Result<Option<AppUpdate>, String> {
    let Some(package) = Package::current() else { return Ok(None) };
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(30))
        .user_agent(format!("LFly-Desktop/{current}"))
        .build()
        .map_err(|e| e.to_string())?;
    let resp = client
        .get(RELEASES_URL)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("GitHub HTTP {}", resp.status().as_u16()));
    }
    let releases: Vec<Value> = resp.json().await.map_err(|e| e.to_string())?;
    Ok(pick_update(&releases, current, package))
}

fn updates_dir() -> Result<PathBuf, String> {
    let base = crate::cache_dir().or_else(crate::data_dir).ok_or("No cache directory")?;
    let dir = base.join("lfly").join("updates");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

/// Downloads the update asset into the local updates cache, reporting progress `0.0..=1.0`.
pub async fn download(update: &AppUpdate, on_progress: impl Fn(f32) + Send + Sync + 'static) -> Result<PathBuf, String> {
    let dir = updates_dir()?;
    let dest = dir.join(Path::new(&update.asset_name).file_name().unwrap_or("lfly-update".as_ref()));
    // Those of the updates before.
    for old in std::fs::read_dir(&dir).into_iter().flatten().flatten().map(|f| f.path()) {
        if old != dest && old != part_of(&dest) {
            let _ = if old.is_dir() { std::fs::remove_dir_all(&old) } else { std::fs::remove_file(&old) };
        }
    }
    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(15))
        // A connection that goes quiet would keep the download waiting for ever.
        .read_timeout(Duration::from_secs(30))
        .user_agent("LFly-Desktop")
        .build()
        .map_err(|e| e.to_string())?;
    fetch(&client, update, &dest, Duration::from_secs(2), &on_progress).await?;
    on_progress(1.0);
    Ok(dest)
}

fn part_of(dest: &Path) -> PathBuf {
    dest.with_extension("part")
}

fn size_of(path: &Path) -> u64 {
    std::fs::metadata(path).map_or(0, |m| m.len())
}

enum Failed {
    /// Asking again gives the same answer.
    ForGood(String),
    /// The connection, which may come back.
    ForNow(String),
}

/// A connection that drops goes on from the bytes already here (`.part`), now and at the next
/// attempt, instead of starting over.
async fn fetch(client: &reqwest::Client, update: &AppUpdate, dest: &Path, pause: Duration, on_progress: &(impl Fn(f32) + Send + Sync)) -> Result<(), String> {
    // Whole from an earlier attempt that was not installed.
    if dest.exists() && is_whole(dest, update) {
        return Ok(());
    }
    let part = part_of(dest);
    let (mut reached, mut failed) = (size_of(&part), 0);
    loop {
        let why = match fetch_rest(client, update, &part, on_progress).await {
            Ok(()) => return std::fs::rename(&part, dest).map_err(|e| e.to_string()),
            Err(Failed::ForGood(e)) => return Err(e),
            Err(Failed::ForNow(e)) => e,
        };
        // One that brought the download further is no failure, however often the connection drops.
        if size_of(&part) > reached {
            reached = size_of(&part);
            failed = 0;
        }
        failed += 1;
        if failed >= ATTEMPTS {
            return Err(why);
        }
        tokio::time::sleep(pause * failed).await;
    }
}

async fn fetch_rest(client: &reqwest::Client, update: &AppUpdate, part: &Path, on_progress: &(impl Fn(f32) + Send + Sync)) -> Result<(), Failed> {
    let dropped = |e: reqwest::Error| Failed::ForNow(no_answer(e));
    let disk = |e: std::io::Error| Failed::ForGood(format!("{}: {e}", pick("Non riesco a scrivere il file", "Can't write the file", "Nu pot scrie fișierul")));
    let have = size_of(part);
    let mut request = client.get(&update.asset_url);
    if have > 0 {
        request = request.header("Range", format!("bytes={have}-"));
    }
    let mut answer = request.send().await.map_err(dropped)?;
    let status = answer.status().as_u16();
    // 416: nothing after what is here, which is looked at below.
    if status != 416 {
        if !answer.status().is_success() {
            let why = no_answer(format_args!("Download HTTP {status}"));
            return Err(if (400..500).contains(&status) && ![408, 429].contains(&status) { Failed::ForGood(why) } else { Failed::ForNow(why) });
        }
        // A server that ignores the range sends everything again.
        let mut done = if status == 206 { have } else { 0 };
        let total = if update.asset_size > 0 { update.asset_size } else { done + answer.content_length().unwrap_or(0) };
        let mut file = File::options().create(true).write(true).append(done > 0).truncate(done == 0).open(part).map_err(disk)?;
        while let Some(bytes) = answer.chunk().await.map_err(dropped)? {
            file.write_all(&bytes).map_err(disk)?;
            done += bytes.len() as u64;
            if total > 0 {
                on_progress((done as f32 / total as f32).clamp(0.0, 1.0));
            }
        }
        file.sync_all().map_err(disk)?;
    }
    if is_whole(part, update) {
        return Ok(());
    }
    let why = no_answer("Incomplete download");
    if size_of(part) >= update.asset_size {
        // Not the file it should be, or its beginning was another's.
        let _ = std::fs::remove_file(part);
        if have == 0 {
            return Err(Failed::ForGood(why));
        }
    }
    Err(Failed::ForNow(why))
}

/// As GitHub describes the file, as far as it does.
fn is_whole(file: &Path, update: &AppUpdate) -> bool {
    (update.asset_size == 0 || size_of(file) == update.asset_size)
        && (update.asset_sha256.is_empty() || sha256(file).is_ok_and(|h| h.eq_ignore_ascii_case(&update.asset_sha256)))
}

fn sha256(file: &Path) -> std::io::Result<String> {
    let mut file = File::open(file)?;
    let mut hash = Sha256::new();
    let mut buf = vec![0; 1 << 16];
    loop {
        match file.read(&mut buf)? {
            0 => return Ok(hex::encode(hash.finalize())),
            n => hash.update(&buf[..n]),
        }
    }
}

/// Installs the downloaded package as its system does it.
pub fn apply(update: &AppUpdate, downloaded: &Path) -> Result<ApplyOutcome, String> {
    let start = |command: &mut Command| command.stdin(Stdio::null()).spawn().map_err(|e| e.to_string());
    match update.package {
        Package::WindowsSetup => {
            start(&mut Command::new(downloaded))?;
            Ok(ApplyOutcome::QuitNow)
        }
        Package::MacDmg => {
            start(Command::new("open").arg(downloaded))?;
            Ok(ApplyOutcome::Opened(downloaded.to_path_buf()))
        }
        Package::LinuxAppImage => {
            let me = std::env::var_os("APPIMAGE").map(PathBuf::from).unwrap_or_default();
            Ok(or_leave(replace_self(&me, downloaded, update.package), downloaded, dirs::download_dir()))
        }
        Package::LinuxArchive => {
            let me = std::env::current_exe().map_err(|e| e.to_string())?;
            Ok(or_leave(replace_self(&me, downloaded, update.package), downloaded, dirs::download_dir()))
        }
    }
}

/// Where LFly cannot replace itself (a folder only the administrator writes to), the package goes
/// where the listener finds it.
fn or_leave(replaced: Result<PathBuf, String>, downloaded: &Path, downloads: Option<PathBuf>) -> ApplyOutcome {
    let why = match replaced {
        Ok(me) => {
            let _ = std::fs::remove_file(downloaded);
            return ApplyOutcome::Restart(me);
        }
        Err(e) => e,
    };
    log::warn!("LFly cannot replace itself: {why}");
    let _ = make_executable(downloaded);
    let there = downloads.zip(downloaded.file_name()).map(|(dir, name)| dir.join(name));
    match there {
        Some(there) if std::fs::copy(downloaded, &there).is_ok() => {
            let _ = std::fs::remove_file(downloaded);
            ApplyOutcome::Opened(there)
        }
        _ => ApplyOutcome::Opened(downloaded.to_path_buf()),
    }
}

/// Returns `me`, now the new version.
fn replace_self(me: &Path, downloaded: &Path, package: Package) -> Result<PathBuf, String> {
    if !me.is_file() {
        return Err(format!("{} is not there", me.display()));
    }
    if package == Package::LinuxArchive {
        // `lfly` and `lfly-web`, the helper that shows the sign-in pages from next to it.
        let dir = downloaded.with_extension("d");
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let done = unpack(downloaded, &dir)
            .and_then(|()| replace(&me.with_file_name("lfly-web"), &dir.join("lfly-web")))
            .and_then(|()| replace(me, &dir.join("lfly")));
        let _ = std::fs::remove_dir_all(&dir);
        done?;
    } else {
        replace(me, downloaded)?;
    }
    Ok(me.to_path_buf())
}

fn unpack(archive: &Path, dir: &Path) -> Result<(), String> {
    let tar = Command::new("tar").arg("-xzf").arg(archive).arg("-C").arg(dir).stdin(Stdio::null()).status();
    match tar {
        Ok(status) if status.success() => Ok(()),
        Ok(status) => Err(format!("tar: {status}")),
        Err(e) => Err(format!("tar: {e}")),
    }
}

/// Puts `new` in the place of `old`; a program that runs from there goes on until it is closed.
fn replace(old: &Path, new: &Path) -> Result<(), String> {
    // Next to it first: a rename inside a folder is all or nothing.
    let staged = old.with_extension("new");
    let done = std::fs::copy(new, &staged)
        .and_then(|_| make_executable(&staged))
        .and_then(|()| File::open(&staged)?.sync_all())
        .and_then(|()| std::fs::rename(&staged, old));
    done.map_err(|e| {
        let _ = std::fs::remove_file(&staged);
        format!("{}: {e}", old.display())
    })
}

fn make_executable(_path: &Path) -> std::io::Result<()> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(_path, std::fs::Permissions::from_mode(0o755))?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn compares_versions_numerically() {
        assert_eq!(compare_versions("0.3.0", "0.2.0"), Ordering::Greater);
        assert_eq!(compare_versions("0.10.0", "0.2.9"), Ordering::Greater);
        assert_eq!(compare_versions("0.2.0.1", "0.2.0"), Ordering::Greater);
        assert_eq!(compare_versions("0.2.0", "0.2.0"), Ordering::Equal);
        assert_eq!(compare_versions("0.1.9", "0.2.0"), Ordering::Less);
    }

    #[test]
    fn a_check_is_due_after_a_while_and_when_the_clock_went_back() {
        assert!(is_due(0, 1_000_000));
        assert!(!is_due(1_000_000, 1_000_000 + CHECK_EVERY_SECS - 1));
        assert!(is_due(1_000_000, 1_000_000 + CHECK_EVERY_SECS));
        assert!(is_due(1_000_000, 900_000));
    }

    fn release(tag: &str, assets: &[&str]) -> Value {
        let assets: Vec<Value> = assets.iter().map(|n| json!({ "name": n, "browser_download_url": format!("https://x/{n}"), "size": 5000, "digest": "sha256:AB" })).collect();
        json!({ "tag_name": tag, "draft": false, "prerelease": false, "body": " News \n", "assets": assets })
    }

    #[test]
    fn picks_the_newest_desktop_release_with_the_package_this_lfly_came_from() {
        let whole = ["LFly-0.3.0-linux-x86_64.tar.gz", "LFly-0.3.0-macos-arm64.dmg", "LFly-0.3.0-windows-x64-setup.exe", "LFly-0.3.0-windows-x64.zip", "LFly-0.3.0-x86_64.AppImage"];
        let mut draft = release("desktop-v0.9.0", &["LFly-0.9.0-windows-x64-setup.exe"]);
        draft["draft"] = json!(true);
        let releases = [
            release("v1.10.2.7", &["LFly-v1.10.2.7-arm64.apk"]),
            draft,
            // The Mac's package is not there yet, and the classic app's workflow left its own.
            release("desktop-v0.3.1", &["LFly_0.1.1_x64-setup.exe", "LFly_0.1.1_amd64.AppImage", "LFly_0.1.1_universal.dmg", "LFly-0.3.1-windows-x64-setup.exe", "LFly-0.3.1-x86_64.AppImage"]),
            release("desktop-v0.3.0", &whole),
            release("desktop-v0.2.0", &["LFly-0.2.0-macos-arm64.dmg"]),
        ];
        let pick = |current: &str, package| pick_update(&releases, current, package).map(|u| u.asset_name);
        assert_eq!(pick("0.2.0", Package::WindowsSetup).unwrap(), "LFly-0.3.1-windows-x64-setup.exe");
        assert_eq!(pick("0.2.0", Package::LinuxAppImage).unwrap(), "LFly-0.3.1-x86_64.AppImage");
        assert_eq!(pick("0.2.0", Package::LinuxArchive).unwrap(), "LFly-0.3.0-linux-x86_64.tar.gz");
        assert_eq!(pick("0.2.0", Package::MacDmg).unwrap(), "LFly-0.3.0-macos-arm64.dmg");
        assert_eq!(pick("0.3.0", Package::MacDmg), None);
        assert_eq!(pick("0.3.1", Package::WindowsSetup), None);
        let update = pick_update(&releases, "0.3.0", Package::WindowsSetup).unwrap();
        assert_eq!((update.version.as_str(), update.notes.as_str(), update.asset_size, update.asset_sha256.as_str()), ("0.3.1", "News", 5000, "AB"));
        assert_eq!(update.asset_url, "https://x/LFly-0.3.1-windows-x64-setup.exe");
    }

    /// What the server does with one request.
    #[derive(Clone, Copy)]
    enum Reply {
        /// Sends what is asked for, but at most this many bytes, then hangs up.
        Hangs(usize),
        /// The same, then goes quiet.
        Stalls(usize),
        /// Everything, whatever part was asked for.
        IgnoresRange,
        Says(u16),
    }

    /// The server's address and, for each request, the byte it was asked to start from.
    fn serve(content: Vec<u8>, replies: Vec<Reply>) -> (String, std::sync::Arc<std::sync::Mutex<Vec<usize>>>) {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/LFly", listener.local_addr().unwrap());
        let asked = std::sync::Arc::new(std::sync::Mutex::new(Vec::new()));
        let seen = asked.clone();
        std::thread::spawn(move || {
            let mut quiet = Vec::new();
            for (mut s, reply) in listener.incoming().flatten().zip(replies) {
                let mut head = Vec::new();
                let mut byte = [0u8; 1];
                while !head.ends_with(b"\r\n\r\n") && s.read(&mut byte).unwrap_or(0) == 1 {
                    head.push(byte[0]);
                }
                let head = String::from_utf8_lossy(&head).to_lowercase();
                let from = head.lines().find_map(|l| l.strip_prefix("range: bytes=")?.strip_suffix('-')?.parse::<usize>().ok()).unwrap_or(0);
                seen.lock().unwrap().push(from);
                let (from, most) = match reply {
                    Reply::Hangs(n) | Reply::Stalls(n) => (from, n),
                    Reply::IgnoresRange => (0, usize::MAX),
                    Reply::Says(code) => {
                        let _ = write!(s, "HTTP/1.1 {code} X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                        continue;
                    }
                };
                if from > 0 && from >= content.len() {
                    let _ = write!(s, "HTTP/1.1 416 X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                    continue;
                }
                let rest = &content[from..];
                let _ = write!(s, "HTTP/1.1 {} X\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", if from > 0 { 206 } else { 200 }, rest.len());
                let _ = s.write_all(&rest[..rest.len().min(most)]);
                if let Reply::Stalls(_) = reply {
                    quiet.push(s);
                }
            }
        });
        (url, asked)
    }

    fn package_of(url: String, content: &[u8]) -> AppUpdate {
        AppUpdate {
            version: "0.4.0".into(),
            notes: String::new(),
            package: Package::LinuxAppImage,
            asset_url: url,
            asset_name: "LFly-0.4.0-x86_64.AppImage".into(),
            asset_size: content.len() as u64,
            asset_sha256: hex::encode(Sha256::digest(content)),
        }
    }

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("lfly-updater-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    async fn get(update: &AppUpdate, dest: &Path) -> Result<(), String> {
        let client = reqwest::Client::builder().no_proxy().read_timeout(Duration::from_millis(300)).build().unwrap();
        fetch(&client, update, dest, Duration::from_millis(1), &|_| {}).await
    }

    #[tokio::test]
    async fn a_download_goes_on_from_where_the_connection_dropped_or_went_quiet() {
        let dir = folder("resume");
        let dest = dir.join("LFly-0.4.0-x86_64.AppImage");
        let content: Vec<u8> = (0..200_000u32).map(|i| (i % 251) as u8).collect();
        let (url, asked) = serve(content.clone(), vec![Reply::Hangs(50_000), Reply::Says(503), Reply::Stalls(70_000), Reply::Hangs(usize::MAX)]);
        let update = package_of(url, &content);
        get(&update, &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        assert!(!part_of(&dest).exists());
        let asked = asked.lock().unwrap().clone();
        assert_eq!((asked[0], asked.len()), (0, 4));
        assert!(asked[1] > 0 && asked[2] == asked[1] && asked[3] > asked[2], "{asked:?}");
        // Whole already: nothing is asked for again.
        get(&update, &dest).await.unwrap();
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn what_is_not_the_published_file_is_never_installed() {
        let dir = folder("wrong");
        let dest = dir.join("LFly-0.4.0-x86_64.AppImage");
        let content = vec![7u8; 10_000];
        // Another file of the same size.
        let (url, _) = serve(vec![8u8; 10_000], vec![Reply::Hangs(usize::MAX)]);
        assert!(get(&package_of(url, &content), &dest).await.is_err());
        assert!(!dest.exists() && !part_of(&dest).exists());
        // The beginning of another file here: it starts over.
        std::fs::write(part_of(&dest), [9u8; 4_000]).unwrap();
        let (url, asked) = serve(content.clone(), vec![Reply::Hangs(usize::MAX), Reply::Hangs(usize::MAX)]);
        get(&package_of(url, &content), &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        assert_eq!(*asked.lock().unwrap(), [4_000, 0]);
        // A server that sends everything again, and one that has nothing after a whole file.
        std::fs::remove_file(&dest).unwrap();
        std::fs::write(part_of(&dest), &content[..4_000]).unwrap();
        let (url, _) = serve(content.clone(), vec![Reply::IgnoresRange]);
        get(&package_of(url, &content), &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        std::fs::rename(&dest, part_of(&dest)).unwrap();
        let (url, _) = serve(content.clone(), vec![Reply::Hangs(usize::MAX)]);
        get(&package_of(url, &content), &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        // Taken down: no point in asking again.
        std::fs::remove_file(&dest).unwrap();
        let (url, asked) = serve(content.clone(), vec![Reply::Says(404), Reply::Hangs(usize::MAX)]);
        assert!(get(&package_of(url, &content), &dest).await.is_err());
        assert_eq!(asked.lock().unwrap().len(), 1);
        std::fs::remove_dir_all(&dir).ok();
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn linux_replaces_this_lfly_or_leaves_the_package_in_the_downloads() {
        use std::os::unix::fs::PermissionsExt;
        let dir = folder("replace");
        let runs = |p: &Path| std::fs::metadata(p).unwrap().permissions().mode() & 0o111 == 0o111;
        let read = |p: &Path| std::fs::read_to_string(p).unwrap();
        let (home, cache, downloads) = (dir.join("home"), dir.join("cache"), dir.join("downloads"));
        for d in [&home, &cache, &downloads] {
            std::fs::create_dir_all(d).unwrap();
        }
        // The AppImage, whatever the listener calls it.
        let me = home.join("LFly.AppImage");
        std::fs::write(&me, "old").unwrap();
        let downloaded = cache.join("LFly-0.4.0-x86_64.AppImage");
        std::fs::write(&downloaded, "new").unwrap();
        let done = or_leave(replace_self(&me, &downloaded, Package::LinuxAppImage), &downloaded, Some(downloads.clone()));
        assert_eq!(done, ApplyOutcome::Restart(me.clone()));
        assert_eq!(read(&me), "new");
        assert!(runs(&me) && !downloaded.exists());
        // The .tar.gz: both programs, the second one new here.
        let me = home.join("lfly");
        std::fs::write(&me, "old").unwrap();
        let archive = cache.join("LFly-0.4.0-linux-x86_64.tar.gz");
        std::fs::write(cache.join("lfly"), "new lfly").unwrap();
        std::fs::write(cache.join("lfly-web"), "new web").unwrap();
        let packed = Command::new("tar").arg("-czf").arg(&archive).arg("-C").arg(&cache).args(["lfly", "lfly-web"]).status().unwrap();
        assert!(packed.success());
        let done = or_leave(replace_self(&me, &archive, Package::LinuxArchive), &archive, Some(downloads.clone()));
        assert_eq!(done, ApplyOutcome::Restart(me.clone()));
        assert_eq!((read(&me), read(&home.join("lfly-web"))), ("new lfly".into(), "new web".into()));
        assert!(runs(&me) && runs(&home.join("lfly-web")) && !archive.exists());
        assert_eq!(std::fs::read_dir(&home).unwrap().count(), 3);
        // Nothing to replace, or a file that is no archive: this LFly stays as it is.
        std::fs::write(&archive, "no archive").unwrap();
        for me in [me.clone(), home.join("gone")] {
            std::fs::write(&archive, "no archive").unwrap();
            let done = or_leave(replace_self(&me, &archive, Package::LinuxArchive), &archive, Some(downloads.clone()));
            assert_eq!(done, ApplyOutcome::Opened(downloads.join("LFly-0.4.0-linux-x86_64.tar.gz")));
        }
        assert_eq!(read(&me), "new lfly");
        std::fs::remove_dir_all(&dir).ok();
    }
}
