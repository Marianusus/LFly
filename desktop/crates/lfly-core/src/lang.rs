//! The language of the few messages the core writes itself and of the DJ's lines. Italian until a
//! window sets another (the Tauri app never does, so it stays as it was).

use std::sync::atomic::{AtomicU8, Ordering};

static LANG: AtomicU8 = AtomicU8::new(0);

/// "it", "en" or "ro"; anything else is Italian.
pub fn set(code: &str) {
    LANG.store(
        match code {
            "en" => 1,
            "ro" => 2,
            _ => 0,
        },
        Ordering::Relaxed,
    );
}

/// The language set by a window, if any.
pub fn get() -> Option<&'static str> {
    match LANG.load(Ordering::Relaxed) {
        1 => Some("en"),
        2 => Some("ro"),
        _ => None,
    }
}

/// The text in the current language.
pub fn pick(it: &'static str, en: &'static str, ro: &'static str) -> &'static str {
    match LANG.load(Ordering::Relaxed) {
        1 => en,
        2 => ro,
        _ => it,
    }
}

/// What to tell a person when a server did not do what was asked. What went wrong (addresses,
/// codes) goes to the log.
pub fn no_answer(error: impl std::fmt::Display) -> String {
    log::warn!("{error}");
    pick(
        "Non riuscito. Controlla la connessione e riprova.",
        "It didn't work. Check your connection and try again.",
        "Nu a reușit. Verifică conexiunea și încearcă din nou.",
    )
    .into()
}
