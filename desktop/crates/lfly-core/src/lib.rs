//! LFly for computer without a window: the parts that do not care what draws the app.
//!
//! The Tauri app (`app/src-tauri`) and the GPUI app (`native/`) both run on this, so the
//! rewrite moves logic here a module at a time and the old window keeps working meanwhile.

pub mod account;
pub mod automix;
pub mod decks;
pub mod discord;
pub mod dj;
pub mod downloads;
pub mod drive;
pub mod identity;
pub mod install_ping;
pub mod library;
pub mod library_merge;
pub mod libsync;
pub mod lang;
pub mod lyrics_store;
pub mod media;
pub mod pages;
pub mod player;
pub mod playlist_mix;
pub mod queue;
mod remote_file;
pub mod settings;
pub mod social;
pub mod spotify;
pub mod spotify_account;
pub mod stems;
pub mod store;
pub mod translate;
pub mod updater;

fn env_dir(var: &str) -> Option<std::path::PathBuf> {
    std::env::var_os(var).filter(|v| !v.is_empty()).map(std::path::PathBuf::from)
}

/// Config directory (`LFLY_CONFIG_DIR` when non-empty, else `dirs::config_dir()`).
pub fn config_dir() -> Option<std::path::PathBuf> {
    env_dir("LFLY_CONFIG_DIR").or_else(dirs::config_dir)
}

/// Data directory (`LFLY_DATA_DIR` when non-empty, else `dirs::data_dir()`).
pub fn data_dir() -> Option<std::path::PathBuf> {
    env_dir("LFLY_DATA_DIR").or_else(dirs::data_dir)
}

/// Cache directory (`LFLY_CACHE_DIR` when non-empty, else `dirs::cache_dir()`).
pub fn cache_dir() -> Option<std::path::PathBuf> {
    env_dir("LFLY_CACHE_DIR").or_else(dirs::cache_dir)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn env_dir_ignores_missing_or_empty() {
        assert!(env_dir("LFLY_NONEXISTENT_TEST_DIR_12345").is_none());
        assert!(config_dir().is_some() || std::env::var_os("LFLY_CONFIG_DIR").is_none());
        assert!(data_dir().is_some() || std::env::var_os("LFLY_DATA_DIR").is_none());
        assert!(cache_dir().is_some() || std::env::var_os("LFLY_CACHE_DIR").is_none());
    }
}
