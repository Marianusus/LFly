//! With no output device a song waits for one, and starts by itself when it comes; one lost under
//! a song is told too. Silent: ALSA is pointed at a configuration of its own, first without any
//! device, then with its null one.
#![cfg(target_os = "linux")]

mod common;

use std::sync::atomic::Ordering;
use std::time::{Duration, Instant};

use common::{fixture, temp_dir, TestServer};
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
    assert!(player.no_output());

    std::fs::write(&conf, "pcm.!default { type null }\nctl.!default { type null }\n").unwrap();
    let events = seen(Duration::from_secs(5), |e| *e == PlayerEvent::Playing);
    assert_eq!(events.last(), Some(&PlayerEvent::Playing), "{events:?}");
    assert!(events.iter().any(|e| matches!(e, PlayerEvent::Position { ms } if (900..=1_100).contains(ms))), "{events:?}");
    assert!(!player.no_output());

    // The device goes away under a loaded song: told once, then again when one is back.
    player.load(Source::file(fixture("sine.webm")), 1_000, false);
    seen(Duration::from_secs(5), |e| *e == PlayerEvent::Paused);
    std::fs::write(&conf, "").unwrap();
    player.set_device(None);
    let events = seen(Duration::from_millis(2_500), |_| false);
    assert_eq!(events.iter().filter(|e| matches!(e, PlayerEvent::NoOutput { .. })).count(), 1, "{events:?}");
    assert!(player.no_output());
    std::fs::write(&conf, "pcm.!default { type null }\nctl.!default { type null }\n").unwrap();
    let events = seen(Duration::from_secs(5), |e| matches!(e, PlayerEvent::DeviceChanged { .. }));
    assert!(matches!(events.last(), Some(PlayerEvent::DeviceChanged { .. })), "{events:?}");
    assert!(!player.no_output());

    // None for a moment only (the system moves to another device): nothing is said.
    std::fs::write(&conf, "").unwrap();
    player.set_device(None);
    let events = seen(Duration::from_millis(300), |_| false);
    assert!(!events.iter().any(|e| matches!(e, PlayerEvent::NoOutput { .. })), "{events:?}");
    assert!(!player.no_output());
    std::fs::write(&conf, "pcm.!default { type null }\nctl.!default { type null }\n").unwrap();
    let events = seen(Duration::from_secs(5), |e| matches!(e, PlayerEvent::DeviceChanged { .. }));
    assert!(matches!(events.last(), Some(PlayerEvent::DeviceChanged { .. })), "{events:?}");
    assert!(!events.iter().any(|e| matches!(e, PlayerEvent::NoOutput { .. })), "{events:?}");

    // Paused while the song is still opening (a stream that keeps failing is tried again for a
    // while): it opens paused, and is never told as playing.
    let server = TestServer::serve(std::fs::read(fixture("sine.webm")).unwrap());
    server.cut_next.store(usize::MAX, Ordering::SeqCst);
    player.load(Source::http(server.url.clone(), "slow"), 0, true);
    seen(Duration::from_secs(5), |e| *e == PlayerEvent::Loading);
    std::thread::sleep(Duration::from_millis(100));
    player.pause();
    server.cut_next.store(0, Ordering::SeqCst);
    let events = seen(Duration::from_secs(8), |e| matches!(e, PlayerEvent::Position { .. }));
    assert!(matches!(events.last(), Some(PlayerEvent::Position { .. })), "{events:?}");
    let events = seen(Duration::from_millis(500), |_| false);
    assert_eq!(events, [PlayerEvent::Paused]);
    assert!(!player.is_playing());

    // A seek while it is opening moves where it starts, it does not lose the song.
    server.cut_next.store(usize::MAX, Ordering::SeqCst);
    player.load(Source::http(server.url.clone(), "slow-seek"), 0, true);
    seen(Duration::from_secs(5), |e| *e == PlayerEvent::Loading);
    std::thread::sleep(Duration::from_millis(100));
    player.seek(1_000);
    server.cut_next.store(0, Ordering::SeqCst);
    let events = seen(Duration::from_secs(8), |e| *e == PlayerEvent::Playing);
    assert_eq!(events.last(), Some(&PlayerEvent::Playing), "{events:?}");
    assert!(events.iter().any(|e| matches!(e, PlayerEvent::Position { ms } if (900..=1_100).contains(ms))), "{events:?}");
}
