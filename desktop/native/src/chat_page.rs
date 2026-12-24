//! Friends, 1-to-1 Chat, 24h Musical Notes, Profiles, Moments, "Now Listening" and
//! synchronized Chat Jam page (`Route::Chat`).
//!
//! Styled 1:1 with the mobile LFly Social visual language (`ChatPink` #FF6B9A,
//! `ChatPurple` #A66BFF, `ChatMint` #6BFFD8, Instagram-style Notes bar, gradient avatar rings,
//! violet-to-pink outgoing bubbles, 230px song & photo cards, typing indicator, read receipts,
//! and right-side Profile / Info / Jam inspector drawer).

use std::sync::Arc;

use chrono::{Local, TimeZone};
use gpui_kit::component::input::{Input, InputEvent, InputState};
use gpui_kit::prelude::FluentBuilder;
use gpui_kit::*;
use lfly_connect::protocol::TrackRef;
use lfly_core::social::{
    now_ms, ChatMessage, ChatReply, ChatThread, NoteTag, PhotoChange, SharedPlaylist,
};

use crate::core::{runtime, Core};
use crate::covers::Covers;
use crate::glass;
use crate::i18n::{tr, trf};
use crate::icons::icon;
use crate::library_model::LibraryModel;
use crate::look::Look;
use crate::nav::Nav;
use crate::player_model::PlayerModel;
use crate::social::{JamSession, Outgoing, SocialModel};
use crate::toast::Toasts;

/// Signature LFly Social colours (`ChatParts.kt`): kept consistent across themes.
pub(crate) fn chat_pink() -> Hsla {
    rgb(0xff6b9a).into()
}
pub(crate) fn chat_purple() -> Hsla {
    rgb(0xa66bff).into()
}
pub(crate) fn jam_green() -> Hsla {
    rgb(0x2ed573).into()
}

/// Deterministic HSL avatar backdrop matching `ProfileAvatar` on Android.
pub(crate) fn avatar_hue_color(seed: &str) -> Hsla {
    let mut h: u32 = 0;
    for b in seed.bytes() {
        h = h.wrapping_mul(31).wrapping_add(b as u32);
    }
    let hue = ((h & 0x7fff_ffff) % 360) as f32 / 360.0;
    hsla(hue, 0.45, 0.42, 1.0)
}

#[derive(Clone, Debug, PartialEq)]
pub(crate) enum Drawer {
    Profile { uid: String, own: bool, tab: usize },
    ChatInfo { chat_id: String, media_tab: usize },
    Jam { chat_id: String },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum SongPickTarget {
    ChatAttach,
    JamAdd,
    NoteTrack,
}

#[derive(Clone, Debug)]
pub(crate) enum Modal {
    EditProfile {
        photo_change: PhotoChange,
        preview_photo: Option<String>,
    },
    MyNote {
        track: Option<TrackRef>,
        tags: Vec<NoteTag>,
    },
    FriendNote {
        chat_id: String,
    },
    SongPicker {
        target: SongPickTarget,
    },
    PlaylistPicker,
    SharedPlaylistView {
        playlist: SharedPlaylist,
        from: Option<String>,
    },
    PhotoLightbox {
        image: String,
        caption: Option<String>,
        track: Option<TrackRef>,
        moment_id: Option<String>,
        own_moment: bool,
    },
    NewMoment {
        image: String,
        include_track: bool,
    },
}

#[derive(Clone, Copy)]
pub(crate) struct Ink {
    pub(crate) light: bool,
    pub(crate) text: Hsla,
    pub(crate) text2: Hsla,
    pub(crate) text3: Hsla,
    pub(crate) border: Hsla,
    pub(crate) fill: Hsla,
    pub(crate) bubble_in: Hsla,
    pub(crate) surface: Hsla,
    pub(crate) sheet: Hsla,
}

/// What was being written in a conversation, kept while another one is open.
#[derive(Default)]
struct Draft {
    text: SharedString,
    reply_to: Option<ChatReply>,
    track: Option<TrackRef>,
    playlist: Option<SharedPlaylist>,
    image: Option<String>,
}

/// The page's margins, and the space between its columns.
const PAGE_PAD: f32 = 20.;
/// Over the page: the search and the window's buttons, and the player bar.
pub(crate) const TOP_ROOM: f32 = 64.;
pub(crate) const BAR_ROOM: f32 = 114.;
const COLUMN_GAP: f32 = 14.;
/// The friends' list: as wide as it likes to be, and as narrow as it can get.
const LIST_W: f32 = 326.;
const LIST_MIN: f32 = 232.;
/// The conversation needs this much to be read and written in.
const CHAT_MIN: f32 = 320.;
/// The panel on the right (Jam, info, profile).
pub(crate) const DRAWER_W: f32 = 340.;
/// Beside the messages: the conversation's edge and margins.
const CHAT_PAD: f32 = 18.;
/// The friend's picture and the space after it.
const AVATAR_ROOM: f32 = 36.;

/// How the columns share the page's width. A panel opened where there is no room for all three
/// takes the place of the friends' list, and in a small window of the conversation too: both are
/// back when it is closed. (It used to squeeze the conversation: 130 px of it were left in a
/// window of the usual size, with no field to write in.)
#[derive(Clone, Copy, Debug, PartialEq)]
struct Columns {
    list: Option<f32>,
    chat: Option<f32>,
}

fn columns(page_w: f32, panel: bool) -> Columns {
    let room = (page_w - 2. * PAGE_PAD).max(LIST_MIN);
    let beside = |room: f32| {
        let list = (room - COLUMN_GAP - CHAT_MIN).clamp(LIST_MIN, LIST_W);
        Columns { list: Some(list), chat: Some((room - COLUMN_GAP - list).max(0.)) }
    };
    if !panel {
        return beside(room);
    }
    let left = room - DRAWER_W - COLUMN_GAP;
    if left >= LIST_W + COLUMN_GAP + CHAT_MIN {
        beside(left)
    } else if left >= CHAT_MIN {
        Columns { list: None, chat: Some(left) }
    } else {
        Columns { list: None, chat: None }
    }
}

pub struct ChatPage {
    pub(crate) core: Arc<Core>,
    pub(crate) player: Entity<PlayerModel>,
    pub(crate) library: Entity<LibraryModel>,
    pub(crate) nav: Entity<Nav>,
    pub(crate) covers: Entity<Covers>,
    pub(crate) look: Entity<Look>,
    // Inputs
    pub(crate) msg_input: Entity<InputState>,
    pub(crate) code_input: Entity<InputState>,
    pub(crate) nick_input: Entity<InputState>,
    pub(crate) filter_input: Entity<InputState>,
    pub(crate) info_search_input: Entity<InputState>,
    pub(crate) info_nick_input: Entity<InputState>,
    pub(crate) edit_name_input: Entity<InputState>,
    pub(crate) edit_user_input: Entity<InputState>,
    pub(crate) edit_bio_input: Entity<InputState>,
    pub(crate) note_input: Entity<InputState>,
    pub(crate) note_reply_input: Entity<InputState>,
    pub(crate) song_search_input: Entity<InputState>,
    pub(crate) moment_caption_input: Entity<InputState>,
    // State
    /// The width the page is laid out for (the window tells it).
    pub(crate) page_width: f32,
    pub(crate) msg_scroll: ScrollHandle,
    /// The conversation shown and the last thing in it: another one scrolls down to it.
    last_scroll_key: Option<(String, Option<String>, Option<u64>)>,
    pub(crate) add_open: bool,
    pub(crate) reply_to: Option<ChatReply>,
    pub(crate) attach_track: Option<TrackRef>,
    pub(crate) attach_playlist: Option<SharedPlaylist>,
    pub(crate) attach_image: Option<String>,
    /// The conversation the composer is on, and what waits in the others.
    draft_of: Option<String>,
    drafts: std::collections::HashMap<String, Draft>,
    pub(crate) expanded_time_id: Option<String>,
    pub(crate) drawer: Option<Drawer>,
    pub(crate) modal: Option<Modal>,
    /// The note being written, while its song is being chosen: its song and who is tagged.
    pub(crate) note_draft: (Option<TrackRef>, Vec<NoteTag>),
    /// A friend's code was sent and its answer is awaited.
    adding: bool,
    pub(crate) editing_nick: bool,
    pub(crate) song_results: Vec<TrackRef>,
    pub(crate) song_searching: bool,
    /// What there is to say about a search that found no songs.
    pub(crate) song_none: Option<String>,
    pub(crate) song_search_seq: u64,
    /// The messages of the open chat and when each arrived while it was open (None: there when
    /// it opened), so only new ones come in.
    msg_seen: std::collections::HashMap<String, Option<std::time::Instant>>,
    msg_seen_chat: Option<String>,
    _subs: Vec<Subscription>,
}

impl ChatPage {
    pub fn new(
        core: Arc<Core>,
        player: Entity<PlayerModel>,
        library: Entity<LibraryModel>,
        nav: Entity<Nav>,
        covers: Entity<Covers>,
        look: Entity<Look>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Self {
        let msg_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Scrivi un messaggio…")));
        let code_input = cx.new(|cx| InputState::new(window, cx).placeholder("XXXX-XXXX"));
        let nick_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Nome (opzionale)")));
        let filter_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Cerca amici…")));
        let info_search_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Cerca nella chat…")));
        let info_nick_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Soprannome…")));
        let edit_name_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Nome")));
        let edit_user_input = cx.new(|cx| InputState::new(window, cx).placeholder("username"));
        let edit_bio_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Scrivi qualcosa su di te…")));
        let note_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Lascia una nota (max 60 caratteri)…")));
        let note_reply_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Rispondi alla nota…")));
        let song_search_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Cerca un brano su YouTube Music…")));
        let moment_caption_input = cx.new(|cx| InputState::new(window, cx).placeholder(tr("Aggiungi una didascalia…")));

        let mut subs = vec![
            cx.observe(&look, |_, _, cx| cx.notify()),
            cx.observe(&covers, |_, _, cx| cx.notify()),
            cx.observe(&player, |_, _, cx| cx.notify()),
            cx.observe(&library, |_, _, cx| cx.notify()),
            cx.observe_in(&SocialModel::entity(cx), window, |this: &mut Self, _, window, cx| {
                this.follow_chat(window, cx);
                this.friend_added(window, cx);
                cx.notify();
            }),
            cx.observe(&msg_input, |_, _, cx| cx.notify()),
            cx.observe(&filter_input, |_, _, cx| cx.notify()),
            cx.observe(&info_search_input, |_, _, cx| cx.notify()),
            cx.observe(&note_input, |_, _, cx| cx.notify()),
            cx.observe(&note_reply_input, |_, _, cx| cx.notify()),
        ];

        subs.push(cx.subscribe_in(&msg_input, window, |this, state, ev: &InputEvent, window, cx| {
            match ev {
                InputEvent::PressEnter { .. } => {
                    this.submit_composer(window, cx);
                }
                InputEvent::Change => {
                    let has = !state.read(cx).value().trim().is_empty();
                    if let Some(cid) = SocialModel::entity(cx).read(cx).active_chat_id.clone() {
                        SocialModel::entity(cx).update(cx, |s, _| s.notify_typing(cid, has));
                    }
                }
                _ => {}
            }
        }));
        subs.push(cx.subscribe_in(&code_input, window, |this, _, ev: &InputEvent, _, cx| {
            if matches!(ev, InputEvent::PressEnter { .. }) {
                this.submit_add_friend(cx);
            }
        }));
        subs.push(cx.subscribe_in(&nick_input, window, |this, _, ev: &InputEvent, _, cx| {
            if matches!(ev, InputEvent::PressEnter { .. }) {
                this.submit_add_friend(cx);
            }
        }));
        subs.push(cx.subscribe_in(&song_search_input, window, |this, state, ev: &InputEvent, _, cx| {
            if matches!(ev, InputEvent::PressEnter { .. }) {
                let q = state.read(cx).value().trim().to_string();
                if !q.is_empty() {
                    this.run_song_search(q, cx);
                }
            }
        }));
        subs.push(cx.subscribe_in(&note_reply_input, window, |this, state, ev: &InputEvent, window, cx| {
            if matches!(ev, InputEvent::PressEnter { .. }) {
                let txt = state.read(cx).value().trim().to_string();
                if !txt.is_empty() {
                    if let Some(Modal::FriendNote { chat_id }) = this.modal.clone() {
                        this.reply_to_friend_note(chat_id, txt, window, cx);
                    }
                }
            }
        }));

        Self {
            core,
            player,
            library,
            nav,
            covers,
            look,
            msg_input,
            code_input,
            nick_input,
            filter_input,
            info_search_input,
            info_nick_input,
            edit_name_input,
            edit_user_input,
            edit_bio_input,
            note_input,
            note_reply_input,
            song_search_input,
            moment_caption_input,
            page_width: 852.,
            msg_scroll: ScrollHandle::new(),
            last_scroll_key: None,
            add_open: false,
            reply_to: None,
            attach_track: None,
            attach_playlist: None,
            attach_image: None,
            draft_of: None,
            drafts: Default::default(),
            expanded_time_id: None,
            drawer: None,
            modal: None,
            note_draft: Default::default(),
            adding: false,
            editing_nick: false,
            song_results: Vec::new(),
            song_searching: false,
            song_none: None,
            song_search_seq: 0,
            msg_seen: Default::default(),
            msg_seen_chat: None,
            _subs: subs,
        }
    }

    /// Another conversation is open: its own draft comes in the composer, and what was being
    /// written (to someone else) waits in the one before.
    fn follow_chat(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let social = SocialModel::entity(cx);
        let open = social.read(cx).active_chat_id.clone();
        // Signed out: nothing of that account stays.
        if social.read(cx).user.is_none() {
            self.drafts.clear();
            self.draft_of = None;
            self.drawer = None;
            self.modal = None;
        }
        if open == self.draft_of {
            return;
        }
        let draft = Draft {
            text: self.msg_input.read(cx).value(),
            reply_to: self.reply_to.take(),
            track: self.attach_track.take(),
            playlist: self.attach_playlist.take(),
            image: self.attach_image.take(),
        };
        if let Some(before) = self.draft_of.take() {
            if !draft.text.trim().is_empty() {
                social.update(cx, |s, _| s.notify_typing(before.clone(), false));
            }
            self.drafts.insert(before, draft);
        }
        let next = open.as_ref().and_then(|id| self.drafts.remove(id)).unwrap_or_default();
        self.draft_of = open;
        (self.reply_to, self.attach_track, self.attach_playlist, self.attach_image) = (next.reply_to, next.track, next.playlist, next.image);
        self.msg_input.update(cx, |i, cx| i.set_value(next.text, window, cx));
        // The details shown are those of the conversation beside them.
        if matches!(self.drawer, Some(Drawer::ChatInfo { .. })) {
            let friend = social.read(cx).threads.iter().find(|t| self.draft_of.as_ref() == Some(&t.friend.chat_id)).map(|t| (t.friend.chat_id.clone(), t.friend.uid.clone()));
            match friend {
                Some((chat, uid)) => self.open_chat_info(chat, uid, cx),
                None => self.drawer = None,
            }
        }
    }

    /// Closes the dialog; the one for a note's song goes back to its note.
    pub(crate) fn close_modal(&mut self, cx: &mut Context<Self>) {
        self.modal = match self.modal.take() {
            Some(Modal::SongPicker { target: SongPickTarget::NoteTrack }) => {
                let (track, tags) = std::mem::take(&mut self.note_draft);
                Some(Modal::MyNote { track, tags })
            }
            _ => None,
        };
        cx.notify();
    }

    /// Esc: the dialog, or the panel, or the answer being written. Whether there was any.
    pub(crate) fn escape(&mut self, cx: &mut Context<Self>) -> bool {
        if self.modal.is_some() {
            self.close_modal(cx);
            return true;
        }
        let any = std::mem::take(&mut self.add_open) || self.drawer.take().is_some() || self.reply_to.take().is_some();
        if any {
            cx.notify();
        }
        any
    }

    /// The friend's code was accepted: its form is done with. Refused (a wrong letter, no
    /// connection), what was typed stays there to be corrected.
    fn friend_added(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let (busy, refused) = {
            let s = SocialModel::entity(cx).read(cx);
            (s.busy_add, s.error.is_some())
        };
        if !self.adding || busy {
            return;
        }
        self.adding = false;
        if !refused {
            self.code_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
            self.nick_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
            self.add_open = false;
        }
    }

    pub(crate) fn submit_composer(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let text = self.msg_input.read(cx).value().trim().to_string();
        if text.is_empty()
            && self.attach_track.is_none()
            && self.attach_playlist.is_none()
            && self.attach_image.is_none()
        {
            return;
        }
        let social = SocialModel::entity(cx);
        let Some(chat_id) = social.read(cx).active_chat_id.clone() else {
            return;
        };
        let track = self.attach_track.take();
        let playlist = self.attach_playlist.take();
        let image = self.attach_image.take();
        let reply = self.reply_to.take();
        self.msg_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
        social.update(cx, |s, cx| {
            s.send_message(chat_id, text, track, playlist, image, reply, cx);
        });
        cx.notify();
    }

    pub(crate) fn submit_add_friend(&mut self, cx: &mut Context<Self>) {
        let code = self.code_input.read(cx).value().trim().to_string();
        let nick = self.nick_input.read(cx).value().trim().to_string();
        if code.is_empty() {
            return;
        }
        self.adding = true;
        SocialModel::entity(cx).update(cx, |s, cx| s.add_friend(nick, code, cx));
        cx.notify();
    }

    pub(crate) fn open_profile(&mut self, uid: String, own: bool, cx: &mut Context<Self>) {
        SocialModel::entity(cx).update(cx, |s, cx| s.load_profile_bundle(uid.clone(), cx));
        self.drawer = Some(Drawer::Profile { uid, own, tab: 0 });
        cx.notify();
    }

    pub(crate) fn open_chat_info(&mut self, chat_id: String, uid: String, cx: &mut Context<Self>) {
        SocialModel::entity(cx).update(cx, |s, cx| s.load_profile_bundle(uid, cx));
        self.editing_nick = false;
        self.drawer = Some(Drawer::ChatInfo { chat_id, media_tab: 0 });
        cx.notify();
    }

    pub(crate) fn open_jam_drawer(&mut self, chat_id: String, cx: &mut Context<Self>) {
        self.drawer = Some(Drawer::Jam { chat_id });
        cx.notify();
    }

    pub(crate) fn open_edit_profile(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let social = SocialModel::entity(cx);
        let (name, username, bio, photo) = {
            let s = social.read(cx);
            let p = s.my_profile.as_ref();
            let u = s.user.as_ref();
            (
                p.map(|p| p.name.clone())
                    .filter(|s| !s.is_empty())
                    .or_else(|| u.map(|u| u.display_name.clone()))
                    .unwrap_or_default(),
                p.map(|p| p.username.clone()).unwrap_or_default(),
                p.map(|p| p.bio.clone()).unwrap_or_default(),
                p.and_then(|p| p.photo_url.clone())
                    .or_else(|| u.and_then(|u| u.photo_url.clone())),
            )
        };
        self.edit_name_input.update(cx, |i, cx| i.set_value(name, window, cx));
        self.edit_user_input.update(cx, |i, cx| i.set_value(username, window, cx));
        self.edit_bio_input.update(cx, |i, cx| i.set_value(bio, window, cx));
        self.modal = Some(Modal::EditProfile {
            photo_change: PhotoChange::Keep,
            preview_photo: photo,
        });
        cx.notify();
    }

    pub(crate) fn open_my_note_modal(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let existing = SocialModel::entity(cx).read(cx).my_note.clone();
        let cur_track = self.player.read(cx).current().cloned();
        let (text, track, tags) = match existing {
            Some(n) => (n.text, n.track, n.tags),
            None => (String::new(), cur_track, Vec::new()),
        };
        self.note_input.update(cx, |i, cx| i.set_value(text, window, cx));
        self.modal = Some(Modal::MyNote { track, tags });
        cx.notify();
    }

    pub(crate) fn open_song_picker(&mut self, target: SongPickTarget, window: &mut Window, cx: &mut Context<Self>) {
        self.song_search_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
        self.song_results.clear();
        self.song_searching = false;
        self.song_none = None;
        self.song_search_seq += 1;
        self.modal = Some(Modal::SongPicker { target });
        cx.notify();
    }

    pub(crate) fn run_song_search(&mut self, query: String, cx: &mut Context<Self>) {
        self.song_search_seq += 1;
        let mine = self.song_search_seq;
        self.song_searching = true;
        self.song_none = None;
        cx.notify();
        let core = self.core.clone();
        cx.spawn(async move |this, cx| {
            let asked = query.clone();
            let res = runtime()
                .spawn(async move { lfly_core::pages::search(&core.yt, asked).await })
                .await
                .unwrap_or_else(|e| Err(e.to_string()));
            let (tracks, failed): (Vec<TrackRef>, _) = match res {
                Ok(page) => (page.songs.iter().filter_map(crate::core::track_ref).take(16).collect(), None),
                Err(e) => (Vec::new(), Some(e)),
            };
            let _ = this.update(cx, |this, cx| {
                if this.song_search_seq == mine {
                    this.song_searching = false;
                    this.song_none = tracks.is_empty().then(|| failed.unwrap_or_else(|| trf("Nessun risultato per “{0}”", &[&query])));
                    this.song_results = tracks;
                    cx.notify();
                }
            });
        })
        .detach();
    }

    pub(crate) fn pick_chat_photo(&mut self, cx: &mut Context<Self>) {
        let picked = cx.prompt_for_paths(PathPromptOptions {
            files: true,
            directories: false,
            multiple: false,
            prompt: Some(tr("Scegli una foto").into()),
        });
        // Another conversation may be open once it is ready.
        let chat = self.draft_of.clone();
        cx.spawn(async move |this, cx| {
            let Ok(Ok(Some(paths))) = picked.await else { return };
            let Some(path) = paths.into_iter().next() else { return };
            let encoded = cx
                .background_executor()
                .spawn(async move { crate::art::encode_chat_photo(&path) })
                .await;
            let _ = this.update(cx, |this, cx| match encoded {
                Ok(uri) => {
                    match chat {
                        Some(id) if this.draft_of.as_ref() != Some(&id) => this.drafts.entry(id).or_default().image = Some(uri),
                        _ => this.attach_image = Some(uri),
                    }
                    cx.notify();
                }
                Err(e) => Toasts::say(e, cx),
            });
        })
        .detach();
    }

    pub(crate) fn pick_moment_photo(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let picked = cx.prompt_for_paths(PathPromptOptions {
            files: true,
            directories: false,
            multiple: false,
            prompt: Some(tr("Scegli una foto per il momento").into()),
        });
        self.moment_caption_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
        cx.spawn(async move |this, cx| {
            let Ok(Ok(Some(paths))) = picked.await else { return };
            let Some(path) = paths.into_iter().next() else { return };
            let encoded = cx
                .background_executor()
                .spawn(async move { crate::art::encode_chat_photo(&path) })
                .await;
            let _ = this.update(cx, |this, cx| match encoded {
                Ok(uri) => {
                    this.modal = Some(Modal::NewMoment {
                        image: uri,
                        include_track: true,
                    });
                    cx.notify();
                }
                Err(e) => Toasts::say(e, cx),
            });
        })
        .detach();
    }

    pub(crate) fn pick_profile_photo(&mut self, cx: &mut Context<Self>) {
        let picked = cx.prompt_for_paths(PathPromptOptions {
            files: true,
            directories: false,
            multiple: false,
            prompt: Some(tr("Scegli foto profilo").into()),
        });
        cx.spawn(async move |this, cx| {
            let Ok(Ok(Some(paths))) = picked.await else { return };
            let Some(path) = paths.into_iter().next() else { return };
            let encoded = cx
                .background_executor()
                .spawn(async move { crate::art::encode_profile_photo(&path) })
                .await;
            let _ = this.update(cx, |this, cx| match encoded {
                Ok(uri) => {
                    this.modal = Some(Modal::EditProfile {
                        photo_change: PhotoChange::Set(uri.clone()),
                        preview_photo: Some(uri),
                    });
                    cx.notify();
                }
                Err(e) => Toasts::say(e, cx),
            });
        })
        .detach();
    }

    pub(crate) fn reply_to_friend_note(
        &mut self,
        chat_id: String,
        text: String,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        let social = SocialModel::entity(cx);
        let snippet = {
            let s = social.read(cx);
            let now = now_ms();
            s.threads
                .iter()
                .find(|t| t.friend.chat_id == chat_id)
                .and_then(|t| note_summary(t, now))
                .unwrap_or_default()
        };
        let reply = ChatReply {
            id: format!("note-{}", now_ms()),
            text: snippet,
            from_me: false,
        };
        self.note_reply_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
        self.modal = None;
        social.update(cx, |s, cx| {
            s.select_chat(chat_id.clone(), cx);
            s.send_message(chat_id, text, None, None, None, Some(reply), cx);
        });
        cx.notify();
    }

    pub(crate) fn save_shared_playlist(&mut self, pl: SharedPlaylist, cx: &mut Context<Self>) {
        let tracks_json: Vec<serde_json::Value> = pl
            .tracks
            .iter()
            .map(|t| {
                serde_json::json!({
                    "id": t.id,
                    "title": t.title,
                    "artist": t.artist,
                    "album": t.album,
                    "durationMs": t.duration_ms,
                    "coverUrl": t.cover_url,
                    "provider": t.provider,
                    "artistId": t.artist_id,
                    "isVideo": t.is_video,
                })
            })
            .collect();
        let cover = pl.shown_cover().map(str::to_string);
        self.library.update(cx, |lib, cx| {
            lib.create_playlist_with_cover(
                pl.name,
                tracks_json,
                cover,
                |_, name, cx| {
                    Toasts::say(trf("Playlist \"{0}\" salvata nella libreria", &[&name]), cx);
                },
                cx,
            );
        });
    }

    pub(crate) fn play_track(&self, track: TrackRef) {
        self.core.play_refs(vec![track], 0);
    }

    pub(crate) fn play_tracks(&self, tracks: Vec<TrackRef>, index: usize) {
        if !tracks.is_empty() {
            let index = index.min(tracks.len() - 1);
            self.core.play_refs(tracks, index);
        }
    }
}

// ── Formatting & helpers matching mobile ChatParts.kt ───────────────────────

pub(crate) fn note_summary(t: &ChatThread, now: i64) -> Option<String> {
    if let Some(n) = t.fresh_note(now) {
        if !n.text.trim().is_empty() {
            return Some(n.text.clone());
        }
        return n.track.as_ref().map(|tr| tr.title.clone());
    }
    t.listening
        .as_ref()
        .filter(|nl| nl.is_fresh(now))
        .map(|nl| nl.track.title.clone())
}

pub(crate) fn note_track(t: &ChatThread, now: i64) -> Option<&TrackRef> {
    if let Some(n) = t.fresh_note(now) {
        if n.track.is_some() {
            return n.track.as_ref();
        }
    }
    t.listening
        .as_ref()
        .filter(|nl| nl.is_fresh(now))
        .map(|nl| &nl.track)
}

pub(crate) fn note_at(t: &ChatThread, now: i64) -> i64 {
    if let Some(n) = t.fresh_note(now) {
        return n.at_ms;
    }
    t.listening
        .as_ref()
        .filter(|nl| nl.is_fresh(now))
        .map_or(0, |nl| nl.at_ms)
}

pub(crate) fn fmt_ago(ms: i64, now: i64) -> String {
    let d = (now - ms).max(0);
    if d < 60_000 {
        tr("ora").to_string()
    } else if d < 3_600_000 {
        format!("{} min", d / 60_000)
    } else if d < 86_400_000 {
        format!("{} h", d / 3_600_000)
    } else if d < 7 * 86_400_000 {
        trf("{0} g", &[&(d / 86_400_000)])
    } else {
        trf("{0} sett", &[&(d / (7 * 86_400_000))])
    }
}

pub(crate) fn fmt_clock(ms: i64) -> String {
    if ms <= 0 {
        return String::new();
    }
    Local
        .timestamp_millis_opt(ms)
        .single()
        .map(|dt| dt.format("%H:%M").to_string())
        .unwrap_or_default()
}

pub(crate) fn fmt_separator_time(ms: i64) -> String {
    let Some(dt) = Local.timestamp_millis_opt(ms).single() else {
        return String::new();
    };
    let today = Local::now().date_naive();
    let d = dt.date_naive();
    if d == today {
        dt.format("%H:%M").to_string()
    } else if today.signed_duration_since(d).num_days() == 1 {
        format!("{} · {}", tr("Ieri"), dt.format("%H:%M"))
    } else {
        dt.format("%d/%m · %H:%M").to_string()
    }
}

pub(crate) fn fmt_duration(ms: i64) -> String {
    let total_s = (ms.max(0) / 1000) as u64;
    format!("{}:{:02}", total_s / 60, total_s % 60)
}

/// A message shown in a row of its own height (the list of friends, a quote): its line breaks,
/// which `truncate` keeps, become spaces.
fn one_line(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn is_emoji_only(text: &str) -> bool {
    let trimmed = text.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 6 {
        return false;
    }
    let has_emoji = trimmed.chars().any(|c| c as u32 > 0x2000);
    let has_alnum = trimmed.chars().any(|c| c.is_alphanumeric());
    has_emoji && !has_alnum
}

/// Renders a circular profile avatar with optional Instagram-style gradient ring (`ChatParts.kt`).
pub(crate) fn render_avatar(
    name: &str,
    photo: Option<Arc<Image>>,
    seed: &str,
    size: f32,
    ring: bool,
    ring_gap_bg: Hsla,
) -> AnyElement {
    let initial = name
        .trim()
        .chars()
        .next()
        .unwrap_or('?')
        .to_uppercase()
        .to_string();
    let inner_size = if ring { (size - 8.).max(16.) } else { size };
    let core = div()
        .size(px(inner_size))
        .rounded_full()
        .overflow_hidden()
        .bg(avatar_hue_color(seed))
        .flex()
        .items_center()
        .justify_center()
        .text_size(px((inner_size / 2.4).max(10.)))
        .font_weight(FontWeight::BOLD)
        .text_color(white())
        .map(|d| {
            if let Some(a) = photo {
                d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded_full())
            } else {
                d.child(initial)
            }
        });

    if ring {
        div()
            .size(px(size))
            .flex_none()
            .rounded_full()
            .p(px(2.5))
            .bg(linear_gradient(
                135.,
                linear_color_stop(chat_pink(), 0.),
                linear_color_stop(chat_purple(), 0.55),
            ))
            .flex()
            .items_center()
            .justify_center()
            .child(
                div()
                    .size_full()
                    .rounded_full()
                    .p(px(1.5))
                    .bg(ring_gap_bg)
                    .flex()
                    .items_center()
                    .justify_center()
                    .child(core),
            )
            .into_any_element()
    } else {
        div().size(px(size)).flex_none().child(core).into_any_element()
    }
}

impl Render for ChatPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let (ink, glass_look) = {
            let l = self.look.read(cx);
            let s = &l.scheme;
            (
                Ink {
                    light: s.light,
                    text: s.text,
                    text2: s.text2,
                    text3: s.text3,
                    border: if s.light { black().opacity(0.09) } else { white().opacity(0.10) },
                    fill: if s.light { black().opacity(0.05) } else { white().opacity(0.07) },
                    bubble_in: if s.light { white().opacity(0.88) } else { white().opacity(0.10) },
                    surface: if s.light { white().opacity(0.84) } else { Hsla::from(rgb(0x14141b)).opacity(0.88) },
                    sheet: if s.light { rgb(0xf4f4f8).into() } else { rgb(0x18181f).into() },
                },
                l.glass(),
            )
        };

        let social = SocialModel::entity(cx);
        let (user, my_profile, my_note, signing_in, threads, active_chat_id, jam, busy_add, outbox, error) = {
            let s = social.read(cx);
            (
                s.user.clone(),
                s.my_profile.clone(),
                s.my_note.clone(),
                s.signing_in,
                s.threads.clone(),
                s.active_chat_id.clone(),
                s.jam.clone(),
                s.busy_add,
                s.outbox.iter().filter(|m| s.active_chat_id.as_ref() == Some(&m.chat_id)).cloned().collect::<Vec<_>>(),
                s.error.clone(),
            )
        };

        let Some(me) = user else {
            return self
                .render_signed_out(signing_in, error, ink, glass_look, cx)
                .into_any_element();
        };

        let now = now_ms();
        let active_thread = active_chat_id
            .as_deref()
            .and_then(|id| threads.iter().find(|t| t.friend.chat_id == id))
            .cloned();

        if let Some(ref thr) = active_thread {
            let key = (thr.friend.chat_id.clone(), thr.messages.last().map(|m| m.id.clone()), outbox.last().map(|m| m.key));
            // Whoever is at the end stays there: with the Jam's strip, a quote or a panel coming in,
            // the last messages went out of sight.
            let at_end = self.msg_scroll.offset().y <= px(0.5) - self.msg_scroll.max_offset().y;
            if at_end || self.last_scroll_key.as_ref() != Some(&key) {
                self.last_scroll_key = Some(key);
                self.msg_scroll.scroll_to_bottom();
            }
        }

        let my_name = my_profile
            .as_ref()
            .map(|p| p.name.as_str())
            .filter(|s| !s.is_empty())
            .unwrap_or(&me.display_name)
            .to_string();
        let my_photo = my_profile
            .as_ref()
            .and_then(|p| p.photo_url.as_deref())
            .or(me.photo_url.as_deref())
            .map(str::to_string);
        let my_code = my_profile
            .as_ref()
            .map(|p| p.code.as_str())
            .filter(|s| !s.is_empty())
            .unwrap_or(&me.friend_code)
            .to_string();

        let cols = columns(self.page_width, self.drawer.is_some());
        let left = cols.list.map(|w| {
            self.render_left_column(
                w,
                &me.uid,
                &my_name,
                my_photo.as_deref(),
                &my_code,
                my_note.as_ref(),
                &threads,
                active_chat_id.as_deref(),
                &jam,
                busy_add,
                now,
                ink,
                glass_look,
                cx,
            )
            .into_any_element()
        });

        let center = cols.chat.map(|w| {
            self.render_center_column(w, active_thread.as_ref(), &jam, &outbox, now, ink, glass_look, window, cx)
                .into_any_element()
        });

        let right_drawer = self.render_drawer(cols.chat.is_none(), &me.uid, &threads, &jam, now, ink, glass_look, window, cx);
        let modal_overlay = self.render_modal(&me.uid, &threads, now, ink, window, cx);

        div()
            .relative()
            .size_full()
            .child(
                div()
                    .size_full()
                    .pt(px(TOP_ROOM))
                    .pb(px(BAR_ROOM))
                    .px(px(PAGE_PAD))
                    .flex()
                    .gap(px(COLUMN_GAP))
                    .children(left)
                    .children(center)
                    .children(right_drawer),
            )
            .children(modal_overlay)
            .into_any_element()
    }
}

impl ChatPage {
    fn render_signed_out(
        &self,
        signing_in: bool,
        error: Option<String>,
        ink: Ink,
        glass_look: glass::GlassLook,
        cx: &mut Context<Self>,
    ) -> impl IntoElement {
        let available = crate::spotify_account::SpotifyModel::available();
        let social = SocialModel::entity(cx);
        let status = if signing_in {
            tr("Accedi nella finestra di Google…").to_string()
        } else if !available {
            tr("Manca lfly-web accanto all'app: impossibile aprire l'accesso Google.").to_string()
        } else {
            tr("Chatta con gli amici, scopri cosa stanno ascoltando in tempo reale e ascolta insieme con la Chat Jam sincronizzata tra telefono e computer.").to_string()
        };

        div()
            .size_full()
            .pt(px(TOP_ROOM))
            .pb(px(BAR_ROOM))
            .px(px(24.))
            .flex()
            .items_center()
            .justify_center()
            .child(
                div()
                    .relative()
                    .w(px(470.))
                    .max_w_full()
                    .rounded(px(26.))
                    .overflow_hidden()
                    .border_1()
                    .border_color(ink.border)
                    .child(glass::glass_layer(glass_look, px(26.), glass::Pointer::default()))
                    .child(
                        div()
                            .relative()
                            .p(px(32.))
                            .flex()
                            .flex_col()
                            .items_center()
                            .gap(px(14.))
                            .child(
                                div()
                                    .size(px(62.))
                                    .rounded_full()
                                    .bg(linear_gradient(
                                        135.,
                                        linear_color_stop(chat_purple(), 0.),
                                        linear_color_stop(chat_pink(), 1.),
                                    ))
                                    .flex()
                                    .items_center()
                                    .justify_center()
                                    .child(icon("users", 28., white())),
                            )
                            .child(
                                div()
                                    .text_size(px(22.))
                                    .font_weight(FontWeight::BOLD)
                                    .text_color(ink.text)
                                    .child(tr("Amici e Chat Jam")),
                            )
                            .child(
                                div()
                                    .text_size(px(13.5))
                                    .line_height(px(20.))
                                    .text_color(ink.text2)
                                    .text_center()
                                    .child(status),
                            )
                            .when_some(error, |d, err| {
                                d.child(
                                    div()
                                        .text_size(px(12.))
                                        .text_color(rgb(0xf87171))
                                        .text_center()
                                        .child(err),
                                )
                            })
                            .child(
                                div()
                                    .id("chat-google-signin")
                                    .mt(px(6.))
                                    .px(px(26.))
                                    .py(px(11.))
                                    .rounded_full()
                                    .bg(linear_gradient(
                                        135.,
                                        linear_color_stop(chat_purple(), 0.),
                                        linear_color_stop(chat_pink(), 1.),
                                    ))
                                    .text_color(white())
                                    .text_size(px(13.5))
                                    .font_weight(FontWeight::BOLD)
                                    .when(signing_in || !available, |d| d.opacity(0.5))
                                    .when(!signing_in && available, |d| {
                                        d.cursor_pointer()
                                            .hover(|s| s.opacity(0.9))
                                            .on_click(move |_, _, cx| {
                                                social.update(cx, |s, cx| s.sign_in(cx));
                                            })
                                    })
                                    .child(tr("Accedi con Google")),
                            ),
                    ),
            )
    }

    #[allow(clippy::too_many_arguments)]
    fn render_left_column(
        &mut self,
        width: f32,
        my_uid: &str,
        my_name: &str,
        my_photo: Option<&str>,
        my_code: &str,
        my_note: Option<&lfly_core::social::FriendNote>,
        threads: &[ChatThread],
        active_chat_id: Option<&str>,
        jam: &JamSession,
        busy_add: bool,
        now: i64,
        ink: Ink,
        glass_look: glass::GlassLook,
        cx: &mut Context<Self>,
    ) -> impl IntoElement {
        let my_avatar = my_photo.and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let my_track = self.player.read(cx).current().cloned();
        let code_for_copy = my_code.to_string();
        let add_open = self.add_open;
        let me_ent = cx.entity().downgrade();
        let me_ent_add = cx.entity().downgrade();
        let me_ent_prof = cx.entity().downgrade();
        let my_uid_prof = my_uid.to_string();

        // ── Instagram-style Notes Row (My note + friends with fresh notes or listening) ──
        let notes_row = {
            let mut note_cards: Vec<AnyElement> = Vec::new();
            // 1. My own note bubble
            let my_active_track = my_note
                .and_then(|n| n.track.as_ref())
                .or(my_track.as_ref());
            let my_bubble_text = my_note
                .map(|n| n.text.as_str())
                .filter(|s| !s.trim().is_empty())
                .or_else(|| my_active_track.map(|t| t.title.as_str()))
                .unwrap_or_else(|| tr("Lascia una nota…"));
            let my_faint = my_note.is_none() && my_track.is_none();
            let my_cover = my_active_track
                .and_then(|t| t.cover_url.as_deref())
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let me_note_click = cx.entity().downgrade();
            note_cards.push(render_note_item(
                "note-me",
                my_bubble_text,
                my_cover,
                my_note.is_none() && my_track.is_some(),
                false,
                my_faint,
                tr("La tua nota"),
                None,
                render_avatar(my_name, my_avatar.clone(), my_uid, 56., my_note.is_some(), ink.surface),
                my_note.is_none(),
                false,
                ink,
                move |_, window, cx| {
                    let _ = me_note_click.update(cx, |this, cx| this.open_my_note_modal(window, cx));
                },
            ));

            // 2. Friends' notes / fresh listening, newest first
            let mut note_threads: Vec<&ChatThread> = threads
                .iter()
                .filter(|t| note_summary(t, now).is_some())
                .collect();
            note_threads.sort_by_key(|t| std::cmp::Reverse(note_at(t, now)));

            for t in note_threads {
                let text = note_summary(t, now).unwrap_or_default();
                let fn_note = t.fresh_note(now);
                let live = fn_note.is_none() && t.listening.as_ref().is_some_and(|nl| nl.is_live(now));
                let tagged_me = fn_note.is_some_and(|n| n.tags_uid(my_uid));
                let cover = note_track(t, now)
                    .and_then(|tr| tr.cover_url.as_deref())
                    .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
                let av = t
                    .friend
                    .photo_url
                    .as_deref()
                    .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
                let online = t.presence.as_ref().is_some_and(|p| p.is_active(now));
                let sub = if live {
                    tr("ora").to_string()
                } else {
                    fmt_ago(note_at(t, now), now)
                };
                let cid = t.friend.chat_id.clone();
                let me_open = cx.entity().downgrade();
                note_cards.push(render_note_item(
                    SharedString::from(format!("note-{}", t.friend.chat_id)),
                    &text,
                    cover,
                    live,
                    tagged_me,
                    false,
                    &t.friend.name,
                    Some(sub),
                    render_avatar(&t.friend.name, av, &t.friend.chat_id, 56., true, ink.surface),
                    false,
                    online,
                    ink,
                    move |_, window, cx| {
                        let _ = me_open.update(cx, |this, cx| {
                            this.note_reply_input.update(cx, |i, cx| i.set_value(String::new(), window, cx));
                            this.modal = Some(Modal::FriendNote { chat_id: cid.clone() });
                            cx.notify();
                        });
                    },
                ));
            }

            div()
                .id("chat-notes-row")
                .w_full()
                .overflow_x_scroll()
                .px(px(12.))
                .py(px(10.))
                .border_b_1()
                .border_color(ink.border)
                .flex()
                .items_start()
                .gap(px(10.))
                .children(note_cards)
        };

        // ── Filtered Friends List ──
        let q = self.filter_input.read(cx).value().trim().to_lowercase();
        let mut rows = Vec::with_capacity(threads.len());
        for t in threads {
            if !q.is_empty() {
                let matches_name = t.friend.name.to_lowercase().contains(&q);
                let matches_user = t
                    .friend
                    .username
                    .as_deref()
                    .is_some_and(|u| u.to_lowercase().contains(&q));
                let matches_last = t
                    .last_message
                    .as_ref()
                    .is_some_and(|m| m.text.to_lowercase().contains(&q));
                if !matches_name && !matches_user && !matches_last {
                    continue;
                }
            }
            let chat_id = t.friend.chat_id.clone();
            let selected = active_chat_id == Some(chat_id.as_str());
            let unread = t.unread();
            let typing = t.is_typing(now);
            let online = t.presence.as_ref().is_some_and(|p| p.is_online(now));
            let bg_music = t.presence.as_ref().is_some_and(|p| p.is_listening_bg(now));
            let has_ring = t.fresh_note(now).is_some()
                || t.listening.as_ref().is_some_and(|nl| nl.is_fresh(now));
            let in_jam = jam.chat_id() == Some(chat_id.as_str())
                || t.jam.as_ref().is_some_and(|j| j.is_live(now));
            let avatar = t
                .friend
                .photo_url
                .as_deref()
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let time_str = t
                .last_message
                .as_ref()
                .map(|m| fmt_ago(m.sent_at_ms, now))
                .unwrap_or_default();

            let subtitle = if typing {
                tr("sta scrivendo…").to_string()
            } else if let Some(ref nl) = t.listening.as_ref().filter(|n| n.is_live(now)) {
                format!("♪ {} · {}", nl.track.title, nl.track.artist)
            } else if let Some(ref last) = t.last_message {
                let prefix = if last.from_me { format!("{}: ", tr("Tu")) } else { String::new() };
                if !last.text.is_empty() {
                    format!("{prefix}{}", one_line(&last.text))
                } else if let Some(ref trk) = last.track {
                    format!("{prefix}♪ {}", trk.title)
                } else if let Some(ref pl) = last.playlist {
                    format!("{prefix}▤ {}", pl.name)
                } else if last.image.is_some() {
                    format!("{prefix}📷 {}", tr("Foto"))
                } else if last.audio.is_some() {
                    format!("{prefix}🎤 {}", tr("Nota vocale"))
                } else {
                    String::new()
                }
            } else {
                tr("Nessun messaggio").to_string()
            };

            let cid_click = chat_id.clone();
            let social = SocialModel::entity(cx);
            rows.push(
                div()
                    .id(SharedString::from(format!("thr-{chat_id}")))
                    .px(px(10.))
                    .py(px(9.))
                    .rounded(px(16.))
                    .flex()
                    .items_center()
                    .gap(px(11.))
                    .cursor_pointer()
                    .bg(if selected {
                        chat_pink().opacity(if ink.light { 0.14 } else { 0.18 })
                    } else {
                        transparent_black()
                    })
                    .when(selected, |d| d.border_1().border_color(chat_pink().opacity(0.35)))
                    .when(!selected, |d| d.hover(|s| s.bg(ink.fill)))
                    .on_click(move |_, _, cx| {
                        social.update(cx, |s, cx| s.select_chat(cid_click.clone(), cx));
                    })
                    .child(
                        div()
                            .relative()
                            .size(px(48.))
                            .flex_none()
                            .child(render_avatar(
                                &t.friend.name,
                                avatar,
                                &t.friend.chat_id,
                                48.,
                                has_ring,
                                ink.surface,
                            ))
                            .when(online || bg_music, |d| {
                                d.child(
                                    div()
                                        .absolute()
                                        .right(px(0.))
                                        .bottom(px(0.))
                                        .size(px(13.))
                                        .rounded_full()
                                        .bg(if online { jam_green() } else { chat_pink() })
                                        .border_2()
                                        .border_color(ink.surface),
                                )
                            }),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .gap(px(2.))
                            .child(
                                div()
                                    .flex()
                                    .items_center()
                                    .gap(px(6.))
                                    .child(
                                        div()
                                            .flex_1()
                                            .min_w_0()
                                            .truncate()
                                            .text_size(px(14.))
                                            .font_weight(if unread { FontWeight::BOLD } else { FontWeight::SEMIBOLD })
                                            .text_color(ink.text)
                                            .child(t.friend.name.clone()),
                                    )
                                    .when(in_jam, |d| {
                                        d.child(
                                            div()
                                                .px(px(6.))
                                                .py(px(1.5))
                                                .rounded_full()
                                                .bg(jam_green())
                                                .text_color(black())
                                                .text_size(px(9.5))
                                                .font_weight(FontWeight::BOLD)
                                                .child("JAM"),
                                        )
                                    })
                                    .when(!time_str.is_empty() && !in_jam, |d| {
                                        d.child(
                                            div()
                                                .flex_none()
                                                .text_size(px(11.))
                                                .text_color(if unread { chat_pink() } else { ink.text3 })
                                                .child(time_str),
                                        )
                                    }),
                            )
                            .child(
                                div()
                                    .flex()
                                    .items_center()
                                    .gap(px(6.))
                                    .child(
                                        div()
                                            .flex_1()
                                            .min_w_0()
                                            .truncate()
                                            .text_size(px(12.5))
                                            .font_weight(if unread || typing { FontWeight::MEDIUM } else { FontWeight::NORMAL })
                                            .text_color(if typing || t.listening.as_ref().is_some_and(|n| n.is_live(now)) {
                                                chat_pink()
                                            } else if unread {
                                                ink.text
                                            } else {
                                                ink.text2
                                            })
                                            .child(subtitle),
                                    )
                                    .when(unread, |d| {
                                        d.child(div().size(px(8.)).flex_none().rounded_full().bg(chat_pink()))
                                    }),
                            ),
                    )
                    .into_any_element(),
            );
        }

        div()
            .relative()
            .w(px(width))
            .flex_none()
            .h_full()
            .rounded(px(22.))
            .overflow_hidden()
            .border_1()
            .border_color(ink.border)
            .child(glass::glass_layer(glass_look, px(22.), glass::Pointer::default()))
            .child(
                div()
                    .relative()
                    .size_full()
                    .flex()
                    .flex_col()
                    .child(
                        // Top profile header + code copy + add friend + search friends
                        div()
                            .px(px(14.))
                            .pt(px(14.))
                            .pb(px(10.))
                            .border_b_1()
                            .border_color(ink.border)
                            .flex()
                            .flex_col()
                            .gap(px(9.))
                            .child(
                                div()
                                    .flex()
                                    .items_center()
                                    .gap(px(10.))
                                    .child(
                                        div()
                                            .id("open-my-profile")
                                            .flex_1()
                                            .min_w_0()
                                            .flex()
                                            .items_center()
                                            .gap(px(10.))
                                            .rounded(px(12.))
                                            .p(px(2.))
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.fill))
                                            .on_click(move |_, _, cx| {
                                                let _ = me_ent_prof.update(cx, |this, cx| {
                                                    this.open_profile(my_uid_prof.clone(), true, cx);
                                                });
                                            })
                                            .child(render_avatar(my_name, my_avatar, my_uid, 38., false, ink.surface))
                                            .child(
                                                div()
                                                    .flex_1()
                                                    .min_w_0()
                                                    .flex()
                                                    .flex_col()
                                                    .gap(px(1.))
                                                    .child(
                                                        div()
                                                            .truncate()
                                                            .text_size(px(15.))
                                                            .font_weight(FontWeight::BOLD)
                                                            .text_color(ink.text)
                                                            .child(my_name.to_string()),
                                                    )
                                                    .when(!my_code.is_empty(), |d| {
                                                        d.child(
                                                            div()
                                                                .id("copy-my-code")
                                                                .flex()
                                                                .items_center()
                                                                .gap(px(4.))
                                                                .text_size(px(11.))
                                                                .text_color(ink.text2)
                                                                .cursor_pointer()
                                                                .hover(|s| s.text_color(chat_pink()))
                                                                .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                                                                .on_click(move |_, _, cx| {
                                                                    cx.stop_propagation();
                                                                    cx.write_to_clipboard(ClipboardItem::new_string(
                                                                        code_for_copy.clone(),
                                                                    ));
                                                                    Toasts::say(tr("Codice copiato"), cx);
                                                                })
                                                                .child(trf("Codice: {0}", &[&my_code]))
                                                                .child(icon("copy", 10.5, ink.text3)),
                                                        )
                                                    }),
                                            ),
                                    )
                                    .child(
                                        div()
                                            .id("toggle-add-friend")
                                            .size(px(32.))
                                            .rounded_full()
                                            .bg(if add_open { chat_pink() } else { ink.fill })
                                            .flex()
                                            .items_center()
                                            .justify_center()
                                            .cursor_pointer()
                                            .hover(|s| s.opacity(0.88))
                                            .on_click(move |_, window, cx| {
                                                let _ = me_ent.update(cx, |this, cx| {
                                                    this.add_open = !this.add_open;
                                                    if this.add_open {
                                                        this.code_input.update(cx, |i, cx| i.focus(window, cx));
                                                    }
                                                    cx.notify();
                                                });
                                            })
                                            .child(icon(
                                                if add_open { "close" } else { "plus" },
                                                15.,
                                                if add_open { white() } else { ink.text },
                                            )),
                                    ),
                            )
                            .when(add_open, |d| {
                                d.child(
                                    div()
                                        .p(px(11.))
                                        .rounded(px(14.))
                                        .bg(ink.fill)
                                        .border_1()
                                        .border_color(ink.border)
                                        .flex()
                                        .flex_col()
                                        .gap(px(8.))
                                        .child(
                                            div()
                                                .text_size(px(12.))
                                                .font_weight(FontWeight::SEMIBOLD)
                                                .text_color(ink.text2)
                                                .child(tr("Aggiungi amico per codice")),
                                        )
                                        .child(
                                            div()
                                                .px(px(10.))
                                                .py(px(6.))
                                                .rounded(px(10.))
                                                .bg(ink.surface)
                                                .border_1()
                                                .border_color(ink.border)
                                                .child(Input::new(&self.code_input).appearance(false)),
                                        )
                                        .child(
                                            div()
                                                .px(px(10.))
                                                .py(px(6.))
                                                .rounded(px(10.))
                                                .bg(ink.surface)
                                                .border_1()
                                                .border_color(ink.border)
                                                .child(Input::new(&self.nick_input).appearance(false)),
                                        )
                                        .child(
                                            div()
                                                .id("submit-add-friend")
                                                .py(px(8.))
                                                .rounded(px(10.))
                                                .bg(linear_gradient(
                                                    135.,
                                                    linear_color_stop(chat_purple(), 0.),
                                                    linear_color_stop(chat_pink(), 1.),
                                                ))
                                                .text_color(white())
                                                .text_size(px(12.5))
                                                .font_weight(FontWeight::SEMIBOLD)
                                                .text_center()
                                                .when(busy_add, |d| d.opacity(0.5))
                                                .when(!busy_add, |d| {
                                                    d.cursor_pointer()
                                                        .hover(|s| s.opacity(0.9))
                                                        .on_click(move |_, _, cx| {
                                                            let _ = me_ent_add.update(cx, |this, cx| this.submit_add_friend(cx));
                                                        })
                                                })
                                                .child(tr("Aggiungi amico")),
                                        ),
                                )
                            })
                            // Search friends bar
                            .child(
                                div()
                                    .px(px(11.))
                                    .py(px(6.))
                                    .rounded_full()
                                    .bg(ink.fill)
                                    .flex()
                                    .items_center()
                                    .gap(px(8.))
                                    .child(icon("search", 13.5, ink.text3))
                                    .child(
                                        div()
                                            .flex_1()
                                            .min_w_0()
                                            .text_size(px(12.5))
                                            .child(Input::new(&self.filter_input).appearance(false)),
                                    ),
                            ),
                    )
                    // Notes row (Instagram-style 24h notes)
                    .child(notes_row)
                    // Threads list
                    .child(
                        div()
                            .id("chat-threads-scroll")
                            .flex_1()
                            .min_h_0()
                            .overflow_y_scroll()
                            .p(px(8.))
                            .flex()
                            .flex_col()
                            .gap(px(2.))
                            .when(rows.is_empty(), |d| {
                                d.child(
                                    div()
                                        .p(px(20.))
                                        .text_size(px(13.))
                                        .line_height(px(19.))
                                        .text_color(ink.text3)
                                        .text_center()
                                        .child(tr("Nessun amico ancora. Condividi il tuo codice o aggiungi un amico con il pulsante +.")),
                                )
                            })
                            .children(rows),
                    ),
            )
    }

    #[allow(clippy::too_many_arguments)]
    fn render_center_column(
        &mut self,
        width: f32,
        thread: Option<&ChatThread>,
        jam: &JamSession,
        outbox: &[Outgoing],
        now: i64,
        ink: Ink,
        glass_look: glass::GlassLook,
        _window: &mut Window,
        cx: &mut Context<Self>,
    ) -> impl IntoElement {
        let Some(thread) = thread else {
            return div()
                .relative()
                .flex_1()
                .min_w_0()
                .h_full()
                .rounded(px(22.))
                .overflow_hidden()
                .border_1()
                .border_color(ink.border)
                .child(glass::glass_layer(glass_look, px(22.), glass::Pointer::default()))
                .child(
                    div()
                        .relative()
                        .size_full()
                        .flex()
                        .flex_col()
                        .items_center()
                        .justify_center()
                        .gap(px(10.))
                        .child(icon("users", 34., ink.text3.opacity(0.6)))
                        .child(
                            div()
                                .text_size(px(14.))
                                .text_color(ink.text3)
                                .child(tr("Seleziona una conversazione")),
                        ),
                )
                .into_any_element();
        };

        let chat_id = thread.friend.chat_id.clone();
        let friend_uid = thread.friend.uid.clone();
        let friend_name = thread.friend.name.clone();
        let friend_avatar = thread
            .friend
            .photo_url
            .as_deref()
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let typing = thread.is_typing(now);
        let online = thread.presence.as_ref().is_some_and(|p| p.is_online(now));
        let bg_music = thread.presence.as_ref().is_some_and(|p| p.is_listening_bg(now));
        let has_ring = thread.listening.as_ref().is_some_and(|nl| nl.is_fresh(now))
            || thread.fresh_note(now).is_some();

        let status_el = if typing {
            div()
                .text_size(px(12.))
                .font_weight(FontWeight::MEDIUM)
                .text_color(chat_pink())
                .child(tr("sta scrivendo…"))
                .into_any_element()
        } else if let Some(ref nl) = thread.listening.as_ref().filter(|n| n.is_live(now)) {
            let t_play = nl.track.clone();
            let me_ent = cx.entity().downgrade();
            div()
                .id("friend-now-listening")
                .flex()
                .items_center()
                .gap(px(5.))
                .text_size(px(12.))
                .text_color(chat_pink())
                .cursor_pointer()
                .hover(|s| s.opacity(0.8))
                .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                .on_click(move |_, _, cx| {
                    cx.stop_propagation();
                    let _ = me_ent.update(cx, |this, _| this.play_track(t_play.clone()));
                })
                .child(icon("music", 12., chat_pink()))
                .child(
                    div()
                        .truncate()
                        .child(trf("In ascolto: {0} · {1}", &[&nl.track.title, &nl.track.artist])),
                )
                .into_any_element()
        } else if online {
            div()
                .flex()
                .items_center()
                .gap(px(5.))
                .text_size(px(12.))
                .text_color(jam_green())
                .child(div().size(px(6.)).rounded_full().bg(jam_green()))
                .child(tr("Online"))
                .into_any_element()
        } else if bg_music {
            div()
                .flex()
                .items_center()
                .gap(px(5.))
                .text_size(px(12.))
                .text_color(chat_pink())
                .child(icon("headphones", 12., chat_pink()))
                .child(tr("Sta ascoltando musica"))
                .into_any_element()
        } else if let Some(ref u) = thread.friend.username {
            div()
                .text_size(px(12.))
                .text_color(ink.text2)
                .child(format!("@{u}"))
                .into_any_element()
        } else {
            div()
                .text_size(px(12.))
                .text_color(ink.text3)
                .child(tr("Offline"))
                .into_any_element()
        };

        let is_this_jam = jam.chat_id() == Some(chat_id.as_str());
        let remote_live_jam = thread.jam.as_ref().filter(|j| j.is_live(now));

        // ── Header buttons: Jam headphones + Info ──
        let me_info = cx.entity().downgrade();
        let me_info2 = cx.entity().downgrade();
        let me_jam_btn = cx.entity().downgrade();
        let (cid_i1, uid_i1) = (chat_id.clone(), friend_uid.clone());
        let (cid_i2, uid_i2) = (chat_id.clone(), friend_uid.clone());
        let cid_jam = chat_id.clone();
        let jam_drawer_open = matches!(self.drawer, Some(Drawer::Jam { ref chat_id }) if chat_id == &cid_jam);
        let info_drawer_open = matches!(self.drawer, Some(Drawer::ChatInfo { ref chat_id, .. }) if chat_id == &cid_jam);

        // ── In-chat Live Jam Banner (matches ChatCallAndJamUi.kt) ──
        let jam_banner = if is_this_jam || remote_live_jam.is_some() {
            let shown_track = if is_this_jam {
                SocialModel::entity(cx).read(cx).jam_track.clone()
            } else {
                remote_live_jam.and_then(|j| j.track.clone())
            };
            let art = shown_track
                .as_ref()
                .and_then(|t| t.cover_url.as_deref())
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let sub = shown_track
                .as_ref()
                .map(|t| format!("{} · {}", t.title, t.artist))
                .unwrap_or_else(|| tr("In attesa di un brano…").to_string());
            let badge_text = if is_this_jam {
                tr("JAM LIVE").to_string()
            } else {
                trf("{0} ha avviato una Jam", &[&friend_name])
            };
            let cid_b = chat_id.clone();
            let fname_b = friend_name.clone();
            let me_open_jam = cx.entity().downgrade();
            let soc = SocialModel::entity(cx);
            Some(
                div()
                    .id("chat-jam-banner")
                    .mx(px(16.))
                    .mt(px(10.))
                    .px(px(13.))
                    .py(px(10.))
                    .rounded(px(16.))
                    .bg(linear_gradient(
                        110.,
                        linear_color_stop(chat_purple().opacity(0.85), 0.),
                        linear_color_stop(chat_pink().opacity(0.9), 1.),
                    ))
                    .border_1()
                    .border_color(white().opacity(0.24))
                    .flex()
                    .items_center()
                    .gap(px(11.))
                    .cursor_pointer()
                    .hover(|s| s.opacity(0.95))
                    .on_click(move |_, _, cx| {
                        if is_this_jam {
                            let _ = me_open_jam.update(cx, |this, cx| this.open_jam_drawer(cid_b.clone(), cx));
                        } else {
                            soc.update(cx, |s, cx| s.join_jam(cid_b.clone(), fname_b.clone(), cx));
                        }
                    })
                    .child(
                        div()
                            .size(px(40.))
                            .flex_none()
                            .rounded(px(10.))
                            .overflow_hidden()
                            .bg(black().opacity(0.25))
                            .flex()
                            .items_center()
                            .justify_center()
                            .map(|d| {
                                if let Some(a) = art {
                                    d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(10.)))
                                } else {
                                    d.child(icon("headphones", 18., white()))
                                }
                            }),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .gap(px(1.))
                            .child(
                                div()
                                    .flex()
                                    .items_center()
                                    .gap(px(6.))
                                    .child(div().size(px(7.)).rounded_full().bg(jam_green()))
                                    .child(
                                        div()
                                            .text_size(px(11.))
                                            .font_weight(FontWeight::BOLD)
                                            .text_color(white().opacity(0.92))
                                            .child(badge_text),
                                    ),
                            )
                            .child(
                                div()
                                    .truncate()
                                    .text_size(px(13.))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .text_color(white())
                                    .child(sub),
                            ),
                    )
                    .child(
                        div()
                            .px(px(13.))
                            .py(px(6.))
                            .rounded_full()
                            .bg(white())
                            .text_color(rgb(0x141418))
                            .text_size(px(12.))
                            .font_weight(FontWeight::BOLD)
                            .child(if is_this_jam { tr("Apri Jam") } else { tr("Unisciti") }),
                    ),
            )
        } else {
            None
        };

        // ── Conversation Intro (at top of message list, Instagram-style) ──
        let me_intro = cx.entity().downgrade();
        let (cid_in, uid_in) = (chat_id.clone(), friend_uid.clone());
        let intro = div()
            .w_full()
            .py(px(24.))
            .flex()
            .flex_col()
            .items_center()
            .gap(px(7.))
            .child(render_avatar(
                &friend_name,
                friend_avatar.clone(),
                &chat_id,
                80.,
                has_ring,
                ink.surface,
            ))
            .child(
                div()
                    .mt(px(4.))
                    .text_size(px(18.))
                    .font_weight(FontWeight::BOLD)
                    .text_color(ink.text)
                    .child(friend_name.clone()),
            )
            .when_some(thread.friend.username.clone(), |d, u| {
                d.child(
                    div()
                        .text_size(px(12.5))
                        .text_color(ink.text2)
                        .child(format!("@{u} · LFly")),
                )
            })
            .child(
                div()
                    .id("conv-intro-info")
                    .mt(px(4.))
                    .px(px(15.))
                    .py(px(7.))
                    .rounded(px(10.))
                    .bg(ink.fill)
                    .text_size(px(12.5))
                    .font_weight(FontWeight::SEMIBOLD)
                    .text_color(ink.text)
                    .cursor_pointer()
                    .hover(|s| s.bg(ink.border))
                    .on_click(move |_, _, cx| {
                        let _ = me_intro.update(cx, |this, cx| {
                            this.open_chat_info(cid_in.clone(), uid_in.clone(), cx);
                        });
                    })
                    .child(tr("Profilo e info")),
            );

        // ── Grouped messages with 1-hour time separators (`ChatConversation.kt`) ──
        let msgs = &thread.messages;
        let friend_read_at = thread.friend_read_at_ms;
        // (Nothing once the friend has answered.)
        let last_mine = msgs.last().filter(|m| m.from_me);
        let last_mine_id = last_mine.map(|m| m.id.clone());
        let last_seen_id = last_mine.filter(|m| friend_read_at >= m.sent_at_ms && friend_read_at > 0).map(|m| m.id.clone());
        let current_track_id = self.player.read(cx).current().map(|t| t.id.clone());
        let playing_voice_id = SocialModel::entity(cx).read(cx).playing_voice_id.clone();

        let mut msg_els: Vec<AnyElement> = Vec::with_capacity(msgs.len() + 10);
        msg_els.push(intro.into_any_element());
        // What was there when the chat opened is simply there; what arrives after comes in.
        if self.msg_seen_chat.as_deref() != Some(chat_id.as_str()) {
            self.msg_seen_chat = Some(chat_id.to_string());
            self.msg_seen = msgs.iter().map(|m| (m.id.clone(), None)).collect();
        }
        let arrived: Vec<bool> = msgs
            .iter()
            .map(|m| {
                let at = *self.msg_seen.entry(m.id.clone()).or_insert_with(|| Some(std::time::Instant::now()));
                at.is_some_and(|a| a.elapsed() < crate::motion::ms(crate::motion::LANDED_MS))
            })
            .collect();

        for (i, m) in msgs.iter().enumerate() {
            let prev = i.checked_sub(1).and_then(|p| msgs.get(p));
            let next = msgs.get(i + 1);
            if prev.is_none_or(|p| m.sent_at_ms - p.sent_at_ms > 60 * 60_000) {
                msg_els.push(
                    div()
                        .w_full()
                        .py(px(10.))
                        .flex()
                        .justify_center()
                        .child(
                            div()
                                .text_size(px(11.5))
                                .font_weight(FontWeight::MEDIUM)
                                .text_color(ink.text3)
                                .child(fmt_separator_time(m.sent_at_ms)),
                        )
                        .into_any_element(),
                );
            }
            let first = prev.is_none_or(|p| p.from_me != m.from_me || m.sent_at_ms - p.sent_at_ms > 3 * 60_000);
            let last = next.is_none_or(|n| n.from_me != m.from_me || n.sent_at_ms - m.sent_at_ms > 3 * 60_000);
            let is_last_mine = last_mine_id.as_deref() == Some(m.id.as_str());
            let is_seen = last_seen_id.as_deref() == Some(m.id.as_str());

            let el = self.render_message(
                m,
                first,
                last,
                is_last_mine,
                is_seen,
                &friend_name,
                friend_avatar.clone(),
                current_track_id.as_deref(),
                playing_voice_id.as_deref(),
                width - 2. - 2. * CHAT_PAD,
                ink,
                cx,
            );
            // A new message rises in (mine from the right, theirs from the left a little).
            msg_els.push(if arrived[i] {
                let side = if m.from_me { 1. } else { -1. };
                let reduce = crate::motion::reduce(cx);
                div()
                    .w_full()
                    .child(el)
                    .with_animation(("msg-in", crate::motion::key_of(&m.id)), crate::motion::entering(crate::motion::STANDARD_MS), move |d, t| {
                        let t = if reduce { 1. } else { t };
                        d.opacity(t).relative().top(px(crate::motion::ENTER_RISE * 1.5 * (1. - t))).left(px(side * crate::motion::ENTER_RISE * (1. - t)))
                    })
                    .into_any_element()
            } else {
                el
            });
        }

        msg_els.extend(outbox.iter().map(|m| render_outgoing(m, ink)));

        // Animated typing bubble at bottom when friend is typing
        if typing {
            msg_els.push(
                div()
                    .w_full()
                    .pt(px(8.))
                    .flex()
                    .items_end()
                    .gap(px(8.))
                    .child(render_avatar(
                        &friend_name,
                        friend_avatar.clone(),
                        &chat_id,
                        26.,
                        false,
                        ink.surface,
                    ))
                    .child(
                        div()
                            .px(px(14.))
                            .py(px(10.))
                            .rounded(px(18.))
                            .bg(ink.bubble_in)
                            .border_1()
                            .border_color(ink.border)
                            .flex()
                            .items_center()
                            .gap(px(5.))
                            // The dots come in one after the other (once: no loop in a cached page).
                            .children([0.7, 0.5, 0.35].into_iter().enumerate().map(|(k, a)| {
                                crate::motion::appear(div().size(px(6.)).rounded_full().bg(ink.text2.opacity(a)), ("typing-dot", k as u64), crate::motion::stagger(k + 1) * 2)
                            })),
                    )
                    .with_animation("typing-in", crate::motion::entering(crate::motion::STANDARD_MS), |d, t| d.opacity(t).relative().top(px(crate::motion::ENTER_RISE * (1. - t))))
                    .into_any_element(),
            );
        }

        // ── Composer attachments preview ──
        let draft_ready = !self.msg_input.read(cx).value().trim().is_empty()
            || self.attach_track.is_some()
            || self.attach_playlist.is_some()
            || self.attach_image.is_some();
        let reply_preview = self.reply_to.clone();
        let att_track = self.attach_track.clone();
        let att_playlist = self.attach_playlist.clone();
        let att_image = self.attach_image.clone();

        let me_send = cx.entity().downgrade();
        let me_song = cx.entity().downgrade();
        let me_pl = cx.entity().downgrade();
        let me_photo = cx.entity().downgrade();
        let me_clear_reply = cx.entity().downgrade();
        let me_clear_track = cx.entity().downgrade();
        let me_clear_pl = cx.entity().downgrade();
        let me_clear_img = cx.entity().downgrade();

        let att_img_preview = att_image
            .as_deref()
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));

        div()
            .relative()
            .flex_1()
            .min_w_0()
            .h_full()
            .rounded(px(22.))
            .overflow_hidden()
            .border_1()
            .border_color(ink.border)
            .child(glass::glass_layer(glass_look, px(22.), glass::Pointer::default()))
            .child(
                div()
                    .relative()
                    .size_full()
                    .flex()
                    .flex_col()
                    .child(
                        // Conversation header
                        div()
                            .px(px(18.))
                            .py(px(12.))
                            .border_b_1()
                            .border_color(ink.border)
                            .flex()
                            .items_center()
                            .gap(px(10.))
                            .child(
                                div()
                                    .id("conv-header-who")
                                    .flex_1()
                                    .min_w_0()
                                    .flex()
                                    .items_center()
                                    .gap(px(11.))
                                    .rounded(px(12.))
                                    .p(px(2.))
                                    .cursor_pointer()
                                    .hover(|s| s.bg(ink.fill))
                                    .on_click(move |_, _, cx| {
                                        let _ = me_info.update(cx, |this, cx| {
                                            this.open_chat_info(cid_i1.clone(), uid_i1.clone(), cx);
                                        });
                                    })
                                    .child(
                                        div()
                                            .relative()
                                            .size(px(40.))
                                            .flex_none()
                                            .child(render_avatar(
                                                &friend_name,
                                                friend_avatar,
                                                &chat_id,
                                                40.,
                                                has_ring,
                                                ink.surface,
                                            ))
                                            .when(online || bg_music, |d| {
                                                d.child(
                                                    div()
                                                        .absolute()
                                                        .right(px(0.))
                                                        .bottom(px(0.))
                                                        .size(px(11.))
                                                        .rounded_full()
                                                        .bg(if online { jam_green() } else { chat_pink() })
                                                        .border_2()
                                                        .border_color(ink.surface),
                                                )
                                            }),
                                    )
                                    .child(
                                        div()
                                            .flex_1()
                                            .min_w_0()
                                            .flex()
                                            .flex_col()
                                            .gap(px(1.))
                                            .child(
                                                div()
                                                    .truncate()
                                                    .text_size(px(15.5))
                                                    .font_weight(FontWeight::BOLD)
                                                    .text_color(ink.text)
                                                    .child(friend_name.clone()),
                                            )
                                            .child(status_el),
                                    ),
                            )
                            // Jam headphones icon button
                            .child(
                                div()
                                    .id("conv-jam-btn")
                                    .flex_none()
                                    .h(px(34.))
                                    .px(px(12.))
                                    .rounded_full()
                                    .bg(if is_this_jam {
                                        chat_pink().opacity(0.22)
                                    } else if remote_live_jam.is_some() {
                                        jam_green().opacity(0.22)
                                    } else if jam_drawer_open {
                                        ink.fill
                                    } else {
                                        transparent_black()
                                    })
                                    .border_1()
                                    .border_color(if is_this_jam {
                                        chat_pink().opacity(0.5)
                                    } else if remote_live_jam.is_some() {
                                        jam_green().opacity(0.5)
                                    } else {
                                        ink.border
                                    })
                                    .flex()
                                    .items_center()
                                    .gap(px(6.))
                                    .text_size(px(12.))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .text_color(if is_this_jam {
                                        chat_pink()
                                    } else if remote_live_jam.is_some() {
                                        jam_green()
                                    } else {
                                        ink.text
                                    })
                                    .cursor_pointer()
                                    .hover(|s| s.bg(ink.fill))
                                    .on_click(move |_, _, cx| {
                                        let _ = me_jam_btn.update(cx, |this, cx| {
                                            if matches!(this.drawer, Some(Drawer::Jam { ref chat_id }) if chat_id == &cid_jam) {
                                                this.drawer = None;
                                                cx.notify();
                                            } else {
                                                this.open_jam_drawer(cid_jam.clone(), cx);
                                            }
                                        });
                                    })
                                    .child(icon(
                                        "headphones",
                                        15.,
                                        if is_this_jam {
                                            chat_pink()
                                        } else if remote_live_jam.is_some() {
                                            jam_green()
                                        } else {
                                            ink.text
                                        },
                                    ))
                                    .child("Jam"),
                            )
                            // Info icon button
                            .child(
                                div()
                                    .id("conv-info-btn")
                                    .flex_none()
                                    .size(px(34.))
                                    .rounded_full()
                                    .bg(if info_drawer_open { ink.fill } else { transparent_black() })
                                    .flex()
                                    .items_center()
                                    .justify_center()
                                    .cursor_pointer()
                                    .hover(|s| s.bg(ink.fill))
                                    .on_click(move |_, _, cx| {
                                        let _ = me_info2.update(cx, |this, cx| {
                                            if matches!(this.drawer, Some(Drawer::ChatInfo { ref chat_id, .. }) if chat_id == &cid_i2) {
                                                this.drawer = None;
                                                cx.notify();
                                            } else {
                                                this.open_chat_info(cid_i2.clone(), uid_i2.clone(), cx);
                                            }
                                        });
                                    })
                                    .child(icon("info", 17., if info_drawer_open { chat_pink() } else { ink.text2 })),
                            ),
                    )
                    .children(jam_banner)
                    // Messages stream
                    .child(
                        div()
                            .id("chat-messages-scroll")
                            .track_scroll(&self.msg_scroll)
                            .flex_1()
                            .min_h_0()
                            .overflow_y_scroll()
                            .px(px(CHAT_PAD))
                            .py(px(12.))
                            .flex()
                            .flex_col()
                            .children(msg_els),
                    )
                    // Pending reply / track / playlist / photo strip above composer
                    .when_some(reply_preview, |d, rp| {
                        d.child(
                            div()
                                .mx(px(14.))
                                .mb(px(5.))
                                .px(px(12.))
                                .py(px(7.))
                                .rounded(px(12.))
                                .bg(ink.fill)
                                .border_l_2()
                                .border_color(chat_pink())
                                .flex()
                                .items_center()
                                .justify_between()
                                .gap(px(8.))
                                .child(
                                    div()
                                        .flex_1()
                                        .min_w_0()
                                        .truncate()
                                        .text_size(px(12.))
                                        .text_color(ink.text2)
                                        .child(trf("Risposta a: {0}", &[&one_line(&rp.text)])),
                                )
                                .child(
                                    div()
                                        .id("cancel-reply")
                                        .p(px(2.))
                                        .rounded_full()
                                        .cursor_pointer()
                                        .hover(|s| s.bg(ink.fill))
                                        .on_click(move |_, _, cx| {
                                            let _ = me_clear_reply.update(cx, |this, cx| {
                                                this.reply_to = None;
                                                cx.notify();
                                            });
                                        })
                                        .child(icon("close", 13., ink.text2)),
                                ),
                        )
                    })
                    .when_some(att_track, |d, trk| {
                        d.child(
                            div()
                                .mx(px(14.))
                                .mb(px(5.))
                                .px(px(12.))
                                .py(px(7.))
                                .rounded(px(12.))
                                .bg(chat_pink().opacity(0.14))
                                .border_1()
                                .border_color(chat_pink().opacity(0.32))
                                .flex()
                                .items_center()
                                .gap(px(8.))
                                .child(icon("music", 14., chat_pink()))
                                .child(
                                    div()
                                        .flex_1()
                                        .min_w_0()
                                        .truncate()
                                        .text_size(px(12.))
                                        .font_weight(FontWeight::MEDIUM)
                                        .text_color(ink.text)
                                        .child(format!("{} · {}", trk.title, trk.artist)),
                                )
                                .child(
                                    div()
                                        .id("clear-att-track")
                                        .cursor_pointer()
                                        .on_click(move |_, _, cx| {
                                            let _ = me_clear_track.update(cx, |this, cx| {
                                                this.attach_track = None;
                                                cx.notify();
                                            });
                                        })
                                        .child(icon("close", 13., ink.text2)),
                                ),
                        )
                    })
                    .when_some(att_playlist, |d, pl| {
                        d.child(
                            div()
                                .mx(px(14.))
                                .mb(px(5.))
                                .px(px(12.))
                                .py(px(7.))
                                .rounded(px(12.))
                                .bg(chat_purple().opacity(0.16))
                                .border_1()
                                .border_color(chat_purple().opacity(0.35))
                                .flex()
                                .items_center()
                                .gap(px(8.))
                                .child(icon("library", 14., chat_purple()))
                                .child(
                                    div()
                                        .flex_1()
                                        .min_w_0()
                                        .truncate()
                                        .text_size(px(12.))
                                        .font_weight(FontWeight::MEDIUM)
                                        .text_color(ink.text)
                                        .child(format!("{} ({})", pl.name, crate::ui::brani(pl.tracks.len() as u64))),
                                )
                                .child(
                                    div()
                                        .id("clear-att-pl")
                                        .cursor_pointer()
                                        .on_click(move |_, _, cx| {
                                            let _ = me_clear_pl.update(cx, |this, cx| {
                                                this.attach_playlist = None;
                                                cx.notify();
                                            });
                                        })
                                        .child(icon("close", 13., ink.text2)),
                                ),
                        )
                    })
                    .when(att_image.is_some(), |d| {
                        d.child(
                            div()
                                .mx(px(14.))
                                .mb(px(5.))
                                .px(px(10.))
                                .py(px(7.))
                                .rounded(px(12.))
                                .bg(ink.fill)
                                .border_1()
                                .border_color(ink.border)
                                .flex()
                                .items_center()
                                .gap(px(10.))
                                .when_some(att_img_preview, |d, a| {
                                    d.child(
                                        div()
                                            .size(px(40.))
                                            .rounded(px(8.))
                                            .overflow_hidden()
                                            .child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(8.))),
                                    )
                                })
                                .child(
                                    div()
                                        .flex_1()
                                        .text_size(px(12.))
                                        .text_color(ink.text2)
                                        .child(tr("Foto pronta per l'invio")),
                                )
                                .child(
                                    div()
                                        .id("clear-att-img")
                                        .cursor_pointer()
                                        .on_click(move |_, _, cx| {
                                            let _ = me_clear_img.update(cx, |this, cx| {
                                                this.attach_image = None;
                                                cx.notify();
                                            });
                                        })
                                        .child(icon("close", 13., ink.text2)),
                                ),
                        )
                    })
                    // Composer capsule (Photo, Song Picker, Playlist Picker, Input, Send)
                    .child(
                        div()
                            .px(px(14.))
                            .py(px(11.))
                            .border_t_1()
                            .border_color(ink.border)
                            .child(
                                div()
                                    .w_full()
                                    .px(px(8.))
                                    .py(px(5.))
                                    .rounded_full()
                                    .bg(ink.fill)
                                    .border_1()
                                    .border_color(ink.border)
                                    .flex()
                                    .items_center()
                                    .gap(px(4.))
                                    .child(
                                        div()
                                            .id("pick-photo-btn")
                                            .size(px(32.))
                                            .flex_none()
                                            .rounded_full()
                                            .flex()
                                            .items_center()
                                            .justify_center()
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.border))
                                            .tooltip(crate::console::tip(tr("Invia foto")))
                                            .on_click(move |_, _, cx| {
                                                let _ = me_photo.update(cx, |this, cx| this.pick_chat_photo(cx));
                                            })
                                            .child(icon("image", 16., ink.text2)),
                                    )
                                    .child(
                                        div()
                                            .id("pick-song-btn")
                                            .size(px(32.))
                                            .flex_none()
                                            .rounded_full()
                                            .flex()
                                            .items_center()
                                            .justify_center()
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.border))
                                            .tooltip(crate::console::tip(tr("Condividi brano")))
                                            .on_click(move |_, window, cx| {
                                                let _ = me_song.update(cx, |this, cx| {
                                                    this.open_song_picker(SongPickTarget::ChatAttach, window, cx);
                                                });
                                            })
                                            .child(icon("music", 16., chat_pink())),
                                    )
                                    .child(
                                        div()
                                            .id("pick-playlist-btn")
                                            .size(px(32.))
                                            .flex_none()
                                            .rounded_full()
                                            .flex()
                                            .items_center()
                                            .justify_center()
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.border))
                                            .tooltip(crate::console::tip(tr("Condividi playlist")))
                                            .on_click(move |_, _, cx| {
                                                let _ = me_pl.update(cx, |this, cx| {
                                                    this.modal = Some(Modal::PlaylistPicker);
                                                    cx.notify();
                                                });
                                            })
                                            .child(icon("library", 15.5, chat_purple())),
                                    )
                                    .child(
                                        div()
                                            .flex_1()
                                            .min_w_0()
                                            .px(px(6.))
                                            .child(Input::new(&self.msg_input).appearance(false)),
                                    )
                                    .child(
                                        div()
                                            .id("chat-send-btn")
                                            .size(px(34.))
                                            .flex_none()
                                            .rounded_full()
                                            .map(|d| {
                                                if draft_ready {
                                                    d.bg(linear_gradient(
                                                        135.,
                                                        linear_color_stop(chat_purple(), 0.),
                                                        linear_color_stop(chat_pink(), 1.),
                                                    ))
                                                } else {
                                                    d.bg(ink.fill)
                                                }
                                            })
                                            .flex()
                                            .items_center()
                                            .justify_center()
                                            .when(draft_ready, |d| {
                                                d.cursor_pointer().hover(|s| s.opacity(0.9)).on_click(
                                                    move |_, window, cx| {
                                                        let _ = me_send.update(cx, |this, cx| {
                                                            this.submit_composer(window, cx);
                                                        });
                                                    },
                                                )
                                            })
                                            .child(icon(
                                                "plane",
                                                14.5,
                                                if draft_ready { white() } else { ink.text3 },
                                            )),
                                    ),
                            ),
                    ),
            )
            .into_any_element()
    }

    #[allow(clippy::too_many_arguments)]
    fn render_message(
        &mut self,
        m: &ChatMessage,
        first: bool,
        last: bool,
        is_last_mine: bool,
        is_seen: bool,
        friend_name: &str,
        friend_avatar: Option<Arc<Image>>,
        current_track_id: Option<&str>,
        playing_voice_id: Option<&str>,
        // How wide the conversation is where the messages stand.
        room: f32,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let mine = m.from_me;
        // As wide as [w], where the conversation is.
        let wide = |w: f32| px(w.min(room - if mine { 0. } else { AVATAR_ROOM }).max(60.));
        let big = px(20.);
        let small = px(5.);
        let rtl = if !mine && !first { small } else { big };
        let rbl = if !mine && !last { small } else { big };
        let rtr = if mine && !first { small } else { big };
        let rbr = if mine && !last { small } else { big };

        let my_react = m.effective_my_reaction().map(str::to_string);
        let reactions = m.reactions_summary();
        let react_key = crate::motion::key_of(&format!("react\u{1}{}", m.id));
        let react_state = crate::motion::key_of(&reactions.iter().map(|(e, c)| format!("{e}{c}")).collect::<Vec<_>>().join(","));
        if reactions.is_empty() {
            // Seen with none: the first reaction then comes in.
            let _ = crate::motion::changed_since(react_key, react_state, 0);
        }
        let show_time = self.expanded_time_id.as_deref() == Some(m.id.as_str());

        let chat_id = m.chat_id.clone();
        let msg_id = m.id.clone();
        let social = SocialModel::entity(cx);

        // 1. Photo bubble (230px rounded, clickable to fullscreen lightbox)
        let photo_el = m.image.as_ref().map(|uri| {
            let img_arc = self.covers.update(cx, |c, cx| c.get(uri, cx));
            let uri_open = uri.clone();
            let me_open = cx.entity().downgrade();
            div()
                .id(SharedString::from(format!("msg-img-{}", m.id)))
                .w(wide(230.))
                .h(wide(230.))
                .rounded(px(20.))
                .overflow_hidden()
                .bg(ink.fill)
                .border_1()
                .border_color(ink.border)
                .cursor_pointer()
                .hover(|s| s.opacity(0.94))
                .on_click(move |_, _, cx| {
                    let _ = me_open.update(cx, |this, cx| {
                        this.modal = Some(Modal::PhotoLightbox {
                            image: uri_open.clone(),
                            caption: None,
                            track: None,
                            moment_id: None,
                            own_moment: false,
                        });
                        cx.notify();
                    });
                })
                .when_some(img_arc, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(20.))))
        });

        // 2. Song Card (mobile 230px big-artwork style!)
        let song_el = m.track.as_ref().map(|trk| {
            let is_playing = current_track_id == Some(trk.id.as_str());
            let art = trk
                .cover_url
                .as_deref()
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let t_play = trk.clone();
            let me_ent = cx.entity().downgrade();
            div()
                .id(SharedString::from(format!("msg-trk-{}", m.id)))
                .w(wide(232.))
                .rounded(px(20.))
                .overflow_hidden()
                .bg(if mine { ink.text.opacity(0.11) } else { ink.bubble_in })
                .border_1()
                .border_color(if is_playing { chat_pink().opacity(0.85) } else { ink.border })
                .cursor_pointer()
                .hover(|s| s.opacity(0.95))
                .on_click(move |_, _, cx| {
                    let _ = me_ent.update(cx, |this, _| this.play_track(t_play.clone()));
                })
                .child(
                    div()
                        .relative()
                        .w_full()
                        .h(px(200.))
                        .rounded_t(px(19.))
                        .bg(black().opacity(0.25))
                        .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded_t(px(20.))))
                        .child(
                            div()
                                .absolute()
                                .inset_0()
                                .flex()
                                .items_center()
                                .justify_center()
                                .child(
                                    div()
                                        .size(px(50.))
                                        .rounded_full()
                                        .bg(if is_playing {
                                            chat_pink().opacity(0.92)
                                        } else {
                                            black().opacity(0.55)
                                        })
                                        .flex()
                                        .items_center()
                                        .justify_center()
                                        .child(icon(if is_playing { "radio" } else { "play" }, 22., white())),
                                ),
                        )
                        .when(is_playing, |d| {
                            d.child(
                                div()
                                    .absolute()
                                    .top(px(8.))
                                    .left(px(8.))
                                    .px(px(8.))
                                    .py(px(3.))
                                    .rounded(px(8.))
                                    .bg(chat_pink().opacity(0.92))
                                    .text_color(white())
                                    .text_size(px(10.))
                                    .font_weight(FontWeight::BOLD)
                                    .child(tr("In riproduzione")),
                            )
                        })
                        .when(trk.duration_ms > 0, |d| {
                            d.child(
                                div()
                                    .absolute()
                                    .bottom(px(8.))
                                    .right(px(8.))
                                    .px(px(7.))
                                    .py(px(2.))
                                    .rounded(px(8.))
                                    .bg(black().opacity(0.62))
                                    .text_color(white())
                                    .text_size(px(10.5))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .child(fmt_duration(trk.duration_ms)),
                            )
                        }),
                )
                .child(
                    div()
                        .px(px(12.))
                        .py(px(10.))
                        .flex()
                        .flex_col()
                        .gap(px(2.))
                        .child(
                            div()
                                .truncate()
                                .text_size(px(13.5))
                                .font_weight(FontWeight::SEMIBOLD)
                                .text_color(if is_playing { chat_pink() } else { ink.text })
                                .child(trk.title.clone()),
                        )
                        .child(
                            div()
                                .truncate()
                                .text_size(px(12.))
                                .text_color(ink.text2)
                                .child(trk.artist.clone()),
                        ),
                )
        });

        // 3. Playlist Bubble (click opens full playlist preview + Save to Library!)
        let playlist_el = m.playlist.as_ref().map(|pl| {
            let cover = pl
                .shown_cover()
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let pl_open = pl.clone();
            let from_name = (!mine).then(|| friend_name.to_string());
            let me_open = cx.entity().downgrade();
            let tracks_play = pl.tracks.clone();
            let me_play = cx.entity().downgrade();
            div()
                .id(SharedString::from(format!("msg-pl-{}", m.id)))
                .w(wide(248.))
                .p(px(10.))
                .rounded(px(18.))
                .bg(if mine { ink.text.opacity(0.11) } else { ink.bubble_in })
                .border_1()
                .border_color(ink.border)
                .flex()
                .items_center()
                .gap(px(11.))
                .cursor_pointer()
                .hover(|s| s.border_color(chat_purple().opacity(0.55)))
                .on_click(move |_, _, cx| {
                    let _ = me_open.update(cx, |this, cx| {
                        this.modal = Some(Modal::SharedPlaylistView {
                            playlist: pl_open.clone(),
                            from: from_name.clone(),
                        });
                        cx.notify();
                    });
                })
                .child(
                    div()
                        .size(px(48.))
                        .flex_none()
                        .rounded(px(11.))
                        .overflow_hidden()
                        .bg(chat_purple().opacity(0.24))
                        .flex()
                        .items_center()
                        .justify_center()
                        .map(|d| {
                            if let Some(a) = cover {
                                d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(11.)))
                            } else {
                                d.child(icon("library", 20., chat_purple()))
                            }
                        }),
                )
                .child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .flex()
                        .flex_col()
                        .gap(px(2.))
                        .child(
                            div()
                                .text_size(px(10.))
                                .font_weight(FontWeight::BOLD)
                                .text_color(chat_purple())
                                .child(tr("Playlist condivisa").to_uppercase()),
                        )
                        .child(
                            div()
                                .truncate()
                                .text_size(px(13.5))
                                .font_weight(FontWeight::SEMIBOLD)
                                .text_color(ink.text)
                                .child(pl.name.clone()),
                        )
                        .child(
                            div()
                                .text_size(px(11.5))
                                .text_color(ink.text2)
                                .child(crate::ui::brani(pl.tracks.len() as u64)),
                        ),
                )
                .child(
                    div()
                        .id(SharedString::from(format!("msg-pl-play-{}", m.id)))
                        .size(px(32.))
                        .flex_none()
                        .rounded_full()
                        .bg(chat_purple())
                        .flex()
                        .items_center()
                        .justify_center()
                        .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                        .on_click(move |_, _, cx| {
                            cx.stop_propagation();
                            let _ = me_play.update(cx, |this, _| this.play_tracks(tracks_play.clone(), 0));
                        })
                        .child(icon("play", 13., white())),
                )
        });

        // 4. Voice Note Bubble (playable!)
        let voice_el = m.audio.as_ref().map(|uri| {
            let is_playing = playing_voice_id == Some(m.id.as_str());
            let mid = m.id.clone();
            let audio_uri = uri.clone();
            let soc = social.clone();
            let bars = [8., 15., 22., 12., 26., 18., 10., 24., 16., 20., 11., 18., 14., 9.];
            div()
                .id(SharedString::from(format!("msg-voc-{}", m.id)))
                .w(wide(230.))
                .px(px(12.))
                .py(px(10.))
                .rounded_tl(rtl)
                .rounded_tr(rtr)
                .rounded_bl(rbl)
                .rounded_br(rbr)
                .map(|d| {
                    if mine {
                        d.bg(linear_gradient(
                            135.,
                            linear_color_stop(chat_purple(), 0.),
                            linear_color_stop(chat_pink(), 1.),
                        ))
                    } else {
                        d.bg(ink.bubble_in).border_1().border_color(ink.border)
                    }
                })
                .flex()
                .items_center()
                .gap(px(10.))
                .cursor_pointer()
                .on_click(move |_, _, cx| {
                    soc.update(cx, |s, cx| s.toggle_voice_note(mid.clone(), audio_uri.clone(), cx));
                })
                .child(
                    div()
                        .size(px(34.))
                        .flex_none()
                        .rounded_full()
                        .bg(if mine { white().opacity(0.24) } else { chat_pink().opacity(0.2) })
                        .flex()
                        .items_center()
                        .justify_center()
                        .child(icon(
                            if is_playing { "pause" } else { "play" },
                            14.,
                            if mine { white() } else { chat_pink() },
                        )),
                )
                .child(
                    div()
                        .flex_1()
                        .flex()
                        .items_center()
                        .gap(px(3.))
                        .children(bars.iter().map(|h| {
                            div()
                                .w(px(3.))
                                .h(px(*h))
                                .rounded_full()
                                .bg(if mine {
                                    white().opacity(if is_playing { 0.95 } else { 0.65 })
                                } else if is_playing {
                                    chat_pink()
                                } else {
                                    ink.text2.opacity(0.5)
                                })
                        })),
                )
                .child(
                    div()
                        .text_size(px(11.5))
                        .font_weight(FontWeight::SEMIBOLD)
                        .text_color(if mine { white().opacity(0.9) } else { ink.text2 })
                        .child(fmt_duration(m.audio_duration_ms)),
                )
        });

        // 5. Text bubble (or giant unboxed emoji for emoji-only messages!)
        let text_el = if !m.text.trim().is_empty() {
            let cid_dbl = chat_id.clone();
            let mid_dbl = msg_id.clone();
            let cur_dbl = my_react.clone();
            let soc_dbl = social.clone();
            let me_tap = cx.entity().downgrade();
            let mid_tap = msg_id.clone();

            if is_emoji_only(&m.text) {
                Some(
                    div()
                        .id(SharedString::from(format!("msg-em-{}", m.id)))
                        .text_size(px(38.))
                        .line_height(px(44.))
                        .cursor_pointer()
                        .on_click(move |e, _, cx| {
                            if e.click_count() >= 2 {
                                soc_dbl.update(cx, |s, cx| {
                                    s.toggle_reaction(cid_dbl.clone(), mid_dbl.clone(), "❤️".into(), cur_dbl.clone(), cx);
                                });
                            } else {
                                let _ = me_tap.update(cx, |this, cx| {
                                    this.expanded_time_id = if this.expanded_time_id.as_deref() == Some(mid_tap.as_str()) {
                                        None
                                    } else {
                                        Some(mid_tap.clone())
                                    };
                                    cx.notify();
                                });
                            }
                        })
                        .child(m.text.clone())
                        .into_any_element(),
                )
            } else {
                Some(
                    div()
                        .id(SharedString::from(format!("msg-tx-{}", m.id)))
                        .max_w(wide(420.))
                        .px(px(14.))
                        .py(px(9.))
                        .rounded_tl(rtl)
                        .rounded_tr(rtr)
                        .rounded_bl(rbl)
                        .rounded_br(rbr)
                        .map(|d| {
                            if mine {
                                d.bg(linear_gradient(
                                    135.,
                                    linear_color_stop(chat_purple(), 0.),
                                    linear_color_stop(chat_pink(), 1.),
                                ))
                            } else {
                                d.bg(ink.bubble_in).border_1().border_color(ink.border)
                            }
                        })
                        .text_size(px(14.))
                        .line_height(px(20.))
                        .text_color(if mine { white() } else { ink.text })
                        .cursor_pointer()
                        .on_click(move |e, _, cx| {
                            if e.click_count() >= 2 {
                                soc_dbl.update(cx, |s, cx| {
                                    s.toggle_reaction(cid_dbl.clone(), mid_dbl.clone(), "❤️".into(), cur_dbl.clone(), cx);
                                });
                            } else {
                                let _ = me_tap.update(cx, |this, cx| {
                                    this.expanded_time_id = if this.expanded_time_id.as_deref() == Some(mid_tap.as_str()) {
                                        None
                                    } else {
                                        Some(mid_tap.clone())
                                    };
                                    cx.notify();
                                });
                            }
                        })
                        .child(m.text.clone())
                        .into_any_element(),
                )
            }
        } else {
            None
        };

        // Hover-only quick action pill (6 emojis like mobile QUICK_REACTIONS + Reply + Copy + Delete)
        let row_group: SharedString = format!("msg-row-{}", m.id).into();
        let quick_emojis = ["❤️", "😂", "😮", "😢", "🔥", "👍"];
        let me_reply = cx.entity().downgrade();
        let reply_snippet = if !m.text.is_empty() {
            m.text.clone()
        } else if let Some(ref trk) = m.track {
            trk.title.clone()
        } else if let Some(ref pl) = m.playlist {
            pl.name.clone()
        } else if m.image.is_some() {
            tr("Foto").to_string()
        } else if m.audio.is_some() {
            tr("Nota vocale").to_string()
        } else {
            tr("Messaggio").to_string()
        };
        let reply_id = m.id.clone();
        let copy_text = m.text.clone();
        let (cid_del, mid_del, soc_del) = (chat_id.clone(), msg_id.clone(), social.clone());
        let actions = quick_emojis.len() + 1 + usize::from(!copy_text.is_empty()) + usize::from(mine);
        // Its buttons, a pixel between them, its margins and edge.
        let actions_w = actions as f32 * 24. - 1. + 12.;

        let hover_actions = div()
            .w(px(actions_w))
            .px(px(5.))
            .py(px(3.))
            .rounded_full()
            .bg(ink.surface)
            .border_1()
            .border_color(ink.border)
            .flex()
            .items_center()
            .gap(px(1.))
            .id("hover-actions")
            .opacity(0.)
            .group_hover(row_group.clone(), |s| s.opacity(1.))
            // Over the message (below) its clicks are its own.
            .block_mouse_except_scroll()
            .hover(|s| s.opacity(1.))
            .children(quick_emojis.iter().enumerate().map(|(idx, emoji)| {
                let cid = chat_id.clone();
                let mid = msg_id.clone();
                let cur = my_react.clone();
                let active = cur.as_deref() == Some(*emoji);
                let soc = social.clone();
                let em = *emoji;
                div()
                    .id(SharedString::from(format!("rc-{mid}-{idx}")))
                    .size(px(23.))
                    .rounded_full()
                    .flex()
                    .items_center()
                    .justify_center()
                    .text_size(px(12.))
                    .bg(if active { chat_pink().opacity(0.28) } else { transparent_black() })
                    .cursor_pointer()
                    .hover(|s| s.bg(ink.fill))
                    .on_click(move |_, _, cx| {
                        soc.update(cx, |s, cx| {
                            s.toggle_reaction(cid.clone(), mid.clone(), em.to_string(), cur.clone(), cx);
                        });
                    })
                    .child(em)
            }))
            .child(
                div()
                    .id(SharedString::from(format!("rep-{}", m.id)))
                    .size(px(23.))
                    .rounded_full()
                    .flex()
                    .items_center()
                    .justify_center()
                    .cursor_pointer()
                    .hover(|s| s.bg(ink.fill))
                    .on_click(move |_, _, cx| {
                        let _ = me_reply.update(cx, |this, cx| {
                            this.reply_to = Some(ChatReply {
                                id: reply_id.clone(),
                                text: reply_snippet.clone(),
                                from_me: mine,
                            });
                            cx.notify();
                        });
                    })
                    .child(icon("reply", 12., ink.text2)),
            )
            .when(!copy_text.is_empty(), |d| {
                d.child(
                    div()
                        .id(SharedString::from(format!("cp-{}", m.id)))
                        .size(px(23.))
                        .rounded_full()
                        .flex()
                        .items_center()
                        .justify_center()
                        .cursor_pointer()
                        .hover(|s| s.bg(ink.fill))
                        .on_click(move |_, _, cx| {
                            cx.write_to_clipboard(ClipboardItem::new_string(copy_text.clone()));
                            Toasts::say(tr("Messaggio copiato"), cx);
                        })
                        .child(icon("copy", 11.5, ink.text2)),
                )
            })
            .when(mine, |d| {
                d.child(
                    div()
                        .id(SharedString::from(format!("del-{}", m.id)))
                        .size(px(23.))
                        .rounded_full()
                        .flex()
                        .items_center()
                        .justify_center()
                        .cursor_pointer()
                        .hover(|s| s.bg(rgb(0xe5484d).opacity(0.2)))
                        .on_click(move |_, _, cx| {
                            soc_del.update(cx, |s, cx| s.delete_message(cid_del.clone(), mid_del.clone(), cx));
                        })
                        .child(icon("trash", 11.5, ink.text2)),
                )
            });

        let body_stack = div()
            .flex_none()
            .flex()
            .flex_col()
            .gap(px(4.))
            .when(mine, |d| d.items_end())
            .when(!mine, |d| d.items_start())
            .children(photo_el)
            .children(playlist_el)
            .children(song_el)
            .children(voice_el)
            .children(text_el);

        let avatar_slot = (!mine).then(|| {
            div()
                .w(px(AVATAR_ROOM))
                .flex_none()
                .flex()
                .items_end()
                .when(last, |d| {
                    d.child(render_avatar(
                        friend_name,
                        friend_avatar,
                        &m.chat_id,
                        26.,
                        false,
                        ink.surface,
                    ))
                })
        });

        let quoted_el = m.reply_to.as_ref().map(|r| {
            let is_note = r.id.starts_with("note-");
            let who_label = if is_note && mine {
                trf("Hai risposto alla nota di {0}", &[&friend_name])
            } else if is_note {
                trf("{0} ha risposto alla tua nota", &[&friend_name])
            } else if mine && r.from_me {
                tr("Hai risposto a te stesso").to_string()
            } else if mine {
                trf("Hai risposto a {0}", &[&friend_name])
            } else if r.from_me {
                trf("{0} ti ha risposto", &[&friend_name])
            } else {
                trf("{0} ha risposto a sé stesso", &[&friend_name])
            };
            div()
                .w_full()
                .pb(px(3.))
                .pl(if mine { px(60.) } else { px(36.) })
                .pr(if mine { px(4.) } else { px(60.) })
                .flex()
                .flex_col()
                .gap(px(2.))
                .when(mine, |d| d.items_end())
                .when(!mine, |d| d.items_start())
                .child(div().text_size(px(10.5)).text_color(ink.text3).child(who_label))
                .child(
                    div()
                        .max_w(px((room - 64.).clamp(60., 320.)))
                        .px(px(10.))
                        .py(px(5.))
                        .rounded(px(13.))
                        .border_1()
                        .border_color(ink.border)
                        .bg(ink.fill)
                        .text_size(px(12.))
                        .text_color(ink.text2)
                        .truncate()
                        .child(one_line(&r.text)),
                )
        });

        let row_line = div()
            .id(SharedString::from(format!("mrow-{}", m.id)))
            .group(row_group)
            .w_full()
            .flex()
            .items_end();
        // They stand beside the message; where there is no room (a long message, a narrow
        // conversation) this gives way and they stand over the message's edge. (Out of the
        // conversation they could not be reached.) After the message, to be drawn on top of it.
        let beside = div().relative().w(px(actions_w + 8.)).min_w_0().child(
            hover_actions.absolute().bottom_0().map(|d| if mine { d.left_0() } else { d.right_0() }),
        );
        let row_line = if mine { row_line.flex_row_reverse() } else { row_line.children(avatar_slot) };
        let row_line = row_line.child(body_stack).child(beside);

        div()
            .w_full()
            .pt(if first { px(9.) } else { px(2.5) })
            .flex()
            .flex_col()
            .children(quoted_el)
            .child(row_line)
            // Overlapping reaction badge pill (shown only when present!); it comes in when a
            // reaction is added or changes (seen with none first, so a new one moves too).
            .when(!reactions.is_empty(), |d| {
                d.child(crate::motion::on_change(
                    div()
                        .w_full()
                        .mt(px(-6.))
                        .pl(if mine { px(0.) } else { px(42.) })
                        .pr(px(8.))
                        .flex()
                        .when(mine, |d| d.justify_end())
                        .when(!mine, |d| d.justify_start())
                        .child(
                            div()
                                .px(px(8.))
                                .py(px(2.))
                                .rounded_full()
                                .bg(ink.surface)
                                .border_1()
                                .border_color(ink.border)
                                .flex()
                                .items_center()
                                .gap(px(4.))
                                .text_size(px(11.5))
                                .text_color(ink.text)
                                .children(reactions.into_iter().map(|(em, cnt)| {
                                    div().child(if cnt > 1 { format!("{em} {cnt}") } else { em })
                                })),
                        ),
                    react_key,
                    react_state,
                ))
            })
            // Expanded timestamp on click
            .when(show_time, |d| {
                d.child(
                    div()
                        .w_full()
                        .pt(px(3.))
                        .pl(if mine { px(0.) } else { px(38.) })
                        .pr(px(6.))
                        .flex()
                        .when(mine, |d| d.justify_end())
                        .when(!mine, |d| d.justify_start())
                        .text_size(px(10.5))
                        .text_color(ink.text3)
                        .child(fmt_clock(m.sent_at_ms)),
                )
            })
            // Instagram-style Seen / Sent receipt ONLY on last outgoing message
            .when(mine && (is_seen || is_last_mine), |d| {
                d.child(
                    div()
                        .w_full()
                        .pt(px(3.))
                        .pr(px(4.))
                        .flex()
                        .justify_end()
                        .items_center()
                        .gap(px(4.))
                        .text_size(px(10.5))
                        .text_color(if is_seen { chat_pink() } else { ink.text3 })
                        .child(if is_seen {
                            format!("✓✓ {}", tr("Visto"))
                        } else {
                            format!("✓ {}", tr("Inviato"))
                        }),
                )
            })
            .into_any_element()
    }
}

/// A message on its way, or that did not leave, with what can be done about it.
fn render_outgoing(m: &Outgoing, ink: Ink) -> AnyElement {
    let attached = if let Some(t) = &m.track {
        Some(("music", format!("{} · {}", t.title, t.artist)))
    } else if let Some(p) = &m.playlist {
        Some(("library", p.name.clone()))
    } else {
        m.image.as_ref().map(|_| ("image", tr("Foto").to_string()))
    };
    let key = m.key;
    let action = |id: &'static str, label: &'static str, color: Hsla| {
        div()
            .id((id, key as usize))
            .font_weight(FontWeight::BOLD)
            .text_color(color)
            .cursor_pointer()
            .hover(|s| s.opacity(0.75))
            .child(label)
    };
    div()
        .w_full()
        .pt(px(8.))
        .flex()
        .flex_col()
        .items_end()
        .gap(px(3.))
        .child(
            div()
                .max_w(relative(0.72))
                .px(px(14.))
                .py(px(9.))
                .rounded(px(18.))
                .bg(linear_gradient(135., linear_color_stop(chat_purple(), 0.), linear_color_stop(chat_pink(), 1.)))
                .opacity(if m.sent.is_some() { 1. } else { 0.6 })
                .text_size(px(14.))
                .text_color(white())
                .flex()
                .flex_col()
                .gap(px(4.))
                .when_some(attached, |d, (what, name)| {
                    d.child(div().flex().items_center().gap(px(7.)).child(icon(what, 14., white())).child(div().min_w_0().child(name)))
                })
                .when(!m.text.is_empty(), |d| d.child(m.text.clone())),
        )
        .when(m.sent.is_none(), |d| {
            d.child(div().px(px(6.)).flex().items_center().gap(px(10.)).text_size(px(11.)).text_color(ink.text3).map(|d| {
                if m.failed {
                    d.child(tr("Non inviato"))
                        .child(action("send-again", tr("Riprova"), chat_pink()).on_click(move |_, _, cx| SocialModel::entity(cx).update(cx, |s, cx| s.send_again(key, cx))))
                        .child(action("send-discard", tr("Rimuovi"), ink.text2).on_click(move |_, _, cx| SocialModel::entity(cx).update(cx, |s, cx| s.discard(key, cx))))
                } else {
                    d.child(tr("Invio…"))
                }
            }))
        })
        .into_any_element()
}

/// Renders one Instagram-style floating thought-bubble note item (`ChatNotes.kt`).
#[allow(clippy::too_many_arguments)]
fn render_note_item(
    id: impl Into<ElementId>,
    text: &str,
    track_cover: Option<Arc<Image>>,
    is_live: bool,
    tagged_me: bool,
    faint: bool,
    label: &str,
    sub: Option<String>,
    avatar: AnyElement,
    add_badge: bool,
    online_dot: bool,
    ink: Ink,
    on_click: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> AnyElement {
    let bubble_bg = if tagged_me {
        chat_pink().opacity(0.22)
    } else if faint {
        ink.fill.opacity(0.75)
    } else {
        ink.bubble_in
    };
    let bubble_border = if tagged_me {
        chat_pink().opacity(0.72)
    } else {
        ink.border
    };

    div()
        .id(id)
        .w(px(80.))
        .flex_none()
        .flex()
        .flex_col()
        .items_center()
        .cursor_pointer()
        .hover(|s| s.opacity(0.92))
        .on_click(on_click)
        // Floating thought bubble + two descending dots
        .child(
            div()
                .h(px(40.))
                .flex()
                .flex_col()
                .items_center()
                .justify_end()
                .child(
                    div()
                        .max_w(px(80.))
                        .px(px(7.))
                        .py(px(4.))
                        .rounded(px(13.))
                        .bg(bubble_bg)
                        .border_1()
                        .border_color(bubble_border)
                        .flex()
                        .items_center()
                        .gap(px(4.))
                        .when_some(track_cover, |d, a| {
                            d.child(
                                div()
                                    .size(px(14.))
                                    .flex_none()
                                    .rounded(px(3.))
                                    .overflow_hidden()
                                    .child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(3.))),
                            )
                        })
                        .when(is_live, |d| d.child(icon("radio", 10.5, chat_pink())))
                        .child(
                            div()
                                .min_w_0()
                                .truncate()
                                .text_size(px(10.5))
                                .font_weight(if faint { FontWeight::NORMAL } else { FontWeight::MEDIUM })
                                .text_color(if faint { ink.text3 } else { ink.text })
                                .child(one_line(text)),
                        ),
                )
                .child(
                    div()
                        .w(px(6.))
                        .h(px(6.))
                        .mr(px(16.))
                        .mt(px(-1.))
                        .rounded_full()
                        .bg(if tagged_me { chat_pink().opacity(0.65) } else { ink.border }),
                )
                .child(
                    div()
                        .w(px(3.5))
                        .h(px(3.5))
                        .mr(px(10.))
                        .rounded_full()
                        .bg(if tagged_me { chat_pink().opacity(0.45) } else { ink.fill }),
                ),
        )
        // Avatar + optional `+` badge or online dot
        .child(
            div()
                .relative()
                .mt(px(2.))
                .child(avatar)
                .when(add_badge, |d| {
                    d.child(
                        div()
                            .absolute()
                            .right(px(0.))
                            .bottom(px(0.))
                            .size(px(20.))
                            .rounded_full()
                            .bg(chat_pink())
                            .border_2()
                            .border_color(ink.surface)
                            .flex()
                            .items_center()
                            .justify_center()
                            .child(icon("plus", 11., white())),
                    )
                })
                .when(online_dot && !add_badge, |d| {
                    d.child(
                        div()
                            .absolute()
                            .right(px(0.))
                            .bottom(px(0.))
                            .size(px(14.))
                            .rounded_full()
                            .bg(jam_green())
                            .border_2()
                            .border_color(ink.surface),
                    )
                }),
        )
        .child(
            div()
                .mt(px(4.))
                .w_full()
                .truncate()
                .text_center()
                .text_size(px(11.))
                .font_weight(if tagged_me { FontWeight::BOLD } else { FontWeight::MEDIUM })
                .text_color(if tagged_me { chat_pink() } else { ink.text2 })
                .child(label.to_string()),
        )
        .when_some(sub, |d, s| {
            d.child(
                div()
                    .text_size(px(9.5))
                    .text_color(if is_live { chat_pink() } else { ink.text3 })
                    .child(s),
            )
        })
        .into_any_element()
}

#[cfg(test)]
mod tests {
    use super::{columns, one_line, Columns, CHAT_MIN, COLUMN_GAP, DRAWER_W, LIST_MIN, LIST_W, PAGE_PAD};

    #[test]
    fn a_preview_is_one_line() {
        assert_eq!(one_line("Riga uno\nRiga due\r\n\r\nRiga quattro"), "Riga uno Riga due Riga quattro");
        assert_eq!(one_line("  ciao  "), "ciao");
        assert_eq!(one_line("\n"), "");
    }

    /// The conversation keeps room to be read and written in, whatever the window's width and
    /// whether a panel is open; the columns never go past the page.
    #[test]
    fn the_conversation_keeps_its_room() {
        // The window's usual size (1100): the sidebar takes 232.
        assert_eq!(columns(868., false), Columns { list: Some(LIST_W), chat: Some(868. - 40. - 14. - LIST_W) });
        // It was 134 px wide here.
        assert_eq!(columns(868., true), Columns { list: None, chat: Some(868. - 40. - 14. - DRAWER_W) });
        // A large window has room for all three.
        assert_eq!(columns(1600., true).list, Some(LIST_W));
        // The smallest window (720, the sidebar folded): the list gets narrower; a panel has the page.
        assert_eq!(columns(632., false).chat, Some(CHAT_MIN));
        assert_eq!(columns(632., true), Columns { list: None, chat: None });

        for w in 560..2600 {
            for panel in [false, true] {
                let c = columns(w as f32, panel);
                assert!(c.chat.is_none_or(|w| w >= 230.), "{w} {panel}: {c:?}");
                assert!(c.list.is_none_or(|l| (LIST_MIN..=LIST_W).contains(&l)), "{w} {panel}: {c:?}");
                let mut widths: Vec<f32> = c.list.into_iter().chain(c.chat).collect();
                if panel {
                    widths.push(DRAWER_W);
                }
                let all = widths.iter().sum::<f32>() + COLUMN_GAP * (widths.len() - 1) as f32 + 2. * PAGE_PAD;
                assert!(all <= w as f32 + 0.01, "{w} {panel}: {all} {c:?}");
            }
        }
    }
}
