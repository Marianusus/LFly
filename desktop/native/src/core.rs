//! What the window talks to: YouTube Music, the shared player (lfly-core, the same one the
//! Tauri app runs: queue, gapless preload of the next song, expired-URL retry) and a tokio
//! runtime for both.
//!
//! GPUI has its own executor; the network code (reqwest) needs tokio, so it runs here and the
//! window awaits the join handles (they work from any executor).

use std::sync::{Arc, OnceLock};

use lfly_connect::protocol::{State, TrackRef, CMD_VOLUME, CMD_VOLUME_STEP, EDIT_ADD, EDIT_NEXT};
use lfly_core::dj::session::{DjSession, DjState};
use lfly_core::player::{LocalPlayer, PlayerHost};
use lfly_yt::{AudioPreference, Track, YtMusic, YtMusicConfig};
use tokio::runtime::Runtime;
use tokio::sync::mpsc;

pub fn runtime() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("lfly-net")
            .enable_all()
            .build()
            .expect("tokio runtime")
    })
}

/// The player's reports, for the window.
#[derive(Debug)]
pub enum PlayerUpdate {
    State(Box<State>),
    Position { ms: i64 },
    Notice(String),
    /// Another device handed its music to this computer.
    Arrived,
    /// Where the coming change sits on the playing song.
    MixPoint(Option<lfly_core::player::MixPoint>),
}

/// The window's side of the shared player; the DJ hears every local state (bound once it exists).
struct NativeHost(mpsc::UnboundedSender<PlayerUpdate>, Arc<OnceLock<Arc<DjSession>>>);

/// Who answers a phone's library offer: the window installs sync.rs's (the examples, which
/// share this file, have none and decline).
pub static LIBRARY_ANSWER: OnceLock<fn(&str, serde_json::Value) -> Option<serde_json::Value>> = OnceLock::new();

impl PlayerHost for NativeHost {
    fn state(&self, state: &State, _received_at: i64) {
        if let Some(dj) = self.1.get() {
            dj.player_state(state);
        }
        let _ = self.0.send(PlayerUpdate::State(Box::new(state.clone())));
    }
    fn position(&self, position_ms: i64, received_at: i64) {
        if let Some(dj) = self.1.get() {
            dj.player_position(position_ms);
        }
        let _ = (received_at, self.0.send(PlayerUpdate::Position { ms: position_ms }));
    }
    fn notice(&self, text: &str) {
        let _ = self.0.send(PlayerUpdate::Notice(text.to_string()));
    }
    fn arrived(&self, _from_device_id: String) {
        // Another device's music now plays here: the DJ steps aside.
        if let Some(dj) = self.1.get() {
            dj.stop();
        }
        let _ = self.0.send(PlayerUpdate::Arrived);
    }
    fn mix_point(&self, point: Option<&lfly_core::player::MixPoint>) {
        let _ = self.0.send(PlayerUpdate::MixPoint(point.cloned()));
    }
    /// A downloaded song plays from its file.
    fn downloaded(&self, id: &str) -> Option<std::path::PathBuf> {
        lfly_core::downloads::file_for(id)
    }
    /// A phone of the account offers its library: sync.rs merges and answers (never in a test
    /// run, where it is not installed).
    fn library(&self, peer_id: &str, offered: serde_json::Value) -> Option<serde_json::Value> {
        LIBRARY_ANSWER.get().and_then(|answer| answer(peer_id, offered))
    }

    /// Settings → Riproduzione: play on with similar songs.
    fn autoplay(&self) -> bool {
        lfly_core::settings::autoplay()
    }
}

/// What the listener asks for while this computer follows a friend's Jam: it goes to who hosts it
/// (social.rs), and the player here does only what comes back.
#[derive(Debug)]
pub enum Wish {
    /// A `protocol::CMD_*` and its value.
    Command(String, i64),
    Play(TrackRef),
    /// These in the queue; true: right after the song playing.
    Add(Vec<TrackRef>, bool),
    /// Another change of the queue.
    Arrange,
}

pub struct Core {
    pub yt: YtMusic,
    pub player: Arc<LocalPlayer>,
    http: reqwest::Client,
    /// The device this computer controls on LFly Connect: play, commands and queue changes go
    /// to it instead of the local player.
    remote: std::sync::RwLock<Option<Remote>>,
    /// Who hosts the Jam this computer follows.
    jam_host: std::sync::RwLock<Option<mpsc::UnboundedSender<Wish>>>,
    /// The DJ (captions only for now), and its updates until the window takes them.
    pub dj: Arc<DjSession>,
    pub dj_updates: std::sync::Mutex<Option<mpsc::UnboundedReceiver<DjState>>>,
}

#[derive(Clone)]
pub struct Remote {
    pub controller: Arc<lfly_connect::Controller>,
    /// This computer's id, as the other side sees where the music came from.
    pub me_id: String,
}

pub fn track_ref(t: &Track) -> Option<TrackRef> {
    serde_json::from_value(serde_json::to_value(t).ok()?).ok()
}

/// The player's track as the pages want it (lyrics, radio): the same fields, by serde.
pub fn track_of(r: &TrackRef) -> Option<Track> {
    serde_json::from_value(serde_json::to_value(r).ok()?).ok()
}

/// Maps the app's active UI language to YouTube Music's `(hl, gl)` locale.
pub fn apply_yt_locale(yt: &YtMusic) {
    let (hl, gl) = match lfly_core::lang::get() {
        Some("en") => ("en", "US"),
        Some("ro") => ("ro", "RO"),
        _ => ("it", "IT"),
    };
    yt.set_locale(hl, gl);
}

impl Core {
    pub fn new() -> anyhow::Result<(Arc<Self>, mpsc::UnboundedReceiver<PlayerUpdate>)> {
        let yt = YtMusic::with_config(YtMusicConfig { preference: AudioPreference::AacFirst, ..Default::default() })
            .map_err(|e| anyhow::anyhow!("{e}"))?;
        apply_yt_locale(&yt);
        // The YouTube Music account the Tauri app signed in (personal Home, playlists, likes).
        // Not in test runs: what they play must not land in the listener's YouTube history
        // (LFLY_ACCOUNT_TEST=1 lends it to a run that plays nothing).
        let test_run = std::env::var_os("LFLY_MUTE").is_some() || std::env::var_os("LFLY_AUTOPLAY").is_some();
        if !test_run || std::env::var_os("LFLY_ACCOUNT_TEST").is_some() {
            yt.set_account(lfly_core::account::load().account);
        }
        // Its own cache while the Tauri app lives next to it: two engines must not share one.
        let cache = lfly_core::cache_dir().ok_or_else(|| anyhow::anyhow!("no cache dir"))?.join("lfly").join("audio-native");
        // Settings → Riproduzione: the format and "play on", as saved (by either window).
        lfly_core::settings::load(&yt);
        let (tx, rx) = mpsc::unbounded_channel();
        let dj_slot = Arc::new(OnceLock::new());
        let player = LocalPlayer::new(
            Arc::new(NativeHost(tx, dj_slot.clone())),
            runtime().handle().clone(),
            yt.clone(),
            lfly_core::identity::me().id,
            cache,
        )
        .map_err(|e| anyhow::anyhow!("{e}"))?;
        // The saved sound (equalizer, crossfade, output), as the Tauri window applies it.
        lfly_core::settings::apply_audio(&player, &lfly_core::settings::audio());
        let http = reqwest::Client::builder().user_agent("Mozilla/5.0").build()?;
        let (dj_tx, dj_rx) = mpsc::unbounded_channel();
        let sink: lfly_core::dj::session::DjSink = Arc::new(move |state| {
            let _ = dj_tx.send(state);
        });
        // The window speaks Italian, so does the DJ.
        let dj = DjSession::spawn(runtime().handle(), Arc::downgrade(&player), yt.clone(), None, "it", sink);
        let _ = dj_slot.set(dj.clone());
        Ok((Arc::new(Self { yt, player, http, remote: Default::default(), jam_host: Default::default(), dj, dj_updates: std::sync::Mutex::new(Some(dj_rx)) }), rx))
    }

    #[allow(dead_code)] // examples/smoke.rs
    pub async fn search(self: Arc<Self>, query: String) -> Result<Vec<Track>, String> {
        runtime()
            .spawn(async move { self.yt.search_songs(&query, 50).await.map_err(|e| e.to_string()) })
            .await
            .map_err(|e| e.to_string())?
    }

    /// Plays [tracks] from [index]: the full stream is resolved by the shared player.
    pub fn play(&self, tracks: &[Track], index: usize) {
        self.play_refs(tracks.iter().filter_map(track_ref).collect(), index)
    }

    pub fn play_refs(&self, queue: Vec<TrackRef>, index: usize) {
        match self.remote() {
            Some(r) => {
                log::info!("play: {} tracks to the device this computer controls", queue.len());
                r.controller.send(lfly_connect::Message::Transfer(lfly_connect::Transfer {
                queue,
                index: index as i32,
                position_ms: 0,
                playing: true,
                from_device_id: r.me_id,
            }))
            }
            None if !queue.is_empty() && self.wished(|| Wish::Play(queue[index.min(queue.len() - 1)].clone())) => {}
            None => {
                // The listener chose something else: the DJ steps aside.
                self.dj.stop();
                self.player.play_queue(queue, index as i32, 0, true)
            }
        }
    }

    /// Follows the Jam of [host] from now on (None: no longer).
    pub fn follow_jam(&self, host: Option<mpsc::UnboundedSender<Wish>>) {
        let follows = host.is_some();
        *self.jam_host.write().unwrap_or_else(|e| e.into_inner()) = host;
        self.player.set_guest(follows);
    }

    /// Tells [wish] to who hosts the Jam this computer follows; false when it follows none.
    fn wished(&self, wish: impl FnOnce() -> Wish) -> bool {
        self.jam_host.read().unwrap_or_else(|e| e.into_inner()).as_ref().is_some_and(|host| host.send(wish()).is_ok())
    }

    /// Starts the DJ (not in a Jam, where the music is the host's).
    pub fn start_dj(&self) {
        if !self.wished(|| Wish::Arrange) {
            self.dj.start();
        }
    }

    pub fn set_remote(&self, remote: Option<Remote>) {
        *self.remote.write().unwrap_or_else(|e| e.into_inner()) = remote;
    }

    pub fn remote(&self) -> Option<Remote> {
        self.remote.read().unwrap_or_else(|e| e.into_inner()).clone()
    }

    /// A queue change (`protocol::EDIT_*`), here or on the device this computer controls.
    pub fn edit(&self, op: &str, tracks: Vec<TrackRef>, index: i32, to: i32) {
        match self.remote() {
            Some(r) => r.controller.send(lfly_connect::Message::QueueEdit { op: op.to_string(), tracks, index, to }),
            None if self.wished(|| match op {
                EDIT_ADD | EDIT_NEXT => Wish::Add(tracks.clone(), op == EDIT_NEXT),
                _ => Wish::Arrange,
            }) => {}
            None => self.player.edit_queue(op, tracks, index, to),
        }
    }

    /// The Home shelves (lfly_core::pages, as the Tauri window gets them).
    pub async fn home(self: Arc<Self>) -> Result<Vec<lfly_core::pages::Shelf>, String> {
        runtime().spawn(async move { lfly_core::pages::home(&self.yt).await }).await.map_err(|e| e.to_string())?
    }

    /// Album and playlist pages, for playing a card.
    pub async fn album_tracks(self: Arc<Self>, id: String) -> Result<Vec<Track>, String> {
        runtime().spawn(async move { lfly_core::pages::album(&self.yt, id).await.map(|a| a.tracks) }).await.map_err(|e| e.to_string())?
    }

    pub async fn playlist_tracks(self: Arc<Self>, id: String) -> Result<Vec<Track>, String> {
        runtime().spawn(async move { lfly_core::pages::playlist(&self.yt, id).await.map(|p| p.tracks) }).await.map_err(|e| e.to_string())?
    }

    /// One song, then its radio queued after it, as YouTube Music does (items.ts
    /// `playSongWithRadio`).
    pub fn play_with_radio(self: &Arc<Self>, track: Track) {
        self.play(std::slice::from_ref(&track), 0);
        // In a Jam the song was only asked for.
        let guest = |me: &Self| me.jam_host.read().unwrap_or_else(|e| e.into_inner()).is_some();
        if self.remote().is_none() && guest(self) {
            return;
        }
        let me = self.clone();
        let played_on = self.remote().map(|r| Arc::as_ptr(&r.controller) as usize);
        runtime().spawn(async move {
            if let Ok(radio) = lfly_core::pages::radio(&me.yt, track.clone()).await {
                let more: Vec<TrackRef> = radio.iter().filter(|t| t.id != track.id).take(40).filter_map(track_ref).collect();
                // Something else was started meanwhile, or the music went to another device: its
                // queue is not this song's.
                let there = me.remote().map(|r| Arc::as_ptr(&r.controller) as usize) == played_on
                    && (played_on.is_some() || (!guest(&me) && me.player.state().queue.iter().any(|t| t.id == track.id)));
                if there && !more.is_empty() {
                    me.edit(EDIT_ADD, more, -1, -1);
                }
            }
        });
    }

    /// The synced (or plain) lyrics of [track], from the providers lfly-yt tries in turn.
    pub async fn lyrics(self: Arc<Self>, track: Track) -> Result<Option<lfly_core::pages::Lyrics>, String> {
        runtime().spawn(async move { lfly_core::pages::lyrics(&self.yt, track).await }).await.map_err(|e| e.to_string())?
    }

    /// Lyrics of [track] strictly from one provider id (for the live source picker).
    pub async fn lyrics_from_source(self: Arc<Self>, track: Track, source_id: String) -> Result<Option<lfly_core::pages::Lyrics>, String> {
        runtime()
            .spawn(async move { lfly_core::pages::lyrics_from_source(&self.yt, track, source_id).await })
            .await
            .map_err(|e| e.to_string())?
    }

    /// Thumbs up (or nothing) on YouTube Music for a liked song; nothing when signed out.
    pub fn rate(self: &Arc<Self>, id: String, liked: Option<bool>) {
        let me = self.clone();
        runtime().spawn(async move {
            if let Err(e) = lfly_core::pages::rate(&me.yt, id, liked).await {
                log::warn!("rate: {e}");
            }
        });
    }

    pub fn remove_from_queue(&self, index: usize) {
        self.edit("remove", Vec::new(), index as i32, -1);
    }

    pub fn command(&self, action: &str, value: i64) {
        match self.remote() {
            Some(r) => r.controller.command(action, value),
            // The volume stays this computer's own.
            None if !matches!(action, CMD_VOLUME | CMD_VOLUME_STEP) && self.wished(|| Wish::Command(action.to_string(), value)) => {}
            None => self.player.run(action, value),
        }
    }

    pub async fn fetch(self: Arc<Self>, url: String) -> Option<Vec<u8>> {
        runtime()
            .spawn(async move {
                let r = self.http.get(&url).send().await.ok()?.error_for_status().ok()?;
                r.bytes().await.ok().map(|b| b.to_vec())
            })
            .await
            .ok()
            .flatten()
    }
}
