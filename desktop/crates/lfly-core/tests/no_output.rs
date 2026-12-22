//! What the player says while there is no output device: never "playing", the reason, and playing
//! again once a device is back. Silent: ALSA is pointed at a configuration of its own, first
//! without any device, then with its null one. No network: the song is a local file.
#![cfg(target_os = "linux")]

use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use lfly_connect::protocol::{self, State, TrackRef};
use lfly_core::player::{LocalPlayer, PlayerHost};

#[derive(Default)]
struct Window {
    states: Mutex<Vec<State>>,
    notices: Mutex<Vec<String>>,
}

impl PlayerHost for Window {
    fn state(&self, state: &State, _received_at: i64) {
        self.states.lock().unwrap().push(state.clone());
    }
    fn position(&self, _position_ms: i64, _received_at: i64) {}
    fn notice(&self, text: &str) {
        self.notices.lock().unwrap().push(text.to_string());
    }
    fn downloaded(&self, _id: &str) -> Option<PathBuf> {
        Some(PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../lfly-audio/tests/fixtures/sine.webm"))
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

#[test]
fn a_song_without_a_device_is_waiting_not_playing() {
    let dir = std::env::temp_dir().join(format!("lfly-core-test-no-output-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let conf = dir.join("asound.conf");
    std::fs::write(&conf, "").unwrap();
    // The only test of this program: nothing else reads the environment meanwhile.
    std::env::set_var("ALSA_CONFIG_PATH", &conf);
    std::env::set_var("LFLY_MUTE", "1");
    for v in ["LFLY_CONFIG_DIR", "LFLY_DATA_DIR", "LFLY_CACHE_DIR"] {
        std::env::set_var(v, &dir);
    }

    let rt = tokio::runtime::Runtime::new().unwrap();
    let window = Arc::new(Window::default());
    let player = LocalPlayer::new(window.clone(), rt.handle().clone(), lfly_yt::YtMusic::new().unwrap(), "me".into(), dir.join("audio")).unwrap();
    let track: TrackRef = serde_json::from_value(serde_json::json!({ "id": "song", "title": "Song", "durationMs": 3000 })).unwrap();
    let notices = || window.notices.lock().unwrap().len();

    player.play_queue(vec![track], 0, 0, true);
    wait("the message", || notices() == 1);
    let last = window.states.lock().unwrap().last().cloned().unwrap();
    assert!(last.active && !last.playing, "told as playing");
    assert!(!player.state().playing && player.waiting_for_output());
    // Moved to another device, it plays there.
    assert!(player.hand_over().unwrap().playing);

    // The play button shows "play": pressing it asks again, it does not give up.
    player.run(protocol::CMD_TOGGLE, 0);
    wait("the message again", || notices() == 2);
    assert!(player.waiting_for_output());

    // Paused by a phone or the media keys, it no longer waits.
    player.run(protocol::CMD_PAUSE, 0);
    assert!(!player.waiting_for_output() && !player.hand_over().unwrap().playing);
    player.run(protocol::CMD_PLAY, 0);
    wait("waiting again", || notices() == 3 && player.waiting_for_output());

    window.states.lock().unwrap().clear();
    std::fs::write(&conf, "pcm.!default { type null }\nctl.!default { type null }\n").unwrap();
    wait("playing once a device is back", || window.states.lock().unwrap().iter().any(|s| s.playing));
    assert!(!player.waiting_for_output());

    drop(player);
    let _ = std::fs::remove_dir_all(&dir);
}
