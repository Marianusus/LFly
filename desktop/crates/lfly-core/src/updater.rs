//! In-app update checker and installer for LFly desktop (mirrors Android's `AppUpdates.kt`).
//!
//! Queries GitHub Releases (`Marianusus/LFly`) for tags matching `desktop-v<semver>`, picks the
//! asset for the current OS (Windows NSIS setup `.exe`, Linux `.AppImage` or raw `lfly` binary,
//! macOS `.dmg`), downloads it with progress reporting, and applies or opens it.

use std::cmp::Ordering;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::Value;

const RELEASES_URL: &str = "https://api.github.com/repos/Marianusus/LFly/releases?per_page=20";
const STORE_LAST_CHECK: &str = "updater-last-check";
pub const CHECK_EVERY_SECS: u64 = 5 * 60;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Platform {
    Windows,
    Linux { appimage: bool },
    MacOs,
}

impl Platform {
    pub fn current() -> Self {
        if cfg!(target_os = "windows") {
            Platform::Windows
        } else if cfg!(target_os = "macos") {
            Platform::MacOs
        } else {
            Platform::Linux { appimage: std::env::var_os("APPIMAGE").is_some() }
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum InstallKind {
    WindowsSetup,
    LinuxAppImage,
    LinuxBinary,
    MacDmg,
    ReleasePage,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AppUpdate {
    pub version: String,
    pub notes: String,
    pub asset_url: String,
    pub asset_name: String,
    pub asset_size: u64,
    pub page_url: String,
    pub install_kind: InstallKind,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ApplyOutcome {
    /// Installer or replaced binary has been launched; the current process should exit cleanly.
    QuitNow,
    /// Downloaded package was opened in the OS (e.g. macOS `.dmg` or standalone Linux AppImage).
    Opened(PathBuf),
}

fn now_secs() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs())
}

pub fn check_is_due() -> bool {
    let last = crate::store::get(STORE_LAST_CHECK).ok().flatten().and_then(|v| v.as_u64()).unwrap_or(0);
    now_secs().saturating_sub(last) >= CHECK_EVERY_SECS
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

fn find_asset(assets: &[Value], pred: fn(&str) -> bool, kind: InstallKind) -> Option<(String, String, u64, InstallKind)> {
    assets.iter().find_map(|a| {
        let name = a.get("name")?.as_str()?;
        if !pred(name) {
            return None;
        }
        let url = a.get("browser_download_url")?.as_str()?.to_string();
        let size = a.get("size").and_then(Value::as_u64).unwrap_or(0);
        Some((url, name.to_string(), size, kind))
    })
}

fn select_mac_dmg(assets: &[Value], prefer_arm64: bool) -> Option<(String, String, u64, InstallKind)> {
    if prefer_arm64 {
        if let Some(arm) = find_asset(
            assets,
            |n| {
                n.ends_with(".dmg") && {
                    let lower = n.to_ascii_lowercase();
                    lower.contains("arm64") || lower.contains("aarch64")
                }
            },
            InstallKind::MacDmg,
        ) {
            return Some(arm);
        }
    }
    find_asset(assets, |n| n.ends_with(".dmg"), InstallKind::MacDmg)
}

fn select_asset(assets: &[Value], platform: Platform) -> Option<(String, String, u64, InstallKind)> {
    match platform {
        Platform::Windows => find_asset(assets, |n| n.ends_with("-setup.exe"), InstallKind::WindowsSetup),
        Platform::Linux { appimage: true } => find_asset(assets, |n| n.ends_with(".AppImage"), InstallKind::LinuxAppImage),
        Platform::Linux { appimage: false } => find_asset(assets, |n| n == "lfly" || n.ends_with("-linux-x64"), InstallKind::LinuxBinary)
            .or_else(|| find_asset(assets, |n| n.ends_with(".AppImage"), InstallKind::LinuxAppImage)),
        Platform::MacOs => select_mac_dmg(assets, cfg!(all(target_os = "macos", target_arch = "aarch64"))),
    }
}

/// Picks the newest non-draft, non-prerelease `desktop-v*` release strictly newer than [current].
pub fn pick_update(releases: &[Value], current: &str, platform: Platform) -> Option<AppUpdate> {
    let re = Regex::new(r"^desktop-v(\d+(?:\.\d+)*)$").ok()?;
    let mut best: Option<AppUpdate> = None;
    for r in releases {
        if r.get("draft").and_then(Value::as_bool) == Some(true)
            || r.get("prerelease").and_then(Value::as_bool) == Some(true)
        {
            continue;
        }
        let Some(tag) = r.get("tag_name").and_then(Value::as_str) else { continue };
        let Some(caps) = re.captures(tag) else { continue };
        let version = caps[1].to_string();
        if compare_versions(&version, current) != Ordering::Greater {
            continue;
        }
        let assets = r.get("assets").and_then(Value::as_array).map(Vec::as_slice).unwrap_or(&[]);
        let page_url = r.get("html_url").and_then(Value::as_str).unwrap_or_default().to_string();
        let (asset_url, asset_name, asset_size, install_kind) = match select_asset(assets, platform) {
            Some(found) => found,
            None if !page_url.is_empty() => (page_url.clone(), String::new(), 0, InstallKind::ReleasePage),
            None => continue,
        };
        let candidate = AppUpdate {
            version,
            notes: r.get("body").and_then(Value::as_str).unwrap_or_default().trim().to_string(),
            asset_url,
            asset_name,
            asset_size,
            page_url,
            install_kind,
        };
        if best.as_ref().is_none_or(|b| compare_versions(&candidate.version, &b.version) == Ordering::Greater) {
            best = Some(candidate);
        }
    }
    best
}

/// Checks GitHub Releases for a desktop update newer than [current].
pub async fn check(current: &str) -> Result<Option<AppUpdate>, String> {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(15))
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
    Ok(pick_update(&releases, current, Platform::current()))
}

fn updates_dir() -> Result<PathBuf, String> {
    let base = crate::cache_dir().or_else(crate::data_dir).ok_or("No cache directory")?;
    let dir = base.join("lfly").join("updates");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

/// Downloads the update asset into the local updates cache, reporting progress `0.0..=1.0`.
pub async fn download(update: &AppUpdate, on_progress: impl Fn(f32) + Send + 'static) -> Result<PathBuf, String> {
    let dir = updates_dir()?;
    let file_name = if update.asset_name.is_empty() {
        format!("lfly-{}", update.version)
    } else {
        Path::new(&update.asset_name).file_name().and_then(|s| s.to_str()).unwrap_or("lfly-update").to_string()
    };
    let dest = dir.join(file_name);
    let part = dest.with_extension("part");

    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(15))
        .user_agent("LFly-Desktop")
        .build()
        .map_err(|e| e.to_string())?;
    let mut resp = client.get(&update.asset_url).send().await.map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("Download HTTP {}", resp.status().as_u16()));
    }
    let total = resp.content_length().unwrap_or(update.asset_size);
    let mut file = std::fs::File::create(&part).map_err(|e| e.to_string())?;
    let mut done: u64 = 0;
    while let Some(bytes) = resp.chunk().await.map_err(|e| e.to_string())? {
        file.write_all(&bytes).map_err(|e| e.to_string())?;
        done += bytes.len() as u64;
        if total > 0 {
            on_progress((done as f32 / total as f32).clamp(0.0, 1.0));
        }
    }
    file.flush().map_err(|e| e.to_string())?;
    drop(file);
    std::fs::rename(&part, &dest).map_err(|e| {
        let _ = std::fs::remove_file(&part);
        e.to_string()
    })?;
    on_progress(1.0);
    Ok(dest)
}

#[cfg(unix)]
fn make_executable(path: &Path) -> Result<(), String> {
    use std::os::unix::fs::PermissionsExt;
    std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o755)).map_err(|e| e.to_string())
}

#[cfg(unix)]
fn replace_and_relaunch(target: &Path, downloaded: &Path) -> Result<ApplyOutcome, String> {
    let staged = target.with_extension("new");
    std::fs::copy(downloaded, &staged).map_err(|e| e.to_string())?;
    make_executable(&staged)?;
    std::fs::rename(&staged, target).map_err(|e| {
        let _ = std::fs::remove_file(&staged);
        e.to_string()
    })?;
    let _ = std::fs::remove_file(downloaded);
    std::process::Command::new(target)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .spawn()
        .map_err(|e| e.to_string())?;
    Ok(ApplyOutcome::QuitNow)
}

/// Applies or launches the downloaded update package according to OS conventions.
pub fn apply(update: &AppUpdate, downloaded: &Path) -> Result<ApplyOutcome, String> {
    match update.install_kind {
        InstallKind::WindowsSetup => {
            std::process::Command::new(downloaded)
                .stdin(std::process::Stdio::null())
                .spawn()
                .map_err(|e| e.to_string())?;
            Ok(ApplyOutcome::QuitNow)
        }
        InstallKind::LinuxAppImage => {
            #[cfg(unix)]
            {
                if let Some(appimage) = std::env::var_os("APPIMAGE").map(PathBuf::from).filter(|p| p.exists()) {
                    return replace_and_relaunch(&appimage, downloaded);
                }
                make_executable(downloaded)?;
                let target = dirs::download_dir().map(|d| d.join(downloaded.file_name().unwrap_or_default())).unwrap_or_else(|| downloaded.to_path_buf());
                if target != downloaded {
                    let _ = std::fs::copy(downloaded, &target);
                    let _ = make_executable(&target);
                    return Ok(ApplyOutcome::Opened(target));
                }
                Ok(ApplyOutcome::Opened(downloaded.to_path_buf()))
            }
            #[cfg(not(unix))]
            Ok(ApplyOutcome::Opened(downloaded.to_path_buf()))
        }
        InstallKind::LinuxBinary => {
            #[cfg(unix)]
            {
                let exe = std::env::current_exe().map_err(|e| e.to_string())?;
                replace_and_relaunch(&exe, downloaded)
            }
            #[cfg(not(unix))]
            Ok(ApplyOutcome::Opened(downloaded.to_path_buf()))
        }
        InstallKind::MacDmg => {
            #[cfg(target_os = "macos")]
            {
                std::process::Command::new("open").arg(downloaded).spawn().map_err(|e| e.to_string())?;
            }
            Ok(ApplyOutcome::Opened(downloaded.to_path_buf()))
        }
        InstallKind::ReleasePage => Ok(ApplyOutcome::Opened(downloaded.to_path_buf())),
    }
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
    fn picks_only_desktop_tags_and_matches_platform_assets() {
        let releases = vec![
            // Mobile tag must be ignored
            json!({
                "tag_name": "v1.10.2.3",
                "draft": false,
                "prerelease": false,
                "html_url": "https://github.com/Marianusus/LFly/releases/tag/v1.10.2.3",
                "assets": [{ "name": "LFly-v1.10.2.3-arm64.apk", "browser_download_url": "https://x/a.apk", "size": 100 }]
            }),
            // Draft must be ignored
            json!({
                "tag_name": "desktop-v0.9.0",
                "draft": true,
                "prerelease": false,
                "html_url": "https://github.com/Marianusus/LFly/releases/tag/desktop-v0.9.0",
                "assets": [{ "name": "LFly-0.9.0-windows-x64-setup.exe", "browser_download_url": "https://x/d.exe", "size": 100 }]
            }),
            // Valid newer desktop release
            json!({
                "tag_name": "desktop-v0.3.0",
                "draft": false,
                "prerelease": false,
                "body": "Fix resize e traduzione testi",
                "html_url": "https://github.com/Marianusus/LFly/releases/tag/desktop-v0.3.0",
                "assets": [
                    // Not an installer: never picked.
                    { "name": "lfly.exe", "browser_download_url": "https://x/bare.exe", "size": 4000 },
                    { "name": "LFly-0.3.0-windows-x64-setup.exe", "browser_download_url": "https://x/win.exe", "size": 5000 },
                    { "name": "LFly-0.3.0-x86_64.AppImage", "browser_download_url": "https://x/linux.AppImage", "size": 6000 },
                    { "name": "LFly-0.3.0-macos-arm64.dmg", "browser_download_url": "https://x/mac.dmg", "size": 7000 }
                ]
            }),
        ];

        let win = pick_update(&releases, "0.2.0", Platform::Windows).unwrap();
        assert_eq!(win.version, "0.3.0");
        assert_eq!(win.install_kind, InstallKind::WindowsSetup);
        assert_eq!(win.asset_url, "https://x/win.exe");

        let appimage = pick_update(&releases, "0.2.0", Platform::Linux { appimage: true }).unwrap();
        assert_eq!(appimage.install_kind, InstallKind::LinuxAppImage);
        assert_eq!(appimage.asset_url, "https://x/linux.AppImage");

        let mac = pick_update(&releases, "0.2.0", Platform::MacOs).unwrap();
        assert_eq!(mac.install_kind, InstallKind::MacDmg);
        assert_eq!(mac.asset_url, "https://x/mac.dmg");

        assert!(pick_update(&releases, "0.3.0", Platform::Windows).is_none());
    }

    #[test]
    fn mac_dmg_prefers_arm64_when_requested() {
        let assets = vec![
            json!({ "name": "LFly-0.3.0-macos-x86_64.dmg", "browser_download_url": "https://x/intel.dmg", "size": 7000 }),
            json!({ "name": "LFly-0.3.0-macos-arm64.dmg", "browser_download_url": "https://x/arm.dmg", "size": 7100 }),
        ];
        let arm = select_mac_dmg(&assets, true).unwrap();
        assert_eq!(arm.1, "LFly-0.3.0-macos-arm64.dmg");
        let fallback = select_mac_dmg(&assets[..1], true).unwrap();
        assert_eq!(fallback.1, "LFly-0.3.0-macos-x86_64.dmg");
        let first = select_mac_dmg(&assets, false).unwrap();
        assert_eq!(first.1, "LFly-0.3.0-macos-x86_64.dmg");
    }
}
