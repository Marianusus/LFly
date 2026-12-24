//! The right-click menu on songs (Tauri: components/ContextMenu.svelte, menu.svelte.ts): the
//! song on top, then queue, like, add to a playlist, remove, go to the artist or the album. It
//! opens out of the pointer, flipping up or left near the window's edges; a click anywhere else,
//! Esc or leaving the window closes it. (Downloads are not ported yet: "Scarica" is off.)

use std::rc::Rc;
use std::sync::Arc;
use std::time::Instant;

use gpui_kit::prelude::FluentBuilder;
use gpui_kit::*;

use crate::i18n::{tr, trf};
use lfly_connect::protocol::TrackRef;

use crate::core::Core;
use crate::covers::Covers;
use crate::glass;
use crate::icons::icon;
use crate::library_model::LibraryModel;
use crate::look::Look;
use crate::nav::{Nav, Route};
use crate::toast::Toasts;

const WIDTH: f32 = 260.;

pub type Remove = Rc<dyn Fn(&mut App)>;

struct Open {
    at: Point<Pixels>,
    track: TrackRef,
    remove: Option<Remove>,
    since: Instant,
    /// Opened from the full player: the sleep timer is offered too (TrackActionsSheet.kt).
    player: bool,
}

pub struct Menu {
    core: Arc<Core>,
    look: Entity<Look>,
    covers: Entity<Covers>,
    library: Entity<LibraryModel>,
    nav: Entity<Nav>,
    open: Option<Open>,
    /// Closing: it fades out from where it is, then `open` is dropped. Clicks pass through it.
    closing: Option<Instant>,
    sub: bool,
    /// The sleep timer's choices are shown.
    sleep_sub: bool,
    /// The speed choices shown (full player menu).
    speed_sub: bool,
    /// The view's size and where it starts in the window, set before it draws.
    pub size: Size<Pixels>,
    pub origin: Point<Pixels>,
}

struct MenuGlobal(Entity<Menu>);
impl Global for MenuGlobal {}

impl Menu {
    pub fn new(core: Arc<Core>, look: Entity<Look>, covers: Entity<Covers>, library: Entity<LibraryModel>, nav: Entity<Nav>, cx: &mut App) -> Entity<Self> {
        let e = cx.new(|cx| {
            cx.observe(&covers, |_, _, cx| cx.notify()).detach();
            cx.observe(&library, |_, _, cx| cx.notify()).detach();
            Self { core, look, covers, library, nav, open: None, closing: None, sub: false, sleep_sub: false, speed_sub: false, size: size(px(1100.), px(720.)), origin: Point::default() }
        });
        cx.set_global(MenuGlobal(e.clone()));
        e
    }

    /// menu.openTrack: at [at] in the window; [remove] adds "Rimuovi da questa playlist".
    pub fn open_track(at: Point<Pixels>, track: TrackRef, remove: Option<Remove>, cx: &mut App) {
        let Some(e) = cx.try_global::<MenuGlobal>().map(|g| g.0.clone()) else { return };
        e.update(cx, |m, cx| {
            m.open = Some(Open { at, track, remove, since: Instant::now(), player: false });
            m.closing = None;
            m.sub = false;
            m.sleep_sub = false;
            m.speed_sub = false;
            cx.notify();
        });
    }

    /// Shows or hides the sleep timer's choices (LFLY_MENU=sleep).
    pub fn toggle_sleep(cx: &mut App) {
        let Some(e) = cx.try_global::<MenuGlobal>().map(|g| g.0.clone()) else { return };
        e.update(cx, |m, cx| {
            m.sleep_sub = !m.sleep_sub;
            cx.notify();
        });
    }

    /// Shows or hides the speed choices (LFLY_MENU=speed).
    pub fn toggle_speed(cx: &mut App) {
        let Some(e) = cx.try_global::<MenuGlobal>().map(|g| g.0.clone()) else { return };
        e.update(cx, |m, cx| {
            m.speed_sub = !m.speed_sub;
            cx.notify();
        });
    }

    /// The song menu of the full player, with the sleep timer.
    pub fn open_player_track(at: Point<Pixels>, track: TrackRef, cx: &mut App) {
        let Some(e) = cx.try_global::<MenuGlobal>().map(|g| g.0.clone()) else { return };
        e.update(cx, |m, cx| {
            m.open = Some(Open { at, track, remove: None, since: Instant::now(), player: true });
            m.closing = None;
            m.sub = false;
            m.sleep_sub = false;
            m.speed_sub = false;
            cx.notify();
        });
    }

    pub fn close(cx: &mut App) {
        let Some(e) = cx.try_global::<MenuGlobal>().map(|g| g.0.clone()) else { return };
        e.update(cx, |m, cx| {
            if m.dismiss() {
                cx.notify();
            }
        });
    }

    /// Starts closing it (a short fade); false when it was not open.
    fn dismiss(&mut self) -> bool {
        if self.open.is_none() || self.closing.is_some() {
            return false;
        }
        self.closing = Some(Instant::now());
        true
    }

    pub fn is_open(&self) -> bool {
        self.open.is_some() && self.closing.is_none()
    }
}

/// The heart, wherever it is: liked or not in favorites.json, the thumb on YouTube Music, and a
/// word when it was added (library.svelte.ts `toggleFavorite`).
pub fn like_action(library: Entity<LibraryModel>, core: Arc<Core>, t: TrackRef) -> Rc<dyn Fn(&mut App)> {
    Rc::new(move |cx| {
        let id = t.id.clone();
        let now = library.update(cx, |l, cx| l.toggle_favorite(track_value(&t), cx));
        if let Some(now) = now {
            core.rate(id, now.then_some(true));
            if now {
                Toasts::say(tr("Aggiunto ai Brani che ti piacciono"), cx);
            }
        }
    })
}

/// The value the library keeps for a song (the phone's JSON).
fn track_value(t: &TrackRef) -> serde_json::Value {
    serde_json::to_value(t).unwrap_or_default()
}

impl Render for Menu {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // Closing: faded out, then gone.
        let out = self.closing.map(|at| (at.elapsed().as_secs_f32() * 1000. / crate::motion::exit_ms(crate::motion::STANDARD_MS) as f32).min(1.));
        if out.is_some_and(|q| q >= 1.) {
            self.open = None;
            self.closing = None;
        }
        let closing = out.is_some();
        let Some(open) = self.open.as_ref() else { return div().into_any_element() };
        let (s, mut look) = {
            let l = self.look.read(cx);
            (l.scheme.clone(), l.glass())
        };
        look.tint = s.surface.hsla(0.82);
        let t = open.track.clone();
        let remove = open.remove.clone();
        let lib = self.library.read(cx);
        let liked = lib.is_favorite(&t.id);
        let playlists = lib.playlists.clone();
        let cover = t.cover_url.as_ref().and_then(|u| self.covers.update(cx, |c, cx| c.get(u, cx)));
        let accent = s.accent.hsla(1.);
        let on_accent = s.on_accent.hsla(1.);
        let sep = crate::track_row::separator(&s);

        // Its height, for flipping up near the bottom: the head, the rules, the rows.
        let player = open.player;
        // The speed is this computer's: not offered while it controls another device.
        let speed_row = player && self.core.remote().is_none();
        let rows = 7 + usize::from(remove.is_some()) + 2 * usize::from(player) + usize::from(speed_row);
        let sub_h = if self.sub { (32. * (playlists.len() + 1) as f32).min(220.) + 6. } else { 0. };
        let sleep_h = if player && self.sleep_sub { 32. * (crate::sleep::PRESET_MINUTES.len() + 2) as f32 + 6. } else { 0. };
        let speed_h = if speed_row && self.speed_sub { 32. * SPEEDS.len() as f32 + 6. } else { 0. };
        let height = 12. + 50. + (3 + usize::from(player)) as f32 * 11. + 32. * rows as f32 + sub_h + sleep_h + speed_h;
        let (ww, wh) = (f32::from(self.size.width), f32::from(self.size.height));
        // Never taller than the window: what does not fit scrolls.
        let tallest = (wh - 16.).max(120.);
        let height = height.min(tallest);
        let (mx, my) = (f32::from(open.at.x - self.origin.x), f32::from(open.at.y - self.origin.y));
        let left = mx + WIDTH > ww - 8.;
        let up = my + height > wh - 8.;
        let x = if left { (mx - WIDTH).max(8.) } else { mx };
        let y = if up { (my - height).max(8.) } else { my };
        // It comes out of the pointer: in from a little toward it, fading; out the same way.
        let p = (open.since.elapsed().as_secs_f32() * 1000. / crate::motion::STANDARD_MS as f32).min(1.);
        let shown = crate::motion::enter(p) * out.map_or(1., |q| 1. - crate::motion::enter(q));
        if p < 1. || closing {
            window.request_animation_frame();
        }
        let toward = if crate::motion::reduce(cx) { 0. } else if up { 1. } else { -1. };
        let dy = toward * crate::motion::ENTER_RISE * (1. - shown);

        let me = cx.entity().downgrade();
        let item = |id: &'static str, name: &'static str, size: f32, label: SharedString, enabled: bool, danger: bool| {
            let group: SharedString = format!("cm-{id}").into();
            let fg = if danger { rgb(0xff6b6b).into() } else { s.text };
            div()
                .id(id)
                .group(group.clone())
                .w_full()
                .min_h(px(32.))
                .px(px(10.))
                .flex()
                .items_center()
                .gap(px(10.))
                .rounded(px(10.))
                .text_size(px(13.))
                .text_color(if enabled { fg } else { s.text3.opacity(0.6) })
                .when(enabled, |d| d.cursor_pointer().hover(move |d| d.bg(accent).text_color(on_accent)))
                .child(icon(name, size, if enabled { s.text2 } else { s.text3.opacity(0.6) }).id("glyph").when(enabled, |i| i.group_hover(group, move |i| i.text_color(on_accent))))
                .child(div().flex_1().min_w_0().truncate().child(label))
        };
        let hr = || div().h(px(1.)).mx(px(8.)).my(px(5.)).bg(sep);
        let run = {
            let me = me.clone();
            move |f: Rc<dyn Fn(&mut App)>| {
                let me = me.clone();
                move |_: &ClickEvent, _: &mut Window, cx: &mut App| {
                    // Fading out: the click is for what is under it.
                    if me.upgrade().is_some_and(|m| m.read(cx).closing.is_some()) {
                        return;
                    }
                    f(cx);
                    let _ = me.update(cx, |m, cx| {
                        if m.dismiss() {
                            cx.notify();
                        }
                    });
                }
            }
        };

        let core = self.core.clone();
        let (t1, t2, t3) = (t.clone(), t.clone(), t.clone());
        let library = self.library.clone();
        let nav = self.nav.clone();
        let (core1, core2, core3) = (core.clone(), core.clone(), core);
        let add_queue: Rc<dyn Fn(&mut App)> = Rc::new(move |cx| {
            core1.edit("add", vec![t1.clone()], -1, -1);
            Toasts::say(tr("Aggiunto alla coda"), cx);
        });
        let play_next: Rc<dyn Fn(&mut App)> = Rc::new(move |cx| {
            core2.edit("next", vec![t2.clone()], -1, -1);
            Toasts::say(tr("Suonerà dopo questo brano"), cx);
        });
        let like = like_action(library.clone(), core3, t3);

        let mut menu = div()
            .p(px(6.))
            .flex()
            .flex_col()
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .pt(px(6.))
                    .px(px(8.))
                    .pb(px(8.))
                    .child(div().size(px(36.)).flex_none().rounded(px(8.)).bg(s.text.opacity(0.08)).children(cover.map(|i| crate::covers::fade(i.id(), img(i).size_full().object_fit(ObjectFit::Cover).rounded(px(8.))))))
                    .child(
                        div()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .child(div().font_weight(FontWeight::SEMIBOLD).text_size(px(14.)).text_color(s.text).truncate().child(t.title.clone()))
                            .child(div().text_size(px(12.)).text_color(s.text2).truncate().child(t.artist.clone())),
                    ),
            )
            .child(hr())
            .child(item("cm-queue", "queue", 15., tr("Aggiungi alla coda").into(), true, false).on_click(run(add_queue)))
            .child(item("cm-next", "next", 14., tr("Riproduci dopo").into(), true, false).on_click(run(play_next)))
            .child(hr())
            .child(
                item(
                    "cm-like",
                    if liked { "heart-fill" } else { "heart" },
                    15.,
                    if liked { tr("Togli dai Brani che ti piacciono") } else { tr("Aggiungi ai Brani che ti piacciono") }.into(),
                    true,
                    false,
                )
                .on_click(run(like)),
            )
            .child(
                item("cm-add", "plus", 15., tr("Aggiungi a playlist").into(), true, false)
                    .child(chevron("cm-add-chev", self.sub, s.text2))
                    .on_click({
                        let me = me.clone();
                        move |_, _, cx| {
                            let _ = me.update(cx, |m, cx| {
                                m.sub = !m.sub;
                                cx.notify();
                            });
                        }
                    }),
            );
        if self.sub {
            let n = playlists.len();
            let (lib2, nav2, t4) = (library.clone(), nav.clone(), t.clone());
            let new_playlist: Rc<dyn Fn(&mut App)> = Rc::new(move |cx| {
                let nav = nav2.clone();
                lib2.update(cx, |l, cx| {
                    l.create_playlist(
                        trf("La mia playlist n. {0}", &[&(n + 1)]),
                        vec![track_value(&t4)],
                        move |id, name, cx| nav.update(cx, |n, cx| n.go(Route::Playlist { id, name, local: true }, cx)),
                        cx,
                    )
                });
            });
            let mut sub = div()
                .id("cm-sub")
                .max_h(px(220.))
                .overflow_y_scroll()
                .mt(px(2.))
                .mb(px(4.))
                .ml(px(18.))
                .pl(px(8.))
                .border_l_1()
                .border_color(sep)
                .child(item("cm-new", "plus", 14., tr("Nuova playlist").into(), true, false).on_click(run(new_playlist)));
            for (i, pl) in playlists.into_iter().enumerate() {
                let (lib3, t5) = (library.clone(), t.clone());
                let name = pl.name.clone();
                let add: Rc<dyn Fn(&mut App)> = Rc::new(move |cx| {
                    let name = name.clone();
                    lib3.update(cx, |l, cx| {
                        l.add_to_playlist(
                            pl.id.clone(),
                            vec![track_value(&t5)],
                            move |n, cx| Toasts::say(if n > 0 { trf("Aggiunto a {0}", &[&name]) } else { trf("Già in {0}", &[&name]) }, cx),
                            cx,
                        )
                    });
                });
                let group: SharedString = format!("cm-pl-{i}").into();
                sub = sub.child(
                    div()
                        .id(("cm-pl", i))
                        .group(group)
                        .min_h(px(32.))
                        .px(px(10.))
                        .flex()
                        .items_center()
                        .rounded(px(10.))
                        .text_size(px(13.))
                        .text_color(s.text)
                        .cursor_pointer()
                        .hover(move |d| d.bg(accent).text_color(on_accent))
                        .on_click(run(add))
                        .child(div().truncate().child(pl.name.clone())),
                );
            }
            menu = menu.child(crate::motion::appear(sub, "cm-add-in", 0));
        }
        let dl = crate::downloads::DownloadsModel::entity(cx);
        let (have, going) = (dl.read(cx).has(&t.id), dl.read(cx).pending(&t.id));
        let (t6, id6) = (t.clone(), t.id.clone());
        menu = menu.child(if have {
            item("cm-download", "trash", 15., tr("Rimuovi il download").into(), true, false)
                .on_click(run(Rc::new(move |cx: &mut App| dl.update(cx, |m, cx| m.remove(vec![id6.clone()], cx)))))
        } else {
            let it = item("cm-download", "download", 15., if going { tr("Download in corso…") } else { tr("Scarica") }.into(), !going, false);
            if going {
                it
            } else {
                it.on_click(run(Rc::new(move |cx: &mut App| dl.update(cx, |m, cx| m.add(vec![t6.clone()], cx)))))
            }
        });
        if let Some(remove) = remove {
            menu = menu.child(item("cm-remove", "trash", 15., tr("Rimuovi da questa playlist").into(), true, true).on_click(run(remove)));
        }
        // TrackActionsSheet.kt: the sleep timer, in the full player's menu only.
        if player {
            let sleep = crate::sleep::SleepTimer::entity(cx);
            let value = sleep.read(cx).label();
            let me2 = me.clone();
            menu = menu.child(hr()).child(
                item("cm-sleep", "moon", 15., tr("Timer di spegnimento").into(), true, false)
                    .when_some(value.clone(), |d, v| d.child(div().text_size(px(12.)).font_weight(FontWeight::SEMIBOLD).text_color(accent).child(v)))
                    .child(chevron("cm-sleep-chev", self.sleep_sub, s.text2))
                    .on_click(move |_, _, cx| {
                        let _ = me2.update(cx, |m, cx| {
                            m.sleep_sub = !m.sleep_sub;
                            cx.notify();
                        });
                    }),
            );
            if self.sleep_sub {
                let mut sub = div().mt(px(2.)).mb(px(4.)).ml(px(18.)).pl(px(8.)).border_l_1().border_color(sep);
                let choice = |k: usize, label: String, on: bool, f: Rc<dyn Fn(&mut App)>| {
                    div()
                        .id(("cm-sleep", k))
                        .min_h(px(32.))
                        .px(px(10.))
                        .flex()
                        .items_center()
                        .rounded(px(10.))
                        .text_size(px(13.))
                        .text_color(if on { accent } else { s.text })
                        .when(on, |d| d.font_weight(FontWeight::SEMIBOLD))
                        .cursor_pointer()
                        .hover(move |d| d.bg(accent).text_color(on_accent))
                        .on_click(run(f))
                        .child(div().flex_1().child(label))
                };
                for (k, m) in crate::sleep::PRESET_MINUTES.iter().copied().enumerate() {
                    let sl = sleep.clone();
                    sub = sub.child(choice(k, crate::i18n::minutes(m), false, Rc::new(move |cx: &mut App| sl.update(cx, |t, cx| t.set_minutes(m, cx)))));
                }
                let (sl1, sl2) = (sleep.clone(), sleep.clone());
                let end_on = matches!(sleep.read(cx).v, crate::sleep::Sleep::EndOfTrack(..));
                sub = sub.child(choice(10, tr("Fine del brano").into(), end_on, Rc::new(move |cx: &mut App| sl1.update(cx, |t, cx| t.set_end_of_track(cx)))));
                sub = sub.child(choice(11, tr("Disattivato").into(), value.is_none(), Rc::new(move |cx: &mut App| sl2.update(cx, |t, cx| t.cancel(cx)))));
                menu = menu.child(crate::motion::appear(sub, "cm-sleep-in", 0));
            }
        }
        // The phone's "Modalità Ambient" (its ⋮ menu): the song as a bedside clock.
        if player {
            menu = menu.child(item("cm-standby", "clock", 15., tr("Modalità Ambient").into(), true, false).on_click(run(Rc::new(|cx: &mut App| crate::standby::request(cx)))));
        }
        // TrackActionsSheet.kt SpeedPage: the tempo, the pitch kept; the value in the accent when
        // it is not 1×.
        if speed_row {
            let speed = self.core.player.speed();
            let me3 = me.clone();
            menu = menu.child(
                item("cm-speed", "forward", 15., tr("Velocità").into(), true, false)
                    .child(div().text_size(px(12.)).font_weight(FontWeight::SEMIBOLD).text_color(if (speed - 1.).abs() > 0.01 { accent } else { s.text2 }).child(format_speed(speed)))
                    .child(chevron("cm-speed-chev", self.speed_sub, s.text2))
                    .on_click(move |_, _, cx| {
                        let _ = me3.update(cx, |m, cx| {
                            m.speed_sub = !m.speed_sub;
                            cx.notify();
                        });
                    }),
            );
            if self.speed_sub {
                let mut sub = div().mt(px(2.)).mb(px(4.)).ml(px(18.)).pl(px(8.)).border_l_1().border_color(sep);
                for (k, v) in SPEEDS.iter().copied().enumerate() {
                    let on = (v - speed).abs() < 0.01;
                    let (core, me4) = (self.core.clone(), me.clone());
                    sub = sub.child(
                        div()
                            .id(("cm-speed", k))
                            .min_h(px(32.))
                            .px(px(10.))
                            .flex()
                            .items_center()
                            .rounded(px(10.))
                            .text_size(px(13.))
                            .text_color(if on { accent } else { s.text })
                            .when(on, |d| d.font_weight(FontWeight::SEMIBOLD))
                            .cursor_pointer()
                            .hover(move |d| d.bg(accent).text_color(on_accent))
                            .on_click(move |_, _, cx| {
                                core.player.set_speed(v);
                                // Stays open: the choice shows where it went.
                                let _ = me4.update(cx, |_, cx| cx.notify());
                            })
                            .child(div().flex_1().child(if v == 1. { tr("Normale (1×)").to_string() } else { format_speed(v) }))
                            .when(on, |d| d.child(icon("check", 13., accent))),
                    );
                }
                menu = menu.child(crate::motion::appear(sub, "cm-speed-in", 0));
            }
        }
        let (nav3, nav4) = (nav.clone(), nav);
        let (artist_id, artist) = (t.artist_id.clone(), t.artist.clone());
        let (album_id, album) = (t.album_id.clone(), t.album.clone().unwrap_or_default());
        let go_artist: Rc<dyn Fn(&mut App)> = Rc::new(move |cx| {
            if let Some(id) = artist_id.clone() {
                nav3.update(cx, |n, cx| n.go(Route::Artist { id, name: artist.clone() }, cx));
            }
        });
        let go_album: Rc<dyn Fn(&mut App)> = Rc::new(move |cx| {
            if let Some(id) = album_id.clone() {
                nav4.update(cx, |n, cx| n.go(Route::Album { id, name: album.clone() }, cx));
            }
        });
        menu = menu
            .child(hr())
            .child(item("cm-artist", "music", 15., tr("Vai all'artista").into(), t.artist_id.is_some(), false).when(t.artist_id.is_some(), |d| d.on_click(run(go_artist))))
            .child(item("cm-album", "library", 15., tr("Vai all'album").into(), t.album_id.is_some(), false).when(t.album_id.is_some(), |d| d.on_click(run(go_album))));

        let close = me.clone();
        div()
            .id("cm-catch")
            .absolute()
            .inset_0()
            // Anywhere else: closed, and the click goes on to what is there (Tauri closes it from
            // a window listener, so the click lands too).
            .on_mouse_down(MouseButton::Left, move |_, _, cx| {
                let _ = close.update(cx, |m, cx| {
                    if m.dismiss() {
                        cx.notify();
                    }
                });
            })
            .on_mouse_down(MouseButton::Right, {
                let me = me.clone();
                move |_, _, cx| {
                    let _ = me.update(cx, |m, cx| {
                        if m.dismiss() {
                            cx.notify();
                        }
                    });
                }
            })
            .child(
                div()
                    .id("cm")
                    .absolute()
                    .left(px(x))
                    .top(px(y + dy))
                    .w(px(WIDTH))
                    .rounded(px(18.))
                    .opacity(shown)
                    .bg(s.surface.hsla(0.86))
                    .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(18.)), blur_radius: px(48.), spread_radius: px(0.), inset: false }])
                    .when(!closing, |d| {
                        d.occlude()
                            .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                            .on_mouse_down(MouseButton::Right, |_, _, cx| cx.stop_propagation())
                    })
                    .child(glass::glass_layer(look, px(18.), glass::Pointer::default()))
                    .child(div().id("cm-rows").relative().max_h(px(tallest)).overflow_y_scroll().child(menu)),
            )
            .into_any_element()
    }
}

/// A row's chevron: turns over (a spring) as its choices open and close.
fn chevron(id: &'static str, open: bool, color: Hsla) -> impl IntoElement {
    icon("chevron-down", 13., color).with_spring(id, SpringAnimation::new(crate::motion::SNAPPY).to(if open { std::f32::consts::PI } else { 0. }), |s, r| {
        s.with_transformation(Transformation::rotate(radians(r)))
    })
}

/// TrackActionsSheet.kt's speeds.
const SPEEDS: [f32; 7] = [0.5, 0.75, 1., 1.25, 1.5, 1.75, 2.];

/// "1,25×" (TrackActionsSheet.kt `formatSpeed`, Italian).
fn format_speed(v: f32) -> String {
    let s = format!("{:.2}", v);
    let s = s.trim_end_matches('0').trim_end_matches('.');
    if crate::i18n::lang() == crate::i18n::Lang::En { format!("{s}×") } else { format!("{}×", s.replace('.', ",")) }
}

#[cfg(test)]
mod tests {
    // Not `super::*`: gpui's `test` attribute would shadow std's.
    use super::format_speed;

    #[test]
    fn speeds_read_as_on_the_phone() {
        assert_eq!(format_speed(1.25), "1,25×");
        assert_eq!(format_speed(1.5), "1,5×");
        assert_eq!(format_speed(2.), "2×");
        assert_eq!(format_speed(0.75), "0,75×");
    }
}
