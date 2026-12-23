//! What the player does while a song's stream is still being looked up: the engine has the song
//! before by then. Silent: ALSA is pointed at its null device. No network: the songs are files.
#![cfg(target_os = "linux")]

use std::path::PathBuf;
use std::sync::{Arc, Condvar, Mutex, OnceLock};
use std::time::{Duration, Instant};

use lfly_connect::protocol::{self, TrackRef};
use lfly_core::player::{LocalPlayer, PlayerHost};

#[derive(Default)]
struct Window {
    /// The song "slow" is found only once this is set.
    open: Mutex<bool>,
    opened: Condvar,
    asked: Mutex<Vec<String>>,
}

impl Window {
    fn release(&self) {
        *self.open.lock().unwrap() = true;
        self.opened.notify_all();
    }
    fn asked(&self, id: &str) -> bool {
        self.asked.lock().unwrap().iter().any(|i| i == id)
    }
}

impl PlayerHost for Window {
    fn state(&self, _state: &protocol::State, _received_at: i64) {}
    fn position(&self, _position_ms: i64, _received_at: i64) {}
    fn notice(&self, _text: &str) {}
    fn downloaded(&self, id: &str) -> Option<PathBuf> {
        self.asked.lock().unwrap().push(id.to_string());
        if id == "slow" {
            let mut open = self.open.lock().unwrap();
            while !*open {
                open = self.opened.wait(open).unwrap();
            }
        }
        // Three seconds each, one file per song: the same one would be taken for the same song.
        let file = if id == "slow" { "sine.m4a" } else { "sine.webm" };
        Some(PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../lfly-audio/tests/fixtures").join(file))
    }
    fn autoplay(&self) -> bool {
        false
    }
}

fn wait(what: &str, until: impl Fn() -> bool) {
    let start = Instant::now();
    while !until() {
        assert!(start.elapsed() < Duration::from_secs(8), "never: {what}");
        std::thread::sleep(Duration::from_millis(10));
    }
}

/// The null device for the whole program, before any player looks for one.
fn silent() -> &'static PathBuf {
    static DIR: OnceLock<PathBuf> = OnceLock::new();
    DIR.get_or_init(|| {
        let dir = std::env::temp_dir().join(format!("lfly-core-test-loading-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let conf = dir.join("asound.conf");
        std::fs::write(&conf, "pcm.!default { type null }\nctl.!default { type null }\n").unwrap();
        std::env::set_var("ALSA_CONFIG_PATH", &conf);
        std::env::set_var("LFLY_MUTE", "1");
        for v in ["LFLY_CONFIG_DIR", "LFLY_DATA_DIR", "LFLY_CACHE_DIR"] {
            std::env::set_var(v, &dir);
        }
        dir
    })
}

fn player(name: &str) -> (Arc<LocalPlayer>, Arc<Window>, tokio::runtime::Runtime) {
    let dir = silent().join(name);
    let rt = tokio::runtime::Runtime::new().unwrap();
    let window = Arc::new(Window::default());
    let player = LocalPlayer::new(window.clone(), rt.handle().clone(), lfly_yt::YtMusic::new().unwrap(), "me".into(), dir).unwrap();
    (player, window, rt)
}

fn songs(ids: &[&str]) -> Vec<TrackRef> {
    ids.iter().map(|id| serde_json::from_value(serde_json::json!({ "id": id, "title": id, "durationMs": 3000 })).unwrap()).collect()
}

/// The seek of a song being looked up is its own: the one before is left alone, and it starts there.
#[test]
fn a_seek_waits_for_the_song_it_was_made_on() {
    let (player, window, _rt) = player("seek");
    player.play_queue(songs(&["first"]), 0, 1_500, false);
    wait("the first song", || !player.settling());
    assert_eq!(player.state().position_ms, 1_500);

    player.play_queue(songs(&["slow"]), 0, 0, false);
    wait("the slow song asked for", || window.asked("slow"));
    assert_eq!(player.state().position_ms, 0, "the place of the song before");
    assert!(player.settling());
    player.run(protocol::CMD_SEEK, 2_000);
    // Longer than a seek is waited for: from here on it is the engine's word.
    std::thread::sleep(Duration::from_millis(3_200));
    assert_eq!(player.state().position_ms, 2_000);

    window.release();
    wait("the slow song", || !player.settling());
    std::thread::sleep(Duration::from_millis(3_200));
    let at = player.state().position_ms;
    assert!((1_900..2_100).contains(&at), "started at {at} ms");
}

/// The null device plays a song in no time: it ends, and a Jam's guest waits there for the host.
#[test]
fn a_guest_does_not_go_on_by_itself() {
    let (player, window, _rt) = player("guest");
    window.release();
    player.set_guest(true);
    player.play_queue(songs(&["first", "slow"]), 0, 0, true);
    wait("the next song's address", || window.asked("slow"));
    std::thread::sleep(Duration::from_millis(1_500));
    assert_eq!(player.state().index, 0);
    player.set_guest(false);
    wait("the next song", || player.state().index == 1);
}
