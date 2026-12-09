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
pub mod settings;
pub mod social;
pub mod spotify;
pub mod spotify_account;
pub mod stems;
pub mod store;
pub mod translate;
pub mod updater;
