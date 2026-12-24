//! Side inspector drawers (Profile, Chat Info, Chat Jam) and interactive modals
//! (Edit Profile, 24h Notes, Song Picker, Playlist Picker, Shared Playlist, Moments & Photo Lightbox)
//! for `ChatPage`.

use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder;
use gpui_kit::*;
use lfly_connect::protocol::{TrackRef, CMD_NEXT, CMD_PREVIOUS, CMD_TOGGLE};
use lfly_core::social::{ChatThread, NoteTag, PhotoChange, ProfileCard, SharedPlaylist};

use crate::chat_page::{
    chat_pink, chat_purple, fmt_ago, fmt_clock, fmt_duration, jam_green, note_at, note_summary,
    note_track, render_avatar, ChatPage, Drawer, Ink, Modal, SongPickTarget, BAR_ROOM, TOP_ROOM,
};
use crate::glass;
use crate::i18n::{tr, trf};
use crate::icons::icon;
use crate::nav::Route;
use crate::social::{JamSession, SocialModel};
use crate::toast::Toasts;

/// The highest dialog (the profile's) is a little less.
const TALLEST: f32 = 640.;
const NOTE_MOODS: &[&str] = &["🎧", "🔥", "✨", "☕", "🌙", "🎸", "💀", "❤️"];
const NOTE_QUICK_REPLIES: &[&str] = &["❤️", "😂", "🔥", "😮", "👏"];

impl ChatPage {
    /// Renders the optional right-side inspector drawer (Profile, Chat Info, or Live Jam).
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn render_drawer(
        &mut self,
        // It has the whole page (a small window).
        alone: bool,
        my_uid: &str,
        threads: &[ChatThread],
        jam: &JamSession,
        now: i64,
        ink: Ink,
        glass_look: glass::GlassLook,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Option<AnyElement> {
        let drawer = self.drawer.clone()?;
        let kind = match &drawer {
            Drawer::Profile { .. } => 0u64,
            Drawer::ChatInfo { .. } => 1,
            Drawer::Jam { .. } => 2,
        };
        let body = match drawer {
            Drawer::Profile { uid, own, tab } => {
                self.render_profile_drawer(my_uid, &uid, own, tab, threads, now, ink, window, cx)
            }
            Drawer::ChatInfo { chat_id, media_tab } => {
                self.render_info_drawer(&chat_id, media_tab, threads, now, ink, window, cx)
            }
            Drawer::Jam { chat_id } => self.render_jam_drawer(&chat_id, threads, jam, now, ink, cx),
        };
        Some(
            div()
                .relative()
                .map(|d| if alone { d.flex_1().min_w_0() } else { d.w(px(crate::chat_page::DRAWER_W)).flex_none() })
                .h_full()
                .rounded(px(22.))
                .overflow_hidden()
                .border_1()
                .border_color(ink.border)
                .child(glass::glass_layer(glass_look, px(22.), glass::Pointer::default()))
                .child(div().relative().size_full().flex().flex_col().child(body))
                // It slides in from the right edge, fading (its column opens at once: the chat
                // beside it is not reflowed on every frame).
                .with_animation(("drawer-in", kind), crate::motion::entering(crate::motion::EMPHASIZED_MS), |d, t| {
                    d.opacity(t).left(px(crate::motion::DRAWER_SHIFT * (1. - t)))
                })
                .into_any_element(),
        )
    }

    // ── 1. Profile Drawer (Own or Friend) ───────────────────────────────────

    #[allow(clippy::too_many_arguments)]
    fn render_profile_drawer(
        &mut self,
        my_uid: &str,
        uid: &str,
        own: bool,
        tab: usize,
        threads: &[ChatThread],
        now: i64,
        ink: Ink,
        _window: &mut Window,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let social = SocialModel::entity(cx);
        let (profile, remote_card, moments, my_code) = {
            let s = social.read(cx);
            let prof = if own {
                s.my_profile.clone().or_else(|| s.profiles.get(uid).cloned())
            } else {
                s.profiles.get(uid).cloned()
            };
            let card = s.cards.get(uid).cloned().flatten();
            let moms = s.moments.get(uid).cloned().unwrap_or_default();
            let code = s.user.as_ref().map(|u| u.friend_code.clone()).unwrap_or_default();
            (prof, card, moms, code)
        };

        let thread = threads.iter().find(|t| t.friend.uid == uid);
        let name = if own {
            profile
                .as_ref()
                .map(|p| p.name.clone())
                .filter(|s| !s.is_empty())
                .or_else(|| social.read(cx).user.as_ref().map(|u| u.display_name.clone()))
                .unwrap_or_else(|| "LFly".into())
        } else {
            thread
                .map(|t| t.friend.name.clone())
                .or_else(|| profile.as_ref().map(|p| p.name.clone()))
                .unwrap_or_else(|| tr("Amico").into())
        };
        let username = profile
            .as_ref()
            .map(|p| p.username.clone())
            .filter(|s| !s.is_empty())
            .or_else(|| thread.and_then(|t| t.friend.username.clone()))
            .unwrap_or_default();
        let bio = profile.as_ref().map(|p| p.bio.clone()).unwrap_or_default();
        let photo_uri = profile
            .as_ref()
            .and_then(|p| p.photo_url.clone())
            .or_else(|| {
                if own {
                    social.read(cx).user.as_ref().and_then(|u| u.photo_url.clone())
                } else {
                    thread.and_then(|t| t.friend.photo_url.clone())
                }
            });
        let avatar = photo_uri
            .as_deref()
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));

        // Fallback for the own profile: estimated from this computer's library and threads
        let own_card = (own && remote_card.is_none()).then(|| {
            let lib = self.library.read(cx);
            let mut top: Vec<TrackRef> = Vec::new();
            let mut seen = std::collections::HashSet::new();
            for v in lib.history.iter().chain(lib.favorites.iter()) {
                if top.len() >= 9 {
                    break;
                }
                if let Some(t) = json_to_track_ref(v) {
                    if seen.insert(t.id.clone()) {
                        top.push(t);
                    }
                }
            }
            let shared: usize = threads
                .iter()
                .map(|t| t.messages.iter().filter(|m| m.from_me && m.track.is_some()).count())
                .sum();
            let total_ms: i64 = lib
                .history
                .iter()
                .filter_map(|v| v.get("durationMs").and_then(|d| d.as_i64()))
                .sum();
            ProfileCard {
                top,
                friends: threads.len(),
                shared,
                hours: (total_ms.max(0) / 3_600_000) as usize,
            }
        });
        // Own profile: the card the phone published (what friends see, from real play counts);
        // the one estimated from this computer's history only when none was ever published.
        let card = if own { remote_card.or(own_card) } else { remote_card };
        let listening_track = if own {
            self.player.read(cx).current().cloned()
        } else {
            thread
                .and_then(|t| t.listening.as_ref())
                .filter(|nl| nl.is_fresh(now))
                .map(|nl| nl.track.clone())
        };
        let artists = profile.as_ref().map(|p| p.artists.clone()).unwrap_or_default();

        let me_close = cx.entity().downgrade();
        let me_edit = cx.entity().downgrade();
        let me_tab0 = cx.entity().downgrade();
        let me_tab1 = cx.entity().downgrade();
        let me_moment = cx.entity().downgrade();
        let uid_s = uid.to_string();
        let uid_s2 = uid.to_string();
        let code_copy = profile
            .as_ref()
            .map(|p| p.code.clone())
            .filter(|s| !s.is_empty())
            .unwrap_or(my_code);

        // Top songs 3x3 grid
        let top_tracks = card.as_ref().map(|c| c.top.clone()).unwrap_or_default();
        let mut grid_items: Vec<AnyElement> = Vec::new();
        if tab == 0 {
            for (idx, trk) in top_tracks.iter().take(9).enumerate() {
                let art = trk
                    .cover_url
                    .as_deref()
                    .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
                let t_play = trk.clone();
                let me_p = cx.entity().downgrade();
                grid_items.push(
                    div()
                        .id(SharedString::from(format!("prof-top-{idx}")))
                        .w(px(96.))
                        .h(px(96.))
                        .rounded(px(12.))
                        .overflow_hidden()
                        .bg(ink.fill)
                        .cursor_pointer()
                        .hover(|s| s.opacity(0.88))
                        .on_click(move |_, _, cx| {
                            let _ = me_p.update(cx, |this, _| this.play_track(t_play.clone()));
                        })
                        .map(|d| {
                            if let Some(a) = art {
                                d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(12.)))
                            } else {
                                d.flex()
                                    .items_center()
                                    .justify_center()
                                    .child(icon("music", 20., ink.text3))
                            }
                        })
                        .into_any_element(),
                );
            }
        } else {
            if own {
                grid_items.push(
                    div()
                        .id("prof-new-moment")
                        .w(px(96.))
                        .h(px(96.))
                        .rounded(px(12.))
                        .bg(chat_pink().opacity(0.16))
                        .border_1()
                        .border_color(chat_pink().opacity(0.4))
                        .flex()
                        .flex_col()
                        .items_center()
                        .justify_center()
                        .gap(px(4.))
                        .cursor_pointer()
                        .hover(|s| s.bg(chat_pink().opacity(0.24)))
                        .on_click(move |_, window, cx| {
                            let _ = me_moment.update(cx, |this, cx| this.pick_moment_photo(window, cx));
                        })
                        .child(icon("camera", 20., chat_pink()))
                        .child(
                            div()
                                .text_size(px(10.5))
                                .font_weight(FontWeight::SEMIBOLD)
                                .text_color(chat_pink())
                                .child(tr("Nuovo")),
                        )
                        .into_any_element(),
                );
            }
            for mom in &moments {
                let art = self.covers.update(cx, |c, cx| c.get(&mom.image, cx));
                let m_clone = mom.clone();
                let me_v = cx.entity().downgrade();
                let is_own = own || uid == my_uid;
                grid_items.push(
                    div()
                        .id(SharedString::from(format!("prof-mom-{}", mom.id)))
                        .w(px(96.))
                        .h(px(96.))
                        .rounded(px(12.))
                        .overflow_hidden()
                        .bg(ink.fill)
                        .cursor_pointer()
                        .hover(|s| s.opacity(0.9))
                        .on_click(move |_, _, cx| {
                            let _ = me_v.update(cx, |this, cx| {
                                this.modal = Some(Modal::PhotoLightbox {
                                    image: m_clone.image.clone(),
                                    caption: (!m_clone.caption.is_empty()).then(|| m_clone.caption.clone()),
                                    track: m_clone.track.clone(),
                                    moment_id: Some(m_clone.id.clone()),
                                    own_moment: is_own,
                                });
                                cx.notify();
                            });
                        })
                        .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(12.))))
                        .into_any_element(),
                );
            }
        }

        let stat_col = |val: Option<usize>, label_str: &'static str| {
            div()
                .flex()
                .flex_col()
                .items_center()
                .child(
                    div()
                        .text_size(px(16.))
                        .font_weight(FontWeight::BOLD)
                        .text_color(ink.text)
                        .child(val.map_or_else(|| "–".into(), |n| n.to_string())),
                )
                .child(div().text_size(px(11.)).text_color(ink.text2).child(label_str))
        };

        let header_title = if !username.is_empty() {
            format!("@{username}")
        } else {
            name.clone()
        };

        div()
            .size_full()
            .flex()
            .flex_col()
            .child(drawer_header(&header_title, ink, move |_, _, cx| {
                let _ = me_close.update(cx, |this, cx| {
                    this.drawer = None;
                    cx.notify();
                });
            }))
            .child(
                div()
                    .id("prof-drawer-scroll")
                    .flex_1()
                    .min_h_0()
                    .overflow_y_scroll()
                    .p(px(16.))
                    .flex()
                    .flex_col()
                    .gap(px(12.))
                    // Avatar + 3 Instagram-style counters
                    .child(
                        div()
                            .flex()
                            .items_center()
                            .gap(px(16.))
                            .child(render_avatar(
                                &name,
                                avatar,
                                uid,
                                76.,
                                listening_track.is_some(),
                                ink.surface,
                            ))
                            .child(
                                div()
                                    .flex_1()
                                    .flex()
                                    .justify_around()
                                    .child(stat_col(card.as_ref().map(|c| c.friends), tr("Amici")))
                                    .child(stat_col(card.as_ref().map(|c| c.shared), tr("Condivisi")))
                                    .child(stat_col(card.as_ref().map(|c| c.hours), tr("Ore"))),
                            ),
                    )
                    // Name & Bio
                    .child(
                        div()
                            .flex()
                            .flex_col()
                            .gap(px(3.))
                            .child(
                                div()
                                    .text_size(px(15.))
                                    .font_weight(FontWeight::BOLD)
                                    .text_color(ink.text)
                                    .child(name),
                            )
                            .when(!bio.is_empty(), |d| {
                                d.child(
                                    div()
                                        .text_size(px(12.5))
                                        .line_height(px(18.))
                                        .text_color(ink.text2)
                                        .child(bio),
                                )
                            }),
                    )
                    // Tagged Artists chips
                    .when(!artists.is_empty(), |d| {
                        let nav = self.nav.clone();
                        d.child(
                            div()
                                .flex()
                                .flex_wrap()
                                .gap(px(6.))
                                .children(artists.into_iter().map(|a| {
                                    let nav = nav.clone();
                                    let (aid, aname) = (a.id.clone(), a.name.clone());
                                    div()
                                        .id(SharedString::from(format!("tag-art-{aid}")))
                                        .px(px(10.))
                                        .py(px(4.))
                                        .rounded_full()
                                        .bg(ink.fill)
                                        .border_1()
                                        .border_color(ink.border)
                                        .text_size(px(11.5))
                                        .text_color(ink.text)
                                        .cursor_pointer()
                                        .hover(|s| s.border_color(chat_pink().opacity(0.6)))
                                        .on_click(move |_, _, cx| {
                                            nav.update(cx, |n, cx| {
                                                n.go(Route::Artist { id: aid.clone(), name: aname.clone() }, cx);
                                            });
                                        })
                                        .child(a.name)
                                })),
                        )
                    })
                    // Now Listening card
                    .when_some(listening_track, |d, trk| {
                        let art = trk
                            .cover_url
                            .as_deref()
                            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
                        let t_play = trk.clone();
                        let me_p = cx.entity().downgrade();
                        d.child(
                            div()
                                .id("prof-now-card")
                                .p(px(9.))
                                .rounded(px(14.))
                                .bg(chat_pink().opacity(0.14))
                                .border_1()
                                .border_color(chat_pink().opacity(0.35))
                                .flex()
                                .items_center()
                                .gap(px(10.))
                                .cursor_pointer()
                                .hover(|s| s.bg(chat_pink().opacity(0.22)))
                                .on_click(move |_, _, cx| {
                                    let _ = me_p.update(cx, |this, _| this.play_track(t_play.clone()));
                                })
                                .child(
                                    div()
                                        .size(px(38.))
                                        .flex_none()
                                        .rounded(px(8.))
                                        .overflow_hidden()
                                        .bg(ink.fill)
                                        .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(8.)))),
                                )
                                .child(
                                    div()
                                        .flex_1()
                                        .min_w_0()
                                        .flex()
                                        .flex_col()
                                        .child(
                                            div()
                                                .truncate()
                                                .text_size(px(12.5))
                                                .font_weight(FontWeight::SEMIBOLD)
                                                .text_color(ink.text)
                                                .child(trk.title),
                                        )
                                        .child(
                                            div()
                                                .truncate()
                                                .text_size(px(11.))
                                                .text_color(ink.text2)
                                                .child(trk.artist),
                                        ),
                                )
                                .child(icon("play", 14., chat_pink())),
                        )
                    })
                    // Action buttons
                    .when(own, |d| {
                        d.child(
                            div()
                                .flex()
                                .gap(px(8.))
                                .child(
                                    div()
                                        .id("prof-edit-btn")
                                        .flex_1()
                                        .py(px(8.))
                                        .rounded(px(10.))
                                        .bg(ink.fill)
                                        .border_1()
                                        .border_color(ink.border)
                                        .text_center()
                                        .text_size(px(12.5))
                                        .font_weight(FontWeight::SEMIBOLD)
                                        .text_color(ink.text)
                                        .cursor_pointer()
                                        .hover(|s| s.bg(ink.border))
                                        .on_click(move |_, window, cx| {
                                            let _ = me_edit.update(cx, |this, cx| this.open_edit_profile(window, cx));
                                        })
                                        .child(tr("Modifica profilo")),
                                )
                                .when(!code_copy.is_empty(), |d| {
                                    d.child(
                                        div()
                                            .id("prof-copy-code")
                                            .flex_1()
                                            .py(px(8.))
                                            .rounded(px(10.))
                                            .bg(ink.fill)
                                            .border_1()
                                            .border_color(ink.border)
                                            .text_center()
                                            .text_size(px(12.5))
                                            .font_weight(FontWeight::SEMIBOLD)
                                            .text_color(ink.text)
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.border))
                                            .on_click(move |_, _, cx| {
                                                cx.write_to_clipboard(ClipboardItem::new_string(code_copy.clone()));
                                                Toasts::say(tr("Codice copiato"), cx);
                                            })
                                            .child(tr("Copia codice")),
                                    )
                                }),
                        )
                    })
                    // Tabs: Top brani | Momenti
                    .child(
                        div()
                            .pt(px(4.))
                            .border_b_1()
                            .border_color(ink.border)
                            .flex()
                            .child(
                                div()
                                    .id("prof-tab-top")
                                    .flex_1()
                                    .py(px(8.))
                                    .text_center()
                                    .text_size(px(12.5))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .text_color(if tab == 0 { chat_pink() } else { ink.text2 })
                                    .when(tab == 0, |d| d.border_b_2().border_color(chat_pink()))
                                    .cursor_pointer()
                                    .on_click(move |_, _, cx| {
                                        let _ = me_tab0.update(cx, |this, cx| {
                                            this.drawer = Some(Drawer::Profile { uid: uid_s.clone(), own, tab: 0 });
                                            cx.notify();
                                        });
                                    })
                                    .child(tr("Top brani")),
                            )
                            .child(
                                div()
                                    .id("prof-tab-moments")
                                    .flex_1()
                                    .py(px(8.))
                                    .text_center()
                                    .text_size(px(12.5))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .text_color(if tab == 1 { chat_pink() } else { ink.text2 })
                                    .when(tab == 1, |d| d.border_b_2().border_color(chat_pink()))
                                    .cursor_pointer()
                                    .on_click(move |_, _, cx| {
                                        let _ = me_tab1.update(cx, |this, cx| {
                                            this.drawer = Some(Drawer::Profile { uid: uid_s2.clone(), own, tab: 1 });
                                            cx.notify();
                                        });
                                    })
                                    .child(tr("Momenti")),
                            ),
                    )
                    // 3-column grid
                    .child(
                        div()
                            .w_full()
                            .flex()
                            .flex_wrap()
                            .gap(px(8.))
                            .when(grid_items.is_empty(), |d| {
                                d.child(
                                    div()
                                        .w_full()
                                        .py(px(28.))
                                        .text_center()
                                        .text_size(px(12.5))
                                        .text_color(ink.text3)
                                        .child(if tab == 0 {
                                            tr("Nessun brano condiviso ancora")
                                        } else {
                                            tr("Nessun momento ancora")
                                        }),
                                )
                            })
                            .children(grid_items),
                    ),
            )
            .into_any_element()
    }

    // ── 2. Chat Info Drawer ─────────────────────────────────────────────────

    #[allow(clippy::too_many_arguments)]
    fn render_info_drawer(
        &mut self,
        chat_id: &str,
        media_tab: usize,
        threads: &[ChatThread],
        now: i64,
        ink: Ink,
        _window: &mut Window,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let Some(thread) = threads.iter().find(|t| t.friend.chat_id == chat_id) else {
            return div().into_any_element();
        };
        let friend = &thread.friend;
        let avatar = friend
            .photo_url
            .as_deref()
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let has_ring = thread.listening.as_ref().is_some_and(|nl| nl.is_fresh(now));

        // Shared media from messages
        let mut shared_songs: Vec<TrackRef> = Vec::new();
        let mut seen_songs = std::collections::HashSet::new();
        let mut shared_photos: Vec<String> = Vec::new();
        let mut shared_playlists: Vec<(SharedPlaylist, bool)> = Vec::new();
        for m in thread.messages.iter().rev() {
            if let Some(ref t) = m.track {
                if seen_songs.insert(t.id.clone()) {
                    shared_songs.push(t.clone());
                }
            }
            if let Some(ref img_uri) = m.image {
                shared_photos.push(img_uri.clone());
            }
            if let Some(ref pl) = m.playlist {
                shared_playlists.push((pl.clone(), m.from_me));
            }
        }

        // Message search inside conversation
        let q = self.info_search_input.read(cx).value().trim().to_lowercase();
        let found_msgs: Vec<_> = if q.len() >= 2 {
            thread
                .messages
                .iter()
                .rev()
                .filter(|m| {
                    m.text.to_lowercase().contains(&q)
                        || m.track
                            .as_ref()
                            .is_some_and(|t| t.title.to_lowercase().contains(&q) || t.artist.to_lowercase().contains(&q))
                        || m.playlist
                            .as_ref()
                            .is_some_and(|p| p.name.to_lowercase().contains(&q))
                })
                .take(20)
                .cloned()
                .collect()
        } else {
            Vec::new()
        };

        let me_close = cx.entity().downgrade();
        let me_prof = cx.entity().downgrade();
        let me_nick_toggle = cx.entity().downgrade();
        let me_nick_save = cx.entity().downgrade();
        let me_play_all = cx.entity().downgrade();
        let friend_uid = friend.uid.clone();
        let friend_name_cur = friend.name.clone();
        let cid_s = chat_id.to_string();
        let cid_save = chat_id.to_string();
        let uid_save = friend.uid.clone();

        let me_tab_ent = cx.entity().downgrade();
        let tab_btn = |idx: usize, title: &'static str| {
            let me_t = me_tab_ent.clone();
            let cid = cid_s.clone();
            let on = media_tab == idx;
            div()
                .id(SharedString::from(format!("info-mtab-{idx}")))
                .flex_1()
                .py(px(7.))
                .text_center()
                .text_size(px(12.))
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(if on { chat_pink() } else { ink.text2 })
                .when(on, |d| d.border_b_2().border_color(chat_pink()))
                .cursor_pointer()
                .on_click(move |_, _, cx| {
                    let _ = me_t.update(cx, |this, cx| {
                        this.drawer = Some(Drawer::ChatInfo { chat_id: cid.clone(), media_tab: idx });
                        cx.notify();
                    });
                })
                .child(title)
        };

        let mut media_els: Vec<AnyElement> = Vec::new();
        match media_tab {
            0 => {
                if !shared_songs.is_empty() {
                    let all_songs = shared_songs.clone();
                    media_els.push(
                        div()
                            .id("info-play-all-songs")
                            .w_full()
                            .py(px(7.))
                            .mb(px(4.))
                            .rounded(px(10.))
                            .bg(chat_pink().opacity(0.16))
                            .text_center()
                            .text_size(px(12.))
                            .font_weight(FontWeight::SEMIBOLD)
                            .text_color(chat_pink())
                            .cursor_pointer()
                            .hover(|s| s.bg(chat_pink().opacity(0.24)))
                            .on_click(move |_, _, cx| {
                                let _ = me_play_all.update(cx, |this, _| this.play_tracks(all_songs.clone(), 0));
                            })
                            .child(trf("Riproduci tutti ({0})", &[&shared_songs.len()]))
                            .into_any_element(),
                    );
                }
                for (i, t) in shared_songs.iter().enumerate() {
                    let art = t
                        .cover_url
                        .as_deref()
                        .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
                    let t_play = t.clone();
                    let me_p = cx.entity().downgrade();
                    media_els.push(
                        div()
                            .id(SharedString::from(format!("info-song-{i}")))
                            .w_full()
                            .p(px(7.))
                            .rounded(px(12.))
                            .flex()
                            .items_center()
                            .gap(px(9.))
                            .cursor_pointer()
                            .hover(|s| s.bg(ink.fill))
                            .on_click(move |_, _, cx| {
                                let _ = me_p.update(cx, |this, _| this.play_track(t_play.clone()));
                            })
                            .child(
                                div()
                                    .size(px(38.))
                                    .flex_none()
                                    .rounded(px(8.))
                                    .overflow_hidden()
                                    .bg(ink.fill)
                                    .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(8.)))),
                            )
                            .child(
                                div()
                                    .flex_1()
                                    .min_w_0()
                                    .flex()
                                    .flex_col()
                                    .child(div().truncate().text_size(px(12.5)).font_weight(FontWeight::MEDIUM).text_color(ink.text).child(t.title.clone()))
                                    .child(div().truncate().text_size(px(11.)).text_color(ink.text2).child(t.artist.clone())),
                            )
                            .into_any_element(),
                    );
                }
            }
            1 => {
                let mut thumbs = Vec::new();
                for (i, uri) in shared_photos.iter().enumerate() {
                    let art = self.covers.update(cx, |c, cx| c.get(uri, cx));
                    let u_open = uri.clone();
                    let me_v = cx.entity().downgrade();
                    thumbs.push(
                        div()
                            .id(SharedString::from(format!("info-ph-{i}")))
                            .w(px(94.))
                            .h(px(94.))
                            .rounded(px(10.))
                            .overflow_hidden()
                            .bg(ink.fill)
                            .cursor_pointer()
                            .on_click(move |_, _, cx| {
                                let _ = me_v.update(cx, |this, cx| {
                                    this.modal = Some(Modal::PhotoLightbox {
                                        image: u_open.clone(),
                                        caption: None,
                                        track: None,
                                        moment_id: None,
                                        own_moment: false,
                                    });
                                    cx.notify();
                                });
                            })
                            .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(10.))))
                            .into_any_element(),
                    );
                }
                if !thumbs.is_empty() {
                    media_els.push(div().w_full().flex().flex_wrap().gap(px(8.)).children(thumbs).into_any_element());
                }
            }
            _ => {
                for (i, (pl, mine)) in shared_playlists.iter().enumerate() {
                    let pl_open = pl.clone();
                    let from = (!mine).then(|| friend.name.clone());
                    let me_o = cx.entity().downgrade();
                    media_els.push(
                        div()
                            .id(SharedString::from(format!("info-pl-{i}")))
                            .w_full()
                            .p(px(9.))
                            .rounded(px(12.))
                            .bg(ink.fill)
                            .flex()
                            .items_center()
                            .gap(px(10.))
                            .cursor_pointer()
                            .hover(|s| s.opacity(0.9))
                            .on_click(move |_, _, cx| {
                                let _ = me_o.update(cx, |this, cx| {
                                    this.modal = Some(Modal::SharedPlaylistView {
                                        playlist: pl_open.clone(),
                                        from: from.clone(),
                                    });
                                    cx.notify();
                                });
                            })
                            .child(icon("library", 18., chat_purple()))
                            .child(
                                div()
                                    .flex_1()
                                    .min_w_0()
                                    .flex()
                                    .flex_col()
                                    .child(div().truncate().text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).text_color(ink.text).child(pl.name.clone()))
                                    .child(div().text_size(px(11.)).text_color(ink.text2).child(crate::ui::brani(pl.tracks.len() as u64))),
                            )
                            .into_any_element(),
                    );
                }
            }
        }

        div()
            .size_full()
            .flex()
            .flex_col()
            .child(drawer_header(tr("Dettagli chat"), ink, move |_, _, cx| {
                let _ = me_close.update(cx, |this, cx| {
                    this.drawer = None;
                    cx.notify();
                });
            }))
            .child(
                div()
                    .id("info-drawer-scroll")
                    .flex_1()
                    .min_h_0()
                    .overflow_y_scroll()
                    .p(px(16.))
                    .flex()
                    .flex_col()
                    .gap(px(12.))
                    // Centered friend identity
                    .child(
                        div()
                            .w_full()
                            .flex()
                            .flex_col()
                            .items_center()
                            .gap(px(6.))
                            .child(render_avatar(&friend.name, avatar, chat_id, 82., has_ring, ink.surface))
                            .child(div().text_size(px(17.)).font_weight(FontWeight::BOLD).text_color(ink.text).child(friend.name.clone()))
                            .when_some(friend.username.clone(), |d, u| {
                                d.child(div().text_size(px(12.)).text_color(ink.text2).child(format!("@{u}")))
                            })
                            .child(
                                div()
                                    .mt(px(6.))
                                    .flex()
                                    .gap(px(10.))
                                    .child(
                                        div()
                                            .id("info-open-profile")
                                            .px(px(13.))
                                            .py(px(7.))
                                            .rounded(px(10.))
                                            .bg(ink.fill)
                                            .border_1()
                                            .border_color(ink.border)
                                            .flex()
                                            .items_center()
                                            .gap(px(6.))
                                            .text_size(px(12.))
                                            .font_weight(FontWeight::SEMIBOLD)
                                            .text_color(ink.text)
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.border))
                                            .on_click(move |_, _, cx| {
                                                let _ = me_prof.update(cx, |this, cx| {
                                                    this.open_profile(friend_uid.clone(), false, cx);
                                                });
                                            })
                                            .child(icon("user", 13.5, ink.text))
                                            .child(tr("Profilo")),
                                    )
                                    .child(
                                        div()
                                            .id("info-edit-nick")
                                            .px(px(13.))
                                            .py(px(7.))
                                            .rounded(px(10.))
                                            .bg(ink.fill)
                                            .border_1()
                                            .border_color(ink.border)
                                            .flex()
                                            .items_center()
                                            .gap(px(6.))
                                            .text_size(px(12.))
                                            .font_weight(FontWeight::SEMIBOLD)
                                            .text_color(ink.text)
                                            .cursor_pointer()
                                            .hover(|s| s.bg(ink.border))
                                            .on_click(move |_, window, cx| {
                                                let _ = me_nick_toggle.update(cx, |this, cx| {
                                                    this.editing_nick = !this.editing_nick;
                                                    if this.editing_nick {
                                                        this.info_nick_input.update(cx, |i, cx| {
                                                            i.set_value(friend_name_cur.clone(), window, cx);
                                                        });
                                                    }
                                                    cx.notify();
                                                });
                                            })
                                            .child(icon("edit", 13.5, ink.text))
                                            .child(tr("Soprannome")),
                                    ),
                            ),
                    )
                    // Inline nickname editor
                    .when(self.editing_nick, |d| {
                        d.child(
                            div()
                                .p(px(10.))
                                .rounded(px(12.))
                                .bg(ink.fill)
                                .border_1()
                                .border_color(ink.border)
                                .flex()
                                .items_center()
                                .gap(px(8.))
                                .child(div().flex_1().min_w_0().child(Input::new(&self.info_nick_input).appearance(false)))
                                .child(
                                    div()
                                        .id("save-nick-btn")
                                        .px(px(12.))
                                        .py(px(6.))
                                        .rounded(px(8.))
                                        .bg(chat_pink())
                                        .text_color(white())
                                        .text_size(px(12.))
                                        .font_weight(FontWeight::SEMIBOLD)
                                        .cursor_pointer()
                                        .on_click(move |_, _, cx| {
                                            let _ = me_nick_save.update(cx, |this, cx| {
                                                let val = this.info_nick_input.read(cx).value().trim().to_string();
                                                SocialModel::entity(cx).update(cx, |s, cx| {
                                                    s.set_nickname(cid_save.clone(), uid_save.clone(), val, cx);
                                                });
                                                this.editing_nick = false;
                                                cx.notify();
                                            });
                                        })
                                        .child(tr("Salva")),
                                ),
                        )
                    })
                    // Search inside conversation
                    .child(
                        div()
                            .px(px(11.))
                            .py(px(7.))
                            .rounded(px(12.))
                            .bg(ink.fill)
                            .flex()
                            .items_center()
                            .gap(px(8.))
                            .child(icon("search", 13.5, ink.text3))
                            .child(div().flex_1().min_w_0().text_size(px(12.5)).child(Input::new(&self.info_search_input).appearance(false))),
                    )
                    .when(!found_msgs.is_empty(), |d| {
                        d.child(
                            div()
                                .flex()
                                .flex_col()
                                .gap(px(4.))
                                .children(found_msgs.into_iter().map(|m| {
                                    div()
                                        .p(px(8.))
                                        .rounded(px(10.))
                                        .bg(ink.fill)
                                        .flex()
                                        .flex_col()
                                        .gap(px(2.))
                                        .child(
                                            div()
                                                .flex()
                                                .justify_between()
                                                .text_size(px(10.5))
                                                .text_color(ink.text3)
                                                .child(if m.from_me { tr("Tu").to_string() } else { friend.name.clone() })
                                                .child(fmt_clock(m.sent_at_ms)),
                                        )
                                        .child(
                                            div()
                                                .truncate()
                                                .text_size(px(12.))
                                                .text_color(ink.text)
                                                .child(if !m.text.is_empty() {
                                                    m.text
                                                } else if let Some(t) = m.track {
                                                    format!("♪ {}", t.title)
                                                } else if let Some(p) = m.playlist {
                                                    format!("▤ {}", p.name)
                                                } else {
                                                    String::new()
                                                }),
                                        )
                                })),
                        )
                    })
                    // Shared media tabs
                    .child(
                        div()
                            .border_b_1()
                            .border_color(ink.border)
                            .flex()
                            .child(tab_btn(0, tr("Brani")))
                            .child(tab_btn(1, tr("Foto")))
                            .child(tab_btn(2, tr("Playlist#plurale"))),
                    )
                    .child(
                        div()
                            .flex()
                            .flex_col()
                            .gap(px(6.))
                            .when(media_els.is_empty(), |d| {
                                d.child(
                                    div()
                                        .py(px(22.))
                                        .text_center()
                                        .text_size(px(12.))
                                        .text_color(ink.text3)
                                        .child(tr("Nessun elemento condiviso")),
                                )
                            })
                            .children(media_els),
                    ),
            )
            .into_any_element()
    }

    // ── 3. Chat Jam Drawer (Spotify Jam–style Liquid Glass sheet) ───────────

    fn render_jam_drawer(
        &mut self,
        chat_id: &str,
        threads: &[ChatThread],
        jam: &JamSession,
        now: i64,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let Some(thread) = threads.iter().find(|t| t.friend.chat_id == chat_id) else {
            return div().into_any_element();
        };
        let friend_name = thread.friend.name.clone();
        let in_this_jam = jam.chat_id() == Some(chat_id);
        let remote_preview = thread.jam.as_ref().filter(|j| j.is_live(now));
        let social = SocialModel::entity(cx);
        let (jam_track, jam_queue, jam_idx, nudge_ms) = {
            let s = social.read(cx);
            (s.jam_track.clone(), s.jam_queue.clone(), s.jam_index, s.jam_nudge_ms)
        };
        let shown_track = if in_this_jam {
            jam_track.or_else(|| self.player.read(cx).current().cloned())
        } else {
            remote_preview
                .and_then(|p| p.track.clone())
                .or_else(|| self.player.read(cx).current().cloned())
        };
        let art = shown_track
            .as_ref()
            .and_then(|t| t.cover_url.as_deref())
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let playing = self.player.read(cx).playing();
        let can_control = jam.is_host() || jam.allow_guest_control();

        let me_close = cx.entity().downgrade();
        let me_add = cx.entity().downgrade();
        let cid_start = chat_id.to_string();
        let fname_start = friend_name.clone();
        let (s1, s2, s3, s4, s5, s6, s7) = (
            social.clone(),
            social.clone(),
            social.clone(),
            social.clone(),
            social.clone(),
            social.clone(),
            social.clone(),
        );
        let player_c = self.player.clone();
        let player_prev = self.player.clone();
        let player_next = self.player.clone();

        let mut queue_rows: Vec<AnyElement> = Vec::new();
        for (i, trk) in jam_queue.iter().enumerate() {
            let is_cur = i == jam_idx;
            let q_art = trk
                .cover_url
                .as_deref()
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let t_play = trk.clone();
            let s_play = social.clone();
            queue_rows.push(
                div()
                    .id(SharedString::from(format!("jam-q-{i}")))
                    .px(px(8.))
                    .py(px(6.))
                    .rounded(px(11.))
                    .bg(if is_cur { chat_pink().opacity(0.16) } else { transparent_black() })
                    .flex()
                    .items_center()
                    .gap(px(9.))
                    .when(can_control, |d| {
                        d.cursor_pointer().hover(|s| s.bg(ink.fill)).on_click(move |_, _, cx| {
                            s_play.update(cx, |s, _| s.play_track_in_jam(t_play.clone()));
                        })
                    })
                    .child(
                        div()
                            .size(px(34.))
                            .flex_none()
                            .rounded(px(7.))
                            .overflow_hidden()
                            .bg(ink.fill)
                            .when_some(q_art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(7.)))),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .child(
                                div()
                                    .truncate()
                                    .text_size(px(12.5))
                                    .font_weight(if is_cur { FontWeight::BOLD } else { FontWeight::MEDIUM })
                                    .text_color(if is_cur { chat_pink() } else { ink.text })
                                    .child(trk.title.clone()),
                            )
                            .child(div().truncate().text_size(px(11.)).text_color(ink.text2).child(trk.artist.clone())),
                    )
                    .into_any_element(),
            );
        }

        div()
            .size_full()
            .flex()
            .flex_col()
            .child(drawer_header("Chat Jam", ink, move |_, _, cx| {
                let _ = me_close.update(cx, |this, cx| {
                    this.drawer = None;
                    cx.notify();
                });
            }))
            .child(
                div()
                    .id("jam-drawer-scroll")
                    .flex_1()
                    .min_h_0()
                    .overflow_y_scroll()
                    .p(px(16.))
                    .flex()
                    .flex_col()
                    .gap(px(14.))
                    // Gradient Jam Hero Card
                    .child(
                        div()
                            .p(px(16.))
                            .rounded(px(20.))
                            .bg(linear_gradient(
                                145.,
                                linear_color_stop(chat_purple().opacity(0.9), 0.),
                                linear_color_stop(chat_pink().opacity(0.92), 1.),
                            ))
                            .border_1()
                            .border_color(white().opacity(0.28))
                            .flex()
                            .flex_col()
                            .items_center()
                            .gap(px(10.))
                            .child(
                                div()
                                    .px(px(10.))
                                    .py(px(3.))
                                    .rounded_full()
                                    .bg(black().opacity(0.28))
                                    .flex()
                                    .items_center()
                                    .gap(px(6.))
                                    .child(div().size(px(7.)).rounded_full().bg(if in_this_jam { jam_green() } else { white().opacity(0.6) }))
                                    .child(
                                        div()
                                            .text_size(px(10.5))
                                            .font_weight(FontWeight::BOLD)
                                            .text_color(white())
                                            .child(if jam.is_host() && in_this_jam {
                                                trf("Jam con {0} · Host", &[&friend_name])
                                            } else if in_this_jam {
                                                trf("Jam con {0} · Ospite", &[&friend_name])
                                            } else {
                                                trf("Ascolta insieme a {0}", &[&friend_name])
                                            }),
                                    ),
                            )
                            .child(
                                div()
                                    .size(px(110.))
                                    .rounded(px(16.))
                                    .overflow_hidden()
                                    .bg(black().opacity(0.25))
                                    .flex()
                                    .items_center()
                                    .justify_center()
                                    .map(|d| {
                                        if let Some(a) = art {
                                            d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(16.)))
                                        } else {
                                            d.child(icon("headphones", 40., white()))
                                        }
                                    }),
                            )
                            .child(
                                div()
                                    .w_full()
                                    .flex()
                                    .flex_col()
                                    .items_center()
                                    .gap(px(2.))
                                    .child(
                                        div()
                                            .max_w_full()
                                            .truncate()
                                            .text_size(px(15.))
                                            .font_weight(FontWeight::BOLD)
                                            .text_color(white())
                                            .child(
                                                shown_track
                                                    .as_ref()
                                                    .map(|t| t.title.clone())
                                                    .unwrap_or_else(|| tr("In attesa di un brano…").to_string()),
                                            ),
                                    )
                                    .when_some(shown_track.as_ref().map(|t| t.artist.clone()), |d, a| {
                                        d.child(div().max_w_full().truncate().text_size(px(12.5)).text_color(white().opacity(0.84)).child(a))
                                    }),
                            )
                            // Transport buttons when active
                            .when(in_this_jam && can_control, |d| {
                                let is_host = jam.is_host();
                                d.child(
                                    div()
                                        .mt(px(4.))
                                        .flex()
                                        .items_center()
                                        .gap(px(14.))
                                        .child(
                                            div()
                                                .id("jam-prev")
                                                .size(px(36.))
                                                .rounded_full()
                                                .bg(white().opacity(0.18))
                                                .flex()
                                                .items_center()
                                                .justify_center()
                                                .cursor_pointer()
                                                .on_click(move |_, _, cx| {
                                                    if is_host {
                                                        player_prev.read(cx).command(CMD_PREVIOUS, 0);
                                                    } else {
                                                        s1.update(cx, |s, _| s.send_guest_command("previous", 0, None));
                                                    }
                                                })
                                                .child(icon("previous", 16., white())),
                                        )
                                        .child(
                                            div()
                                                .id("jam-playpause")
                                                .size(px(44.))
                                                .rounded_full()
                                                .bg(white())
                                                .flex()
                                                .items_center()
                                                .justify_center()
                                                .cursor_pointer()
                                                .on_click(move |_, _, cx| {
                                                    if is_host {
                                                        player_c.read(cx).command(CMD_TOGGLE, 0);
                                                    } else {
                                                        s2.update(cx, |s, _| {
                                                            s.send_guest_command(if playing { "pause" } else { "play" }, 0, None);
                                                        });
                                                    }
                                                })
                                                .child(icon(if playing { "pause" } else { "play" }, 18., rgb(0x141418).into())),
                                        )
                                        .child(
                                            div()
                                                .id("jam-next")
                                                .size(px(36.))
                                                .rounded_full()
                                                .bg(white().opacity(0.18))
                                                .flex()
                                                .items_center()
                                                .justify_center()
                                                .cursor_pointer()
                                                .on_click(move |_, _, cx| {
                                                    if is_host {
                                                        player_next.read(cx).command(CMD_NEXT, 0);
                                                    } else {
                                                        s3.update(cx, |s, _| s.send_guest_command("next", 0, None));
                                                    }
                                                })
                                                .child(icon("next", 16., white())),
                                        ),
                                )
                            }),
                    )
                    // Start / Join / Controls
                    .when(!in_this_jam, |d| {
                        let has_remote = remote_preview.is_some();
                        d.child(
                            div()
                                .id("jam-drawer-start")
                                .py(px(11.))
                                .rounded_full()
                                .bg(if has_remote { jam_green() } else { chat_pink() })
                                .text_color(if has_remote { black() } else { white() })
                                .text_size(px(13.5))
                                .font_weight(FontWeight::BOLD)
                                .text_center()
                                .cursor_pointer()
                                .hover(|s| s.opacity(0.92))
                                .on_click(move |_, _, cx| {
                                    if has_remote {
                                        s4.update(cx, |s, cx| s.join_jam(cid_start.clone(), fname_start.clone(), cx));
                                    } else {
                                        s4.update(cx, |s, cx| s.start_jam(cid_start.clone(), fname_start.clone(), true, cx));
                                    }
                                })
                                .child(if has_remote { tr("Unisciti alla Jam") } else { tr("Avvia Jam") }),
                        )
                    })
                    .when(in_this_jam && jam.is_host(), |d| {
                        let allow = jam.allow_guest_control();
                        d.child(
                            div()
                                .id("jam-drawer-ctrl")
                                .px(px(14.))
                                .py(px(10.))
                                .rounded(px(14.))
                                .bg(ink.fill)
                                .border_1()
                                .border_color(ink.border)
                                .flex()
                                .items_center()
                                .justify_between()
                                .cursor_pointer()
                                .on_click(move |_, _, cx| {
                                    s5.update(cx, |s, cx| s.set_allow_guest_control(!allow, cx));
                                })
                                .child(
                                    div()
                                        .text_size(px(12.5))
                                        .font_weight(FontWeight::MEDIUM)
                                        .text_color(ink.text)
                                        .child(if allow { tr("Controllo ospite: ON") } else { tr("Controllo ospite: OFF") }),
                                )
                                .child(
                                    div()
                                        .w(px(36.))
                                        .h(px(20.))
                                        .rounded_full()
                                        .p(px(2.))
                                        .bg(if allow { jam_green() } else { ink.border })
                                        .flex()
                                        .when(allow, |d| d.justify_end())
                                        .child(div().size(px(16.)).rounded_full().bg(white())),
                                ),
                        )
                    })
                    // Guest sync offset nudge (-500ms .. +500ms)
                    .when(in_this_jam && !jam.is_host(), |d| {
                        let (sn1, sn2, sn3) = (s6.clone(), s6.clone(), s6);
                        d.child(
                            div()
                                .p(px(12.))
                                .rounded(px(14.))
                                .bg(ink.fill)
                                .border_1()
                                .border_color(ink.border)
                                .flex()
                                .flex_col()
                                .gap(px(8.))
                                .child(
                                    div()
                                        .flex()
                                        .justify_between()
                                        .text_size(px(12.))
                                        .text_color(ink.text2)
                                        .child(tr("Sincronizzazione cuffie"))
                                        .child(format!("{nudge_ms:+} ms")),
                                )
                                .child(
                                    div()
                                        .flex()
                                        .gap(px(6.))
                                        .child(small_pill("nudge-m", "-50 ms", ink, move |_, _, cx| {
                                            sn1.update(cx, |s, cx| s.set_jam_nudge_ms(nudge_ms - 50, cx));
                                        }))
                                        .child(small_pill("nudge-0", "0 ms", ink, move |_, _, cx| {
                                            sn2.update(cx, |s, cx| s.set_jam_nudge_ms(0, cx));
                                        }))
                                        .child(small_pill("nudge-p", "+50 ms", ink, move |_, _, cx| {
                                            sn3.update(cx, |s, cx| s.set_jam_nudge_ms(nudge_ms + 50, cx));
                                        })),
                                ),
                        )
                    })
                    // Collaborative Queue + Add track
                    .when(in_this_jam, |d| {
                        d.child(
                            div()
                                .flex()
                                .items_center()
                                .justify_between()
                                .child(
                                    div()
                                        .text_size(px(12.5))
                                        .font_weight(FontWeight::BOLD)
                                        .text_color(ink.text2)
                                        .child(tr("Coda Jam")),
                                )
                                .when(can_control, |d| {
                                    d.child(
                                        div()
                                            .id("jam-add-track")
                                            .px(px(10.))
                                            .py(px(5.))
                                            .rounded_full()
                                            .bg(chat_pink().opacity(0.18))
                                            .text_size(px(11.5))
                                            .font_weight(FontWeight::SEMIBOLD)
                                            .text_color(chat_pink())
                                            .cursor_pointer()
                                            .on_click(move |_, window, cx| {
                                                let _ = me_add.update(cx, |this, cx| {
                                                    this.open_song_picker(SongPickTarget::JamAdd, window, cx);
                                                });
                                            })
                                            .child(format!("+ {}", tr("Aggiungi brano"))),
                                    )
                                }),
                        )
                        .child(div().flex().flex_col().gap(px(3.)).children(queue_rows))
                        .child(
                            div()
                                .id("jam-drawer-leave")
                                .mt(px(4.))
                                .py(px(9.))
                                .rounded_full()
                                .bg(rgb(0xe5484d))
                                .text_color(white())
                                .text_size(px(12.5))
                                .font_weight(FontWeight::BOLD)
                                .text_center()
                                .cursor_pointer()
                                .on_click(move |_, _, cx| {
                                    s7.update(cx, |s, cx| s.leave_jam(cx));
                                })
                                .child(tr("Esci dalla Jam")),
                        )
                    }),
            )
            .into_any_element()
    }

    // ── Modals Overlay ──────────────────────────────────────────────────────

    pub(crate) fn render_modal(
        &mut self,
        my_uid: &str,
        threads: &[ChatThread],
        now: i64,
        ink: Ink,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Option<AnyElement> {
        let modal = self.modal.clone()?;
        // Each kind of dialog comes in on its own (one following another comes in again).
        let kind = match &modal {
            Modal::EditProfile { .. } => 0u64,
            Modal::MyNote { .. } => 1,
            Modal::FriendNote { .. } => 2,
            Modal::SongPicker { .. } => 3,
            Modal::PlaylistPicker => 4,
            Modal::SharedPlaylistView { .. } => 5,
            Modal::PhotoLightbox { .. } => 6,
            Modal::NewMoment { .. } => 7,
        };
        // Between the search and the player bar, which stay on top.
        let room = f32::from(window.viewport_size().height) - TOP_ROOM - BAR_ROOM;
        let content = match modal {
            Modal::EditProfile { photo_change, preview_photo } => {
                self.modal_edit_profile(photo_change, preview_photo, ink, cx)
            }
            Modal::MyNote { track, tags } => self.modal_my_note(track, tags, threads, ink, window, cx),
            Modal::FriendNote { chat_id } => self.modal_friend_note(my_uid, &chat_id, threads, now, ink, cx),
            Modal::SongPicker { target } => self.modal_song_picker(target, ink, cx),
            Modal::PlaylistPicker => self.modal_playlist_picker(ink, cx),
            Modal::SharedPlaylistView { playlist, from } => {
                self.modal_shared_playlist(playlist, from, ink, cx)
            }
            Modal::PhotoLightbox { image, caption, track, moment_id, own_moment } => {
                self.modal_photo_lightbox(room, image, caption, track, moment_id, own_moment, ink, cx)
            }
            Modal::NewMoment { image, include_track } => {
                self.modal_new_moment(image, include_track, ink, cx)
            }
        };

        let me_bg = cx.entity().downgrade();
        Some(
            crate::motion::scrim_in(div()
                .id("chat-modal-backdrop")
                .absolute()
                .inset_0()
                .bg(black().opacity(0.62))
                .flex()
                .items_center()
                .justify_center()
                .px(px(24.))
                .pt(px(TOP_ROOM))
                .pb(px(BAR_ROOM))
                .on_click(move |_, _, cx| {
                    let _ = me_bg.update(cx, |this, cx| this.close_modal(cx));
                })
                .child(crate::motion::card_in(
                    div()
                        .id("chat-modal-card")
                        .max_w_full()
                        // A small window does not show a tall one whole: it scrolls (its buttons
                        // were out of the window).
                        .when(room < TALLEST, |d| d.max_h(px(room)).overflow_y_scroll())
                        .occlude()
                        .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                        .on_click(|_, _, cx| cx.stop_propagation())
                        .child(content),
                    ("chat-modal-card-in", kind),
                )), ("chat-modal-in", kind))
                .into_any_element(),
        )
    }

    fn modal_edit_profile(
        &mut self,
        photo_change: PhotoChange,
        preview_photo: Option<String>,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let social = SocialModel::entity(cx);
        let (busy, privacy, my_uid, cur_artists) = {
            let s = social.read(cx);
            (
                s.busy_profile,
                s.privacy.clone(),
                s.user.as_ref().map(|u| u.uid.clone()).unwrap_or_default(),
                s.my_profile.as_ref().map(|p| p.artists.clone()).unwrap_or_default(),
            )
        };
        let av = preview_photo
            .as_deref()
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let cur_name = self.edit_name_input.read(cx).value().to_string();

        let me_close = cx.entity().downgrade();
        let me_pick = cx.entity().downgrade();
        let me_rem = cx.entity().downgrade();
        let me_save = cx.entity().downgrade();
        let pc_save = photo_change;

        let privacy_row = |id: &'static str, title: &'static str, on: bool, toggle: Box<dyn Fn(&mut App)>| {
            div()
                .id(id)
                .px(px(12.))
                .py(px(9.))
                .rounded(px(12.))
                .bg(ink.fill)
                .flex()
                .items_center()
                .justify_between()
                .cursor_pointer()
                .on_click(move |_, _, cx| toggle(cx))
                .child(div().text_size(px(12.5)).text_color(ink.text).child(title))
                .child(
                    div()
                        .w(px(34.))
                        .h(px(19.))
                        .rounded_full()
                        .p(px(2.))
                        .bg(if on { chat_pink() } else { ink.border })
                        .flex()
                        .when(on, |d| d.justify_end())
                        .child(div().size(px(15.)).rounded_full().bg(white())),
                )
        };

        let (p1, p2, p3) = (privacy.clone(), privacy.clone(), privacy.clone());
        let (s1, s2, s3) = (social.clone(), social.clone(), social.clone());

        modal_shell(tr("Modifica profilo"), 440., ink, move |_, _, cx| {
            let _ = me_close.update(cx, |this, cx| {
                this.modal = None;
                cx.notify();
            });
        })
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(14.))
                .child(render_avatar(&cur_name, av, &my_uid, 68., false, ink.sheet))
                .child(
                    div()
                        .flex()
                        .gap(px(8.))
                        .child(small_pill("ep-pick-photo", tr("Cambia foto"), ink, move |_, _, cx| {
                            let _ = me_pick.update(cx, |this, cx| this.pick_profile_photo(cx));
                        }))
                        .child(small_pill("ep-rem-photo", tr("Rimuovi"), ink, move |_, _, cx| {
                            let _ = me_rem.update(cx, |this, cx| {
                                this.modal = Some(Modal::EditProfile {
                                    photo_change: PhotoChange::Remove,
                                    preview_photo: None,
                                });
                                cx.notify();
                            });
                        })),
                ),
        )
        .child(field_box(tr("Nome"), &self.edit_name_input, ink))
        .child(field_box(tr("Username (@)"), &self.edit_user_input, ink))
        .child(field_box(tr("Bio"), &self.edit_bio_input, ink))
        .child(
            div()
                .pt(px(4.))
                .flex()
                .flex_col()
                .gap(px(6.))
                .child(div().text_size(px(11.5)).font_weight(FontWeight::BOLD).text_color(ink.text2).child(tr("Privacy")))
                .child(privacy_row(
                    "priv-listen",
                    tr("Mostra cosa ascolto agli amici"),
                    privacy.share_listening,
                    Box::new(move |cx| {
                        let mut next = p1.clone();
                        next.share_listening = !next.share_listening;
                        s1.update(cx, |s, cx| s.set_privacy(next, cx));
                    }),
                ))
                .child(privacy_row(
                    "priv-pres",
                    tr("Mostra stato online"),
                    privacy.share_presence,
                    Box::new(move |cx| {
                        let mut next = p2.clone();
                        next.share_presence = !next.share_presence;
                        s2.update(cx, |s, cx| s.set_privacy(next, cx));
                    }),
                ))
                .child(privacy_row(
                    "priv-friends",
                    tr("Mostra lista amici"),
                    privacy.share_friends,
                    Box::new(move |cx| {
                        let mut next = p3.clone();
                        next.share_friends = !next.share_friends;
                        s3.update(cx, |s, cx| s.set_privacy(next, cx));
                    }),
                )),
        )
        .child(
            div()
                .id("ep-save")
                .mt(px(4.))
                .py(px(10.))
                .rounded_full()
                .bg(linear_gradient(
                    135.,
                    linear_color_stop(chat_purple(), 0.),
                    linear_color_stop(chat_pink(), 1.),
                ))
                .text_color(white())
                .text_size(px(13.))
                .font_weight(FontWeight::BOLD)
                .text_center()
                .when(busy, |d| d.opacity(0.5))
                .when(!busy, |d| {
                    d.cursor_pointer().on_click(move |_, _, cx| {
                        let _ = me_save.update(cx, |this, cx| {
                            let n = this.edit_name_input.read(cx).value().to_string();
                            let u = this.edit_user_input.read(cx).value().to_string();
                            let b = this.edit_bio_input.read(cx).value().to_string();
                            SocialModel::entity(cx).update(cx, |s, cx| {
                                s.save_profile(n, u, b, cur_artists.clone(), pc_save.clone(), cx);
                            });
                            this.modal = None;
                            cx.notify();
                        });
                    })
                })
                .child(tr("Salva modifiche")),
        )
        .into_any_element()
    }

    fn modal_my_note(
        &mut self,
        track: Option<TrackRef>,
        tags: Vec<NoteTag>,
        threads: &[ChatThread],
        ink: Ink,
        _window: &mut Window,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let has_existing = SocialModel::entity(cx).read(cx).my_note.is_some();
        let len = self.note_input.read(cx).value().chars().count();
        let me_close = cx.entity().downgrade();
        let me_pick_song = cx.entity().downgrade();
        let me_clear_song = cx.entity().downgrade();
        let me_post = cx.entity().downgrade();
        let me_del = cx.entity().downgrade();
        let track_post = track.clone();
        let tags_post = tags.clone();
        let tags_clear = tags.clone();
        let draft = (track.clone(), tags.clone());

        modal_shell(tr("La tua nota (24 ore)"), 430., ink, move |_, _, cx| {
            let _ = me_close.update(cx, |this, cx| {
                this.modal = None;
                cx.notify();
            });
        })
        .child(
            div()
                .flex()
                .flex_col()
                .gap(px(4.))
                .child(
                    div()
                        .px(px(12.))
                        .py(px(9.))
                        .rounded(px(12.))
                        .bg(ink.fill)
                        .border_1()
                        .border_color(ink.border)
                        .child(Input::new(&self.note_input).appearance(false)),
                )
                .child(
                    div()
                        .flex()
                        .justify_end()
                        .text_size(px(11.))
                        .text_color(if len > 60 { rgb(0xf87171).into() } else { ink.text3 })
                        .child(format!("{len}/60")),
                ),
        )
        // Quick mood emoji chips
        .child(
            div()
                .flex()
                .flex_wrap()
                .gap(px(6.))
                .children(NOTE_MOODS.iter().enumerate().map(|(i, em)| {
                    let me_e = cx.entity().downgrade();
                    let em_s = *em;
                    div()
                        .id(SharedString::from(format!("nmood-{i}")))
                        .size(px(34.))
                        .rounded_full()
                        .bg(ink.fill)
                        .flex()
                        .items_center()
                        .justify_center()
                        .text_size(px(16.))
                        .cursor_pointer()
                        .hover(|s| s.bg(chat_pink().opacity(0.24)))
                        .on_click(move |_, window, cx| {
                            let _ = me_e.update(cx, |this, cx| {
                                let cur = this.note_input.read(cx).value().to_string();
                                let next = if cur.is_empty() { em_s.to_string() } else { format!("{cur} {em_s}") };
                                this.note_input.update(cx, |inp, cx| inp.set_value(next, window, cx));
                                cx.notify();
                            });
                        })
                        .child(em_s)
                })),
        )
        // Attached song
        .child(
            div()
                .p(px(10.))
                .rounded(px(12.))
                .bg(ink.fill)
                .border_1()
                .border_color(ink.border)
                .flex()
                .items_center()
                .gap(px(9.))
                .child(icon("music", 16., chat_pink()))
                .child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .truncate()
                        .text_size(px(12.5))
                        .text_color(if track.is_some() { ink.text } else { ink.text3 })
                        .child(
                            track
                                .as_ref()
                                .map(|t| format!("{} · {}", t.title, t.artist))
                                .unwrap_or_else(|| tr("Nessun brano allegato").to_string()),
                        ),
                )
                .child(div().flex_none().child(small_pill("note-pick-trk", tr("Scegli"), ink, move |_, window, cx| {
                    let _ = me_pick_song.update(cx, |this, cx| {
                        this.note_draft = draft.clone();
                        this.open_song_picker(SongPickTarget::NoteTrack, window, cx);
                    });
                })))
                .when(track.is_some(), |d| {
                    d.child(
                        div()
                            .id("note-clr-trk")
                            .cursor_pointer()
                            .on_click(move |_, _, cx| {
                                let _ = me_clear_song.update(cx, |this, cx| {
                                    this.modal = Some(Modal::MyNote {
                                        track: None,
                                        tags: tags_clear.clone(),
                                    });
                                    cx.notify();
                                });
                            })
                            .child(icon("close", 14., ink.text2)),
                    )
                }),
        )
        // Tag friends chips
        .when(!threads.is_empty(), |d| {
            let track_tag = track.clone();
            d.child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(6.))
                    .child(div().text_size(px(11.5)).text_color(ink.text2).child(tr("Tagga amici (@)")))
                    .child(
                        div()
                            .flex()
                            .flex_wrap()
                            .gap(px(6.))
                            .children(threads.iter().take(12).map(|t| {
                                let uid = t.friend.uid.clone();
                                let fname = t.friend.name.clone();
                                let tagged = tags.iter().any(|x| x.uid == uid);
                                let mut next_tags = tags.clone();
                                if tagged {
                                    next_tags.retain(|x| x.uid != uid);
                                } else if next_tags.len() < 5 {
                                    next_tags.push(NoteTag { uid: uid.clone(), name: fname.clone() });
                                }
                                let trk_c = track_tag.clone();
                                let me_t = cx.entity().downgrade();
                                div()
                                    .id(SharedString::from(format!("ntag-{uid}")))
                                    .px(px(10.))
                                    .py(px(5.))
                                    .rounded_full()
                                    .bg(if tagged { chat_pink().opacity(0.24) } else { ink.fill })
                                    .border_1()
                                    .border_color(if tagged { chat_pink() } else { ink.border })
                                    .text_size(px(11.5))
                                    .text_color(if tagged { chat_pink() } else { ink.text2 })
                                    .cursor_pointer()
                                    .on_click(move |_, _, cx| {
                                        let _ = me_t.update(cx, |this, cx| {
                                            this.modal = Some(Modal::MyNote {
                                                track: trk_c.clone(),
                                                tags: next_tags.clone(),
                                            });
                                            cx.notify();
                                        });
                                    })
                                    .child(format!("@{fname}"))
                            })),
                    ),
            )
        })
        // Publish + optional Delete
        .child(
            div()
                .mt(px(4.))
                .flex()
                .gap(px(8.))
                .when(has_existing, |d| {
                    d.child(
                        div()
                            .id("note-delete-btn")
                            .px(px(16.))
                            .py(px(10.))
                            .rounded_full()
                            .bg(ink.fill)
                            .text_size(px(12.5))
                            .font_weight(FontWeight::SEMIBOLD)
                            .text_color(rgb(0xf87171))
                            .cursor_pointer()
                            .on_click(move |_, _, cx| {
                                SocialModel::entity(cx).update(cx, |s, cx| s.delete_note(cx));
                                let _ = me_del.update(cx, |this, cx| {
                                    this.modal = None;
                                    cx.notify();
                                });
                            })
                            .child(tr("Rimuovi")),
                    )
                })
                .child(
                    div()
                        .id("note-publish-btn")
                        .flex_1()
                        .py(px(10.))
                        .rounded_full()
                        .bg(linear_gradient(
                            135.,
                            linear_color_stop(chat_purple(), 0.),
                            linear_color_stop(chat_pink(), 1.),
                        ))
                        .text_color(white())
                        .text_size(px(13.))
                        .font_weight(FontWeight::BOLD)
                        .text_center()
                        .cursor_pointer()
                        .on_click(move |_, _, cx| {
                            let _ = me_post.update(cx, |this, cx| {
                                let txt = this.note_input.read(cx).value().to_string();
                                SocialModel::entity(cx).update(cx, |s, cx| {
                                    s.post_note(txt, track_post.clone(), tags_post.clone(), cx);
                                });
                                this.modal = None;
                                cx.notify();
                            });
                        })
                        .child(tr("Pubblica nota")),
                ),
        )
        .into_any_element()
    }

    fn modal_friend_note(
        &mut self,
        _my_uid: &str,
        chat_id: &str,
        threads: &[ChatThread],
        now: i64,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let Some(t) = threads.iter().find(|t| t.friend.chat_id == chat_id) else {
            return div().into_any_element();
        };
        let av = t
            .friend
            .photo_url
            .as_deref()
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let summary = note_summary(t, now).unwrap_or_default();
        let trk = note_track(t, now).cloned();
        let trk_art = trk
            .as_ref()
            .and_then(|tr| tr.cover_url.as_deref())
            .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let ago = fmt_ago(note_at(t, now), now);
        let me_close = cx.entity().downgrade();
        let me_play = cx.entity().downgrade();
        let me_reply = cx.entity().downgrade();
        let cid_s = chat_id.to_string();

        modal_shell(
            &format!("{} · {}", t.friend.name, ago),
            420.,
            ink,
            move |_, _, cx| {
                let _ = me_close.update(cx, |this, cx| {
                    this.modal = None;
                    cx.notify();
                });
            },
        )
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(12.))
                .child(render_avatar(&t.friend.name, av, chat_id, 54., true, ink.sheet))
                .child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .p(px(12.))
                        .rounded(px(16.))
                        .bg(ink.fill)
                        .border_1()
                        .border_color(ink.border)
                        .text_size(px(14.))
                        .text_color(ink.text)
                        .child(summary),
                ),
        )
        .when_some(trk, |d, tr| {
            let tr_play = tr.clone();
            d.child(
                div()
                    .id("fnote-play-track")
                    .p(px(10.))
                    .rounded(px(14.))
                    .bg(chat_pink().opacity(0.14))
                    .border_1()
                    .border_color(chat_pink().opacity(0.35))
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .cursor_pointer()
                    .on_click(move |_, _, cx| {
                        let _ = me_play.update(cx, |this, _| this.play_track(tr_play.clone()));
                    })
                    .child(
                        div()
                            .size(px(42.))
                            .rounded(px(9.))
                            .overflow_hidden()
                            .bg(ink.fill)
                            .when_some(trk_art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(9.)))),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .child(div().truncate().text_size(px(13.)).font_weight(FontWeight::BOLD).text_color(ink.text).child(tr.title.clone()))
                            .child(div().truncate().text_size(px(11.5)).text_color(ink.text2).child(tr.artist.clone())),
                    )
                    .child(icon("play", 16., chat_pink())),
            )
        })
        // Quick emoji reactions that reply straight into chat
        .child(
            div()
                .flex()
                .justify_around()
                .children(NOTE_QUICK_REPLIES.iter().enumerate().map(|(i, em)| {
                    let me_q = cx.entity().downgrade();
                    let cid = cid_s.clone();
                    let em_s = (*em).to_string();
                    div()
                        .id(SharedString::from(format!("fnote-qr-{i}")))
                        .size(px(40.))
                        .rounded_full()
                        .bg(ink.fill)
                        .flex()
                        .items_center()
                        .justify_center()
                        .text_size(px(19.))
                        .cursor_pointer()
                        .hover(|s| s.bg(chat_pink().opacity(0.24)))
                        .on_click(move |_, window, cx| {
                            let _ = me_q.update(cx, |this, cx| {
                                this.reply_to_friend_note(cid.clone(), em_s.clone(), window, cx);
                            });
                        })
                        .child(*em)
                })),
        )
        // Text reply box
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .child(
                    div()
                        .flex_1()
                        .px(px(12.))
                        .py(px(8.))
                        .rounded_full()
                        .bg(ink.fill)
                        .border_1()
                        .border_color(ink.border)
                        .child(Input::new(&self.note_reply_input).appearance(false)),
                )
                .child(
                    div()
                        .id("fnote-send-reply")
                        .size(px(36.))
                        .rounded_full()
                        .bg(chat_pink())
                        .flex()
                        .items_center()
                        .justify_center()
                        .cursor_pointer()
                        .on_click(move |_, window, cx| {
                            let _ = me_reply.update(cx, |this, cx| {
                                let txt = this.note_reply_input.read(cx).value().trim().to_string();
                                if !txt.is_empty() {
                                    this.reply_to_friend_note(cid_s.clone(), txt, window, cx);
                                }
                            });
                        })
                        .child(icon("plane", 14., white())),
                ),
        )
        .into_any_element()
    }

    fn modal_song_picker(
        &mut self,
        target: SongPickTarget,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let cur = self.player.read(cx).current().cloned();
        let results = self.song_results.clone();
        let searching = self.song_searching;
        let me_close = cx.entity().downgrade();
        let me_search = cx.entity().downgrade();

        let title = match target {
            SongPickTarget::ChatAttach => tr("Condividi un brano"),
            SongPickTarget::JamAdd => tr("Aggiungi brano alla Jam"),
            SongPickTarget::NoteTrack => tr("Brano per la nota"),
        };

        let mut rows: Vec<AnyElement> = Vec::new();
        let mut push_track = |this: &mut Self, id_key: String, badge: Option<&'static str>, trk: TrackRef, cx: &mut Context<Self>| {
            let art = trk
                .cover_url
                .as_deref()
                .and_then(|u| this.covers.update(cx, |c, cx| c.get(u, cx)));
            let me_pick = cx.entity().downgrade();
            let t_pick = trk.clone();
            rows.push(
                div()
                    .id(SharedString::from(id_key))
                    .p(px(8.))
                    .rounded(px(12.))
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .cursor_pointer()
                    .hover(|s| s.bg(ink.fill))
                    .on_click(move |_, _, cx| {
                        let _ = me_pick.update(cx, |this, cx| {
                            match target {
                                SongPickTarget::ChatAttach => {
                                    this.attach_track = Some(t_pick.clone());
                                    this.modal = None;
                                }
                                SongPickTarget::JamAdd => {
                                    SocialModel::entity(cx).update(cx, |s, cx| {
                                        s.add_track_to_jam(t_pick.clone(), false, cx);
                                    });
                                    this.modal = None;
                                }
                                SongPickTarget::NoteTrack => {
                                    let (_, tags) = std::mem::take(&mut this.note_draft);
                                    this.modal = Some(Modal::MyNote { track: Some(t_pick.clone()), tags });
                                }
                            }
                            cx.notify();
                        });
                    })
                    .child(
                        div()
                            .size(px(40.))
                            .flex_none()
                            .rounded(px(8.))
                            .overflow_hidden()
                            .bg(ink.fill)
                            .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(8.)))),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .child(div().truncate().text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).text_color(ink.text).child(trk.title))
                            .child(div().truncate().text_size(px(11.5)).text_color(ink.text2).child(trk.artist)),
                    )
                    .when_some(badge, |d, b| {
                        d.child(
                            div()
                                .px(px(8.))
                                .py(px(3.))
                                .rounded_full()
                                .bg(chat_pink().opacity(0.2))
                                .text_size(px(10.))
                                .font_weight(FontWeight::BOLD)
                                .text_color(chat_pink())
                                .child(b),
                        )
                    })
                    .into_any_element(),
            );
        };

        if let Some(c) = cur {
            push_track(self, "sp-cur".into(), Some(tr("In riproduzione")), c, cx);
        }
        for (i, t) in results.into_iter().enumerate() {
            push_track(self, format!("sp-r-{i}"), None, t, cx);
        }

        modal_shell(title, 460., ink, move |_, _, cx| {
            let _ = me_close.update(cx, |this, cx| this.close_modal(cx));
        })
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .child(
                    div()
                        .flex_1()
                        .px(px(12.))
                        .py(px(8.))
                        .rounded_full()
                        .bg(ink.fill)
                        .border_1()
                        .border_color(ink.border)
                        .child(Input::new(&self.song_search_input).appearance(false)),
                )
                // As wide as its word: the room is for what is typed.
                .child(div().flex_none().child(small_pill("sp-go", tr("Cerca"), ink, move |_, _, cx| {
                    let _ = me_search.update(cx, |this, cx| {
                        let q = this.song_search_input.read(cx).value().trim().to_string();
                        if !q.is_empty() {
                            this.run_song_search(q, cx);
                        }
                    });
                }))),
        )
        .child(
            div()
                .id("sp-scroll")
                .h(px(340.))
                .overflow_y_scroll()
                .flex()
                .flex_col()
                .gap(px(3.))
                .when(searching, |d| {
                    d.child(div().py(px(24.)).text_center().text_size(px(12.5)).text_color(ink.text2).child(tr("Ricerca in corso…")))
                })
                .when_some(self.song_none.clone().filter(|_| !searching), |d, none| {
                    d.child(div().py(px(24.)).text_center().text_size(px(12.5)).text_color(ink.text2).child(none))
                })
                .children(rows),
        )
        .into_any_element()
    }

    fn modal_playlist_picker(&mut self, ink: Ink, cx: &mut Context<Self>) -> AnyElement {
        let playlists = self.library.read(cx).playlists.clone();
        let me_close = cx.entity().downgrade();
        let mut rows: Vec<AnyElement> = Vec::new();
        for p in playlists {
            let art = p
                .cover_url
                .as_deref()
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let pid = p.id.clone();
            let pname = p.name.clone();
            let pcover = p.cover_url.clone();
            let pcount = p.count;
            let me_pick = cx.entity().downgrade();
            rows.push(
                div()
                    .id(SharedString::from(format!("plp-{pid}")))
                    .p(px(9.))
                    .rounded(px(12.))
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .cursor_pointer()
                    .hover(|s| s.bg(ink.fill))
                    .on_click(move |_, _, cx| {
                        let _ = me_pick.update(cx, |this, cx| {
                            if let Some(raw) = this.library.read(cx).raw_playlist(&pid) {
                                let tracks: Vec<TrackRef> = raw
                                    .get("tracks")
                                    .and_then(|t| t.as_array())
                                    .map(|arr| arr.iter().filter_map(json_to_track_ref).take(200).collect())
                                    .unwrap_or_default();
                                this.attach_playlist = Some(SharedPlaylist {
                                    name: pname.clone(),
                                    cover: pcover.clone(),
                                    tracks,
                                });
                                this.modal = None;
                                cx.notify();
                            }
                        });
                    })
                    .child(
                        div()
                            .size(px(42.))
                            .flex_none()
                            .rounded(px(9.))
                            .overflow_hidden()
                            .bg(chat_purple().opacity(0.2))
                            .flex()
                            .items_center()
                            .justify_center()
                            .map(|d| {
                                if let Some(a) = art {
                                    d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(9.)))
                                } else {
                                    d.child(icon("library", 18., chat_purple()))
                                }
                            }),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .child(div().truncate().text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).text_color(ink.text).child(p.name.clone()))
                            .child(div().text_size(px(11.5)).text_color(ink.text2).child(crate::ui::brani(pcount as u64))),
                    )
                    .into_any_element(),
            );
        }

        modal_shell(tr("Condividi una playlist"), 440., ink, move |_, _, cx| {
            let _ = me_close.update(cx, |this, cx| {
                this.modal = None;
                cx.notify();
            });
        })
        .child(
            div()
                .id("plp-scroll")
                .h(px(320.))
                .overflow_y_scroll()
                .flex()
                .flex_col()
                .gap(px(4.))
                .when(rows.is_empty(), |d| {
                    d.child(div().py(px(30.)).text_center().text_size(px(13.)).text_color(ink.text3).child(tr("Nessuna playlist locale nella libreria")))
                })
                .children(rows),
        )
        .into_any_element()
    }

    fn modal_shared_playlist(
        &mut self,
        pl: SharedPlaylist,
        from: Option<String>,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let me_close = cx.entity().downgrade();
        let me_play = cx.entity().downgrade();
        let me_save = cx.entity().downgrade();
        let tracks_all = pl.tracks.clone();
        let pl_save = pl.clone();

        let mut rows: Vec<AnyElement> = Vec::new();
        for (i, t) in pl.tracks.iter().enumerate() {
            let art = t
                .cover_url
                .as_deref()
                .and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
            let tracks_i = pl.tracks.clone();
            let me_pi = cx.entity().downgrade();
            rows.push(
                div()
                    .id(SharedString::from(format!("spl-trk-{i}")))
                    .p(px(7.))
                    .rounded(px(10.))
                    .flex()
                    .items_center()
                    .gap(px(9.))
                    .cursor_pointer()
                    .hover(|s| s.bg(ink.fill))
                    .on_click(move |_, _, cx| {
                        let _ = me_pi.update(cx, |this, _| this.play_tracks(tracks_i.clone(), i));
                    })
                    .child(
                        div()
                            .size(px(36.))
                            .flex_none()
                            .rounded(px(7.))
                            .overflow_hidden()
                            .bg(ink.fill)
                            .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(7.)))),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .child(div().truncate().text_size(px(12.5)).font_weight(FontWeight::MEDIUM).text_color(ink.text).child(t.title.clone()))
                            .child(div().truncate().text_size(px(11.)).text_color(ink.text2).child(t.artist.clone())),
                    )
                    .when(t.duration_ms > 0, |d| {
                        d.child(div().text_size(px(11.)).text_color(ink.text3).child(fmt_duration(t.duration_ms)))
                    })
                    .into_any_element(),
            );
        }

        let subtitle = match from {
            Some(who) => trf("Condivisa da {0} · {1}", &[&who, &crate::ui::brani(pl.tracks.len() as u64)]),
            None => crate::ui::brani(pl.tracks.len() as u64),
        };

        modal_shell(&pl.name, 470., ink, move |_, _, cx| {
            let _ = me_close.update(cx, |this, cx| {
                this.modal = None;
                cx.notify();
            });
        })
        .child(div().text_size(px(12.)).text_color(ink.text2).child(subtitle))
        .child(
            div()
                .flex()
                .gap(px(8.))
                .child(
                    div()
                        .id("spl-play-all")
                        .flex_1()
                        .py(px(9.))
                        .rounded_full()
                        .bg(linear_gradient(
                            135.,
                            linear_color_stop(chat_purple(), 0.),
                            linear_color_stop(chat_pink(), 1.),
                        ))
                        .text_color(white())
                        .text_size(px(12.5))
                        .font_weight(FontWeight::BOLD)
                        .text_center()
                        .cursor_pointer()
                        .on_click(move |_, _, cx| {
                            let _ = me_play.update(cx, |this, _| this.play_tracks(tracks_all.clone(), 0));
                        })
                        .child(tr("Riproduci tutto")),
                )
                .child(
                    div()
                        .id("spl-save-lib")
                        .flex_1()
                        .py(px(9.))
                        .rounded_full()
                        .bg(ink.fill)
                        .border_1()
                        .border_color(ink.border)
                        .text_color(ink.text)
                        .text_size(px(12.5))
                        .font_weight(FontWeight::SEMIBOLD)
                        .text_center()
                        .cursor_pointer()
                        .hover(|s| s.bg(ink.border))
                        .on_click(move |_, _, cx| {
                            let _ = me_save.update(cx, |this, cx| {
                                this.save_shared_playlist(pl_save.clone(), cx);
                                this.modal = None;
                                cx.notify();
                            });
                        })
                        .child(tr("Salva nella libreria")),
                ),
        )
        .child(
            div()
                .id("spl-scroll")
                .h(px(300.))
                .overflow_y_scroll()
                .flex()
                .flex_col()
                .gap(px(3.))
                .children(rows),
        )
        .into_any_element()
    }

    #[allow(clippy::too_many_arguments)]
    fn modal_photo_lightbox(
        &mut self,
        room: f32,
        image_uri: String,
        caption: Option<String>,
        track: Option<TrackRef>,
        moment_id: Option<String>,
        own_moment: bool,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let art = self.covers.update(cx, |c, cx| c.get(&image_uri, cx));
        let me_close = cx.entity().downgrade();
        let me_play = cx.entity().downgrade();
        let me_del = cx.entity().downgrade();
        // The picture gives way to what is under it.
        let below = [caption.is_some(), track.is_some(), own_moment && moment_id.is_some()].iter().filter(|x| **x).count() as f32 * 48.;
        let picture = (room - 34. - below).clamp(160., 460.);

        div()
            .w(px(580.))
            .max_w_full()
            .p(px(16.))
            .rounded(px(22.))
            .bg(ink.sheet)
            .border_1()
            .border_color(ink.border)
            .flex()
            .flex_col()
            .gap(px(12.))
            .child(
                div()
                    .relative()
                    .w_full()
                    .h(px(picture))
                    .rounded(px(16.))
                    .overflow_hidden()
                    .bg(black().opacity(0.4))
                    .flex()
                    .items_center()
                    .justify_center()
                    .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Contain)))
                    .child(
                        div()
                            .id("lb-close")
                            .absolute()
                            .top(px(10.))
                            .right(px(10.))
                            .size(px(32.))
                            .rounded_full()
                            .bg(black().opacity(0.65))
                            .flex()
                            .items_center()
                            .justify_center()
                            .cursor_pointer()
                            .on_click(move |_, _, cx| {
                                let _ = me_close.update(cx, |this, cx| {
                                    this.modal = None;
                                    cx.notify();
                                });
                            })
                            .child(icon("close", 15., white())),
                    ),
            )
            .when_some(caption, |d, cap| {
                d.child(div().text_size(px(13.5)).text_color(ink.text).child(cap))
            })
            .when_some(track, |d, trk| {
                let trk_play = trk.clone();
                d.child(
                    div()
                        .id("lb-play-trk")
                        .px(px(12.))
                        .py(px(8.))
                        .rounded(px(12.))
                        .bg(chat_pink().opacity(0.16))
                        .flex()
                        .items_center()
                        .gap(px(8.))
                        .cursor_pointer()
                        .on_click(move |_, _, cx| {
                            let _ = me_play.update(cx, |this, _| this.play_track(trk_play.clone()));
                        })
                        .child(icon("music", 14., chat_pink()))
                        .child(div().flex_1().truncate().text_size(px(12.5)).text_color(ink.text).child(format!("{} · {}", trk.title, trk.artist)))
                        .child(icon("play", 13., chat_pink())),
                )
            })
            .when(own_moment && moment_id.is_some(), |d| {
                let mid = moment_id.unwrap();
                d.child(
                    div()
                        .id("lb-del-moment")
                        .py(px(8.))
                        .rounded_full()
                        .bg(rgb(0xe5484d).opacity(0.18))
                        .text_color(rgb(0xf87171))
                        .text_size(px(12.5))
                        .font_weight(FontWeight::SEMIBOLD)
                        .text_center()
                        .cursor_pointer()
                        .on_click(move |_, _, cx| {
                            SocialModel::entity(cx).update(cx, |s, cx| s.delete_moment(mid.clone(), cx));
                            let _ = me_del.update(cx, |this, cx| {
                                this.modal = None;
                                cx.notify();
                            });
                        })
                        .child(tr("Elimina momento")),
                )
            })
            .into_any_element()
    }

    fn modal_new_moment(
        &mut self,
        image_uri: String,
        include_track: bool,
        ink: Ink,
        cx: &mut Context<Self>,
    ) -> AnyElement {
        let art = self.covers.update(cx, |c, cx| c.get(&image_uri, cx));
        let cur_track = self.player.read(cx).current().cloned();
        let me_close = cx.entity().downgrade();
        let me_toggle = cx.entity().downgrade();
        let me_post = cx.entity().downgrade();
        let img_t = image_uri.clone();
        let img_p = image_uri;
        let trk_p = if include_track { cur_track.clone() } else { None };

        modal_shell(tr("Nuovo momento"), 420., ink, move |_, _, cx| {
            let _ = me_close.update(cx, |this, cx| {
                this.modal = None;
                cx.notify();
            });
        })
        .child(
            div()
                .w_full()
                .h(px(240.))
                .rounded(px(16.))
                .overflow_hidden()
                .bg(black().opacity(0.3))
                .when_some(art, |d, a| d.child(img(a).size_full().object_fit(ObjectFit::Cover).rounded(px(16.)))),
        )
        .child(field_box(tr("Didascalia"), &self.moment_caption_input, ink))
        .when_some(cur_track, |d, trk| {
            d.child(
                div()
                    .id("nm-toggle-trk")
                    .px(px(12.))
                    .py(px(8.))
                    .rounded(px(12.))
                    .bg(if include_track { chat_pink().opacity(0.16) } else { ink.fill })
                    .border_1()
                    .border_color(if include_track { chat_pink().opacity(0.45) } else { ink.border })
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .cursor_pointer()
                    .on_click(move |_, _, cx| {
                        let _ = me_toggle.update(cx, |this, cx| {
                            this.modal = Some(Modal::NewMoment {
                                image: img_t.clone(),
                                include_track: !include_track,
                            });
                            cx.notify();
                        });
                    })
                    .child(icon("music", 14., if include_track { chat_pink() } else { ink.text3 }))
                    .child(div().flex_1().truncate().text_size(px(12.)).text_color(ink.text).child(format!("{} · {}", trk.title, trk.artist))),
            )
        })
        .child(
            div()
                .id("nm-publish")
                .py(px(10.))
                .rounded_full()
                .bg(linear_gradient(
                    135.,
                    linear_color_stop(chat_purple(), 0.),
                    linear_color_stop(chat_pink(), 1.),
                ))
                .text_color(white())
                .text_size(px(13.))
                .font_weight(FontWeight::BOLD)
                .text_center()
                .cursor_pointer()
                .on_click(move |_, _, cx| {
                    let _ = me_post.update(cx, |this, cx| {
                        let cap = this.moment_caption_input.read(cx).value().to_string();
                        SocialModel::entity(cx).update(cx, |s, cx| {
                            s.post_moment(img_p.clone(), trk_p.clone(), cap, cx);
                        });
                        this.modal = None;
                        cx.notify();
                    });
                })
                .child(tr("Pubblica momento")),
        )
        .into_any_element()
    }
}

// ── Shared compact UI helpers ───────────────────────────────────────────────

fn drawer_header(
    title: &str,
    ink: Ink,
    on_close: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> Div {
    div()
        .px(px(16.))
        .py(px(13.))
        .border_b_1()
        .border_color(ink.border)
        .flex()
        .items_center()
        .justify_between()
        .child(div().truncate().text_size(px(15.)).font_weight(FontWeight::BOLD).text_color(ink.text).child(title.to_string()))
        .child(
            div()
                .id("drawer-close-btn")
                .flex_none()
                .size(px(28.))
                .rounded_full()
                .bg(ink.fill)
                .flex()
                .items_center()
                .justify_center()
                .cursor_pointer()
                .hover(|s| s.bg(ink.border))
                .on_click(on_close)
                .child(icon("close", 13., ink.text2)),
        )
}

fn modal_shell(
    title: &str,
    width: f32,
    ink: Ink,
    on_close: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> Div {
    div()
        .w(px(width))
        .max_w_full()
        .p(px(20.))
        .rounded(px(22.))
        .bg(ink.sheet)
        .border_1()
        .border_color(ink.border)
        .shadow(vec![BoxShadow {
            color: black().opacity(0.45),
            offset: point(px(0.), px(16.)),
            blur_radius: px(40.),
            spread_radius: px(0.),
            inset: false,
        }])
        .flex()
        .flex_col()
        .gap(px(12.))
        .child(
            div()
                .flex()
                .items_center()
                .justify_between()
                .child(div().truncate().text_size(px(16.)).font_weight(FontWeight::BOLD).text_color(ink.text).child(title.to_string()))
                .child(
                    div()
                        .id("modal-close-btn")
                        .flex_none()
                        .size(px(28.))
                        .rounded_full()
                        .bg(ink.fill)
                        .flex()
                        .items_center()
                        .justify_center()
                        .cursor_pointer()
                        .hover(|s| s.bg(ink.border))
                        .on_click(on_close)
                        .child(icon("close", 13., ink.text2)),
                ),
        )
}

fn field_box(label: &str, state: &Entity<gpui_kit::component::input::InputState>, ink: Ink) -> Div {
    div()
        .flex()
        .flex_col()
        .gap(px(4.))
        .child(div().text_size(px(11.5)).font_weight(FontWeight::MEDIUM).text_color(ink.text2).child(label.to_string()))
        .child(
            div()
                .px(px(11.))
                .py(px(7.))
                .rounded(px(11.))
                .bg(ink.fill)
                .border_1()
                .border_color(ink.border)
                .child(Input::new(state).appearance(false)),
        )
}

/// A small button that shares its row's width with the ones beside it (alone beside a text, in a
/// `flex_none` box: as wide as its word).
fn small_pill(
    id: &'static str,
    label: &str,
    ink: Ink,
    on_click: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> Stateful<Div> {
    div()
        .id(id)
        .flex_1()
        .px(px(11.))
        .py(px(6.))
        .rounded_full()
        .bg(ink.fill)
        .border_1()
        .border_color(ink.border)
        .text_center()
        .text_size(px(11.5))
        .font_weight(FontWeight::SEMIBOLD)
        .text_color(ink.text)
        .cursor_pointer()
        .hover(|s| s.bg(ink.border))
        .on_click(on_click)
        .child(label.to_string())
}

fn json_to_track_ref(v: &serde_json::Value) -> Option<TrackRef> {
    let id = v.get("id")?.as_str()?.to_string();
    let title = v.get("title")?.as_str()?.to_string();
    let artist = v.get("artist").and_then(|x| x.as_str()).unwrap_or_default().to_string();
    let album = v.get("album").and_then(|x| x.as_str()).map(str::to_string);
    let duration_ms = v.get("durationMs").and_then(|x| x.as_i64()).unwrap_or(0);
    let cover_url = v.get("coverUrl").and_then(|x| x.as_str()).map(str::to_string);
    let provider = v.get("provider").and_then(|x| x.as_str()).unwrap_or("YouTube").to_string();
    let artist_id = v.get("artistId").and_then(|x| x.as_str()).map(str::to_string);
    let album_id = v.get("albumId").and_then(|x| x.as_str()).map(str::to_string);
    let is_video = v.get("isVideo").and_then(|x| x.as_bool()).unwrap_or(false);
    Some(TrackRef {
        id,
        title,
        artist,
        album,
        duration_ms,
        cover_url,
        provider,
        artist_id,
        album_id,
        is_video,
        stream_url: None,
    })
}
