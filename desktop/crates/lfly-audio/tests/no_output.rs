//! With no output device a song waits for one, and starts by itself when it comes. Silent: ALSA is
//! pointed at a configuration of its own, first without any device, then with its null one.
#![cfg(target_os = "linux")]

mod common;

use std::time::{Duration, Instant};

use common::{fixture, temp_dir};
use lfly_audio::{Player, PlayerEvent, Source};

#[test]
fn a_song_waits_for_an_output_device() {
    let dir = temp_dir("no-output");
    let conf = dir.join("asound.conf");
    std::fs::write(&conf, "").unwrap();
    // The only test of this program: nothing else reads the environment meanwhile.
    std::env::set_var("ALSA_CONFIG_PATH", &conf);

    let player = Player::new(dir.join("cache"), 1 << 20).unwrap();
    let mut rx = player.subscribe();
    let mut seen = |max: Duration, until: fn(&PlayerEvent) -> bool| {
        let (start, mut events) = (Instant::now(), Vec::new());
        while start.elapsed() < max {
            match rx.try_recv() {
                Ok(e) => {
                    let stop = until(&e);
                    events.push(e);
                    if stop {
                        break;
                    }
                }
                Err(_) => std::thread::sleep(Duration::from_millis(10)),
            }
        }
        events
    };
    player.load(Source::file(fixture("sine.webm")), 1_000, true);
    // Said once, however many times it is tried, and never as a broken song.
    let events = seen(Duration::from_millis(2_500), |_| false);
    assert_eq!(events.iter().filter(|e| matches!(e, PlayerEvent::NoOutput { .. })).count(), 1, "{events:?}");
    assert!(!events.iter().any(|e| matches!(e, PlayerEvent::Error { .. } | PlayerEvent::Playing)), "{events:?}");

    std::fs::write(&conf, "pcm.!default { type null }\nctl.!default { type null }\n").unwrap();
    let events = seen(Duration::from_secs(5), |e| *e == PlayerEvent::Playing);
    assert_eq!(events.last(), Some(&PlayerEvent::Playing), "{events:?}");
    assert!(events.iter().any(|e| matches!(e, PlayerEvent::Position { ms } if (900..=1_100).contains(ms))), "{events:?}");
}
