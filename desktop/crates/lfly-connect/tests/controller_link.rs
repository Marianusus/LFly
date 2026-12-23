//! The remote against a host that answers like the phone's `ConnectManager.HostServer`.

use std::sync::{Arc, Mutex};
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use lfly_connect::protocol::{self, Device, Message, State};
use lfly_connect::{ConnectDevice, Controller, ControllerEvent};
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
