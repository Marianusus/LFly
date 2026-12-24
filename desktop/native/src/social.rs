//! LFly Social state for the native desktop app: Firebase Account, Profiles, 24h Notes,
//! Moments, Friends & 1-to-1 Chat, Typing, "Now Listening" / Presence, Voice Notes, and
//! synchronized Chat Jam (Host & Guest).

use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};

use gpui_kit::*;
use lfly_connect::protocol::{
    TrackRef, CMD_NEXT, CMD_PAUSE, CMD_PLAY, CMD_PREVIOUS, CMD_SEEK, CMD_SKIP_TO, CMD_TOGGLE,
    EDIT_ADD, EDIT_NEXT,
};
use lfly_core::social::chat::SocialClient;
use lfly_core::social::delete::{DeleteError, Step};
use lfly_core::social::{
    now_ms, told, ChatReply, ChatThread, FriendEntry, FriendNote, LFlyProfile, Moment, NoteTag,
    PhotoChange, PrivacyPrefs, ProfileCard, SharedPlaylist, SocialUser, TaggedArtist,
    ACCOUNT_GONE, JAM_MAX_QUEUE_WINDOW,
};

use crate::connect::ConnectModel;
use crate::core::{runtime, Core, Wish};
use crate::i18n::tr;
use crate::player_model::{PlayerEvent, PlayerModel};
use crate::toast::Toasts;

const PRIVACY_STORE_KEY: &str = "social-privacy";
const NUDGE_STORE_KEY: &str = "social-jam-nudge";
/// A host that plays tells its place every few seconds: later than this it is no longer known.
const JAM_SILENT_MS: i64 = 12_000;

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub enum JamSession {
    #[default]
    Idle,
    Host {
        chat_id: String,
        friend_name: String,
        allow_guest_control: bool,
    },
    Guest {
        chat_id: String,
        friend_name: String,
        host_name: String,
        allow_guest_control: bool,
        is_playing: bool,
    },
}

impl JamSession {
    pub fn is_active(&self) -> bool {
        !matches!(self, JamSession::Idle)
    }

    pub fn chat_id(&self) -> Option<&str> {
        match self {
            JamSession::Idle => None,
            JamSession::Host { chat_id, .. } | JamSession::Guest { chat_id, .. } => Some(chat_id),
        }
    }

    pub fn is_host(&self) -> bool {
        matches!(self, JamSession::Host { .. })
    }

    pub fn allow_guest_control(&self) -> bool {
        match self {
            JamSession::Idle => false,
            JamSession::Host { allow_guest_control, .. }
            | JamSession::Guest { allow_guest_control, .. } => *allow_guest_control,
        }
    }
}

/// Where the deletion of the account is (delete_account.rs shows it).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub enum Deletion {
    #[default]
    Idle,
    /// Google's window is open for the fresh sign-in.
    SigningIn,
    Drive,
    Working(Step),
    /// Google's window was closed: nothing has changed.
    Cancelled,
    /// The backup on Drive is still there, and so is the account.
    DriveFailed,
    Failed(DeleteError),
}

impl Deletion {
    pub fn busy(&self) -> bool {
        matches!(self, Deletion::SigningIn | Deletion::Drive | Deletion::Working(_))
    }
}

/// A message on its way, or that did not leave: it shows in its conversation until it is there.
#[derive(Clone, Debug, Default)]
pub struct Outgoing {
    pub key: u64,
    pub chat_id: String,
    pub text: String,
    pub track: Option<TrackRef>,
    pub playlist: Option<SharedPlaylist>,
    pub image: Option<String>,
    pub reply_to: Option<ChatReply>,
    pub failed: bool,
    /// Its id once it left, until the conversation read from the server has it.
    pub sent: Option<String>,
}

/// How often the server is asked: every document read counts for all of LFly's users together.
/// [moving]: somebody wrote a moment ago.
fn pace(on_screen: bool, focused: bool, moving: bool) -> Duration {
    Duration::from_millis(match (on_screen, focused) {
        (true, true) if moving => 2_200,
        (true, true) => 5_000,
        (true, false) => 10_000,
        // Only the count of what is new, in the sidebar.
        (false, true) => 30_000,
        (false, false) => 90_000,
    })
}

/// After somebody wrote, the conversation is looked at more often for this long.
const MOVING: Duration = Duration::from_secs(120);
const MY_NOTE_EVERY: Duration = Duration::from_secs(60);

pub struct SocialModel {
    core: Arc<Core>,
    client: Arc<SocialClient>,
    pub user: Option<SocialUser>,
    pub my_profile: Option<LFlyProfile>,
    pub my_note: Option<FriendNote>,
    pub privacy: PrivacyPrefs,
    pub signing_in: bool,
    pub deletion: Deletion,
    /// A deletion started (now or before a restart) and has not finished: nothing is published
    /// and the chats are not asked for until it does, or the account signs out.
    pub deletion_pending: bool,
    pub threads: Vec<ChatThread>,
    pub active_chat_id: Option<String>,
    /// The chat page is open.
    pub chat_open: bool,
    /// The window can be seen, and is the one being used.
    shown: bool,
    focused: bool,
    /// When the server last answered, when something last moved, when the own note was read.
    looked_at: Option<Instant>,
    moved_at: Instant,
    my_note_at: Option<Instant>,
    pub outbox: Vec<Outgoing>,
    outgoing_key: u64,
    pub jam: JamSession,
    pub jam_track: Option<TrackRef>,
    pub jam_queue: Vec<TrackRef>,
    pub jam_index: usize,
    pub jam_nudge_ms: i64,
    pub busy_add: bool,
    busy_send: bool,
    pub busy_profile: bool,
    pub error: Option<String>,
    /// Cached per-uid social profile details (fetched on demand when opening Profile/Info).
    pub profiles: HashMap<String, LFlyProfile>,
    pub cards: HashMap<String, Option<ProfileCard>>,
    pub moments: HashMap<String, Vec<Moment>>,
    pub friend_lists: HashMap<String, Option<Vec<FriendEntry>>>,
    /// Currently playing voice note message ID (if any).
    pub playing_voice_id: Option<String>,
    voice_child: Option<std::process::Child>,
    /// The app's own player on a voice note, where no program for it is installed (Windows).
    voice_player: Option<(lfly_audio::Player, tokio::sync::broadcast::Receiver<lfly_audio::PlayerEvent>)>,
    last_published_now: Option<(Option<String>, bool)>,
    last_typing_sent: HashMap<String, Instant>,
    _subs: Vec<Subscription>,
    _poll_task: Option<Task<()>>,
    _presence_task: Option<Task<()>>,
    _jam_task: Option<Task<()>>,
    _voice_task: Option<Task<()>>,
}

/// Whether the app's own player is done with a voice note, saying so when it could not play it.
fn voice_over(events: &mut tokio::sync::broadcast::Receiver<lfly_audio::PlayerEvent>, cx: &mut App) -> bool {
    use lfly_audio::PlayerEvent as Voice;
    use tokio::sync::broadcast::error::TryRecvError;
    loop {
        match events.try_recv() {
            Ok(Voice::Ended) => return true,
            Ok(Voice::NoOutput { .. }) => {
                Toasts::say(tr("Nessun dispositivo audio"), cx);
                return true;
            }
            Ok(Voice::Error { message }) => {
                log::warn!("voice note: {message}");
                Toasts::say(tr("Installa ffplay o mpv per ascoltare le note vocali"), cx);
                return true;
            }
            Ok(_) | Err(TryRecvError::Lagged(_)) => {}
            Err(TryRecvError::Empty) => return false,
            Err(TryRecvError::Closed) => return true,
        }
    }
}

struct SocialGlobal(Entity<SocialModel>);
impl Global for SocialGlobal {}

fn load_privacy() -> PrivacyPrefs {
    lfly_core::store::get(PRIVACY_STORE_KEY)
        .ok()
        .flatten()
        .and_then(|v| serde_json::from_value(v).ok())
        .unwrap_or_default()
}

fn save_privacy(p: &PrivacyPrefs) {
    if let Ok(v) = serde_json::to_value(p) {
        let _ = lfly_core::store::set(PRIVACY_STORE_KEY, &v);
    }
}

fn load_nudge() -> i64 {
    lfly_core::store::get(NUDGE_STORE_KEY)
        .ok()
        .flatten()
        .and_then(|v| v.as_i64())
        .unwrap_or(0)
        .clamp(-500, 500)
}

impl SocialModel {
    pub fn start(core: Arc<Core>, player: Entity<PlayerModel>, cx: &mut App) -> Entity<Self> {
        let client = Arc::new(SocialClient::new());
        let saved = lfly_core::social::auth::load();
        let deletion_pending = saved.as_ref().is_some_and(|a| a.deletion_pending);
        let saved_user = saved.map(|a| SocialUser {
            uid: a.uid,
            email: a.email,
            display_name: a.display_name,
            photo_url: a.photo_url,
            friend_code: a.friend_code,
        });
        let signed_in = saved_user.is_some();
        let privacy = load_privacy();
        let jam_nudge_ms = load_nudge();

        let e = cx.new(|cx| {
            let sub = cx.subscribe(&player, |this: &mut Self, p, ev: &PlayerEvent, cx| {
                if matches!(ev, PlayerEvent::StateChanged) {
                    let (track, playing) = {
                        let m = p.read(cx);
                        (m.current().cloned(), m.playing())
                    };
                    this.on_playback_changed(track, playing, cx);
                }
                // Another device's music came here: it takes the place of the Jam's.
                if matches!(ev, PlayerEvent::Arrived) && matches!(this.jam, JamSession::Guest { .. }) {
                    this.leave_jam(cx);
                }
            });
            Self {
                core,
                client,
                user: saved_user,
                my_profile: None,
                my_note: None,
                privacy,
                signing_in: false,
                deletion: Deletion::Idle,
                deletion_pending,
                threads: Vec::new(),
                active_chat_id: None,
                chat_open: false,
                shown: true,
                focused: true,
                looked_at: None,
                moved_at: Instant::now(),
                my_note_at: None,
                outbox: Vec::new(),
                outgoing_key: 0,
                jam: JamSession::Idle,
                jam_track: None,
                jam_queue: Vec::new(),
                jam_index: 0,
                jam_nudge_ms,
                busy_add: false,
                busy_send: false,
                busy_profile: false,
                error: None,
                profiles: HashMap::new(),
                cards: HashMap::new(),
                moments: HashMap::new(),
                friend_lists: HashMap::new(),
                playing_voice_id: None,
                voice_child: None,
                voice_player: None,
                last_published_now: None,
                last_typing_sent: HashMap::new(),
                _subs: vec![sub],
                _poll_task: None,
                _presence_task: None,
                _jam_task: None,
                _voice_task: None,
            }
        });
        cx.set_global(SocialGlobal(e.clone()));
        if signed_in && !deletion_pending {
            e.update(cx, |m, cx| m.boot_signed_in(cx));
        }
        e
    }

    pub fn entity(cx: &App) -> Entity<Self> {
        cx.global::<SocialGlobal>().0.clone()
    }

    pub fn try_entity(cx: &App) -> Option<Entity<Self>> {
        cx.try_global::<SocialGlobal>().map(|g| g.0.clone())
    }

    pub fn unread_count(&self) -> usize {
        self.threads.iter().filter(|t| t.unread()).count()
    }

    fn on_screen(&self) -> bool {
        self.chat_open && self.shown
    }

    pub fn set_chat_open(&mut self, open: bool, cx: &mut Context<Self>) {
        self.look_changes(open, self.shown, self.focused, cx);
    }

    pub fn set_window(&mut self, shown: bool, focused: bool, cx: &mut Context<Self>) {
        self.look_changes(self.chat_open, shown, focused, cx);
    }

    /// The chats, or the window, are looked at again or no longer: when they are, what is new shows
    /// now and not at the next turn.
    fn look_changes(&mut self, open: bool, shown: bool, focused: bool, cx: &mut Context<Self>) {
        let (seen, used) = (self.on_screen(), self.focused);
        (self.chat_open, self.shown, self.focused) = (open, shown, focused);
        let (seen, used) = (self.on_screen() && !seen, focused && !used);
        if seen {
            self.moved_at = Instant::now();
        }
        self.read_open_chat(cx);
        let old = self.looked_at.is_none_or(|t| t.elapsed() > Duration::from_secs(5));
        if seen || (used && old) {
            self.refresh_now(cx);
        }
    }

    /// The open conversation is read, when it is really in front of the person.
    fn read_open_chat(&mut self, cx: &mut Context<Self>) {
        if !self.on_screen() || !self.focused || self.deletion_pending {
            return;
        }
        let Some(t) = self.threads.iter_mut().find(|t| self.active_chat_id.as_ref() == Some(&t.friend.chat_id) && t.unread()) else { return };
        // (The clock here may be behind the message's.)
        t.my_read_at_ms = t.last_message.as_ref().map_or(0, |m| m.sent_at_ms).max(now_ms());
        let (client, chat_id) = (self.client.clone(), t.friend.chat_id.clone());
        runtime().spawn(async move {
            let _ = client.mark_read(&chat_id).await;
        });
        cx.notify();
    }

    /// Launches `lfly-web firebase-login` and signs into LFly Social (Firebase Auth).
    pub fn sign_in(&mut self, cx: &mut Context<Self>) {
        if self.signing_in {
            return;
        }
        self.signing_in = true;
        self.error = None;
        cx.notify();
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let helper_res = cx
                .background_executor()
                .spawn(async move { lfly_core::social::auth::sign_in_with_helper() })
                .await;
            let exchanged = match helper_res {
                Ok(Some(id_token)) => {
                    let c = client.clone();
                    match runtime()
                        .spawn(async move { c.sign_in_with_google_token(&id_token).await })
                        .await
                    {
                        Ok(Ok(user)) => Ok(Some(user)),
                        Ok(Err(e)) => Err(e),
                        Err(e) => Err(e.to_string()),
                    }
                }
                Ok(None) => Ok(None),
                Err(e) => Err(e),
            };
            let _ = this.update(cx, |this, cx| {
                this.signing_in = false;
                match exchanged {
                    Ok(Some(user)) => {
                        this.user = Some(user);
                        this.error = None;
                        this.boot_signed_in(cx);
                        Toasts::say(tr("Accesso LFly completato"), cx);
                    }
                    Ok(None) => {}
                    Err(e) => {
                        log::warn!("LFly Social sign-in: {e}");
                        crate::web_runtime::sign_in_failed(&e, tr("Accesso LFly non riuscito"), cx);
                        this.error = Some(crate::web_runtime::reason(&e).map_or_else(|| told(&e), str::to_string));
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    pub fn sign_out(&mut self, cx: &mut Context<Self>) {
        if self.deletion.busy() {
            return;
        }
        self.forget_user(cx);
        let client = self.client.clone();
        runtime().spawn(async move {
            client.sign_out().await;
        });
    }

    /// Nothing of the account runs any more: the Jam, a voice note, the chats, the presence.
    fn stop_all(&mut self, cx: &mut Context<Self>) {
        self.leave_jam(cx);
        self.stop_voice_note(cx);
        self._poll_task = None;
        self._presence_task = None;
    }

    /// The window without the account (the client forgets it apart).
    fn forget_user(&mut self, cx: &mut Context<Self>) {
        self.stop_all(cx);
        self.user = None;
        self.my_profile = None;
        self.my_note = None;
        self.my_note_at = None;
        self.threads.clear();
        self.outbox.clear();
        self.profiles.clear();
        self.cards.clear();
        self.moments.clear();
        self.friend_lists.clear();
        self.active_chat_id = None;
        self.last_published_now = None;
        self.error = None;
        self.deletion = Deletion::Idle;
        self.deletion_pending = false;
        cx.notify();
    }

    /// [error] of a request: when it says the account is gone (deleted from another device), this
    /// computer signs out and makes nothing of it again.
    fn left_if_gone(&mut self, error: &str, cx: &mut Context<Self>) {
        if error != ACCOUNT_GONE || self.user.is_none() || self.deletion.busy() {
            return;
        }
        // Not left with a word to the friend: that would write in the chat again.
        self.set_jam(JamSession::Idle);
        self.forget_user(cx);
        let client = self.client.clone();
        cx.spawn(async move |_, cx| {
            let deleted = runtime().spawn(async move { client.left_elsewhere().await }).await.unwrap_or(false);
            cx.update(|cx| {
                Toasts::say(if deleted { tr("Il tuo account LFly è stato eliminato") } else { tr("L'accesso al tuo account LFly non è più valido") }, cx)
            });
        })
        .detach();
    }

    /// Says why a request failed; an account that is gone signs out instead.
    fn refused(&mut self, error: String, cx: &mut Context<Self>) {
        if error == ACCOUNT_GONE {
            self.left_if_gone(&error, cx);
        } else {
            Toasts::say(told(&error), cx);
        }
    }

    /// Deletes the account: Google's sign-in first (nothing has changed until it is done), then
    /// the backup on Drive when [with_drive], then the account. Again after an error, it goes on
    /// from where it stopped.
    pub fn delete_account(&mut self, with_drive: bool, cx: &mut Context<Self>) {
        if self.user.is_none() || self.deletion.busy() {
            return;
        }
        self.deletion = Deletion::SigningIn;
        cx.notify();
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let set = |to: Deletion, cx: &mut AsyncApp| {
                let _ = this.update(cx, |this, cx| {
                    this.deletion = to;
                    cx.notify();
                });
            };
            let id_token = match cx.background_executor().spawn(async move { lfly_core::social::auth::sign_in_with_helper() }).await {
                Ok(Some(t)) => t,
                Ok(None) => return set(Deletion::Cancelled, cx),
                Err(e) => {
                    log::warn!("delete account, sign-in: {e}");
                    cx.update(|cx| crate::web_runtime::sign_in_failed(&e, tr("Accesso LFly non riuscito"), cx));
                    return set(Deletion::Cancelled, cx);
                }
            };
            let c = client.clone();
            let fresh = match runtime().spawn(async move { c.reauthenticate(&id_token).await }).await {
                Ok(Ok(fresh)) => fresh,
                Ok(Err(e)) => return set(Deletion::Failed(e), cx),
                Err(_) => return set(Deletion::Failed(DeleteError::Offline), cx),
            };
            if with_drive {
                set(Deletion::Drive, cx);
                let drive = cx.update(|cx| crate::sync::SyncModel::entity(cx).read(cx).connected_drive());
                let done = match drive {
                    Some(d) => runtime().spawn(async move { d.delete_backup().await }).await.unwrap_or_else(|e| Err(e.to_string())),
                    None => Err("not connected".into()),
                };
                if let Err(e) = done {
                    log::warn!("delete account, Drive: {e}");
                    return set(Deletion::DriveFailed, cx);
                }
            }
            let _ = this.update(cx, |this, cx| {
                this.deletion = Deletion::Working(Step::Chats { done: 0, of: 0 });
                this.deletion_pending = true;
                this.stop_all(cx);
            });
            let (tx, mut steps) = tokio::sync::mpsc::unbounded_channel();
            let run = runtime().spawn(async move {
                client
                    .delete_account(fresh, move |s| {
                        let _ = tx.send(s);
                    })
                    .await
            });
            while let Some(s) = steps.recv().await {
                set(Deletion::Working(s), cx);
            }
            match run.await {
                Ok(Ok(())) => {
                    let _ = this.update(cx, |this, cx| {
                        this.forget_user(cx);
                        Toasts::say(tr("Account LFly eliminato. La tua musica è ancora qui."), cx);
                    });
                }
                Ok(Err(e)) => set(Deletion::Failed(e), cx),
                Err(e) => {
                    log::warn!("delete account: {e}");
                    set(Deletion::Failed(DeleteError::Offline), cx)
                }
            }
        })
        .detach();
    }

    fn boot_signed_in(&mut self, cx: &mut Context<Self>) {
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move {
                    let user = client.ensure_profile().await?;
                    let profile = client.fetch_my_profile().await.ok();
                    let note = client.fetch_my_note().await.ok();
                    Ok::<_, String>((user, profile, note))
                })
                .await;
            if let Ok(Err(e)) = &res {
                let _ = this.update(cx, |this, cx| this.left_if_gone(e, cx));
            }
            if let Ok(Ok((user, profile, note))) = res {
                let _ = this.update(cx, |this, cx| {
                    // Signed out meanwhile.
                    if this.user.is_none() {
                        return;
                    }
                    this.user = Some(user.clone());
                    if let Some(p) = profile {
                        this.profiles.insert(user.uid.clone(), p.clone());
                        this.my_profile = Some(p);
                    }
                    if let Some(note) = note {
                        this.my_note = note;
                        this.my_note_at = Some(Instant::now());
                    }
                    cx.notify();
                });
            }
        })
        .detach();

        self.refresh_now(cx);
        self.start_presence_heartbeat(cx);
    }

    /// Looks at the conversations now, then again and again as long as the account is here.
    pub fn refresh_now(&mut self, cx: &mut Context<Self>) {
        if self.user.is_none() || self.deletion_pending {
            return;
        }
        let client = self.client.clone();
        // (The look of a loop that this one replaces goes on, and this one finds what it read.)
        self._poll_task = Some(cx.spawn(async move |this, cx| loop {
            let asked = this.read_with(cx, |this, _| {
                let on_screen = this.on_screen();
                let my_note = on_screen && this.my_note_at.is_none_or(|t| t.elapsed() >= MY_NOTE_EVERY);
                this.user.is_some().then(|| (this.active_chat_id.clone(), on_screen, my_note))
            });
            let Ok(Some((active, on_screen, my_note))) = asked else { break };
            let c = client.clone();
            let res = runtime()
                .spawn(async move {
                    let threads = c.fetch_threads(active.as_deref(), on_screen).await?;
                    let note = if my_note { c.fetch_my_note().await.ok() } else { None };
                    Ok::<_, String>((threads, note))
                })
                .await;
            let wait = this.update(cx, |this, cx| {
                match res {
                    Ok(Ok((threads, note))) => {
                        if let Some(note) = note {
                            this.my_note = note;
                            this.my_note_at = Some(Instant::now());
                        }
                        this.looked_at = Some(Instant::now());
                        this.apply_threads(threads, cx);
                    }
                    Ok(Err(e)) => {
                        log::debug!("Social refresh: {e}");
                        this.left_if_gone(&e, cx);
                    }
                    Err(e) => log::warn!("Social refresh join: {e}"),
                }
                pace(this.on_screen(), this.focused, this.moved_at.elapsed() < MOVING)
            });
            let Ok(wait) = wait else { break };
            cx.background_executor().timer(wait).await;
        }));
    }

    fn start_presence_heartbeat(&mut self, cx: &mut Context<Self>) {
        let client = self.client.clone();
        let core = self.core.clone();
        self._presence_task = Some(cx.spawn(async move |this, cx| {
            loop {
                let (signed_in, share_presence) = this
                    .read_with(cx, |this, _| (this.user.is_some(), this.privacy.share_presence))
                    .unwrap_or((false, false));
                if !signed_in {
                    break;
                }
                // Deleted from another device: its sign-in may still work here for an hour.
                let c = client.clone();
                let mut gone = false;
                if let Ok(Err(e)) = runtime().spawn(async move { c.check_profile().await }).await {
                    gone = e == ACCOUNT_GONE;
                    let _ = this.update(cx, |this, cx| this.left_if_gone(&e, cx));
                }
                if share_presence && !gone {
                    let playing = core.player.state().playing;
                    let state = if playing { "music" } else { "app" };
                    let c = client.clone();
                    let _ = runtime()
                        .spawn(async move { c.publish_presence(state).await })
                        .await;
                }
                cx.background_executor().timer(Duration::from_secs(90)).await;
            }
        }));
    }

    fn apply_threads(&mut self, threads: Vec<ChatThread>, cx: &mut Context<Self>) {
        // An answer that comes after signing out.
        if self.user.is_none() {
            return;
        }
        // The first one to begin with, and when the open one is no longer there.
        let there = self.active_chat_id.as_ref().is_some_and(|id| threads.iter().any(|t| t.friend.chat_id == *id));
        if !there && self.on_screen() {
            self.active_chat_id = threads.first().map(|t| t.friend.chat_id.clone());
            if self.active_chat_id.is_some() {
                self.refresh_now(cx);
            }
        }
        // What moves: a message, or the friend writing one.
        let signs = |ts: &[ChatThread]| -> Vec<(Option<String>, i64)> {
            ts.iter().map(|t| (t.last_message.as_ref().map(|m| m.id.clone()), t.friend_typing_at_ms)).collect()
        };
        if signs(&threads) != signs(&self.threads) {
            self.moved_at = Instant::now();
        }
        self.outbox.retain(|m| {
            m.sent.as_ref().is_none_or(|id| {
                threads.iter().any(|t| t.friend.chat_id == m.chat_id && !t.messages.iter().chain(&t.last_message).any(|x| x.id == *id))
            })
        });
        self.threads = threads;
        self.read_open_chat(cx);
        cx.notify();
    }

    pub fn select_chat(&mut self, chat_id: String, cx: &mut Context<Self>) {
        if self.active_chat_id.as_deref() == Some(chat_id.as_str()) {
            return;
        }
        self.active_chat_id = Some(chat_id);
        self.moved_at = Instant::now();
        self.read_open_chat(cx);
        cx.notify();
        self.refresh_now(cx);
    }

    pub fn add_friend(&mut self, nickname: String, code: String, cx: &mut Context<Self>) {
        if self.busy_add || self.user.is_none() {
            return;
        }
        self.busy_add = true;
        self.error = None;
        cx.notify();
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let nick_opt = if nickname.trim().is_empty() {
                None
            } else {
                Some(nickname)
            };
            let res = runtime()
                .spawn(async move { client.add_friend(nick_opt.as_deref(), &code).await })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| {
                this.busy_add = false;
                match res {
                    Ok(chat_id) => {
                        this.active_chat_id = Some(chat_id);
                        this.error = None;
                        Toasts::say(tr("Amico aggiunto"), cx);
                        this.refresh_now(cx);
                    }
                    Err(e) if e == ACCOUNT_GONE => this.left_if_gone(&e, cx),
                    Err(e) => {
                        let msg = told(&e);
                        this.error = Some(msg.clone());
                        Toasts::say(msg, cx);
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    pub fn set_nickname(
        &mut self,
        chat_id: String,
        other_uid: String,
        nickname: String,
        cx: &mut Context<Self>,
    ) {
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move { client.set_nickname(&chat_id, &other_uid, &nickname).await })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| match res {
                Ok(()) => {
                    Toasts::say(tr("Soprannome aggiornato"), cx);
                    this.refresh_now(cx);
                }
                Err(e) => this.refused(e, cx),
            });
        })
        .detach();
    }

    pub fn notify_typing(&mut self, chat_id: String, typing: bool) {
        if self.user.is_none() {
            return;
        }
        if typing {
            let due = self
                .last_typing_sent
                .get(&chat_id)
                .is_none_or(|t| t.elapsed() >= Duration::from_secs(4));
            if !due {
                return;
            }
            self.last_typing_sent.insert(chat_id.clone(), Instant::now());
        } else {
            self.last_typing_sent.remove(&chat_id);
        }
        let client = self.client.clone();
        runtime().spawn(async move {
            let _ = client.set_typing(&chat_id, typing).await;
        });
    }

    #[allow(clippy::too_many_arguments)]
    pub fn send_message(
        &mut self,
        chat_id: String,
        text: String,
        track: Option<TrackRef>,
        playlist: Option<SharedPlaylist>,
        image: Option<String>,
        reply_to: Option<ChatReply>,
        cx: &mut Context<Self>,
    ) {
        if self.user.is_none() {
            return;
        }
        if self.threads.iter().any(|t| t.friend.chat_id == chat_id && t.friend.deleted) {
            Toasts::say(tr("Questo account è stato eliminato: non può ricevere messaggi"), cx);
            return;
        }
        self.last_typing_sent.remove(&chat_id);
        self.outgoing_key += 1;
        let key = self.outgoing_key;
        self.outbox.push(Outgoing { key, chat_id, text, track, playlist, image, reply_to, ..Default::default() });
        self.send_next(cx);
    }

    /// Sends the first message waiting, then the others: one at a time, as they were written.
    fn send_next(&mut self, cx: &mut Context<Self>) {
        cx.notify();
        if self.busy_send {
            return;
        }
        let Some(m) = self.outbox.iter().find(|m| !m.failed && m.sent.is_none()).cloned() else { return };
        self.busy_send = true;
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let key = m.key;
            let res = runtime()
                .spawn(async move {
                    client
                        .send_message(&m.chat_id, &m.text, m.track.as_ref(), m.playlist.as_ref(), m.image.as_deref(), m.reply_to.as_ref())
                        .await
                })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| {
                this.busy_send = false;
                // (None: signed out meanwhile.)
                if let Some(m) = this.outbox.iter_mut().find(|m| m.key == key) {
                    match res {
                        Ok(id) => {
                            m.sent = Some(id);
                            this.moved_at = Instant::now();
                            this.refresh_now(cx);
                        }
                        Err(e) => {
                            m.failed = true;
                            this.refused(e, cx);
                        }
                    }
                }
                this.send_next(cx);
            });
        })
        .detach();
    }

    /// Sends once more a message that did not leave.
    pub fn send_again(&mut self, key: u64, cx: &mut Context<Self>) {
        if let Some(m) = self.outbox.iter_mut().find(|m| m.key == key) {
            m.failed = false;
            self.send_next(cx);
        }
    }

    pub fn discard(&mut self, key: u64, cx: &mut Context<Self>) {
        self.outbox.retain(|m| m.key != key || !m.failed);
        cx.notify();
    }

    pub fn toggle_reaction(
        &mut self,
        chat_id: String,
        message_id: String,
        emoji: String,
        current_mine: Option<String>,
        cx: &mut Context<Self>,
    ) {
        let next = if current_mine.as_deref() == Some(emoji.as_str()) {
            None
        } else {
            Some(emoji)
        };
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move {
                    client
                        .set_reaction(&chat_id, &message_id, next.as_deref())
                        .await
                })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| match res {
                Ok(()) => this.refresh_now(cx),
                Err(e) => this.refused(e, cx),
            });
        })
        .detach();
    }

    pub fn delete_message(&mut self, chat_id: String, message_id: String, cx: &mut Context<Self>) {
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move { client.delete_message(&chat_id, &message_id).await })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| match res {
                Ok(()) => this.refresh_now(cx),
                Err(e) => this.refused(e, cx),
            });
        })
        .detach();
    }

    // ── Profiles, Notes, Moments & Privacy ──────────────────────────────────

    pub fn load_profile_bundle(&mut self, uid: String, cx: &mut Context<Self>) {
        if self.user.is_none() || uid.is_empty() {
            return;
        }
        let client = self.client.clone();
        let is_me = self.user.as_ref().is_some_and(|u| u.uid == uid);
        cx.spawn(async move |this, cx| {
            let u = uid.clone();
            let res = runtime()
                .spawn(async move {
                    let (prof, card, moments, friends) = tokio::join!(
                        async {
                            if is_me {
                                client.fetch_my_profile().await.ok()
                            } else {
                                client.fetch_profile(&u).await.ok().flatten()
                            }
                        },
                        client.fetch_card(&u),
                        client.fetch_moments(&u),
                        client.fetch_friends_of(&u),
                    );
                    (prof, card.ok().flatten(), moments.ok().unwrap_or_default(), friends.ok().flatten())
                })
                .await;
            if let Ok((prof, card, moments, friends)) = res {
                let _ = this.update(cx, |this, cx| {
                    if let Some(p) = prof {
                        if is_me {
                            this.my_profile = Some(p.clone());
                        }
                        this.profiles.insert(uid.clone(), p);
                    }
                    this.cards.insert(uid.clone(), card);
                    this.moments.insert(uid.clone(), moments);
                    this.friend_lists.insert(uid, friends);
                    cx.notify();
                });
            }
        })
        .detach();
    }

    pub fn save_profile(
        &mut self,
        name: String,
        username: String,
        bio: String,
        artists: Vec<TaggedArtist>,
        photo: PhotoChange,
        cx: &mut Context<Self>,
    ) {
        if self.busy_profile || self.user.is_none() {
            return;
        }
        self.busy_profile = true;
        cx.notify();
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move {
                    client
                        .save_profile(&name, &username, &bio, &artists, photo)
                        .await
                })
                .await;
            let _ = this.update(cx, |this, cx| {
                this.busy_profile = false;
                match res {
                    Ok(Ok(updated)) => {
                        if let Some(ref mut u) = this.user {
                            if !updated.name.is_empty() {
                                u.display_name = updated.name.clone();
                            }
                            u.photo_url = updated.photo_url.clone();
                        }
                        this.profiles.insert(updated.uid.clone(), updated.clone());
                        this.my_profile = Some(updated);
                        Toasts::say(tr("Profilo aggiornato"), cx);
                    }
                    Ok(Err(e)) => this.refused(e, cx),
                    Err(e) => Toasts::say(e.to_string(), cx),
                }
                cx.notify();
            });
        })
        .detach();
    }

    pub fn set_privacy(&mut self, next: PrivacyPrefs, cx: &mut Context<Self>) {
        let prev = self.privacy.clone();
        self.privacy = next.clone();
        save_privacy(&next);
        cx.notify();
        if self.user.is_none() {
            return;
        }
        let client = self.client.clone();
        let threads_entries: Vec<FriendEntry> = self
            .threads
            .iter()
            .filter(|t| !t.friend.deleted)
            .map(|t| FriendEntry {
                uid: t.friend.uid.clone(),
                name: t
                    .friend
                    .own_name
                    .clone()
                    .unwrap_or_else(|| t.friend.name.clone()),
                username: t.friend.username.clone().unwrap_or_default(),
            })
            .collect();
        let cur_state = self.core.player.state();
        let cur_track = cur_state.queue.get(cur_state.index.max(0) as usize).cloned();
        let playing = cur_state.playing;

        runtime().spawn(async move {
            if prev.share_listening && !next.share_listening {
                let _ = client.delete_shared_doc("now").await;
                let _ = client.delete_shared_doc("card").await;
            } else if !prev.share_listening && next.share_listening {
                let _ = client.publish_now_listening(cur_track.as_ref(), playing).await;
            }
            if prev.share_presence && !next.share_presence {
                let _ = client.delete_shared_doc("presence").await;
            } else if !prev.share_presence && next.share_presence {
                let _ = client
                    .publish_presence(if playing { "music" } else { "app" })
                    .await;
            }
            if prev.share_friends && !next.share_friends {
                let _ = client.delete_shared_doc("friends").await;
            } else if !prev.share_friends && next.share_friends {
                let _ = client.publish_friends(&threads_entries).await;
            }
        });
    }

    pub fn post_note(
        &mut self,
        text: String,
        track: Option<TrackRef>,
        tags: Vec<NoteTag>,
        cx: &mut Context<Self>,
    ) {
        if self.user.is_none() {
            return;
        }
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move { client.post_note(&text, track.as_ref(), &tags).await })
                .await;
            let _ = this.update(cx, |this, cx| match res {
                Ok(Ok(())) => {
                    Toasts::say(tr("Nota pubblicata"), cx);
                    this.my_note_at = None;
                    this.refresh_now(cx);
                }
                Ok(Err(e)) => this.refused(e, cx),
                Err(e) => Toasts::say(e.to_string(), cx),
            });
        })
        .detach();
    }

    pub fn delete_note(&mut self, cx: &mut Context<Self>) {
        if self.user.is_none() {
            return;
        }
        let kept = self.my_note.take();
        cx.notify();
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime().spawn(async move { client.delete_note().await }).await.unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| {
                match res {
                    Ok(()) => Toasts::say(tr("Nota rimossa"), cx),
                    // The friends still see it.
                    Err(e) => {
                        this.my_note = kept;
                        this.refused(e, cx);
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    pub fn post_moment(
        &mut self,
        image_data_uri: String,
        track: Option<TrackRef>,
        caption: String,
        cx: &mut Context<Self>,
    ) {
        let Some(uid) = self.user.as_ref().map(|u| u.uid.clone()) else {
            return;
        };
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move { client.post_moment(&image_data_uri, track.as_ref(), &caption).await })
                .await;
            let _ = this.update(cx, |this, cx| match res {
                Ok(Ok(_)) => {
                    Toasts::say(tr("Momento pubblicato"), cx);
                    this.load_profile_bundle(uid, cx);
                }
                Ok(Err(e)) => this.refused(e, cx),
                Err(e) => Toasts::say(e.to_string(), cx),
            });
        })
        .detach();
    }

    pub fn delete_moment(&mut self, moment_id: String, cx: &mut Context<Self>) {
        let Some(uid) = self.user.as_ref().map(|u| u.uid.clone()) else {
            return;
        };
        let client = self.client.clone();
        cx.spawn(async move |this, cx| {
            let res = runtime()
                .spawn(async move { client.delete_moment(&moment_id).await })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let _ = this.update(cx, |this, cx| match res {
                Ok(()) => {
                    this.load_profile_bundle(uid, cx);
                    Toasts::say(tr("Momento eliminato"), cx);
                }
                Err(e) => this.refused(e, cx),
            });
        })
        .detach();
    }

    // ── Voice note playback ─────────────────────────────────────────────────

    pub fn toggle_voice_note(
        &mut self,
        message_id: String,
        audio_data_uri: String,
        cx: &mut Context<Self>,
    ) {
        if self.playing_voice_id.as_deref() == Some(message_id.as_str()) {
            self.stop_voice_note(cx);
            return;
        }
        self.stop_voice_note(cx);
        // From someone else: only a small MP4/M4A container, played with the demuxer forced to MP4.
        let Some(bytes) = lfly_core::social::decode_data_uri(&audio_data_uri)
            .filter(|b| lfly_core::social::media::is_safe_voice(b))
        else {
            Toasts::say(tr("Nota vocale non leggibile"), cx);
            return;
        };
        let Some(cache) = lfly_core::cache_dir().map(|d| d.join("lfly").join("voice")) else {
            return;
        };
        let _ = std::fs::create_dir_all(&cache);
        let file = cache.join(format!("{}.m4a", lfly_core::social::media::safe_file_stem(&message_id)));
        if std::fs::write(&file, &bytes).is_err() {
            return;
        }

        if std::env::var_os("LFLY_MUTE").is_some() {
            return;
        }
        // Try ffplay, then mpv, then afplay (macOS) for compact AAC/M4A voice notes.
        let candidates: &[(&str, &[&str])] = if cfg!(target_os = "macos") {
            &[("afplay", &[]), ("ffplay", &["-nodisp", "-autoexit", "-loglevel", "quiet", "-f", "mov"])]
        } else {
            &[
                ("ffplay", &["-nodisp", "-autoexit", "-loglevel", "quiet", "-f", "mov"]),
                ("mpv", &["--no-video", "--really-quiet", "--demuxer=lavf", "--demuxer-lavf-format=mov", "--no-ytdl"]),
            ]
        };
        let mut spawned = None;
        for (bin, args) in candidates {
            let mut cmd = std::process::Command::new(bin);
            cmd.args(*args)
                .arg(&file)
                .stdin(std::process::Stdio::null())
                .stdout(std::process::Stdio::null())
                .stderr(std::process::Stdio::null());
            #[cfg(windows)]
            {
                use std::os::windows::process::CommandExt;
                cmd.creation_flags(0x0800_0000);
            }
            if let Ok(child) = cmd.spawn() {
                spawned = Some(child);
                break;
            }
        }
        if spawned.is_none() {
            // None installed (Windows has none of its own): the app's engine reads them too.
            match lfly_audio::Player::new(cache.join("player"), 1 << 20) {
                Ok(player) => {
                    let events = player.subscribe();
                    player.load(lfly_audio::Source::file(file), 0, true);
                    self.voice_player = Some((player, events));
                }
                Err(e) => {
                    log::warn!("voice note: {e}");
                    Toasts::say(tr("Installa ffplay o mpv per ascoltare le note vocali"), cx);
                    return;
                }
            }
        }

        self.playing_voice_id = Some(message_id.clone());
        self.voice_child = spawned;
        cx.notify();

        self._voice_task = Some(cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(Duration::from_millis(250)).await;
                let done = this
                    .update(cx, |this, cx| {
                        let exited = match this.voice_player.as_mut() {
                            Some((_, events)) => voice_over(events, cx),
                            None => this
                                .voice_child
                                .as_mut()
                                .is_none_or(|c| c.try_wait().ok().flatten().is_some()),
                        };
                        if exited {
                            this.voice_child = None;
                            this.voice_player = None;
                            if this.playing_voice_id.as_deref() == Some(message_id.as_str()) {
                                this.playing_voice_id = None;
                                cx.notify();
                            }
                            true
                        } else {
                            false
                        }
                    })
                    .unwrap_or(true);
                if done {
                    break;
                }
            }
        }));
    }

    pub fn stop_voice_note(&mut self, cx: &mut Context<Self>) {
        self._voice_task = None;
        self.voice_player = None;
        if let Some(mut c) = self.voice_child.take() {
            let _ = c.kill();
            let _ = c.wait();
        }
        if self.playing_voice_id.take().is_some() {
            cx.notify();
        }
    }

    fn on_playback_changed(
        &mut self,
        track: Option<TrackRef>,
        playing: bool,
        _cx: &mut Context<Self>,
    ) {
        if self.user.is_none() {
            return;
        }
        let key = (track.as_ref().map(|t| t.id.clone()), playing);
        if self.last_published_now.as_ref() == Some(&key) {
            return;
        }
        self.last_published_now = Some(key);
        let client = self.client.clone();
        let share_listening = self.privacy.share_listening;
        let share_presence = self.privacy.share_presence;
        runtime().spawn(async move {
            if share_listening {
                let _ = client.publish_now_listening(track.as_ref(), playing).await;
            }
            if share_presence {
                let _ = client
                    .publish_presence(if playing { "music" } else { "app" })
                    .await;
            }
        });
    }

    // ── Chat Jam (Host & Guest synchronized playback) ───────────────────────

    pub fn start_jam(
        &mut self,
        chat_id: String,
        friend_name: String,
        allow_guest_control: bool,
        cx: &mut Context<Self>,
    ) {
        if self.user.is_none() {
            return;
        }
        self.leave_jam(cx);
        let st = self.core.player.state();
        let idx = st.index.max(0) as usize;
        self.jam_track = st.queue.get(idx).cloned();
        self.jam_queue = st.queue.iter().take(JAM_MAX_QUEUE_WINDOW).cloned().collect();
        self.jam_index = idx;
        self.set_jam(JamSession::Host {
            chat_id: chat_id.clone(),
            friend_name,
            allow_guest_control,
        });
        cx.notify();

        let client = self.client.clone();
        let core = self.core.clone();
        let my_uid = self.user.as_ref().map(|u| u.uid.clone()).unwrap_or_default();
        let started_at_ms = now_ms();

        self._jam_task = Some(cx.spawn(async move |this, cx| {
            let mut seq: i64 = 0;
            let mut last_track_id: Option<String> = None;
            let mut last_playing: Option<bool> = None;
            let mut last_pos_ms: i64 = -1;
            let mut last_pushed_at = Instant::now() - Duration::from_secs(30);
            let mut last_queue_sig: u64 = 0;
            let mut last_cmd_id = String::new();
            let mut last_cmd_poll = Instant::now() - Duration::from_secs(10);

            loop {
                let allow_ctrl = match this.read_with(cx, |this, _| this.jam.clone()) {
                    Ok(JamSession::Host {
                        chat_id: ref cid,
                        allow_guest_control,
                        ..
                    }) if cid == &chat_id => allow_guest_control,
                    _ => break,
                };

                if last_cmd_poll.elapsed() >= Duration::from_millis(1100) {
                    last_cmd_poll = Instant::now();
                    let c = client.clone();
                    let cid = chat_id.clone();
                    if let Ok(Ok(Some(cmd))) =
                        runtime().spawn(async move { c.fetch_jam_cmd(&cid).await }).await
                    {
                        if cmd.id != last_cmd_id
                            && cmd.from != my_uid
                            && (cmd.at_ms == 0 || cmd.at_ms >= started_at_ms - 2_000)
                        {
                            last_cmd_id = cmd.id.clone();
                            if allow_ctrl {
                                match cmd.action.as_str() {
                                    "play" => core.player.run(CMD_PLAY, 0),
                                    "pause" => core.player.run(CMD_PAUSE, 0),
                                    "next" => core.player.run(CMD_NEXT, 0),
                                    "previous" => core.player.run(CMD_PREVIOUS, 0),
                                    "seek" => core.player.run(CMD_SEEK, cmd.position_ms),
                                    "queue_add" => {
                                        if let Some(t) = cmd.track {
                                            core.player.edit_queue(EDIT_ADD, vec![t], 0, 0);
                                        }
                                    }
                                    "queue_next" => {
                                        if let Some(t) = cmd.track {
                                            core.player.edit_queue(EDIT_NEXT, vec![t], 0, 0);
                                        }
                                    }
                                    "play_track" => {
                                        if let Some(t) = cmd.track {
                                            play_now(&core, t);
                                        }
                                    }
                                    _ => {}
                                }
                                last_pushed_at = Instant::now() - Duration::from_secs(30);
                            }
                        }
                    }
                }

                let st = core.player.state();
                let current_idx = st.index.max(0) as usize;
                let current_track = st.queue.get(current_idx).cloned();
                let cur_id = current_track.as_ref().map(|t| t.id.clone());
                let queue_sig = queue_signature(&st.queue, current_idx);
                let elapsed_ms = last_pushed_at.elapsed().as_millis() as i64;
                let expected_pos = if last_playing == Some(true) && last_pos_ms >= 0 {
                    last_pos_ms + elapsed_ms
                } else {
                    last_pos_ms
                };
                let seeked = last_pos_ms >= 0 && (st.position_ms - expected_pos).abs() > 1_100;
                let interval = if st.playing {
                    Duration::from_millis(2_500)
                } else {
                    Duration::from_secs(14)
                };
                let changed = cur_id != last_track_id
                    || Some(st.playing) != last_playing
                    || queue_sig != last_queue_sig
                    || seeked
                    || last_pushed_at.elapsed() >= interval;

                if changed {
                    seq += 1;
                    last_track_id = cur_id;
                    last_playing = Some(st.playing);
                    last_pos_ms = st.position_ms;
                    last_queue_sig = queue_sig;
                    last_pushed_at = Instant::now();

                    let (win_q, win_idx) =
                        lfly_core::social::chat::build_queue_window(&st.queue, current_idx);
                    let _ = this.update(cx, |this, cx| {
                        this.jam_track = current_track.clone();
                        this.jam_queue = win_q;
                        this.jam_index = win_idx;
                        cx.notify();
                    });

                    let c = client.clone();
                    let cid = chat_id.clone();
                    let q = st.queue.clone();
                    let ct = current_track.clone();
                    let playing = st.playing;
                    let pos = st.position_ms;
                    let _ = runtime()
                        .spawn(async move {
                            c.push_jam_host(
                                &cid,
                                allow_ctrl,
                                playing,
                                pos,
                                seq,
                                ct.as_ref(),
                                &q,
                                current_idx,
                            )
                            .await
                        })
                        .await;
                }

                cx.background_executor().timer(Duration::from_millis(550)).await;
            }
        }));
    }

    pub fn join_jam(&mut self, chat_id: String, friend_name: String, cx: &mut Context<Self>) {
        if self.user.is_none() {
            return;
        }
        self.leave_jam(cx);
        // A Jam plays on this computer: it no longer controls another device.
        if let Some(connect) = ConnectModel::try_entity(cx) {
            if connect.read(cx).following.is_some() {
                connect.update(cx, |c, cx| c.disconnect(cx));
            }
        }
        let preview = self
            .threads
            .iter()
            .find(|t| t.friend.chat_id == chat_id)
            .and_then(|t| t.jam.clone());
        let host_name = preview
            .as_ref()
            .map(|p| p.host_name.clone())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| friend_name.clone());
        let allow_guest_control = preview.as_ref().is_none_or(|p| p.allow_guest_control);
        let is_playing = preview.as_ref().is_some_and(|p| p.is_playing);
        self.jam_track = preview.and_then(|p| p.track);
        self.jam_queue.clear();
        self.jam_index = 0;

        self.set_jam(JamSession::Guest {
            chat_id: chat_id.clone(),
            friend_name: friend_name.clone(),
            host_name,
            allow_guest_control,
            is_playing,
        });
        let (host, mut wishes) = tokio::sync::mpsc::unbounded_channel();
        self.core.follow_jam(Some(host));
        cx.spawn(async move |this, cx| {
            while let Some(wish) = wishes.recv().await {
                if this.update(cx, |this, cx| this.ask_host(wish, cx)).is_err() {
                    break;
                }
            }
        })
        .detach();
        cx.notify();

        let client = self.client.clone();
        let core = self.core.clone();
        let my_uid = self.user.as_ref().map(|u| u.uid.clone()).unwrap_or_default();

        self._jam_task = Some(cx.spawn(async move |this, cx| {
            let mut last_track_id: Option<String> = None;
            loop {
                let (still_guest, nudge_ms) = this
                    .read_with(cx, |this, _| {
                        let ok = matches!(
                            this.jam,
                            JamSession::Guest { chat_id: ref cid, .. } if cid == &chat_id
                        );
                        (ok, this.jam_nudge_ms)
                    })
                    .unwrap_or((false, 0));
                if !still_guest {
                    break;
                }

                let c = client.clone();
                let cid = chat_id.clone();
                let fetched = runtime()
                    .spawn(async move { c.fetch_jam(&cid).await })
                    .await;

                if let Ok(Ok(snap_opt)) = fetched {
                    match snap_opt {
                        Some(snap) if snap.active && snap.host_uid != my_uid => {
                            let _ = this.update(cx, |this, cx| {
                                if let JamSession::Guest {
                                    host_name,
                                    allow_guest_control,
                                    is_playing,
                                    ..
                                } = &mut this.jam
                                {
                                    if !snap.host_name.is_empty() {
                                        *host_name = snap.host_name.clone();
                                    }
                                    *allow_guest_control = snap.allow_guest_control;
                                    *is_playing = snap.is_playing;
                                }
                                this.jam_track = snap.track.clone();
                                this.jam_queue = snap.queue.clone();
                                this.jam_index = snap.current_index;
                                cx.notify();
                            });

                            if let Some(track) = snap.track {
                                let elapsed = if snap.is_playing {
                                    (now_ms() - snap.updated_at_ms).clamp(0, JAM_SILENT_MS)
                                } else {
                                    0
                                };
                                let target_pos = (snap.position_ms + elapsed + nudge_ms).max(0);
                                // A host heard no more (a phone in a tunnel): its song goes on here
                                // instead of starting over from the last place it told.
                                let silent = snap.is_playing && now_ms() - snap.updated_at_ms > JAM_SILENT_MS;
                                let track_changed =
                                    last_track_id.as_deref() != Some(track.id.as_str());
                                let local = core.player.state();
                                let local_cur = local.queue.get(local.index.max(0) as usize);
                                let local_diff_track =
                                    local_cur.map(|t| t.id.as_str()) != Some(track.id.as_str());

                                if track_changed || local_diff_track {
                                    last_track_id = Some(track.id.clone());
                                    let (q, idx) = if snap.queue.is_empty() {
                                        (vec![track], 0)
                                    } else {
                                        let idx = snap.current_index.min(snap.queue.len() - 1);
                                        (snap.queue, idx as i32)
                                    };
                                    core.player.play_queue(q, idx, target_pos, snap.is_playing);
                                } else {
                                    // What is wanted here, not what is heard: a song waiting for an
                                    // output device is not asked again at every snapshot.
                                    if core.player.is_playing() != snap.is_playing {
                                        core.player.run(
                                            if snap.is_playing { CMD_PLAY } else { CMD_PAUSE },
                                            0,
                                        );
                                    }
                                    let drift = (local.position_ms - target_pos).abs();
                                    // (Nor while the song, or the place asked before, still loads.)
                                    if drift > 1_800 && !silent && !core.player.settling() {
                                        core.player.run(CMD_SEEK, target_pos);
                                    }
                                }
                            }
                        }
                        _ => {
                            let _ = this.update(cx, |this, cx| {
                                this.set_jam(JamSession::Idle);
                                this.jam_track = None;
                                this.jam_queue.clear();
                                this._jam_task = None;
                                Toasts::say(tr("La Jam è terminata"), cx);
                                cx.notify();
                            });
                            break;
                        }
                    }
                }

                cx.background_executor().timer(Duration::from_millis(1400)).await;
            }
        }));
    }

    pub fn set_allow_guest_control(&mut self, allowed: bool, cx: &mut Context<Self>) {
        if let JamSession::Host { allow_guest_control, .. } = &mut self.jam {
            *allow_guest_control = allowed;
            cx.notify();
        }
    }

    pub fn set_jam_nudge_ms(&mut self, ms: i64, cx: &mut Context<Self>) {
        let clamped = ms.clamp(-500, 500);
        self.jam_nudge_ms = clamped;
        let _ = lfly_core::store::set(NUDGE_STORE_KEY, &serde_json::json!(clamped));
        cx.notify();
    }

    pub fn add_track_to_jam(&mut self, track: TrackRef, as_next: bool, cx: &mut Context<Self>) {
        match &self.jam {
            JamSession::Host { .. } => {
                if self.core.player.state().queue.is_empty() {
                    self.core.player.play_queue(vec![track], 0, 0, true);
                } else {
                    self.core.player.edit_queue(
                        if as_next { EDIT_NEXT } else { EDIT_ADD },
                        vec![track],
                        0,
                        0,
                    );
                }
                Toasts::say(tr("Brano aggiunto alla Jam"), cx);
            }
            JamSession::Guest { allow_guest_control: true, .. } => {
                self.send_guest_command(
                    if as_next { "queue_next" } else { "queue_add" },
                    0,
                    Some(track),
                );
                Toasts::say(tr("Brano aggiunto alla Jam"), cx);
            }
            _ => {}
        }
    }

    pub fn play_track_in_jam(&mut self, track: TrackRef) {
        match &self.jam {
            JamSession::Host { .. } => play_now(&self.core, track),
            JamSession::Guest { allow_guest_control: true, .. } => {
                self.send_guest_command("play_track", 0, Some(track));
            }
            _ => {}
        }
    }

    pub fn send_guest_command(
        &mut self,
        action: &'static str,
        position_ms: i64,
        track: Option<TrackRef>,
    ) {
        let JamSession::Guest {
            ref chat_id,
            allow_guest_control: true,
            ..
        } = self.jam
        else {
            return;
        };
        let cid = chat_id.clone();
        let client = self.client.clone();
        runtime().spawn(async move {
            let _ = client
                .send_jam_cmd(&cid, action, position_ms, track.as_ref())
                .await;
        });
    }

    /// What the listener asked for while following a Jam (`Core::wished`): it goes to the host, when
    /// they let their guests choose.
    fn ask_host(&mut self, wish: Wish, cx: &mut Context<Self>) {
        let JamSession::Guest { allow_guest_control, is_playing, .. } = self.jam else { return };
        if !allow_guest_control {
            return Toasts::say(tr("Solo chi ospita la Jam può cambiare la musica"), cx);
        }
        match wish {
            Wish::Command(action, value) => match action.as_str() {
                CMD_PLAY => self.send_guest_command("play", 0, None),
                CMD_PAUSE => self.send_guest_command("pause", 0, None),
                CMD_TOGGLE => self.send_guest_command(if is_playing { "pause" } else { "play" }, 0, None),
                CMD_NEXT => self.send_guest_command("next", 0, None),
                CMD_PREVIOUS => self.send_guest_command("previous", 0, None),
                CMD_SEEK => self.send_guest_command("seek", value.max(0), None),
                CMD_SKIP_TO => {
                    if let Some(t) = self.core.player.state().queue.get(value.max(0) as usize).cloned() {
                        self.send_guest_command("play_track", 0, Some(t));
                    }
                }
                _ => Toasts::say(tr("La coda della Jam è di chi la ospita"), cx),
            },
            Wish::Play(t) => {
                self.send_guest_command("play_track", 0, Some(t));
                Toasts::say(tr("Brano mandato alla Jam"), cx);
            }
            Wish::Add(tracks, next) => match <[TrackRef; 1]>::try_from(tracks) {
                Ok([t]) => self.add_track_to_jam(t, next, cx),
                Err(_) => Toasts::say(tr("In una Jam si aggiunge un brano alla volta"), cx),
            },
            Wish::Arrange => Toasts::say(tr("La coda della Jam è di chi la ospita"), cx),
        }
    }

    /// Something on this computer takes the place of the music of the Jam it follows, if any.
    pub fn leave_as_guest(cx: &mut App) {
        if let Some(social) = Self::try_entity(cx) {
            if matches!(social.read(cx).jam, JamSession::Guest { .. }) {
                social.update(cx, |s, cx| s.leave_jam(cx));
            }
        }
    }

    /// The only place that changes [SocialModel::jam]: out of a Jam the controls are this
    /// computer's again, and its player goes on by itself.
    fn set_jam(&mut self, jam: JamSession) {
        self.core.follow_jam(None);
        self.jam = jam;
    }

    pub fn leave_jam(&mut self, cx: &mut Context<Self>) {
        let prev = self.jam.clone();
        self.set_jam(JamSession::Idle);
        self.jam_track = None;
        self.jam_queue.clear();
        self.jam_index = 0;
        self._jam_task = None;
        if let JamSession::Host { chat_id, .. } = prev {
            let client = self.client.clone();
            runtime().spawn(async move {
                let _ = client.end_jam(&chat_id).await;
            });
        }
        cx.notify();
    }
}

/// Plays [track] here: from the queue when it is in there, else put right after the song playing.
/// The rest of the queue stays.
fn play_now(core: &Core, track: TrackRef) {
    let place = || core.player.state().queue.iter().position(|t| t.id == track.id);
    if place().is_none() {
        if core.player.state().index < 0 {
            return core.player.play_queue(vec![track], 0, 0, true);
        }
        core.player.edit_queue(EDIT_NEXT, vec![track.clone()], 0, 0);
    }
    if let Some(i) = place() {
        core.player.run(CMD_SKIP_TO, i as i64);
    }
}

fn queue_signature(queue: &[TrackRef], index: usize) -> u64 {
    use std::hash::{Hash, Hasher};
    let mut h = std::collections::hash_map::DefaultHasher::new();
    index.hash(&mut h);
    for t in queue.iter().take(JAM_MAX_QUEUE_WINDOW) {
        t.id.hash(&mut h);
    }
    h.finish()
}
