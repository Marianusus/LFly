//! This computer as a remote for another LFly device, like `ConnectManager.RemoteLink` on the phone.
//!
//! Following a device means: its state is shown here as if it played here, and every transport
//! button, queue tap and edit goes to it. A device just picked takes the place of the one followed
//! once it lets this computer in: until then, and if it refuses or never answers, nothing changes.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use tokio::sync::mpsc;
use tokio::time::Instant;
use tokio_tungstenite::tungstenite;

use crate::discovery::ConnectDevice;
use crate::protocol::{self, Device, Ephemeral, Message, State, Transfer};

/// What the remote shows.
#[derive(Debug, Clone, serde::Serialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum ControllerEvent {
    /// Opening a link to that device (its id), or done trying.
    Connecting { device_id: Option<String> },
    /// The host's owner must accept this computer; both screens show `code`.
    Pairing { device_name: String, code: String },
    /// The host's owner refused.
    Refused { device_name: String },
    /// The device picked never answered: it left the network, or its app is closed.
    NoAnswer { device_name: String },
    /// The device followed now, or none.
    Following { device: Option<ConnectDevice> },
    /// The followed device's state; `received_at` is this computer's clock in ms.
    State { state: State, received_at: i64 },
    /// The followed device handed the music to another one (its id).
    HandedTo { device_id: String },
    /// The music comes back to this computer (after [Controller::take_back]); an empty queue when
    /// nothing was playing there.
    HandOver { transfer: Transfer },
    /// A host accepted this computer with a code: remember this secret (hex) for that host id
    /// and give it back with [Controller::set_paired] next time.
    Paired { host_id: String, secret: String },
}

type Listener = Arc<dyn Fn(ControllerEvent) + Send + Sync>;

/// Who this device is and the key of its account; changes when the account does.
type Ident = Arc<std::sync::RwLock<(Device, Option<[u8; 32]>)>>;

/// How long this remote waits; the tests shorten it.
#[derive(Debug, Clone, Copy)]
pub struct Waits {
    /// For a device just picked to say anything: one that left, or whose app is frozen, never will.
    pub answer: Duration,
    /// Before a lost device is tried again; longer each time.
    pub retry: Duration,
    /// For any word from an open link, the answer to a ping included: then it counts as lost.
    pub silent: Duration,
    /// For a device to give the music back.
    pub hand_over: Duration,
}

impl Default for Waits {
    fn default() -> Self {
        Self {
            answer: Duration::from_secs(6),
            retry: Duration::from_millis(1_500),
            silent: Duration::from_secs(45),
            hand_over: Duration::from_millis(2_500),
        }
    }
}

pub struct Controller {
    ident: Ident,
    listener: Listener,
    inner: Arc<Mutex<Inner>>,
    waits: Waits,
}

#[derive(Default)]
struct Inner {
    /// The number of the last link made: each has its own, so what an old one says is told apart.
    links: u64,
    /// The link to the followed device.
    link: Option<Link>,
    /// The link to the device just picked, until it lets this computer in.
    opening: Option<Link>,
    following: Option<ConnectDevice>,
    last_state: Option<State>,
    received_at: i64,
    /// Hosts that accepted this device with a code, and the secret shared with each.
    paired: HashMap<String, [u8; 32]>,
}

struct Link {
    number: u64,
    device_id: String,
    out: mpsc::UnboundedSender<Out>,
}

impl Inner {
    fn new_link(&mut self, device: &ConnectDevice) -> (Link, mpsc::UnboundedReceiver<Out>) {
        let (out, rx) = mpsc::unbounded_channel();
        self.links += 1;
        (Link { number: self.links, device_id: device.id.clone(), out }, rx)
    }

    fn position_now(&self) -> i64 {
        let Some(state) = &self.last_state else { return 0 };
        if !state.playing {
            return state.position_ms;
        }
        let now = state.position_ms + (now_ms() - self.received_at).max(0);
        // A device not heard from for a while does not play past the end of its song.
        if state.duration_ms > 0 { now.min(state.duration_ms.max(state.position_ms)) } else { now }
    }

    /// What the followed device plays, to play on elsewhere from where it is now.
    fn hand_over(&self) -> Option<Transfer> {
        let state = self.last_state.as_ref().filter(|s| !s.queue.is_empty())?;
        Some(Transfer {
            queue: state.queue.clone(),
            index: state.index.max(0),
            position_ms: self.position_now(),
            playing: state.playing,
            from_device_id: state.device_id.clone(),
        })
    }
}

enum Out {
    Send(Message),
    Close,
}

enum LinkEnd {
    /// Never opened, or closed before the host answered.
    NotReady,
    Refused,
    /// Was working and dropped: worth reconnecting.
    Lost,
    /// Closed on purpose.
    Quiet,
}

impl Controller {
    pub fn new(me: Device, account_secret: Option<&str>, listener: impl Fn(ControllerEvent) + Send + Sync + 'static) -> Self {
        Self {
            ident: Arc::new(std::sync::RwLock::new((me, account_secret.map(protocol::account_key)))),
            listener: Arc::new(listener),
            inner: Arc::default(),
            waits: Waits::default(),
        }
    }

    pub fn with_waits(self, waits: Waits) -> Self {
        Self { waits, ..self }
    }

    /// The account changed: the next links present the new identity and prove the new account.
    pub fn set_identity(&self, me: Device, account_secret: Option<&str>) {
        *self.ident.write().unwrap() = (me, account_secret.map(protocol::account_key));
    }

    /// The hosts accepted before (id, secret), as remembered from [ControllerEvent::Paired].
    pub fn set_paired(&self, paired: impl IntoIterator<Item = (String, [u8; 32])>) {
        self.inner.lock().unwrap().paired = paired.into_iter().collect();
    }

    pub fn following(&self) -> Option<ConnectDevice> {
        self.inner.lock().unwrap().following.clone()
    }

    /// Where the followed device's playhead is now, by this computer's clock.
    pub fn position_now(&self) -> i64 {
        self.inner.lock().unwrap().position_now()
    }

    /// Takes control of [device], and moves there what the device followed until now plays. The
    /// picker shows a spinner until it answers.
    pub fn follow(&self, device: ConnectDevice) {
        {
            let inner = self.inner.lock().unwrap();
            let followed = inner.following.as_ref().is_some_and(|d| d.id == device.id);
            if followed || inner.opening.as_ref().is_some_and(|l| l.device_id == device.id) {
                return;
            }
        }
        self.cancel();
        (self.listener)(ControllerEvent::Connecting { device_id: Some(device.id.clone()) });
        let (number, out) = {
            let mut inner = self.inner.lock().unwrap();
            let (link, out) = inner.new_link(&device);
            let number = link.number;
            inner.opening = Some(link);
            (number, out)
        };
        let ctx = LinkContext {
            ident: self.ident.clone(),
            listener: self.listener.clone(),
            inner: self.inner.clone(),
            waits: self.waits,
            number,
            device,
        };
        tokio::spawn(async move {
            match run_link(&ctx, out).await {
                LinkEnd::Quiet => {}
                LinkEnd::Lost => get_back(ctx).await,
                LinkEnd::Refused => not_opened(&ctx, ControllerEvent::Refused { device_name: ctx.device.name.clone() }),
                LinkEnd::NotReady => not_opened(&ctx, ControllerEvent::NoAnswer { device_name: ctx.device.name.clone() }),
            }
        });
    }

    /// Lets go of the device just picked, if it has not answered yet; the one followed stays.
    pub fn cancel(&self) {
        let link = self.inner.lock().unwrap().opening.take();
        if let Some(link) = link {
            let _ = link.out.send(Out::Close);
            (self.listener)(ControllerEvent::Connecting { device_id: None });
        }
    }

    /// Stops controlling the followed device; the music keeps playing there.
    pub fn disconnect(&self) {
        self.cancel();
        let was = {
            let mut inner = self.inner.lock().unwrap();
            if let Some(link) = inner.link.take() {
                let _ = link.out.send(Out::Close);
            }
            inner.last_state = None;
            inner.following.take()
        };
        if was.is_some() {
            (self.listener)(ControllerEvent::Following { device: None });
        }
    }

    /// Asks for the music to play on here: a [ControllerEvent::HandOver] follows, from the device or,
    /// when it is out of reach, from what it last said it was playing.
    pub fn take_back(&self) {
        self.cancel();
        let Some(device) = self.following() else { return };
        self.send(Message::command(protocol::CMD_RELEASE, 0));
        let (inner, listener, wait) = (self.inner.clone(), self.listener.clone(), self.waits.hand_over);
        tokio::spawn(async move {
            tokio::time::sleep(wait).await;
            let transfer = {
                let inner = inner.lock().unwrap();
                // It answered, or something else was picked.
                if inner.following.as_ref().is_none_or(|d| d.id != device.id) {
                    return;
                }
                inner.hand_over()
            };
            let transfer = transfer.unwrap_or(Transfer { queue: vec![], index: 0, position_ms: 0, playing: false, from_device_id: device.id });
            listener(ControllerEvent::HandOver { transfer });
        });
    }

    /// A transport command; shown at once, as Spotify does, and confirmed by the device's next state.
    pub fn command(&self, action: &str, value: i64) {
        self.send(Message::command(action, value));
        let position = self.position_now();
        let mut inner = self.inner.lock().unwrap();
        let Some(state) = inner.last_state.as_mut() else { return };
        match action {
            protocol::CMD_SEEK => state.position_ms = value,
            protocol::CMD_TOGGLE => {
                state.position_ms = position;
                state.playing = !state.playing;
            }
            protocol::CMD_PLAY | protocol::CMD_PAUSE => {
                state.position_ms = position;
                state.playing = action == protocol::CMD_PLAY;
            }
            protocol::CMD_VOLUME => state.volume = value.clamp(0, 100) as i32,
            protocol::CMD_SHUFFLE => state.shuffle = value == 1,
            protocol::CMD_REPEAT => {
                state.repeat = match value {
                    protocol::REPEAT_ONE => "one",
                    protocol::REPEAT_ALL => "all",
                    _ => "off",
                }
                .into()
            }
            _ => return,
        }
        let state = state.clone();
        inner.received_at = now_ms();
        let received_at = inner.received_at;
        drop(inner);
        (self.listener)(ControllerEvent::State { state, received_at });
    }

    /// Any other message for the followed device (a queue edit, a transfer).
    pub fn send(&self, message: Message) {
        if let Some(link) = &self.inner.lock().unwrap().link {
            let _ = link.out.send(Out::Send(message));
        }
    }
}

struct LinkContext {
    ident: Ident,
    listener: Listener,
    inner: Arc<Mutex<Inner>>,
    waits: Waits,
    number: u64,
    device: ConnectDevice,
}

/// Which place a link just let in has.
enum Place {
    /// The device followed from now on, and the music to move there.
    New(Option<Transfer>),
    /// The device followed, found again.
    Same,
    /// None: something else was picked meanwhile.
    Gone,
}

impl LinkContext {
    /// Whether this link leads to the followed device, or to the one just picked.
    fn current(&self) -> bool {
        let inner = self.inner.lock().unwrap();
        let mine = |l: &Option<Link>| l.as_ref().is_some_and(|l| l.number == self.number);
        mine(&inner.link) || mine(&inner.opening)
    }

    /// The device let this computer in: if it was just picked, it is the one followed from now on.
    /// The one before is let go, and what it plays comes along.
    fn let_in(&self) -> Place {
        let mut inner = self.inner.lock().unwrap();
        if inner.link.as_ref().is_some_and(|l| l.number == self.number) {
            return Place::Same;
        }
        let Some(link) = inner.opening.take_if(|l| l.number == self.number) else { return Place::Gone };
        let moving = inner.hand_over().filter(|t| t.playing);
        if let Some(before) = inner.link.replace(link) {
            if moving.is_some() {
                let _ = before.out.send(Out::Send(Message::command(protocol::CMD_RELEASE, 0)));
            }
            let _ = before.out.send(Out::Close);
        }
        inner.following = Some(self.device.clone());
        inner.last_state = None;
        Place::New(moving)
    }

    /// Another link to the followed device in the place of this one, unless something else was picked.
    fn again(&mut self) -> Option<mpsc::UnboundedReceiver<Out>> {
        let mut inner = self.inner.lock().unwrap();
        if inner.link.as_ref()?.number != self.number {
            return None;
        }
        let (link, out) = inner.new_link(&self.device);
        self.number = link.number;
        inner.link = Some(link);
        Some(out)
    }
}

/// The device picked did not let this computer in: everything stays as it was.
fn not_opened(ctx: &LinkContext, why: ControllerEvent) {
    let still = {
        let mut inner = ctx.inner.lock().unwrap();
        if inner.opening.take_if(|l| l.number == ctx.number).is_none() {
            return;
        }
        inner.last_state.clone().map(|state| (state, inner.received_at))
    };
    (ctx.listener)(why);
    (ctx.listener)(ControllerEvent::Connecting { device_id: None });
    // The music may have moved on from the followed device to this one: it is paused there.
    if let Some((state, received_at)) = still {
        (ctx.listener)(ControllerEvent::State { state, received_at });
    }
}

/// The followed device went away. A Wi-Fi blip: it is tried again a few times before the player
/// is given back.
async fn get_back(mut ctx: LinkContext) {
    let mut attempt = 0;
    while attempt < 4 {
        attempt += 1;
        tokio::time::sleep(ctx.waits.retry * attempt).await;
        let Some(out) = ctx.again() else { return };
        log::info!("Reconnecting to '{}' ({attempt})", ctx.device.name);
        let since = Instant::now();
        match run_link(&ctx, out).await {
            LinkEnd::Quiet => return,
            // It was back for a while: this is another blip.
            LinkEnd::Lost if since.elapsed() > ctx.waits.silent => attempt = 0,
            LinkEnd::Lost | LinkEnd::NotReady => {}
            LinkEnd::Refused => {
                (ctx.listener)(ControllerEvent::Refused { device_name: ctx.device.name.clone() });
                break;
            }
        }
    }
    {
        let mut inner = ctx.inner.lock().unwrap();
        if inner.link.take_if(|l| l.number == ctx.number).is_none() {
            return;
        }
        inner.last_state = None;
        inner.following = None;
    }
    log::info!("Lost '{}'", ctx.device.name);
    (ctx.listener)(ControllerEvent::Following { device: None });
}

async fn run_link(ctx: &LinkContext, mut out: mpsc::UnboundedReceiver<Out>) -> LinkEnd {
    let device = &ctx.device;
    let host = if device.host.contains(':') { format!("[{}]", device.host) } else { device.host.clone() };
    let url = format!("ws://{host}:{}", device.port);
    let connecting = tokio::time::timeout(ctx.waits.answer, tokio_tungstenite::connect_async(&url)).await;
    let mut socket = match connecting {
        Ok(Ok((socket, _))) => socket,
        Ok(Err(e)) => {
            log::warn!("Link to '{}': {e}", device.name);
            return LinkEnd::NotReady;
        }
        Err(_) => {
            log::warn!("Link to '{}': no answer", device.name);
            return LinkEnd::NotReady;
        }
    };
    let (me, key) = ctx.ident.read().unwrap().clone();
    let mine = Ephemeral::new();
    let hello = Message::Hello { device: me.clone(), protocol: protocol::VERSION, epk: Some(mine.public.clone()) };
    if socket.send(tungstenite::Message::text(hello.encode())).await.is_err() {
        return LinkEnd::NotReady;
    }
    let mut ready = false;
    let mut base: Option<[u8; 32]> = None;
    let mut pairing = false;
    // The id the host proved itself under (the key exchange covers it).
    let mut host_id = String::new();
    let mut host_proved = false;
    let mut sealer: Option<protocol::Sealer> = None;
    let mut opener: Option<protocol::Opener> = None;
    // The last word from the other end, and whether there was any.
    let mut heard = Instant::now();
    let mut answers = false;
    let every = ctx.waits.silent / 3;
    let mut ping = tokio::time::interval_at(heard + every, every);
    loop {
        tokio::select! {
            _ = tokio::time::sleep_until(heard + if answers { ctx.waits.silent } else { ctx.waits.answer }) => {
                log::warn!("Link to '{}': silent", device.name);
                break;
            }
            _ = ping.tick(), if answers => {
                if socket.send(tungstenite::Message::Ping(Default::default())).await.is_err() {
                    break;
                }
            }
            outgoing = out.recv() => match outgoing {
                Some(Out::Send(message)) => {
                    // Nothing is sent before the link is open, and then only encrypted.
                    let Some(s) = sealer.as_mut() else { continue };
                    if socket.send(tungstenite::Message::text(s.seal(&message.encode()))).await.is_err() {
                        break;
                    }
                }
                Some(Out::Close) | None => {
                    let _ = socket.close(None).await;
                    // Until the other end closes too: what was sent just before is read there.
                    let _ = tokio::time::timeout(Duration::from_secs(1), async { while let Some(Ok(_)) = socket.next().await {} }).await;
                    return LinkEnd::Quiet;
                }
            },
            incoming = socket.next() => {
                heard = Instant::now();
                answers = true;
                let text = match incoming {
                    Some(Ok(tungstenite::Message::Text(text))) => text,
                    Some(Ok(tungstenite::Message::Close(_))) | None | Some(Err(_)) => break,
                    Some(Ok(_)) => continue,
                };
                if !ctx.current() {
                    let _ = socket.close(None).await;
                    return LinkEnd::Quiet;
                }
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
                    (Some(m), None) => m,
                    (None, None) => continue,
                };
                match message {
                    Message::Challenge { device: host, epk, acct, pair, .. } if base.is_none() && sealer.is_none() => {
                        // The device picked, under the id it announced.
                        if host.id != device.id {
                            log::warn!("'{}' answered as another device: link closed", device.name);
                            let _ = socket.close(None).await;
                            return LinkEnd::Refused;
                        }
                        let Some(b) = epk.as_deref().and_then(|e| mine.agree(e, &host.id, &me.id, false)) else {
                            log::info!("'{}' uses an older LFly Connect", device.name);
                            let _ = socket.close(None).await;
                            return LinkEnd::Refused;
                        };
                        base = Some(b);
                        host_id = host.id.clone();
                        let secret = ctx.inner.lock().unwrap().paired.get(&host.id).copied();
                        // The host proved itself on this link: same account, or paired before.
                        host_proved = key.is_some_and(|k| protocol::verify_auth(&k, protocol::ROLE_HOST, &b, acct.as_deref()))
                            || secret.is_some_and(|k| protocol::verify_auth(&k, protocol::ROLE_HOST, &b, pair.as_deref()));
                        let proof = Message::Proof {
                            hmac: key.map(|k| protocol::auth(&k, protocol::ROLE_CLIENT, &b)),
                            pair: secret.map(|k| protocol::auth(&k, protocol::ROLE_CLIENT, &b)),
                        };
                        if socket.send(tungstenite::Message::text(proof.encode())).await.is_err() {
                            break;
                        }
                    }
                    Message::PairPending { code } if sealer.is_none() => {
                        let Some(b) = base else { continue };
                        pairing = true;
                        // Shown from this end's own key exchange, never from the wire: a device in
                        // the middle has a different exchange with each end, so the screens differ.
                        let mine_code = protocol::pairing_code(&b);
                        if code != mine_code {
                            log::warn!("Pairing code from '{}' does not match this link", device.name);
                        }
                        (ctx.listener)(ControllerEvent::Pairing { device_name: device.name.clone(), code: mine_code });
                    }
                    Message::Welcome { accepted } if sealer.is_none() => {
                        if !accepted {
                            let _ = socket.close(None).await;
                            return LinkEnd::Refused;
                        }
                        let Some(b) = base else { break };
                        // Accepted without proving itself and without the owner pairing on screen:
                        // not the device it claims to be.
                        if !host_proved && !pairing {
                            log::warn!("'{}' did not prove itself: link closed", device.name);
                            let _ = socket.close(None).await;
                            return LinkEnd::Refused;
                        }
                        let place = ctx.let_in();
                        if matches!(place, Place::Gone) {
                            let _ = socket.close(None).await;
                            return LinkEnd::Quiet;
                        }
                        let (mut s, o) = protocol::channel(&b, false);
                        let first = match &place {
                            Place::New(Some(music)) => Some(s.seal(&Message::Transfer(music.clone()).encode())),
                            _ => None,
                        };
                        sealer = Some(s);
                        opener = Some(o);
                        if pairing {
                            let secret = protocol::pair_secret(&b);
                            ctx.inner.lock().unwrap().paired.insert(host_id.clone(), secret);
                            (ctx.listener)(ControllerEvent::Paired { host_id: host_id.clone(), secret: hex::encode(secret) });
                        }
                        ready = true;
                        log::info!("Now controlling '{}'", device.name);
                        // Found again, only a code shown meanwhile has to go.
                        let new = matches!(place, Place::New(_));
                        if new || pairing {
                            (ctx.listener)(ControllerEvent::Connecting { device_id: None });
                        }
                        if new {
                            (ctx.listener)(ControllerEvent::Following { device: Some(device.clone()) });
                        }
                        if let Some(first) = first {
                            if socket.send(tungstenite::Message::text(first)).await.is_err() {
                                break;
                            }
                        }
                    }
                    Message::State(state) if ready => on_state(ctx, state),
                    Message::Transfer(transfer) if ready => (ctx.listener)(ControllerEvent::HandOver { transfer }),
                    _ => {}
                }
            }
        }
    }
    if ready { LinkEnd::Lost } else { LinkEnd::NotReady }
}

fn on_state(ctx: &LinkContext, state: State) {
    if !state.active {
        if let Some(to) = state.handed_to.clone() {
            // The music moved on to another device: follow it there, or let the app decide. Nothing
            // plays here any more, so nothing is moved a second time.
            {
                let mut inner = ctx.inner.lock().unwrap();
                let position = inner.position_now();
                if let Some(last) = inner.last_state.as_mut() {
                    last.position_ms = position;
                    last.playing = false;
                }
            }
            (ctx.listener)(ControllerEvent::HandedTo { device_id: to });
            return;
        }
    }
    let received_at = now_ms();
    {
        let mut inner = ctx.inner.lock().unwrap();
        inner.last_state = Some(state.clone());
        inner.received_at = received_at;
    }
    (ctx.listener)(ControllerEvent::State { state, received_at });
}

pub fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
