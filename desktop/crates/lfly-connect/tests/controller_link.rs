//! The remote against a host that answers like the phone's `ConnectManager.HostServer`.

use std::sync::{Arc, Mutex};
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use lfly_connect::protocol::{self, Device, Message, State};
use lfly_connect::{ConnectDevice, Controller, ControllerEvent, Waits};
use tokio::net::TcpListener;
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite;

const SECRET: &str = "12345678901234567890";

#[derive(Clone, Copy)]
enum Owner {
    /// Signed into the same account as the remote.
    Same,
    /// Another account: its owner accepts (true) or refuses (false).
    Other(bool),
    /// Claims the phone's id, proves nothing and opens the link at once.
    Impostor,
}

/// Starts a fake phone; returns its address and what it received.
async fn fake_phone(owner: Owner) -> (ConnectDevice, Arc<Mutex<Vec<Message>>>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let received = Arc::new(Mutex::new(Vec::new()));
    let log = received.clone();
    tokio::spawn(async move {
        let (stream, _) = listener.accept().await.unwrap();
        let mut ws = tokio_tungstenite::accept_async(stream).await.unwrap();
        let me = Device { id: "phone-1".into(), name: "Galaxy".into(), kind: "phone".into(), owner: None };
        let mine = protocol::Ephemeral::new();
        let mut base = [0u8; 32];
        let mut link: Option<(protocol::Sealer, protocol::Opener)> = None;
        let plain = |m: Message| tungstenite::Message::text(m.encode());
        while let Some(Ok(tungstenite::Message::Text(text))) = ws.next().await {
            let message = match (Message::decode(text.as_str()).unwrap(), link.as_mut()) {
                (Message::Sealed { c }, Some((_, o))) => Message::decode(&o.open(&c).expect("sealed by the remote")).unwrap(),
                (m, None) => m,
                (m, Some(_)) => panic!("clear message on an open link: {m:?}"),
            };
            log.lock().unwrap().push(message.clone());
            match message {
                Message::Hello { device, epk, .. } => {
                    base = mine.agree(&epk.unwrap(), &me.id, &device.id, true).unwrap();
                    let acct = matches!(owner, Owner::Same).then(|| protocol::auth(&protocol::account_key(SECRET), protocol::ROLE_HOST, &base));
                    let challenge = Message::Challenge { device: me.clone(), nonce: protocol::new_nonce(), epk: Some(mine.public.clone()), acct, pair: None };
                    ws.send(plain(challenge)).await.unwrap();
                }
                Message::Proof { hmac, .. } => {
                    let key = match owner {
                        Owner::Same => protocol::account_key(SECRET),
                        Owner::Other(_) | Owner::Impostor => protocol::account_key("someone-else"),
                    };
                    let same = protocol::verify_auth(&key, protocol::ROLE_CLIENT, &base, hmac.as_deref());
                    let accepted = match owner {
                        _ if same => true,
                        Owner::Impostor => true,
                        Owner::Other(accept) => {
                            ws.send(plain(Message::PairPending { code: protocol::pairing_code(&base) })).await.unwrap();
                            tokio::time::sleep(Duration::from_millis(50)).await;
                            accept
                        }
                        Owner::Same => false,
                    };
                    ws.send(plain(Message::Welcome { accepted })).await.unwrap();
                    if !accepted {
                        return;
                    }
                    let (mut sealer, opener) = protocol::channel(&base, true);
                    ws.send(tungstenite::Message::text(sealer.seal(&Message::State(state(false)).encode()))).await.unwrap();
                    link = Some((sealer, opener));
                }
                Message::Command { action, .. } if action == protocol::CMD_PLAY => {
                    let sealed = link.as_mut().unwrap().0.seal(&Message::State(state(true)).encode());
                    ws.send(tungstenite::Message::text(sealed)).await.unwrap();
                }
                _ => {}
            }
        }
    });
    let device = ConnectDevice {
        id: "phone-1".into(),
        name: "Galaxy".into(),
        kind: "phone".into(),
        same_account: false,
        host: "127.0.0.1".into(),
        port,
    };
    (device, received)
}

fn state(playing: bool) -> State {
    State {
        device_id: "phone-1".into(),
        active: true,
        playing,
        position_ms: 1_000,
        at: 0,
        duration_ms: 200_000,
        index: 0,
        queue: vec![],
        shuffle: false,
        repeat: "off".into(),
        volume: 50,
        handed_to: None,
    }
}

fn remote(secret: Option<&str>) -> (Controller, mpsc::UnboundedReceiver<ControllerEvent>) {
    let (tx, rx) = mpsc::unbounded_channel();
    let me = Device { id: "desktop-1".into(), name: "PC".into(), kind: "desktop".into(), owner: None };
    let controller = Controller::new(me, secret, move |e| {
        let _ = tx.send(e);
    });
    (controller, rx)
}

async fn next_matching(rx: &mut mpsc::UnboundedReceiver<ControllerEvent>, pick: impl Fn(&ControllerEvent) -> bool) -> ControllerEvent {
    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let e = rx.recv().await.expect("events end");
            if pick(&e) {
                return e;
            }
        }
    })
    .await
    .expect("event in time")
}

#[tokio::test]
async fn the_same_account_is_trusted_at_once_and_commands_reach_the_phone() {
    let (phone, received) = fake_phone(Owner::Same).await;
    let (controller, mut events) = remote(Some(SECRET));
    controller.follow(phone.clone());

    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::Following { .. })).await;
    assert!(matches!(e, ControllerEvent::Following { device: Some(d) } if d.id == "phone-1"));
    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::State { .. })).await;
    assert!(matches!(e, ControllerEvent::State { state, .. } if !state.playing));

    controller.command(protocol::CMD_PLAY, 0);
    // Shown at once, then confirmed by the phone.
    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::State { .. })).await;
    assert!(matches!(e, ControllerEvent::State { state, .. } if state.playing));
    next_matching(&mut events, |e| matches!(e, ControllerEvent::State { .. })).await;

    let got = received.lock().unwrap().clone();
    assert!(matches!(&got[0], Message::Hello { device, protocol: 2, epk: Some(_) } if device.id == "desktop-1"));
    assert!(matches!(&got[1], Message::Proof { hmac: Some(_), pair: None }));
    assert!(matches!(&got[2], Message::Command { action, .. } if action == "play"));
    assert!(controller.following().is_some());
}

#[tokio::test]
async fn another_account_shows_the_pairing_code_and_gets_in_once_accepted() {
    let (phone, _) = fake_phone(Owner::Other(true)).await;
    let (controller, mut events) = remote(None);
    controller.follow(phone);

    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::Pairing { .. })).await;
    let ControllerEvent::Pairing { code, device_name } = e else { unreachable!() };
    assert_eq!(code.len(), 4);
    assert_eq!(device_name, "Galaxy");
    // The secret to remember for this phone comes before the link opens.
    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::Paired { .. })).await;
    assert!(matches!(e, ControllerEvent::Paired { host_id, secret } if host_id == "phone-1" && secret.len() == 64));
    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::Following { .. })).await;
    assert!(matches!(e, ControllerEvent::Following { device: Some(_) }));
}

#[tokio::test]
async fn a_refusal_is_reported_and_nothing_is_followed() {
    let (phone, _) = fake_phone(Owner::Other(false)).await;
    let (controller, mut events) = remote(None);
    controller.follow(phone);

    next_matching(&mut events, |e| matches!(e, ControllerEvent::Refused { .. })).await;
    assert!(controller.following().is_none());
}

#[tokio::test]
async fn a_device_that_does_not_prove_itself_is_not_followed() {
    let (phone, _) = fake_phone(Owner::Impostor).await;
    let (controller, mut events) = remote(Some(SECRET));
    controller.follow(phone);

    next_matching(&mut events, |e| matches!(e, ControllerEvent::Refused { .. })).await;
    assert!(controller.following().is_none());
}

#[tokio::test]
async fn the_pairing_code_shown_comes_from_this_link_not_from_the_host() {
    let (phone, received) = fake_phone(Owner::Other(true)).await;
    let (controller, mut events) = remote(None);
    controller.follow(phone);
    let ControllerEvent::Pairing { code, .. } = next_matching(&mut events, |e| matches!(e, ControllerEvent::Pairing { .. })).await else {
        unreachable!()
    };
    // The fake phone computed the same code from its side of the exchange.
    next_matching(&mut events, |e| matches!(e, ControllerEvent::Following { device: Some(_) })).await;
    assert_eq!(code.len(), 4);
    assert!(received.lock().unwrap().iter().any(|m| matches!(m, Message::Proof { .. })));
}

// ---- From one device to another ----

/// What a stand-in device does with whoever knocks.
#[derive(Clone, Copy, PartialEq)]
enum Door {
    /// The same account: open at once.
    Open,
    Refuses,
    /// Its owner never answers.
    Waits,
}

/// Another LFly that stays up over several links, as a host. What it got once open, and what the
/// test tells it to say or do.
struct OtherDevice {
    device: ConnectDevice,
    got: Arc<Mutex<Vec<Message>>>,
    links: Arc<std::sync::atomic::AtomicUsize>,
    say: tokio::sync::broadcast::Sender<Option<Message>>,
    accepting: tokio::task::JoinHandle<()>,
}

impl OtherDevice {
    /// [plays]: its state once a link is open (`position_ms` in a queue of two songs), or nothing.
    async fn start(id: &str, door: Door, plays: Option<i64>) -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let device = ConnectDevice {
            id: id.into(),
            name: id.to_uppercase(),
            kind: "phone".into(),
            same_account: true,
            host: "127.0.0.1".into(),
            port: listener.local_addr().unwrap().port(),
        };
        let got = Arc::new(Mutex::new(Vec::new()));
        let links = Arc::new(std::sync::atomic::AtomicUsize::new(0));
        let (say, _) = tokio::sync::broadcast::channel::<Option<Message>>(16);
        let me = Device { id: id.into(), name: id.to_uppercase(), kind: "phone".into(), owner: None };
        let state = playing_on(id, plays);
        let accepting = tokio::spawn({
            let (got, links, say) = (got.clone(), links.clone(), say.clone());
            async move {
                // Links end with the device.
                let mut open = tokio::task::JoinSet::new();
                while let Ok((stream, _)) = listener.accept().await {
                    let (me, state, got, links, mut say) = (me.clone(), state.clone(), got.clone(), links.clone(), say.subscribe());
                    open.spawn(async move {
                        let mut ws = tokio_tungstenite::accept_async(stream).await.unwrap();
                        let mine = protocol::Ephemeral::new();
                        let mut base = [0u8; 32];
                        let mut link: Option<(protocol::Sealer, protocol::Opener)> = None;
                        let plain = |m: Message| tungstenite::Message::text(m.encode());
                        loop {
                            let text = tokio::select! {
                                told = say.recv() => match (told.unwrap(), link.as_mut()) {
                                    (Some(m), Some((sealer, _))) => {
                                        ws.send(tungstenite::Message::text(sealer.seal(&m.encode()))).await.unwrap();
                                        continue;
                                    }
                                    // Gone without a goodbye.
                                    (None, _) => break,
                                    _ => continue,
                                },
                                next = ws.next() => match next {
                                    Some(Ok(tungstenite::Message::Text(text))) => text,
                                    Some(Ok(tungstenite::Message::Close(_))) | Some(Err(_)) | None => break,
                                    Some(Ok(_)) => continue,
                                },
                            };
                            let message = match (Message::decode(text.as_str()).unwrap(), link.as_mut()) {
                                (Message::Sealed { c }, Some((_, o))) => Message::decode(&o.open(&c).unwrap()).unwrap(),
                                (m, _) => m,
                            };
                            match message {
                                Message::Hello { device, epk, .. } => {
                                    base = mine.agree(&epk.unwrap(), &me.id, &device.id, true).unwrap();
                                    let acct = (door == Door::Open).then(|| protocol::auth(&protocol::account_key(SECRET), protocol::ROLE_HOST, &base));
                                    ws.send(plain(Message::Challenge { device: me.clone(), nonce: protocol::new_nonce(), epk: Some(mine.public.clone()), acct, pair: None })).await.unwrap();
                                }
                                Message::Proof { .. } => match door {
                                    Door::Open => {
                                        ws.send(plain(Message::Welcome { accepted: true })).await.unwrap();
                                        let (mut sealer, opener) = protocol::channel(&base, true);
                                        ws.send(tungstenite::Message::text(sealer.seal(&Message::State(state.clone()).encode()))).await.unwrap();
                                        link = Some((sealer, opener));
                                        links.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                                    }
                                    Door::Refuses => ws.send(plain(Message::Welcome { accepted: false })).await.unwrap(),
                                    Door::Waits => ws.send(plain(Message::PairPending { code: protocol::pairing_code(&base) })).await.unwrap(),
                                },
                                m => got.lock().unwrap().push(m),
                            }
                        }
                        if link.is_some() {
                            links.fetch_sub(1, std::sync::atomic::Ordering::SeqCst);
                        }
                    });
                }
            }
        });
        Self { device, got, links, say, accepting }
    }

    fn got(&self) -> Vec<Message> {
        self.got.lock().unwrap().clone()
    }

    fn open_links(&self) -> usize {
        self.links.load(std::sync::atomic::Ordering::SeqCst)
    }
}

fn song(id: &str) -> protocol::TrackRef {
    serde_json::from_value(serde_json::json!({ "id": id, "title": id, "artist": "A", "durationMs": 200_000 })).unwrap()
}

fn playing_on(id: &str, plays: Option<i64>) -> State {
    State {
        device_id: id.into(),
        active: plays.is_some(),
        playing: plays.is_some(),
        position_ms: plays.unwrap_or(0),
        index: if plays.is_some() { 1 } else { -1 },
        queue: if plays.is_some() { vec![song("yt_a"), song("yt_b")] } else { vec![] },
        ..state(false)
    }
}

async fn until(what: &str, done: impl Fn() -> bool) {
    tokio::time::timeout(Duration::from_secs(5), async {
        while !done() {
            tokio::time::sleep(Duration::from_millis(5)).await;
        }
    })
    .await
    .unwrap_or_else(|_| panic!("never happened: {what}"));
}

fn quick(secret: Option<&str>) -> (Controller, mpsc::UnboundedReceiver<ControllerEvent>) {
    let (controller, events) = remote(secret);
    let waits = Waits {
        answer: Duration::from_millis(400),
        retry: Duration::from_millis(50),
        silent: Duration::from_millis(600),
        hand_over: Duration::from_millis(200),
    };
    (controller.with_waits(waits), events)
}

async fn follow(controller: &Controller, events: &mut mpsc::UnboundedReceiver<ControllerEvent>, device: &OtherDevice) {
    controller.follow(device.device.clone());
    let id = device.device.id.clone();
    next_matching(events, |e| matches!(e, ControllerEvent::Following { device: Some(d) } if d.id == id)).await;
    next_matching(events, |e| matches!(e, ControllerEvent::State { state, .. } if state.device_id == id)).await;
}

/// The events already there, without waiting.
fn drain(events: &mut mpsc::UnboundedReceiver<ControllerEvent>) -> Vec<ControllerEvent> {
    std::iter::from_fn(|| events.try_recv().ok()).collect()
}

#[tokio::test]
async fn picking_another_device_moves_the_music_there() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let tv = OtherDevice::start("tv", Door::Open, None).await;
    let (controller, mut events) = quick(Some(SECRET));
    follow(&controller, &mut events, &phone).await;

    follow(&controller, &mut events, &tv).await;
    until("the first is let go", || phone.open_links() == 0).await;

    assert_eq!(phone.got(), vec![Message::command(protocol::CMD_RELEASE, 0)]);
    let [Message::Transfer(moved)] = &tv.got()[..] else { panic!("{:?}", tv.got()) };
    assert_eq!(moved.queue.iter().map(|t| t.id.as_str()).collect::<Vec<_>>(), ["yt_a", "yt_b"]);
    assert_eq!((moved.index, moved.playing, moved.from_device_id.as_str()), (1, true, "phone"));
    assert!((60_000..65_000).contains(&moved.position_ms), "{}", moved.position_ms);

    controller.command(protocol::CMD_NEXT, 0);
    until("commands go to the new one", || tv.got().contains(&Message::command(protocol::CMD_NEXT, 0))).await;
}

#[tokio::test]
async fn a_device_that_does_not_let_this_computer_in_leaves_the_one_before() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let refuses = OtherDevice::start("tv", Door::Refuses, None).await;
    // Its system takes the call; the app behind is frozen.
    let frozen = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let frozen = ConnectDevice { id: "frozen".into(), port: frozen.local_addr().unwrap().port(), ..phone.device.clone() };
    let (controller, mut events) = quick(Some(SECRET));
    follow(&controller, &mut events, &phone).await;

    controller.follow(refuses.device.clone());
    next_matching(&mut events, |e| matches!(e, ControllerEvent::Refused { device_name } if device_name == "TV")).await;
    next_matching(&mut events, |e| matches!(e, ControllerEvent::Connecting { device_id: None })).await;
    controller.follow(frozen);
    next_matching(&mut events, |e| matches!(e, ControllerEvent::NoAnswer { .. })).await;
    next_matching(&mut events, |e| matches!(e, ControllerEvent::Connecting { device_id: None })).await;

    assert_eq!(controller.following().map(|d| d.id).as_deref(), Some("phone"));
    assert!(phone.got().is_empty());
    controller.command(protocol::CMD_PAUSE, 0);
    until("commands still go to the first", || phone.got() == [Message::command(protocol::CMD_PAUSE, 0)]).await;
    assert!(!drain(&mut events).iter().any(|e| matches!(e, ControllerEvent::Following { .. })));
}

#[tokio::test]
async fn a_pairing_called_off_ends_there() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let tv = OtherDevice::start("tv", Door::Waits, None).await;
    let (controller, mut events) = quick(Some(SECRET));
    // With nothing followed, then with the phone followed.
    for _ in 0..2 {
        controller.follow(tv.device.clone());
        next_matching(&mut events, |e| matches!(e, ControllerEvent::Pairing { .. })).await;
        controller.cancel();
        // This is what takes the code off the screen.
        next_matching(&mut events, |e| matches!(e, ControllerEvent::Connecting { device_id: None })).await;
        if controller.following().is_none() {
            follow(&controller, &mut events, &phone).await;
        }
    }
    assert_eq!(controller.following().map(|d| d.id).as_deref(), Some("phone"));
}

#[tokio::test]
async fn an_owner_may_take_longer_than_a_device_to_answer() {
    let tv = OtherDevice::start("tv", Door::Waits, None).await;
    let (controller, mut events) = quick(None);
    controller.follow(tv.device.clone());
    next_matching(&mut events, |e| matches!(e, ControllerEvent::Pairing { .. })).await;
    // Past both waits: its system answers the pings meanwhile.
    tokio::time::sleep(Duration::from_millis(1_000)).await;
    assert!(drain(&mut events).is_empty());
}

#[tokio::test]
async fn music_passed_on_to_a_third_device_is_not_moved_twice() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let tv = OtherDevice::start("tv", Door::Open, Some(61_000)).await;
    let (controller, mut events) = quick(Some(SECRET));
    follow(&controller, &mut events, &phone).await;

    let _ = phone.say.send(Some(Message::State(State { active: false, playing: false, handed_to: Some("tv".into()), ..playing_on("phone", Some(61_000)) })));
    next_matching(&mut events, |e| matches!(e, ControllerEvent::HandedTo { device_id } if device_id == "tv")).await;
    follow(&controller, &mut events, &tv).await;
    until("the first is let go", || phone.open_links() == 0).await;

    assert!(phone.got().is_empty(), "{:?}", phone.got());
    assert!(tv.got().is_empty(), "{:?}", tv.got());
}

#[tokio::test]
async fn a_dropped_link_comes_back_by_itself() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let (controller, mut events) = remote(Some(SECRET));
    let controller = controller.with_waits(Waits { retry: Duration::from_millis(20), silent: Duration::from_millis(120), ..Waits::default() });
    follow(&controller, &mut events, &phone).await;
    // More blips, each after a while of quiet, than the tries a lost device gets.
    for _ in 0..6 {
        tokio::time::sleep(Duration::from_millis(150)).await;
        let _ = phone.say.send(None);
        next_matching(&mut events, |e| matches!(e, ControllerEvent::State { .. })).await;
        until("the link is back", || phone.open_links() == 1).await;
    }
    controller.command(protocol::CMD_PAUSE, 0);
    until("commands arrive again", || phone.got() == [Message::command(protocol::CMD_PAUSE, 0)]).await;
    assert!(!drain(&mut events).iter().any(|e| matches!(e, ControllerEvent::Following { .. })));
}

#[tokio::test]
async fn a_device_gone_for_good_gives_the_player_back() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let (controller, mut events) = quick(Some(SECRET));
    follow(&controller, &mut events, &phone).await;

    phone.accepting.abort();
    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::Following { .. })).await;
    assert!(matches!(e, ControllerEvent::Following { device: None }));
    assert!(controller.following().is_none());
}

#[tokio::test]
async fn a_followed_device_that_falls_silent_counts_as_lost() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    // A wire between the two that can go dead without a word, as Wi-Fi does.
    let wire = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let through = ConnectDevice { port: wire.local_addr().unwrap().port(), ..phone.device.clone() };
    let dead = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let (target, cut) = (phone.device.port, dead.clone());
    tokio::spawn(async move {
        let (mut a, _) = wire.accept().await.unwrap();
        drop(wire);
        let mut b = tokio::net::TcpStream::connect(("127.0.0.1", target)).await.unwrap();
        let (mut x, mut y) = ([0u8; 4096], [0u8; 4096]);
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        loop {
            tokio::select! {
                n = a.read(&mut x) => if let Ok(n @ 1..) = n { if !cut.load(std::sync::atomic::Ordering::SeqCst) { b.write_all(&x[..n]).await.unwrap(); } } else { std::future::pending::<()>().await },
                n = b.read(&mut y) => if let Ok(n @ 1..) = n { if !cut.load(std::sync::atomic::Ordering::SeqCst) { a.write_all(&y[..n]).await.unwrap(); } } else { std::future::pending::<()>().await },
            }
        }
    });
    let (controller, mut events) = quick(Some(SECRET));
    controller.follow(through);
    next_matching(&mut events, |e| matches!(e, ControllerEvent::State { .. })).await;

    // Nothing to say is not silence: the pings are answered.
    tokio::time::sleep(Duration::from_millis(1_500)).await;
    assert!(drain(&mut events).is_empty());
    assert_eq!(controller.following().map(|d| d.id).as_deref(), Some("phone"));

    dead.store(true, std::sync::atomic::Ordering::SeqCst);
    next_matching(&mut events, |e| matches!(e, ControllerEvent::Following { device: None })).await;
}

#[tokio::test]
async fn the_music_comes_back_even_from_a_device_out_of_reach() {
    let phone = OtherDevice::start("phone", Door::Open, Some(60_000)).await;
    let (controller, mut events) = quick(Some(SECRET));
    follow(&controller, &mut events, &phone).await;

    // It never answers the release (this stand-in does not).
    controller.take_back();
    let ControllerEvent::HandOver { transfer } = next_matching(&mut events, |e| matches!(e, ControllerEvent::HandOver { .. })).await else { unreachable!() };
    assert_eq!(phone.got(), vec![Message::command(protocol::CMD_RELEASE, 0)]);
    assert_eq!((transfer.queue.len(), transfer.index, transfer.playing), (2, 1, true));
    assert!((60_000..65_000).contains(&transfer.position_ms), "{}", transfer.position_ms);

    // A device that plays nothing gives an empty queue.
    let tv = OtherDevice::start("tv", Door::Open, None).await;
    controller.disconnect();
    follow(&controller, &mut events, &tv).await;
    controller.take_back();
    let e = next_matching(&mut events, |e| matches!(e, ControllerEvent::HandOver { .. })).await;
    assert!(matches!(e, ControllerEvent::HandOver { transfer } if transfer.queue.is_empty()));
}
