//! Settings that change what the core does, kept in the store as "playback": playing on with
//! similar songs when the queue ends, and the audio format; the sound ("audio"); starting with the
//! session. Shared by both windows.

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};

use lfly_yt::{AudioPreference, YtMusic};
use serde::{Deserialize, Serialize};

use crate::store;

const KEY: &str = "playback";

/// Play on with songs like the last one when the queue ends.
static AUTOPLAY: AtomicBool = AtomicBool::new(true);

pub fn autoplay() -> bool {
    AUTOPLAY.load(Ordering::Relaxed)
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase", default)]
pub struct Playback {
    pub autoplay: bool,
    /// "aac" (plays everywhere) or "opus" (smaller for the same quality).
    pub format: String,
    /// Where songs play from first, the phone's names: "AUTO" (YouTube Music and Monochrome
    /// together), "YOUTUBE_MUSIC" or "MONOCHROME" (that one first, the other after).
    pub source: String,
}

impl Default for Playback {
    fn default() -> Self {
        Playback { autoplay: true, format: "aac".into(), source: "AUTO".into() }
    }
}

fn preference(format: &str) -> AudioPreference {
    if format == "opus" {
        AudioPreference::OpusFirst
    } else {
        AudioPreference::AacFirst
    }
}

pub fn playback() -> Playback {
    store::get(KEY).ok().flatten().and_then(|v| serde_json::from_value(v).ok()).unwrap_or_default()
}

/// At start: the saved playback settings into the core.
pub fn load(yt: &YtMusic) {
    let p = playback();
    AUTOPLAY.store(p.autoplay, Ordering::Relaxed);
    yt.set_preference(preference(&p.format));
    yt.set_playback_source(lfly_yt::PlaybackSource::from_name(&p.source));
}

pub fn set_playback(yt: &YtMusic, p: &Playback) -> Result<(), String> {
    AUTOPLAY.store(p.autoplay, Ordering::Relaxed);
    yt.set_preference(preference(&p.format));
    yt.set_playback_source(lfly_yt::PlaybackSource::from_name(&p.source));
    store::set(KEY, &serde_json::to_value(p).map_err(|e| e.to_string())?)
}

/// The local player's sound, kept as "audio" (audio.svelte.ts Saved): the equalizer (the phone's
/// bands and presets), the output device, the crossfade.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase", default)]
pub struct Audio {
    pub eq: lfly_audio::EqCurve,
    pub device: Option<String>,
    /// Seconds each song fades into the next (0: back to back, without gaps).
    pub crossfade: u32,
    /// Songs mixed on the beat (the phone's Automix), off at first, and its style ("AUTO",
    /// "FADE", "BASS_SWAP", "EQ_SWAP", "FILTER", "RISE").
    pub automix: bool,
    pub automix_style: String,
}

impl Default for Audio {
    fn default() -> Self {
        Audio { eq: lfly_audio::EqCurve::FLAT, device: None, crossfade: 0, automix: false, automix_style: "AUTO".into() }
    }
}

pub fn audio() -> Audio {
    store::get("audio").ok().flatten().and_then(|v| serde_json::from_value(v).ok()).unwrap_or_default()
}

pub fn set_audio(a: &Audio) -> Result<(), String> {
    store::set("audio", &serde_json::to_value(a).map_err(|e| e.to_string())?)
}

/// At start: the saved sound into the player.
pub fn apply_audio(player: &crate::player::LocalPlayer, a: &Audio) {
    player.set_equalizer(a.eq);
    player.set_crossfade(a.crossfade);
    player.set_automix(a.automix, lfly_mix::curves::MixStyle::from_key(&a.automix_style));
    if a.device.is_some() {
        player.set_device(a.device.clone());
    }
}


// --- starting with the session ------------------------------------------------------------

/// Whether LFly starts with the session.
pub fn autostart() -> bool {
    #[cfg(target_os = "windows")]
    {
        // Older versions left a .cmd in the Startup folder (a console at every login, and no
        // start at all with an accent in the path): moved to the registry.
        if let Some(old) = autostart_file().filter(|f| f.exists()) {
            if let Err(e) = set_autostart(true) {
                log::warn!("autostart not moved from {}: {e}", old.display());
                return true;
            }
        }
        run_key::exists()
    }
    #[cfg(not(target_os = "windows"))]
    autostart_file().is_some_and(|f| f.exists())
}

#[cfg(target_os = "linux")]
fn autostart_file() -> Option<PathBuf> {
    Some(crate::config_dir()?.join("autostart").join("lfly.desktop"))
}

#[cfg(target_os = "macos")]
fn autostart_file() -> Option<PathBuf> {
    Some(dirs::home_dir()?.join("Library/LaunchAgents/org.sonora.lfly.plist"))
}

#[cfg(target_os = "windows")]
fn autostart_file() -> Option<PathBuf> {
    // Where versions up to 0.3.0 put a .cmd; now the registry ([run_key]) starts LFly.
    Some(crate::data_dir()?.join("Microsoft/Windows/Start Menu/Programs/Startup/LFly.cmd"))
}

/// What the Run key starts: the program's path in quotes, as a NUL-terminated wide string.
#[cfg(any(target_os = "windows", test))]
fn run_command(exe: &str) -> Vec<u16> {
    format!("\"{exe}\"\0").encode_utf16().collect()
}

/// The user's Run key in the registry: what Windows starts at login. The uninstaller deletes the
/// same value.
#[cfg(target_os = "windows")]
mod run_key {
    use std::ffi::c_void;
    use std::ptr::null_mut;

    /// HKEY_CURRENT_USER (sign-extended, as winreg.h defines it).
    const HKCU: *mut c_void = 0x8000_0001_u32 as i32 as isize as *mut c_void;
    const REG_SZ: u32 = 1;
    const RRF_RT_REG_SZ: u32 = 2;
    const ERROR_FILE_NOT_FOUND: i32 = 2;

    #[link(name = "advapi32")]
    extern "system" {
        fn RegSetKeyValueW(key: *mut c_void, sub_key: *const u16, name: *const u16, kind: u32, data: *const c_void, bytes: u32) -> i32;
        fn RegGetValueW(key: *mut c_void, sub_key: *const u16, name: *const u16, flags: u32, kind: *mut u32, data: *mut c_void, bytes: *mut u32) -> i32;
        fn RegDeleteKeyValueW(key: *mut c_void, sub_key: *const u16, name: *const u16) -> i32;
    }

    fn wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain([0]).collect()
    }

    fn sub_key() -> Vec<u16> {
        wide(r"Software\Microsoft\Windows\CurrentVersion\Run")
    }

    fn check(status: i32) -> Result<(), String> {
        if status == 0 { Ok(()) } else { Err(std::io::Error::from_raw_os_error(status).to_string()) }
    }

    pub fn exists() -> bool {
        // SAFETY: NUL-terminated names that outlive the call; no buffer is asked to be filled.
        unsafe { RegGetValueW(HKCU, sub_key().as_ptr(), wide("LFly").as_ptr(), RRF_RT_REG_SZ, null_mut(), null_mut(), null_mut()) == 0 }
    }

    pub fn set(command: &[u16]) -> Result<(), String> {
        // SAFETY: NUL-terminated names, and a buffer of exactly the length given (in bytes).
        check(unsafe { RegSetKeyValueW(HKCU, sub_key().as_ptr(), wide("LFly").as_ptr(), REG_SZ, command.as_ptr().cast(), std::mem::size_of_val(command) as u32) })
    }

    pub fn remove() -> Result<(), String> {
        // SAFETY: NUL-terminated names that outlive the call.
        match unsafe { RegDeleteKeyValueW(HKCU, sub_key().as_ptr(), wide("LFly").as_ptr()) } {
            ERROR_FILE_NOT_FOUND => Ok(()),
            status => check(status),
        }
    }
}

#[cfg(any(target_os = "macos", test))]
fn xml_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            _ => out.push(c),
        }
    }
    out
}

/// Starts LFly with the session (or stops it); returns whether it now does.
pub fn set_autostart(on: bool) -> Result<bool, String> {
    let file = autostart_file().ok_or("Cartella di avvio non trovata")?;
    if !on {
        #[cfg(target_os = "windows")]
        run_key::remove()?;
        if file.exists() {
            std::fs::remove_file(&file).map_err(|e| e.to_string())?;
        }
        return Ok(false);
    }
    // An AppImage runs from a mount that is gone at the next login: its own path instead.
    let exe = std::env::var_os("APPIMAGE").map(PathBuf::from).map_or_else(std::env::current_exe, Ok).map_err(|e| e.to_string())?;
    let exe = exe.to_string_lossy();
    #[cfg(target_os = "linux")]
    let body = format!("[Desktop Entry]\nType=Application\nName=LFly\nExec=\"{exe}\"\nIcon=lfly-desktop\nX-GNOME-Autostart-enabled=true\nComment=LFly music player\n");
    #[cfg(target_os = "macos")]
    let body = {
        let exe = xml_escape(&exe);
        format!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n<plist version=\"1.0\"><dict><key>Label</key><string>org.sonora.lfly</string><key>ProgramArguments</key><array><string>{exe}</string></array><key>RunAtLoad</key><true/></dict></plist>\n"
        )
    };
    #[cfg(target_os = "windows")]
    {
        run_key::set(&run_command(&exe))?;
        // The .cmd of an older version would start LFly twice.
        if file.exists() {
            std::fs::remove_file(&file).map_err(|e| e.to_string())?;
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        std::fs::create_dir_all(file.parent().unwrap()).map_err(|e| e.to_string())?;
        std::fs::write(&file, body).map_err(|e| e.to_string())?;
    }
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_what_the_tauri_window_saves() {
        let v = serde_json::json!({ "crossfade": 4, "device": null, "eq": { "bandsDb": [1.5, 0, 0, 0, -2], "bassBoost": 300, "enabled": true } });
        let a: Audio = serde_json::from_value(v).unwrap();
        assert_eq!(a.crossfade, 4);
        assert!(a.eq.enabled);
        assert_eq!(a.eq.bands_db[0], 1.5);
        assert_eq!(a.eq.bass_boost, 300);
        let back = serde_json::to_value(&a).unwrap();
        assert_eq!(back["eq"]["bandsDb"][4], -2.0);
    }

    #[test]
    fn the_run_key_starts_a_quoted_path() {
        let w = run_command(r"C:\Users\Mariàn Ț\LFly 100%\lfly.exe");
        assert_eq!(w.last(), Some(&0));
        assert_eq!(String::from_utf16(&w[..w.len() - 1]).unwrap(), "\"C:\\Users\\Mariàn Ț\\LFly 100%\\lfly.exe\"");
    }

    #[test]
    fn xml_escapes_plist_paths() {
        assert_eq!(xml_escape("/Applications/A & B <1> \"2\" '3'/LFly"), "/Applications/A &amp; B &lt;1&gt; &quot;2&quot; &apos;3&apos;/LFly");
    }
}
