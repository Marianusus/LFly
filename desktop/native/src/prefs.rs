//! The window's own settings (Tauri: prefs.svelte.ts), under the same store key "prefs": the
//! lyrics, the page LFly opens on, motion, the listening history. Shared with the Tauri app.

use gpui_kit::*;
use serde_json::{json, Value};

const KEY: &str = "prefs";

#[derive(Clone, Debug, PartialEq)]
pub struct PrefsData {
    /// "s", "m" or "l".
    pub lyrics_size: String,
    pub lyrics_center: bool,
    /// Word by word when the source has the timings; off: whole lines.
    pub lyrics_words: bool,
    /// For line-synced lyrics without word timings: light words one by one (50 ms) instead of the whole line.
    pub lyrics_line_cascade: bool,
    pub lyrics_source: bool,
    /// Show inline lyrics translation (both synced and plain).
    pub lyrics_translate: bool,
    /// Target language code for lyrics translation ("it", "en", "ro", ...).
    pub lyrics_translate_lang: String,
    /// "home", "library", "liked" or "search".
    pub start_page: String,
    /// "system", "reduce" or "full".
    pub motion: String,
    pub pause_history: bool,
    /// Each downloaded song brings its lyrics (the phone's "Scarica anche i testi", off at first).
    pub download_lyrics: bool,
    /// The lyrics sources in the listener's order (ids of lfly_yt::lyrics::SOURCES; empty: the
    /// default order), those turned off, word by word put first, the PaxSenix key.
    pub lyrics_order: Vec<String>,
    pub lyrics_off: Vec<String>,
    pub lyrics_words_first: bool,
    pub paxsenix_key: String,
    /// The full player, as Spicy Lyrics' settings: the timeline under the cover (off: on it), the
    /// volume capsule on the cover, the cover's light moving behind.
    pub np_timeline_outside: bool,
    pub np_volume: bool,
    pub np_animated_bg: bool,
}

impl PrefsData {
    /// The lyrics' scale: { s: 0.82, m: 1, l: 1.22 }.
    pub fn lyrics_scale(&self) -> f32 {
        match self.lyrics_size.as_str() {
            "s" => 0.82,
            "l" => 1.22,
            _ => 1.,
        }
    }

    /// What the lyrics engine asks, and in which order (lfly_yt::lyrics::order).
    pub fn lyrics_sources(&self) -> lfly_yt::lyrics::LyricsPrefs {
        lfly_yt::lyrics::LyricsPrefs {
            order: self.lyrics_order.clone(),
            off: self.lyrics_off.clone(),
            words_first: self.lyrics_words_first,
            paxsenix_key: Some(self.paxsenix_key.trim().to_string()).filter(|k| !k.is_empty()),
        }
    }
}

pub struct Prefs {
    pub v: PrefsData,
}

struct PrefsGlobal(Entity<Prefs>);
impl Global for PrefsGlobal {}

fn read() -> PrefsData {
    let s = lfly_core::store::get(KEY).ok().flatten().unwrap_or(Value::Null);
    let text = |k: &str, d: &str, ok: &[&str]| s.get(k).and_then(Value::as_str).filter(|v| ok.contains(v)).unwrap_or(d).to_string();
    let flag = |k: &str, d: bool| s.get(k).and_then(Value::as_bool).unwrap_or(d);
    let list = |k: &str| s.get(k).and_then(Value::as_array).map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect()).unwrap_or_default();
    PrefsData {
        lyrics_size: text("lyricsSize", "m", &["s", "m", "l"]),
        lyrics_center: s.get("lyricsAlign").and_then(Value::as_str) == Some("center"),
        lyrics_words: flag("lyricsWords", true),
        lyrics_line_cascade: flag("lyricsLineCascade", false),
        lyrics_source: flag("lyricsSource", true),
        lyrics_translate: flag("lyricsTranslate", false),
        lyrics_translate_lang: s
            .get("lyricsTranslateLang")
            .and_then(Value::as_str)
            .filter(|v| lfly_core::translate::LANGUAGES.iter().any(|(c, _)| c == v))
            .unwrap_or("it")
            .to_string(),
        start_page: text("startPage", "home", &["home", "library", "liked", "search"]),
        motion: text("motion", "system", &["system", "reduce", "full"]),
        pause_history: flag("pauseHistory", false),
        download_lyrics: flag("downloadLyrics", false),
        lyrics_order: list("lyricsSourceOrder"),
        lyrics_off: list("lyricsSourcesOff"),
        lyrics_words_first: flag("lyricsWordsFirst", false),
        paxsenix_key: s.get("paxsenixKey").and_then(Value::as_str).unwrap_or_default().to_string(),
        np_timeline_outside: flag("npTimelineOutside", true),
        np_volume: flag("npVolumeSlider", true),
        np_animated_bg: flag("npAnimatedBg", true),
    }
}

impl Prefs {
    pub fn new(cx: &mut App) -> Entity<Self> {
        let e = cx.new(|_| Self { v: read() });
        cx.set_global(PrefsGlobal(e.clone()));
        // GPUI's own animations (with_animation: covers, placeholders) follow "Ridotte" too.
        cx.set_reduce_motion(Self::reduce_motion(cx));
        cx.observe(&e, |_, cx| {
            let reduce = Self::reduce_motion(cx);
            cx.set_reduce_motion(reduce);
        })
        .detach();
        // "Come il sistema": the desktop's own setting, read once off the main thread.
        cx.spawn(async move |cx| {
            let reduce = cx.background_executor().spawn(async { system_reduce() }).await;
            SYSTEM_REDUCE.store(reduce, std::sync::atomic::Ordering::Relaxed);
            if reduce {
                cx.update(|cx| {
                    let reduce = Self::reduce_motion(cx);
                    cx.set_reduce_motion(reduce);
                    cx.refresh_windows();
                });
            }
        })
        .detach();
        e
    }

    pub fn entity(cx: &App) -> Entity<Self> {
        cx.global::<PrefsGlobal>().0.clone()
    }

    /// Settings → Generale → Animazioni "Ridotte", or "Come il sistema" with the desktop's
    /// animations off (read on Linux: GNOME and KDE, and on Windows; on macOS it means full).
    pub fn reduce_motion(cx: &App) -> bool {
        cx.try_global::<PrefsGlobal>().is_some_and(|g| match g.0.read(cx).v.motion.as_str() {
            "reduce" => true,
            "system" => SYSTEM_REDUCE.load(std::sync::atomic::Ordering::Relaxed),
            _ => false,
        })
    }

    pub fn get(cx: &App) -> PrefsData {
        cx.global::<PrefsGlobal>().0.read(cx).v.clone()
    }

    /// Changes them and saves over what is stored (keys only Tauri knows stay).
    pub fn update(&mut self, f: impl FnOnce(&mut PrefsData), cx: &mut Context<Self>) {
        f(&mut self.v);
        let mut s = lfly_core::store::get(KEY).ok().flatten().filter(Value::is_object).unwrap_or_else(|| json!({}));
        let v = &self.v;
        for (k, x) in [
            ("lyricsSize", json!(v.lyrics_size)),
            ("lyricsAlign", json!(if v.lyrics_center { "center" } else { "left" })),
            ("lyricsWords", json!(v.lyrics_words)),
            ("lyricsLineCascade", json!(v.lyrics_line_cascade)),
            ("lyricsSource", json!(v.lyrics_source)),
            ("lyricsTranslate", json!(v.lyrics_translate)),
            ("lyricsTranslateLang", json!(v.lyrics_translate_lang)),
            ("startPage", json!(v.start_page)),
            ("motion", json!(v.motion)),
            ("pauseHistory", json!(v.pause_history)),
            ("downloadLyrics", json!(v.download_lyrics)),
            ("lyricsSourceOrder", json!(v.lyrics_order)),
            ("lyricsSourcesOff", json!(v.lyrics_off)),
            ("lyricsWordsFirst", json!(v.lyrics_words_first)),
            ("paxsenixKey", json!(v.paxsenix_key.trim())),
            ("npTimelineOutside", json!(v.np_timeline_outside)),
            ("npVolumeSlider", json!(v.np_volume)),
            ("npAnimatedBg", json!(v.np_animated_bg)),
        ] {
            s[k] = x;
        }
        if let Err(e) = lfly_core::store::set(KEY, &s) {
            log::warn!("{KEY}: {e}");
        }
        cx.notify();
    }
}

/// The desktop's "reduce animations", once read ([system_reduce]).
static SYSTEM_REDUCE: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Whether the desktop asks for no animations: KDE's animation speed at "instant"
/// (`kdeglobals` [KDE] AnimationDurationFactor=0), GNOME's enable-animations off, or Windows'
/// "Animation effects" off. Read-only.
fn system_reduce() -> bool {
    #[cfg(target_os = "linux")]
    {
        let config = std::env::var_os("XDG_CONFIG_HOME")
            .map(std::path::PathBuf::from)
            .or_else(|| std::env::var_os("HOME").map(|h| std::path::PathBuf::from(h).join(".config")));
        if config.and_then(|d| std::fs::read_to_string(d.join("kdeglobals")).ok()).is_some_and(|t| kde_instant(&t)) {
            return true;
        }
        if let Ok(out) = std::process::Command::new("gsettings").args(["get", "org.gnome.desktop.interface", "enable-animations"]).output() {
            if out.status.success() && String::from_utf8_lossy(&out.stdout).trim() == "false" {
                return true;
            }
        }
    }
    #[cfg(windows)]
    {
        #[link(name = "user32")]
        extern "system" {
            fn SystemParametersInfoW(action: u32, param: u32, out: *mut std::ffi::c_void, flags: u32) -> i32;
        }
        const SPI_GETCLIENTAREAANIMATION: u32 = 0x1042;
        let mut on = 1i32;
        // SAFETY: this query writes one BOOL (an i32) to the pointer.
        if unsafe { SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, (&raw mut on).cast(), 0) } != 0 && on == 0 {
            return true;
        }
    }
    false
}

/// `kdeglobals` with animations at "instant": [KDE] AnimationDurationFactor=0.
#[cfg_attr(not(target_os = "linux"), allow(dead_code))]
fn kde_instant(text: &str) -> bool {
    let mut in_kde = false;
    for line in text.lines().map(str::trim) {
        if line.starts_with('[') {
            in_kde = line == "[KDE]";
        } else if in_kde {
            if let Some(v) = line.strip_prefix("AnimationDurationFactor=") {
                return v.trim().parse::<f32>().is_ok_and(|f| f <= 0.);
            }
        }
    }
    false
}

#[cfg(test)]
mod motion_tests {
    #[test]
    fn kde_instant_animations_read_as_reduced() {
        assert!(super::kde_instant("[General]\nfoo=1\n[KDE]\nAnimationDurationFactor=0\n"));
        assert!(!super::kde_instant("[KDE]\nAnimationDurationFactor=0.5\n"));
        assert!(!super::kde_instant("[Other]\nAnimationDurationFactor=0\n"));
        assert!(!super::kde_instant(""));
    }
}
