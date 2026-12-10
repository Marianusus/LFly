//! This computer as a player the other LFly devices can see and control, like the phone's
//! `ConnectManager.HostServer`: a WebSocket server that admits devices of the same account at
//! once, asks the owner about any other, then runs their commands on the local player.

use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use futures_util::{SinkExt, StreamExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{mpsc, oneshot};
use tokio_tungstenite::tungstenite;

use crate::protocol::{self, Device, Ephemeral, Message, Opener, Sealer, State, TrackRef, Transfer};

/// What the host needs from the local player. Called from the network tasks.
pub trait HostPlayer: Send + Sync + 'static {
    /// What plays now; the host fills in `device_id` and `at`.
    fn state(&self) -> State;
    /// A transport command (`protocol::CMD_*`), except `release`.
    fn command(&self, action: &str, value: i64);
    /// A queue change (`protocol::EDIT_*`).
    fn edit(&self, op: &str, tracks: Vec<TrackRef>, index: i32, to: i32);
    /// The music moves here.
    fn transfer(&self, transfer: Transfer);
    /// The music leaves: everything the other device needs to play on (the stream included),
    /// then the local player pauses. None when nothing plays.
    fn release(&self) -> Option<Transfer>;
    /// A device of the same account offers its library: merge it with this one and return the
    /// merged library, or None to decline (sync turned off here).
    fn library(&self, _peer_id: &str, _offered: serde_json::Value) -> Option<serde_json::Value> {
        None
    }
}

/// What the window must show.
#[derive(Debug, Clone, serde::Serialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum HostEvent {
    /// A device of another account asks to control this computer; answer with [Host::answer].
    PairRequest { request: u64, device_name: String, code: String },
    /// The request was withdrawn (the device closed the link).
    PairGone { request: u64 },
    /// The owner accepted a device: remember its id with this secret (hex), which it must prove
    /// on every later link.
    Trusted { device_id: String, device_name: String, secret: String },
    /// How many devices are connected now.
    Controllers { count: usize },
}

type Listener = Arc<dyn Fn(HostEvent) + Send + Sync>;

pub struct Host {
    inner: Arc<Inner>,
    port: u16,
}

struct Inner {
    /// This device and its account key; changes when the account does.
    ident: std::sync::RwLock<(Device, Option<[u8; 32]>)>,
    player: Arc<dyn HostPlayer>,
    listener: Listener,
    /// Devices accepted with a code, and the secret each shares with this host.
    trusted: Mutex<HashMap<String, [u8; 32]>>,
    /// Open links: their writer, and whether they proved the account (or only a pairing).
    sessions: Mutex<HashMap<u64, (mpsc::UnboundedSender<Out>, bool)>>,
    requests: Mutex<HashMap<u64, oneshot::Sender<bool>>>,
    next: AtomicU64,
}

impl Host {
    /// Starts serving on a free port. [trusted] are the devices accepted before, with their secrets.
    pub async fn start(
        me: Device,
        account_secret: Option<&str>,
        trusted: impl IntoIterator<Item = (String, [u8; 32])>,
        player: Arc<dyn HostPlayer>,
        listener: impl Fn(HostEvent) + Send + Sync + 'static,
    ) -> std::io::Result<Self> {
        // A fixed port, so one firewall rule lets phones in (ufw blocks incoming links by default);
        // any free one if another program holds it.
        // LFLY_CONNECT_PORT (tests): that port on loopback only, never the network's.
        let test_port = std::env::var("LFLY_CONNECT_PORT").ok().and_then(|p| p.parse::<u16>().ok());
        let socket = match test_port {
            Some(p) => TcpListener::bind(SocketAddr::from(([127, 0, 0, 1], p))).await?,
            None => match TcpListener::bind(SocketAddr::from(([0, 0, 0, 0], protocol::DEFAULT_PORT))).await {
                Ok(s) => s,
                Err(_) => TcpListener::bind(SocketAddr::from(([0, 0, 0, 0], 0))).await?,
            },
        };
        let port = socket.local_addr()?.port();
        let inner = Arc::new(Inner {
            ident: std::sync::RwLock::new((me, account_secret.map(protocol::account_key))),
            player,
            listener: Arc::new(listener),
            trusted: Mutex::new(trusted.into_iter().collect()),
            sessions: Mutex::default(),
            requests: Mutex::default(),
            next: AtomicU64::new(1),
        });
        let accepting = inner.clone();
        tokio::spawn(async move {
            while let Ok((stream, addr)) = socket.accept().await {
                let inner = accepting.clone();
                tokio::spawn(async move {
                    if let Err(e) = serve(inner, stream).await {
                        log::debug!("Connect link from {addr}: {e}");
                    }
                });
            }
        });
        log::info!("Connect host on port {port}");
        Ok(Self { inner, port })
    }

    /// The account changed: new links are checked against the new account.
    pub fn set_identity(&self, me: Device, account_secret: Option<&str>) {
        let key = account_secret.map(protocol::account_key);
        let changed = self.inner.ident.read().unwrap().1 != key;
        *self.inner.ident.write().unwrap() = (me, key);
        // Links admitted for the old account end with it.
        if changed {
            self.inner.close_sessions(|same| same);
        }
    }

    /// Forgets the devices paired with a code (devices of the account still get in).
    pub fn forget_trusted(&self) {
        self.inner.trusted.lock().unwrap().clear();
        // The devices forgotten lose the links they have open too.
        self.inner.close_sessions(|same| !same);
    }

    pub fn port(&self) -> u16 {
        self.port
    }

    /// The owner's answer to a [HostEvent::PairRequest].
    pub fn answer(&self, request: u64, accept: bool) {
        if let Some(tx) = self.inner.requests.lock().unwrap().remove(&request) {
            let _ = tx.send(accept);
        }
    }

    /// Tells every connected device what plays now. Call it on every change, and every few
    /// seconds while playing.
    pub fn broadcast(&self) {
        let text = Message::State(self.inner.state()).encode();
        self.inner.sessions.lock().unwrap().retain(|_, (tx, _)| tx.send(Out::Msg(text.clone())).is_ok());
    }

    /// The music moved to [device_id]: controllers learn it and follow it there.
    pub fn handed_to(&self, device_id: &str) {
        let mut state = self.inner.state();
        state.active = false;
        state.playing = false;
        state.handed_to = Some(device_id.to_string());
        let text = Message::State(state).encode();
        self.inner.sessions.lock().unwrap().retain(|_, (tx, _)| tx.send(Out::Msg(text.clone())).is_ok());
    }

    pub fn controllers(&self) -> usize {
        self.inner.sessions.lock().unwrap().len()
    }
}

impl Inner {
    fn state(&self) -> State {
        let mut s = self.player.state();
        s.device_id = self.ident.read().unwrap().0.id.clone();
        s.at = crate::controller::now_ms();
        s
    }

    fn close_sessions(&self, pick: impl Fn(bool) -> bool) {
        let closed = {
            let mut sessions = self.sessions.lock().unwrap();
            let before = sessions.len();
            sessions.retain(|_, (tx, same)| {
                let keep = !pick(*same);
                if !keep {
                    let _ = tx.send(Out::Close);
                }
                keep
            });
            before != sessions.len()
        };
        if closed {
            self.controllers_changed();
        }
    }

    fn controllers_changed(&self) {
        let count = self.sessions.lock().unwrap().len();
        (self.listener)(HostEvent::Controllers { count });
    }
}

/// What a session's writer sends: handshake messages in clear, then (after `Start`) every
/// message encrypted for the link.
enum Out {
    Plain(String),
    Start(Sealer),
    Msg(String),
    /// Access withdrawn: end the link.
    Close,
}

async fn serve(inner: Arc<Inner>, stream: TcpStream) -> Result<(), tungstenite::Error> {
    let ws = tokio_tungstenite::accept_async(stream).await?;
    let (mut sink, mut source) = ws.split();
    let (tx, mut rx) = mpsc::unbounded_channel::<Out>();
    // Everything this session sends goes through one task, in order.
    let writer = tokio::spawn(async move {
        let mut sealer: Option<Sealer> = None;
        while let Some(out) = rx.recv().await {
            let text = match out {
                Out::Plain(text) => text,
                Out::Start(s) => {
                    sealer = Some(s);
                    continue;
                }
                Out::Close => break,
                // Nothing leaves in clear once the link is open; nothing before it either.
                Out::Msg(text) => match sealer.as_mut() {
                    Some(s) => s.seal(&text),
                    None => continue,
                },
            };
            if sink.send(tungstenite::Message::text(text)).await.is_err() {
                break;
            }
        }
        let _ = sink.close().await;
    });
    let send = |m: Message| {
        let _ = tx.send(Out::Msg(m.encode()));
    };
    let send_plain = |m: Message| {
        let _ = tx.send(Out::Plain(m.encode()));
    };

    let id = inner.next.fetch_add(1, Ordering::Relaxed);
    let mine = Ephemeral::new();
    let mut peer: Option<Device> = None;
    let mut base: Option<[u8; 32]> = None;
    let mut opener: Option<Opener> = None;
    // Proved the same account (not only paired with a code): only then the library is shared.
    let mut same = false;
    let mut pending: Option<(u64, oneshot::Receiver<bool>)> = None;

    loop {
        // While the owner decides, the answer and the link are both watched.
        let incoming = if let Some((_, answer)) = pending.as_mut() {
            tokio::select! {
                accepted = answer => {
                    pending = None;
                    // A pairing request only starts after a Hello and a key exchange.
                    match (accepted.unwrap_or(false), peer.clone(), base) {
                        (true, Some(device), Some(b)) => {
                            let secret = protocol::pair_secret(&b);
                            inner.trusted.lock().unwrap().insert(device.id.clone(), secret);
                            (inner.listener)(HostEvent::Trusted {
                                device_id: device.id.clone(),
                                device_name: device.name.clone(),
                                secret: hex::encode(secret),
                            });
                            opener = Some(admit(&inner, id, &tx, &device, &b, false));
                        }
                        _ => {
                            send_plain(Message::Welcome { accepted: false });
                            break;
                        }
                    }
                    continue;
                }
                next = source.next() => next,
            }
        } else {
            source.next().await
        };
        let text = match incoming {
            Some(Ok(tungstenite::Message::Text(text))) => text,
            Some(Ok(tungstenite::Message::Close(_))) | None | Some(Err(_)) => break,
            Some(Ok(_)) => continue,
        };
        let message = match (Message::decode(text.as_str()), opener.as_mut()) {
            // An open link only takes encrypted messages, in order; anything else ends it.
            // One that opens but is of a newer kind is skipped.
            (Some(Message::Sealed { c }), Some(o)) => match o.open(&c) {
                Some(t) => match Message::decode(&t) {
                    Some(m) => m,
                    None => continue,
                },
                None => break,
            },
            (_, Some(_)) => break,
            (m, None) => match m {
                Some(m) => m,
                None => continue,
            },
        };
        let open = opener.is_some();
        match message {
            Message::Hello { device, epk, protocol: v } if !open && peer.is_none() => {
                let me = inner.ident.read().unwrap().clone();
                let agreed = epk.as_deref().and_then(|e| mine.agree(e, &me.0.id, &device.id, true));
                let Some(b) = agreed.filter(|_| v >= protocol::VERSION) else {
                    // An older LFly, or a bad key: it cannot link safely.
                    log::info!("'{}' uses an older LFly Connect: refused", device.name);
                    send_plain(Message::Welcome { accepted: false });
                    break;
                };
                let acct = me.1.map(|k| protocol::auth(&k, protocol::ROLE_HOST, &b));
                let pair = inner.trusted.lock().unwrap().get(&device.id).map(|k| protocol::auth(k, protocol::ROLE_HOST, &b));
                base = Some(b);
                peer = Some(device);
                send_plain(Message::Challenge { device: me.0, nonce: protocol::new_nonce(), epk: Some(mine.public.clone()), acct, pair });
            }
            Message::Proof { hmac, pair } if !open && pending.is_none() => {
                let (Some(device), Some(b)) = (peer.clone(), base) else { break };
                let key = inner.ident.read().unwrap().1;
                same = key.is_some_and(|k| protocol::verify_auth(&k, protocol::ROLE_CLIENT, &b, hmac.as_deref()));
                let secret = inner.trusted.lock().unwrap().get(&device.id).copied();
                let paired = secret.is_some_and(|k| protocol::verify_auth(&k, protocol::ROLE_CLIENT, &b, pair.as_deref()));
                if same || paired {
                    opener = Some(admit(&inner, id, &tx, &device, &b, same));
                } else {
                    let code = protocol::pairing_code(&b);
                    send_plain(Message::PairPending { code: code.clone() });
                    let request = inner.next.fetch_add(1, Ordering::Relaxed);
                    let (answer_tx, answer_rx) = oneshot::channel();
                    inner.requests.lock().unwrap().insert(request, answer_tx);
                    pending = Some((request, answer_rx));
                    (inner.listener)(HostEvent::PairRequest { request, device_name: device.name.clone(), code });
                }
            }
            Message::Command { action, value } if open => {
                log::info!("Command from '{}': {action} {value}", peer.as_ref().map_or("", |d| d.name.as_str()));
                if action == protocol::CMD_RELEASE {
                    // The music goes back to that device: hand it everything, the stream included.
                    if let Some(handover) = inner.player.release() {
                        send(Message::Transfer(handover));
                    }
                } else {
                    inner.player.command(&action, value);
                }
            }
            Message::QueueEdit { op, tracks, index, to } if open => inner.player.edit(&op, tracks, index, to),
            Message::Library { library, reply: false } if open && same => {
                let Some(device) = peer.clone() else { continue };
                let player = inner.player.clone();
                // Merging reads and writes files: off the async workers.
                let merged = tokio::task::spawn_blocking(move || player.library(&device.id, library)).await.ok().flatten();
                if let Some(library) = merged {
                    send(Message::Library { library, reply: true });
                }
            }
            Message::Transfer(transfer) if open => {
                log::info!("Music moved here: {} tracks, #{} at {} ms", transfer.queue.len(), transfer.index, transfer.position_ms);
                inner.player.transfer(transfer);
            }
            _ => {}
        }
    }

    if let Some((request, _)) = pending.take() {
        inner.requests.lock().unwrap().remove(&request);
        (inner.listener)(HostEvent::PairGone { request });
    }
    let was = inner.sessions.lock().unwrap().remove(&id).is_some();
    if was {
        inner.controllers_changed();
    }
    drop(tx);
    let _ = writer.await;
    Ok(())
}

/// Opens the link: `Welcome` in clear, then everything encrypted. Returns the reading half.
fn admit(inner: &Arc<Inner>, id: u64, tx: &mpsc::UnboundedSender<Out>, device: &Device, base: &[u8; 32], same: bool) -> Opener {
    log::info!("'{}' connected", device.name);
    let (sealer, opener) = protocol::channel(base, true);
    let _ = tx.send(Out::Plain(Message::Welcome { accepted: true }.encode()));
    let _ = tx.send(Out::Start(sealer));
    let _ = tx.send(Out::Msg(Message::State(inner.state()).encode()));
    inner.sessions.lock().unwrap().insert(id, (tx.clone(), same));
    inner.controllers_changed();
    opener
}
