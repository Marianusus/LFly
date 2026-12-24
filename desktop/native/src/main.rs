#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

//! LFly for computer, drawn by GPUI: no webview, the GPU draws only when something changed.
//!
//! The rewrite of the Tauri window, a screen at a time. Logic lives in lfly-core (shared with
//! the Tauri app); this crate only draws. Test modes: `LFLY_AUTOPLAY="query"` plays the first
//! result, `LFLY_MUTE=1`, and the glass comparison flags in player_bar.rs.

mod account;
mod ambient;
mod app_menu;
mod art;
mod audio;
mod artist;
mod chat_page;
mod chat_panels;
mod core;
mod autopilot;
mod video;
mod delete_account;
mod web_runtime;
mod stems_model;
mod deck_model;
mod dj;
mod downloads;
mod collection;
mod connect;
mod covers;
mod flow;
mod glass;
mod home;
mod icons;
mod library_model;
mod library_page;
mod look;
mod menu;
mod midi;
mod midi_map;
mod local_music;
mod lyrics;
mod console;
mod i18n;
mod i18n_table;
mod lyrics_page;
mod media;
mod motion;
mod nav;
mod now_playing;
mod pill;
mod player_bar;
mod player_model;
mod prefs;
mod queue_list;
mod right_panel;
mod scene;
mod search;
mod settings_page;
mod sleep;
mod social;
mod spicy;
mod spotify_account;
mod spotify_import;
mod sync;
mod sidebar;
mod skeleton;
mod standby;
mod slider;
mod theme;
mod toast;
mod track_row;
mod ui;
mod updater;
#[cfg(test)]
mod ui_tests;

use std::sync::Arc;

use gpui_kit::prelude::FluentBuilder;
use gpui_kit::*;
use lfly_connect::protocol;

use crate::core::Core;
use crate::artist::Artist;
use crate::collection::{Collection, Source};
use crate::covers::Covers;
use crate::home::Home;
use crate::icons::icon;
use crate::library_model::LibraryModel;
use crate::library_page::LibraryPage;
use crate::look::Look;
use crate::lyrics::{Lyrics, LyricsData, Variant};
use crate::lyrics_page::LyricsPage;
use crate::nav::{Nav, Route};
use crate::now_playing::NowPlaying;
use crate::player_bar::PlayerBar;
use crate::player_model::{PlayerEvent, PlayerModel};
use crate::right_panel::RightPanel;
use crate::search::Search;
use crate::sidebar::Sidebar;
use crate::ui::Ui;
use crate::motion::Tween;

/// Inter, as the Tauri window bundles it (app.css "Inter LFly"), cut into its five weights:
/// GPUI's text system does not pick weights out of a variable font.
const FONTS: [&[u8]; 5] = [
    include_bytes!("../assets/fonts/InterLFly-Regular.ttf"),
    include_bytes!("../assets/fonts/InterLFly-Medium.ttf"),
    include_bytes!("../assets/fonts/InterLFly-SemiBold.ttf"),
    include_bytes!("../assets/fonts/InterLFly-Bold.ttf"),
    include_bytes!("../assets/fonts/InterLFly-ExtraBold.ttf"),
];

/// app.css `--font-system`: the system's own face on Windows (Segoe UI Variable), Inter elsewhere.
pub(crate) fn ui_font(cx: &App) -> SharedString {
    // Listing the installed fonts is slow, and the video window asks at every frame: once.
    static FONT: std::sync::OnceLock<SharedString> = std::sync::OnceLock::new();
    FONT.get_or_init(|| {
        if cfg!(windows) && cx.text_system().all_font_names().iter().any(|f| f == "Segoe UI Variable Text") {
            "Segoe UI Variable Text".into()
        } else {
            "Inter LFly".into()
        }
    })
    .clone()
}

/// The part of the window the view gets: the viewport less the frame gpui-kit draws around it
/// (its shadow and 1 px border) when the window is not tiled or maximized.
fn content_size(window: &Window) -> Size<Pixels> {
    let mut s = window.viewport_size();
    let pad = gpui_kit::component::window_paddings(window);
    s.width -= pad.left + pad.right;
    s.height -= pad.top + pad.bottom;
    if let Decorations::Client { tiling } = window.window_decorations() {
        let b = |tiled: bool| if tiled { px(0.) } else { px(1.) };
        s.width -= b(tiling.left) + b(tiling.right);
        s.height -= b(tiling.top) + b(tiling.bottom);
    }
    s
}

/// Where the view starts in the window (past that frame): pointer positions are the window's.
fn content_origin(window: &Window) -> Point<Pixels> {
    let pad = gpui_kit::component::window_paddings(window);
    let mut o = point(pad.left, pad.top);
    if let Decorations::Client { tiling } = window.window_decorations() {
        if !tiling.left {
            o.x += px(1.);
        }
        if !tiling.top {
            o.y += px(1.);
        }
    }
    o
}

struct Lfly {
    font: SharedString,
    core: Arc<Core>,
    /// For Modalità Ambient (standby.rs), which reads the same lyrics and covers.
    lyrics_data: Entity<LyricsData>,
    covers_all: Entity<Covers>,
    model: Entity<PlayerModel>,
    look: Entity<Look>,
    nav: Entity<Nav>,
    bar: Entity<PlayerBar>,
    sidebar: Entity<Sidebar>,
    home: Entity<Home>,
    collection: Entity<Collection>,
    artist: Entity<Artist>,
    search: Entity<Search>,
    library_page: Entity<LibraryPage>,
    chat: Entity<crate::chat_page::ChatPage>,
    now_playing: Entity<NowPlaying>,
    lyrics_page: Entity<LyricsPage>,
    console: Entity<crate::console::Console>,
    ui: Entity<Ui>,
    right_panel: Entity<RightPanel>,
    settings: Entity<crate::settings_page::SettingsPage>,
    settings_shown: bool,
    toasts: Entity<crate::toast::Toasts>,
    dj_island: Entity<crate::dj::DjIsland>,
    menu: Entity<crate::menu::Menu>,
    flow: Entity<crate::flow::Flow>,
    menu_shown: bool,
    /// The window size being saved (the last change wins).
    bounds_seq: u64,
    library: Entity<LibraryModel>,
    last_played: Option<String>,
    /// The sidebar's width (232..280, or 88 folded) and the panel's column, easing between
    /// (App.svelte: grid-template-columns 460 ms).
    side_w: Option<Tween>,
    panel_w: Option<Tween>,
    /// The open panel's width: its content keeps it while the column folds shut.
    panel_open_w: f32,
    /// The panel sliding in (true) or out, since when (`fly` x 24, 260 ms).
    panel_motion: Option<(std::time::Instant, bool)>,
    panel_shown: bool,
    /// The full player sliding in (true) or out, since when (NowPlaying.svelte `fly`, 420 ms).
    np_motion: Option<(std::time::Instant, bool)>,
    /// Into or out of the Console's whole-window mode, and since when (its crossfade).
    console_motion: Option<(std::time::Instant, bool)>,
    console_shown: bool,
    /// The scene before it was painted again (a new cover in the dynamic looks): it stays under
    /// the new one while that fades in.
    scene_swap: crate::motion::Swap<Arc<Image>>,
    /// The page shown last, and when it changed: a new page fades in rising 8 px (220 ms).
    page_at: Option<(Route, std::time::Instant)>,
    /// A redraw for the live row bars is on its way.
    eq_tick: bool,
    np_shown: bool,
    /// The song whose cover colours the look.
    colors_for: Option<String>,
    _subs: Vec<Subscription>,
}

impl Lfly {
    fn new(core: Arc<Core>, model: Entity<PlayerModel>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let covers = cx.new(|_| Covers::new(core.clone()));
        let look = cx.new(|_| Look::new());
        Look::share(&look, cx);
        let nav = cx.new(|_| Nav::new());
        // macOS: the red light hides the app and the music goes on (the Dock brings it back).
        if SYSTEM_WINDOW_BUTTONS {
            window.on_window_should_close(cx, |_, cx| {
                cx.hide();
                false
            });
        }
        let start = crate::prefs::Prefs::new(cx).read(cx).v.start_page.clone();
        crate::audio::AudioModel::new(core.clone(), cx);
        crate::media::SystemMedia::start(model.clone(), window, cx);
        crate::downloads::DownloadsModel::start(&core, cx);
        crate::account::AccountModel::start(core.clone(), cx);
        let social = crate::social::SocialModel::start(core.clone(), model.clone(), cx);
        crate::connect::ConnectModel::start(core.clone(), model.clone(), cx);
        crate::sleep::SleepTimer::start(model.clone(), cx);
        crate::midi::MidiModel::start(core.clone(), model.clone(), cx);
        crate::deck_model::DjDecks::start(core.clone(), model.clone(), cx);
        crate::stems_model::StemsModel::start(core.clone(), cx);
        let look_for_flow = look.clone();
        let ui = cx.new(|_| Ui::new());
        let library = cx.new(LibraryModel::new);
        crate::spotify_account::SpotifyModel::start(library.clone(), cx);
        // Library sync with the phones and Google Drive (not in test runs: sync.rs).
        crate::sync::SyncModel::start(library.clone(), cx);
        let updater = crate::updater::UpdaterModel::start(cx);
        crate::core::runtime().spawn(async {
            lfly_core::install_ping::ping_if_due(env!("CARGO_PKG_VERSION")).await;
        });
        let _ = crate::core::LIBRARY_ANSWER.set(crate::sync::answer);
        let bar = cx.new(|cx| PlayerBar::new(model.clone(), nav.clone(), ui.clone(), library.clone(), covers.clone(), look.clone(), cx));
        let toasts = crate::toast::Toasts::new(look.clone(), cx);
        let dj_island = {
            let dj = crate::dj::DjModel::entity(cx).expect("made before the window");
            cx.new(|cx| crate::dj::DjIsland::new(look.clone(), dj, cx))
        };
        let menu = crate::menu::Menu::new(core.clone(), look.clone(), covers.clone(), library.clone(), nav.clone(), cx);
        let sidebar = cx.new(|cx| Sidebar::new(nav.clone(), ui.clone(), library.clone(), look.clone(), covers.clone(), cx));
        let home = cx.new(|cx| Home::new(core.clone(), covers.clone(), look.clone(), nav.clone(), library.clone(), model.clone(), cx));
        let collection = cx.new(|cx| Collection::new(core.clone(), covers.clone(), look.clone(), nav.clone(), library.clone(), model.clone(), cx));
        let artist = cx.new(|cx| Artist::new(core.clone(), covers.clone(), look.clone(), nav.clone(), library.clone(), model.clone(), cx));
        let search = cx.new(|cx| Search::new(core.clone(), covers.clone(), look.clone(), nav.clone(), library.clone(), model.clone(), window, cx));
        let library_page = cx.new(|cx| LibraryPage::new(core.clone(), covers.clone(), look.clone(), nav.clone(), library.clone(), model.clone(), cx));
        let chat = cx.new(|cx| crate::chat_page::ChatPage::new(core.clone(), model.clone(), library.clone(), nav.clone(), covers.clone(), look.clone(), window, cx));
        // One fetch per song, three views of it: the full player, the page, the panel.
        let lyrics_data = cx.new(|cx| {
            // Only when the kept lyrics changed, not at each progress step of a download.
            let mut kept = None;
            cx.observe(&crate::downloads::DownloadsModel::entity(cx), move |d: &mut LyricsData, dl, cx| {
                let now = { let m = dl.read(cx); m.list.tracks.len() - m.missing_lyrics };
                if kept.replace(now).is_some_and(|k| k != now) {
                    d.forget_missing(cx);
                }
            })
            .detach();
            // The lyrics sources Settings chose, their order, the priority and the PaxSenix key:
            // given to the engine now and whenever they change (the songs are then asked again).
            let prefs = crate::prefs::Prefs::entity(cx);
            let mut sources = prefs.read(cx).v.lyrics_sources();
            core.yt.set_lyrics_prefs(sources.clone());
            let yt = core.yt.clone();
            cx.observe(&prefs, move |d: &mut LyricsData, p, cx| {
                let now = p.read(cx).v.lyrics_sources();
                if now != sources {
                    sources = now.clone();
                    yt.set_lyrics_prefs(now);
                    d.forget_all(cx);
                }
            })
            .detach();
            LyricsData::new(core.clone())
        });
        let lyrics_np = cx.new(|cx| Lyrics::new(lyrics_data.clone(), crate::lyrics::Feed::Player(model.clone()), look.clone(), None, Variant::Panel, cx));
        let lyrics_pg = cx.new(|cx| Lyrics::new(lyrics_data.clone(), crate::lyrics::Feed::Player(model.clone()), look.clone(), None, Variant::Page, cx));
        let lyrics_side = cx.new(|cx| Lyrics::new(lyrics_data.clone(), crate::lyrics::Feed::Player(model.clone()), look.clone(), Some(nav.clone()), Variant::Side, cx));
        let now_playing = cx.new(|cx| NowPlaying::new(core.clone(), model.clone(), covers.clone(), look.clone(), nav.clone(), library.clone(), lyrics_np, cx));
        let spotify = cx.new(|cx| crate::spotify_import::SpotifyImport::new(core.clone(), look.clone(), library.clone(), nav.clone(), window, cx));
        library_page.update(cx, |l, cx| l.set_spotify(spotify, cx));
        let settings = cx.new(|cx| crate::settings_page::SettingsPage::new(core.clone(), look.clone(), library.clone(), lyrics_data.clone(), model.clone(), covers.clone(), cx));
        crate::app_menu::install(nav.clone(), model.clone(), ui.clone(), settings.clone(), window.window_handle().window_id(), cx);
        let lyrics_page = cx.new(|cx| LyricsPage::new(core.clone(), model.clone(), covers.clone(), look.clone(), nav.clone(), lyrics_pg, cx));
        let console = cx.new(|cx| crate::console::Console::new(core.clone(), model.clone(), covers.clone(), library.clone(), lyrics_data.clone(), window, cx));
        let right_panel = cx.new(|cx| RightPanel::new(ui.clone(), model.clone(), covers.clone(), look.clone(), core.clone(), lyrics_side, cx));
        let subs = vec![
            cx.observe(&updater, |_, _, cx| cx.notify()),
            cx.observe(&social, |_, _, cx| cx.notify()),
            {
                let social = social.clone();
                cx.observe(&nav, move |_, nav, cx| {
                    let open = nav.read(cx).page_route() == Route::Chat;
                    social.update(cx, |s, cx| s.set_chat_open(open, cx));
                })
            },
            // The window's size, kept for next time (not by test runs), once it stops changing.
            cx.observe_window_bounds(window, |this, window, cx| {
                if std::env::var_os("LFLY_MUTE").is_some() || std::env::var_os("LFLY_AUTOPLAY").is_some() || std::env::var_os("LFLY_SIZE").is_some() {
                    return;
                }
                // Full screen for Modalità Ambient is not how the window should open next time.
                if crate::standby::view(cx).is_some() {
                    return;
                }
                let (b, maximized) = match window.window_bounds() {
                    WindowBounds::Windowed(b) => (b, false),
                    WindowBounds::Maximized(b) | WindowBounds::Fullscreen(b) => (b, true),
                };
                this.bounds_seq += 1;
                let mine = this.bounds_seq;
                cx.spawn(async move |this, cx| {
                    cx.background_executor().timer(std::time::Duration::from_millis(600)).await;
                    let _ = this.update(cx, |this, _| {
                        if this.bounds_seq == mine {
                            let v = serde_json::json!({ "width": f32::from(b.size.width), "height": f32::from(b.size.height), "maximized": maximized });
                            if let Err(e) = lfly_core::store::set(WINDOW_KEY, &v) {
                                log::warn!("{WINDOW_KEY}: {e}");
                            }
                        }
                    });
                })
                .detach();
            }),
            // The "where" pill above the bar follows LFly Connect.
            cx.observe(&crate::connect::ConnectModel::entity(cx), |_, _, cx| cx.notify()),
            {
                let social = social.clone();
                cx.observe_window_activation(window, move |_, window, cx| {
                    let active = has_focus(window);
                    log::debug!("window active: {active}");
                    social.update(cx, |s, cx| s.set_window(crate::presented(window), active, cx));
                    // (LFLY_MENU keeps it for the screenshot, taken with the window in the back.)
                    if !active && std::env::var_os("LFLY_MENU").is_none() {
                        crate::menu::Menu::close(cx);
                    }
                })
            },
            // What moves (the position, the bars, the lyrics) stops only when the window is not
            // on screen at all; behind the focus it is still watched.
            {
                let social = social.clone();
                cx.observe_window_visibility(window, move |this, _, window, cx| {
                    let shown = crate::presented(window);
                    log::debug!("window presented: {shown}");
                    social.update(cx, |s, cx| s.set_window(shown, has_focus(window), cx));
                    this.model.update(cx, |m, cx| {
                        if m.active != shown {
                            m.active = shown;
                            cx.emit(PlayerEvent::Activity);
                            cx.notify();
                        }
                    });
                })
            },
            // Only real changes reach this view: the position ticks stay in the bar.
            cx.subscribe(&model, |this, _, ev: &PlayerEvent, cx| match ev {
                PlayerEvent::StateChanged => {
                    this.refresh_colors(cx);
                    this.record_play(cx);
                    // LFLY_STANDBY (tests): Modalità Ambient once a song is there (not full screen).
                    if std::env::var_os("LFLY_STANDBY").is_some() && !this.menu_shown && this.model.read(cx).current().is_some() {
                        this.menu_shown = true;
                        crate::standby::request(cx);
                    }
                    // LFLY_MENU: the song's menu and a toast, once, for screenshots.
                    if std::env::var_os("LFLY_MENU").is_some() && !this.menu_shown {
                        if let Some(t) = this.model.read(cx).current().cloned() {
                            this.menu_shown = true;
                            // LFLY_MENU=sleep: the full player's menu, its sleep timer open.
                            if std::env::var("LFLY_MENU").as_deref() == Ok("sleep") {
                                crate::menu::Menu::open_player_track(point(px(520.), px(160.)), t, cx);
                                crate::menu::Menu::toggle_sleep(cx);
                            } else if std::env::var("LFLY_MENU").as_deref() == Ok("speed") {
                                // LFLY_MENU=speed: the full player's menu, its speeds open.
                                crate::menu::Menu::open_player_track(point(px(520.), px(120.)), t, cx);
                                crate::menu::Menu::toggle_speed(cx);
                            } else {
                                crate::menu::Menu::open_track(point(px(520.), px(260.)), t, None, cx);
                            }
                            crate::toast::Toasts::say(crate::i18n::tr("Aggiunto alla coda"), cx);
                        }
                    }
                    cx.notify();
                }
                PlayerEvent::Notice(text) => crate::toast::Toasts::say(text.clone(), cx),
                PlayerEvent::Arrived | PlayerEvent::Activity => {}
            }),
            cx.observe(&covers, |_, _, cx| cx.notify()),
            cx.observe(&look, |_, _, cx| cx.notify()),
            cx.observe(&nav, |_, _, cx| cx.notify()),
            cx.observe(&ui, |_, _, cx| cx.notify()),
            // The Console wants the whole width: the side panel closes while it is shown and comes
            // back as it was when another page opens.
            {
                let ui = ui.clone();
                let mut hidden: Option<crate::ui::SidePanel> = None;
                let mut was_console = false;
                cx.observe(&nav, move |_, nav, cx| {
                    let console = nav.read(cx).route == Route::Console;
                    if console && !was_console {
                        hidden = ui.read(cx).panel;
                        if hidden.is_some() {
                            ui.update(cx, |u, cx| u.set_panel(None, cx));
                        }
                    } else if !console && was_console {
                        if let Some(p) = hidden.take() {
                            if ui.read(cx).panel.is_none() {
                                ui.update(cx, |u, cx| u.set_panel(Some(p), cx));
                            }
                        }
                    }
                    was_console = console;
                })
            },
        ];
        // Esc closes the full player, and what is open over the chat.
        let esc_nav = nav.clone();
        // The keyboard (App.svelte onKey). Intercepted, not observed: a focused field or gpui-kit
        // may take a key first.
        let (esc_menu, esc_chat, keys_model, keys_search) = (menu.clone(), chat.clone(), model.clone(), search.clone());
        cx.intercept_keystrokes(move |e, window, cx| {
            let k = &e.keystroke;
            let m = k.modifiers;
            #[cfg(target_os = "macos")]
            let primary = m.platform && !m.control && !m.alt;
            #[cfg(not(target_os = "macos"))]
            let primary = m.control && !m.platform && !m.alt;
            let key = k.key.as_str();
            let stop = |cx: &mut App| cx.stop_propagation();
            if key == "escape" {
                // The WebView2 dialog and the menu first, then Modalità Ambient, then the full player.
                if crate::web_runtime::close(cx) || crate::delete_account::close(cx) {
                    stop(cx);
                } else if esc_menu.read(cx).is_open() {
                    crate::menu::Menu::close(cx);
                } else if crate::standby::view(cx).is_some() {
                    crate::standby::close(window, cx);
                } else if esc_nav.read(cx).route == Route::NowPlaying {
                    NowPlaying::close(&esc_nav, cx);
                } else if esc_nav.read(cx).route == Route::Chat && esc_chat.update(cx, |c, cx| c.escape(cx)) {
                    // The chat's dialog, or its panel.
                    stop(cx);
                }
                return;
            }
            let nav_back = (!m.control && !m.platform && m.alt && !m.shift && key == "left")
                || (cfg!(target_os = "macos") && primary && !m.shift && key == "[");
            let nav_fwd = (!m.control && !m.platform && m.alt && !m.shift && key == "right")
                || (cfg!(target_os = "macos") && primary && !m.shift && key == "]");
            // Under Modalità Ambient the keys that move between pages do nothing (the window
            // shows none of them; a hidden search field would take the typing).
            if crate::standby::view(cx).is_some() && ((primary && !m.shift && matches!(key, "k" | "l" | "f")) || nav_back || nav_fwd) {
                return stop(cx);
            }
            if primary && !m.shift && matches!(key, "k" | "l" | "f") {
                esc_nav.update(cx, |n, cx| n.go(Route::Search, cx));
                let h = keys_search.read(cx).field_focus(cx);
                h.focus(window, cx);
                return stop(cx);
            }
            if crate::ui::typing(window, cx) {
                return;
            }
            if nav_back {
                esc_nav.update(cx, |n, cx| n.go_back(cx));
                return stop(cx);
            }
            if nav_fwd {
                esc_nav.update(cx, |n, cx| n.go_forward(cx));
                return stop(cx);
            }
            let pm = keys_model.read(cx);
            let has = pm.current().is_some();
            match key {
                "space" if has && !m.control && !m.platform && !m.shift && !m.alt => pm.command(protocol::CMD_TOGGLE, 0),
                "right" if primary => pm.command(protocol::CMD_NEXT, 0),
                "left" if primary => pm.command(protocol::CMD_PREVIOUS, 0),
                "right" if m.shift && !m.control && !m.platform && !m.alt => pm.command(protocol::CMD_SEEK, pm.live_position() as i64 + 10_000),
                "left" if m.shift && !m.control && !m.platform && !m.alt => pm.command(protocol::CMD_SEEK, (pm.live_position() as i64 - 10_000).max(0)),
                // As in Spotify: the volume, shuffle and repeat from the keyboard.
                "up" if primary => pm.command(protocol::CMD_VOLUME_STEP, 1),
                "down" if primary => pm.command(protocol::CMD_VOLUME_STEP, -1),
                "s" if primary && !m.shift && has => {
                    let on = !pm.state.as_ref().is_some_and(|s| s.shuffle);
                    pm.command(protocol::CMD_SHUFFLE, i64::from(on));
                    crate::toast::Toasts::say(if on { crate::i18n::tr("Riproduzione casuale attiva") } else { crate::i18n::tr("Riproduzione casuale disattivata") }, cx);
                }
                "r" if primary && !m.shift && has => {
                    // PlayerBar's cycle: off → all → one → off.
                    let (next, say) = match pm.state.as_ref().map_or("off", |s| s.repeat.as_str()) {
                        "off" => (protocol::REPEAT_ALL, crate::i18n::t("Ripeti tutto")),
                        "all" => (protocol::REPEAT_ONE, crate::i18n::t("Ripeti questo brano")),
                        _ => (protocol::REPEAT_OFF, crate::i18n::t("Ripetizione disattivata")),
                    };
                    pm.command(protocol::CMD_REPEAT, next);
                    crate::toast::Toasts::say(crate::i18n::tr(say), cx);
                }
                _ => return,
            }
            stop(cx);
        })
        .detach();
        let this = Self {
            lyrics_data: lyrics_data.clone(),
            covers_all: covers.clone(),
            font: ui_font(cx),
            core,
            model,
            look,
            nav,
            bar,
            sidebar,
            home,
            collection,
            artist,
            search,
            library_page,
            chat,
            now_playing,
            lyrics_page,
            console,
            ui,
            right_panel,
            settings,
            settings_shown: false,
            toasts,
            dj_island,
            menu,
            flow: cx.new(|cx| crate::flow::Flow::new(look_for_flow, cx)),
            menu_shown: false,
            bounds_seq: 0,
            library: library.clone(),
            last_played: None,
            side_w: None,
            panel_w: None,
            panel_open_w: 288.,
            panel_motion: None,
            panel_shown: false,
            np_motion: None,
            console_motion: None,
            console_shown: false,
            scene_swap: Default::default(),
            page_at: None,
            eq_tick: false,
            np_shown: false,
            colors_for: None,
            _subs: subs,
        };
        if std::env::var_os("LFLY_MUTE").is_some() {
            this.core.command(protocol::CMD_VOLUME, 0);
        }
        if let Ok(q) = std::env::var("LFLY_AUTOPLAY") {
            this.nav.update(cx, |n, cx| n.go(Route::Search, cx));
            this.search.update(cx, |s, cx| {
                s.autoplay = true;
                s.run(q, cx);
            });
        }
        // LFLY_SEEK="<seconds>@<ms>[;<seconds>@<ms>…]" (tests): moves the song to <ms> after <seconds>.
        for (after, to) in std::env::var("LFLY_SEEK").unwrap_or_default().split(';').filter_map(|v| v.split_once('@').and_then(|(a, b)| Some((a.trim().parse::<f64>().ok()?, b.trim().parse::<i64>().ok()?)))) {
            let model = this.model.clone();
            cx.spawn(async move |_, cx| {
                cx.background_executor().timer(std::time::Duration::from_secs_f64(after)).await;
                model.update(cx, |m, _| {
                    // Negative: that long before the song's end.
                    let to = if to < 0 { (m.duration_ms() as i64 + to).max(0) } else { to };
                    log::info!("LFLY_SEEK: to {to} ms");
                    m.command(lfly_connect::protocol::CMD_SEEK, to);
                });
            })
            .detach();
        }
        // LFLY_SKIP_LAST=<seconds> (tests): skips to the queue's last song then (the DJ's next block).
        if let Some(after) = std::env::var("LFLY_SKIP_LAST").ok().and_then(|v| v.parse::<f64>().ok()) {
            let model = this.model.clone();
            cx.spawn(async move |_, cx| {
                cx.background_executor().timer(std::time::Duration::from_secs_f64(after)).await;
                model.update(cx, |m, _| {
                    let last = m.state.as_ref().map_or(0, |s| s.queue.len() as i64 - 1);
                    log::info!("LFLY_SKIP_LAST: to #{last}");
                    m.command(lfly_connect::protocol::CMD_SKIP_TO, last);
                });
            })
            .detach();
        }
        // LFLY_ROUTE: open a page at start (liked, library, settings, album:<id>, playlist:<id>,
        // local:<id>), for screenshots.
        // Settings → Generale: the page LFly opens on (not a step to go back to).
        if std::env::var_os("LFLY_ROUTE").is_none() && std::env::var_os("LFLY_AUTOPLAY").is_none() {
            let route = match start.as_str() {
                "library" => Route::Library,
                "liked" => Route::Liked,
                "search" => Route::Search,
                _ => Route::Home,
            };
            this.nav.update(cx, |n, _| n.route = route);
        }
        if let Ok(r) = std::env::var("LFLY_ROUTE") {
            if let Some(route) = test_route(&r) {
                this.nav.update(cx, |n, cx| n.go(route, cx));
            }
        }
        // LFLY_SETTINGS=delete-account: that dialog, for screenshots (it deletes nothing by itself).
        if std::env::var("LFLY_SETTINGS").as_deref() == Ok("delete-account") {
            crate::delete_account::open(this.look.clone(), window, cx);
        }
        // LFLY_ROUTE_AFTER="<route>@<seconds>": a second page later (the sidebar pill's journey).
        if let Some((r, secs)) = std::env::var("LFLY_ROUTE_AFTER").ok().and_then(|v| v.rsplit_once('@').map(|(r, s)| (r.to_string(), s.parse::<f64>().unwrap_or(3.)))) {
            let nav = this.nav.clone();
            cx.spawn(async move |_, cx| {
                cx.background_executor().timer(std::time::Duration::from_secs_f64(secs)).await;
                if let Some(route) = test_route(&r) {
                    let _ = nav.update(cx, |n, cx| n.go(route, cx));
                }
            })
            .detach();
        }
        // LFLY_PANEL_AFTER="<queue|lyrics|devices|none>@<seconds>" (tests): opens (or closes) the
        // side panel later, as its button does.
        if let Some((p, secs)) = std::env::var("LFLY_PANEL_AFTER").ok().and_then(|v| v.rsplit_once('@').map(|(p, s)| (p.to_string(), s.parse::<f64>().unwrap_or(3.)))) {
            let ui = this.ui.clone();
            cx.spawn(async move |_, cx| {
                cx.background_executor().timer(std::time::Duration::from_secs_f64(secs)).await;
                let _ = ui.update(cx, |u, cx| u.set_panel(crate::ui::SidePanel::parse(&p), cx));
            })
            .detach();
        }
        // LFLY_SPEED=<speed> (tests): plays at that speed from the start.
        if let Some(v) = std::env::var("LFLY_SPEED").ok().and_then(|v| v.parse::<f32>().ok()) {
            this.core.player.set_speed(v);
        }
        // LFLY_HOVER_SWEEP="<x>,<y0>,<y1>@<start>[+<seconds>]" (tests, no pointer in a headless
        // compositor): moves the mouse from (x, y0) to (x, y1) over the window, at 60 Hz.
        if let Some((spec, at)) = std::env::var("LFLY_HOVER_SWEEP").ok().and_then(|v| v.rsplit_once('@').map(|(a, b)| (a.to_string(), b.to_string()))) {
            let n: Vec<f32> = spec.split(',').filter_map(|v| v.parse().ok()).collect();
            let (start, secs) = at.split_once('+').map_or((at.parse().unwrap_or(5.), 2.), |(a, b)| (a.parse().unwrap_or(5.), b.parse().unwrap_or(2.)));
            if let [x, y0, y1] = n[..] {
                cx.spawn_in(window, async move |_, cx| {
                    cx.background_executor().timer(std::time::Duration::from_secs_f64(start)).await;
                    let t0 = std::time::Instant::now();
                    loop {
                        let p = (t0.elapsed().as_secs_f64() / secs).min(1.) as f32;
                        let ev = PlatformInput::MouseMove(MouseMoveEvent { position: point(px(x), px(y0 + (y1 - y0) * p)), pressed_button: None, modifiers: Modifiers::default() });
                        if cx.update(|window, cx| window.dispatch_event(ev, cx)).is_err() || p >= 1. {
                            break;
                        }
                        cx.background_executor().timer(std::time::Duration::from_millis(16)).await;
                    }
                })
                .detach();
            }
        }
        this
    }

    /// What plays here goes into the history, as on the phone (App.svelte). Not in test runs
    /// (LFLY_MUTE, LFLY_AUTOPLAY): they must not change the listener's library.
    fn record_play(&mut self, cx: &mut Context<Self>) {
        if std::env::var_os("LFLY_MUTE").is_some() || std::env::var_os("LFLY_AUTOPLAY").is_some() {
            return;
        }
        // Settings → Spazio e privacy: "pause the history".
        if crate::prefs::Prefs::get(cx).pause_history {
            return;
        }
        let m = self.model.read(cx);
        // Playing on the device this computer controls: that device keeps its own history.
        if m.remote.is_some() {
            return;
        }
        let Some(t) = m.current().cloned().filter(|_| m.playing()) else { return };
        if self.last_played.as_deref() == Some(t.id.as_str()) {
            return;
        }
        self.last_played = Some(t.id.clone());
        if let Ok(v) = serde_json::to_value(&t) {
            self.library.update(cx, |l, cx| l.played(v, cx));
        }
    }

    /// The dynamic modes take their colours from the playing cover (coverArt.ts).
    fn refresh_colors(&mut self, cx: &mut Context<Self>) {
        let Some(track) = self.model.read(cx).current().cloned() else { return };
        if self.colors_for.as_deref() == Some(track.id.as_str()) {
            return;
        }
        self.colors_for = Some(track.id.clone());
        let Some(url) = track.cover_url.clone() else { return };
        let core = self.core.clone();
        let id = track.id;
        cx.spawn(async move |this, cx| {
            let Some(bytes) = core.fetch(url).await else { return };
            let art = cx.background_executor().spawn(async move { scene::cover_art(&bytes) }).await;
            let _ = this.update(cx, |this, cx| {
                if this.colors_for.as_deref() == Some(id.as_str()) {
                    this.look.update(cx, |l, cx| l.set_cover_art(art, cx));
                }
            });
        })
        .detach();
    }
}

/// A round 32 px control of the top bar's glass pills (App.svelte `.round`).
/// A round top-bar button: its glyph dips while pressed; it dims and lights up again on a
/// spring as it turns off and on (a new one stands still).
fn round(
    id: &'static str,
    name: &'static str,
    disabled: bool,
    text: Hsla,
    view: EntityId,
    on_click: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> impl IntoElement {
    let key = format!("tb-{id}");
    // A disabled one has no press to show.
    let base = div().id(id);
    let base = if disabled { base } else { crate::motion::pressable(base, key.clone(), view) };
    base
        .size(px(32.))
        .flex()
        .items_center()
        .justify_center()
        .rounded_full()
        .when(!disabled, |s| s.cursor_pointer().hover(|s| s.bg(text.opacity(0.12))).active(|s| s.bg(text.opacity(0.22))).on_click(on_click))
        .child(crate::motion::press_icon(icon(name, 16., text), &key, 1.))
        .with_spring(SharedString::from(format!("{key}-on")), SpringAnimation::new(crate::motion::SNAPPY).to(!disabled), |s, p| s.opacity(p.interpolate_clamped(0.32, 1.)))
}

/// The top bar's search pill, and the gap between its things.
const SEARCH_PILL_W: f32 = 400.;
const TOP_GAP: f32 = 10.;

/// macOS draws its own traffic lights (top left, at [`MAC_TRAFFIC_LIGHTS`]): ours stay hidden there.
pub(crate) const SYSTEM_WINDOW_BUTTONS: bool = cfg!(target_os = "macos");
/// Where the traffic lights sit: inside the sidebar card's top, above the brand.
/// Centred on the folded card (76 px from x 12; the lights span about 60 px).
pub(crate) const MAC_TRAFFIC_LIGHTS: (f32, f32) = (20., 27.);

/// The three window buttons (min / max / close): on Windows they map to native
/// `WindowControlArea` hit-test targets (enabling Snap Layouts and native handling); elsewhere
/// they call GPUI's window methods on click.
pub(crate) fn window_controls(prefix: &'static str, maximized: bool, text: Hsla, text2: Hsla) -> Div {
    let min_id: SharedString = format!("{prefix}-min").into();
    let max_id: SharedString = format!("{prefix}-max").into();
    let close_id: SharedString = format!("{prefix}-close-win").into();
    let btn = |id: SharedString, name: &'static str, close: bool, area: WindowControlArea, act: fn(&mut Window)| {
        let group: SharedString = format!("wc-{id}").into();
        let d = div()
            .id(id)
            .group(group.clone())
            .size(px(28.))
            .flex()
            .items_center()
            .justify_center()
            .rounded_full()
            .bg(text.opacity(0.08))
            .cursor_pointer()
            .hover(move |s| if close { s.bg(rgb(0xe5484d)) } else { s.bg(text.opacity(0.16)) })
            .child(icon(name, 12., text2).id("glyph").group_hover(group, move |s| s.text_color(if close { white() } else { text })));
        if cfg!(target_os = "windows") {
            d.window_control_area(area)
        } else {
            d.on_click(move |_, w, _| act(w))
        }
    };
    div()
        .flex()
        .items_center()
        .gap(px(6.))
        .flex_none()
        // Not on Windows: a press stopped here never reaches the platform, which does the action.
        .when(!cfg!(target_os = "windows"), |d| d.on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation()))
        .child(btn(min_id, "wc-min", false, WindowControlArea::Min, |w| w.minimize_window()))
        .child(btn(max_id, if maximized { "wc-restore" } else { "wc-max" }, false, WindowControlArea::Max, |w| w.zoom_window()))
        .child(btn(close_id, "wc-close", true, WindowControlArea::Close, |w| w.remove_window()))
}

/// Handles left mouse-down on a titlebar drag region (Linux / macOS).
/// On Wayland, calling `start_window_move()` on the first press makes the compositor grab the
/// pointer and swallow the subsequent `on_click`, so `on_click(click_count == 2)` never fires.
/// Detecting double-press right inside `mouse_down` (both `e.click_count >= 2` and a 400 ms
/// fallback for compositors that reset click_count across `wl_pointer.leave/enter`) makes
/// double-click-to-maximize/restore work reliably everywhere.
pub(crate) fn handle_drag_mouse_down(e: &MouseDownEvent, window: &mut Window) {
    use std::sync::Mutex;
    use std::time::{Duration, Instant};
    static LAST_DOWN: Mutex<Option<Instant>> = Mutex::new(None);
    let now = Instant::now();
    let double = if let Ok(mut last) = LAST_DOWN.lock() {
        let is_double = e.click_count >= 2
            || last.is_some_and(|t| now.duration_since(t) <= Duration::from_millis(400));
        *last = if is_double { None } else { Some(now) };
        is_double
    } else {
        e.click_count >= 2
    };
    if double {
        window.zoom_window();
    } else {
        window.start_window_move();
    }
}

/// Makes an empty titlebar spacer draggable on every platform: `WindowControlArea::Drag` for
/// Windows (`WM_NCHITTEST` -> `HTCAPTION`, Aero Snap + native double-click) and
/// `handle_drag_mouse_down` (drag + double-click maximize/restore) for Linux/macOS.
pub(crate) fn window_drag(d: Stateful<Div>) -> Stateful<Div> {
    if cfg!(target_os = "windows") {
        d.window_control_area(WindowControlArea::Drag)
    } else {
        d.on_mouse_down(MouseButton::Left, |e, window, _| handle_drag_mouse_down(e, window))
    }
}

impl Lfly {
    fn top_bar(&self, window: &Window, panel_open: bool, cx: &mut Context<Self>) -> impl IntoElement {
        let (text, text2, text3, look) = {
            let l = self.look.read(cx);
            (l.scheme.text, l.scheme.text2, l.scheme.text3, l.glass())
        };
        let n = self.nav.read(cx);
        let (can_back, can_forward, on_search) = (n.can_back(), n.can_forward(), n.route == Route::Search);
        let on_lyrics = n.route == Route::Lyrics;
        let nav = self.nav.clone();
        let (n1, n2, n3) = (nav.clone(), nav.clone(), nav);
        let maximized = window.is_maximized();
        // The lyrics page is dark in every look: light window buttons on it.
        let (win_text, win_text2) = if on_lyrics { (white(), white().opacity(0.7)) } else { (text, text2) };
        let view = cx.entity_id();
        div()
            .id("topbar")
            .absolute()
            .top_0()
            .left_0()
            .right_0()
            // GPUI lets clicks through to what is under an element unless told: the strip
            // covers the page as Tauri's sticky bar does (the wheel still scrolls it).
            .block_mouse_except_scroll()
            .flex()
            .items_center()
            .gap(px(TOP_GAP))
            .pt(px(14.))
            .px(px(24.))
            .pb(px(10.))
            // The padding above the buttons moves the window too: it is where people grab it.
            .child(window_drag(div().id("drag-top").absolute().top_0().left_0().right_0().h(px(14.))))
            // The back/forward pair (App.svelte `.nav-pair`): a glass pill, 3 px around 32 px discs.
            .child(
                div()
                    .relative()
                    .flex_none()
                    .rounded_full()
                    .child(glass::glass_layer(look, px(19.), glass::Pointer::default()))
                    .child(
                        div()
                            .relative()
                            .flex()
                            .gap(px(2.))
                            .p(px(3.))
                            .child(round("back", "back", !can_back, text, view, move |_, _, cx| n1.update(cx, |n, cx| n.go_back(cx))))
                            .child(round("forward", "forward", !can_forward, text, view, move |_, _, cx| n2.update(cx, |n, cx| n.go_forward(cx)))),
                    ),
            )
            // On the Search page the pill folds away (its own field is there), and comes back.
            .child({
                    div()
                        .id("search-pill")
                        .relative()
                        .h(px(38.))
                        .flex_shrink(1.)
                        .min_w_0()
                        .rounded_full()
                        .overflow_hidden()
                        .cursor_pointer()
                        .on_click(move |_, _, cx| n3.update(cx, |n, cx| n.go(Route::Search, cx)))
                        .child(glass::glass_layer(look, px(19.), glass::Pointer::default()))
                        .child(
                            div()
                                .relative()
                                .size_full()
                                .flex()
                                .items_center()
                                .gap(px(10.))
                                .pl(px(15.))
                                .pr(px(8.))
                                .text_size(px(13.5))
                                .text_color(text2)
                                .child(icon("search", 16., text2))
                                .child(div().flex_1().truncate().child(crate::i18n::tr("Cosa vuoi ascoltare?")))
                                .child(
                                    div()
                                        .flex_none()
                                        .text_size(px(10.5))
                                        .font_weight(FontWeight::SEMIBOLD)
                                        .text_color(text3)
                                        .bg(text.opacity(0.08))
                                        .rounded_full()
                                        .px(px(9.))
                                        .py(px(5.))
                                        .child(if cfg!(target_os = "macos") { "⌘K" } else { "Ctrl K" }),
                                ),
                        )
                        .with_spring("search-pill-fold", SpringAnimation::new(crate::motion::SNAPPY).to(!on_search), |d, p| {
                            // Opacity and a slide only (no size per frame): it keeps its width while it
                            // fades, and gives its place (to the free space after it) once gone.
                            let k = p.0.clamp(0., 1.);
                            let gone = k < 0.01;
                            d.w(px(if gone { 0. } else { SEARCH_PILL_W }))
                                .when(gone, |d| d.ml(px(-TOP_GAP)).invisible())
                                .left(px(-TOP_GAP * (1. - k)))
                                .opacity(k)
                        })
            })
            // The free space moves the window (Tauri: data-tauri-drag-region).
            .child(window_drag(div().id("drag").flex_1().h(px(38.))))
            // With the panel open the window controls sit at its top instead.
            .when(!panel_open && !SYSTEM_WINDOW_BUTTONS, |d| d.child(window_controls("tb", maximized, win_text, win_text2)))
    }

    /// The Console's strip: the headphones, "Flying back" to the app, at the top left, after the system's
    /// own buttons where it has them; the free space moves the window; our window buttons.
    fn console_strip(&self, window: &Window, cx: &mut Context<Self>) -> impl IntoElement {
        let (text, text2, accent) = {
            let l = self.look.read(cx);
            (l.scheme.text, l.scheme.text2, l.scheme.accent.hsla(1.))
        };
        let maximized = window.is_maximized();
        let nav = self.nav.clone();
        div()
            .absolute()
            .top_0()
            .left_0()
            .right_0()
            .h(px(crate::console::STRIP_H))
            .px(px(12.))
            .pl(px(if SYSTEM_WINDOW_BUTTONS && !window.is_fullscreen() { 84. } else { 12. }))
            .flex()
            .items_center()
            .gap(px(10.))
            .child(
                div()
                    .id("console-leave")
                    .group("console-leave")
                    .h(px(36.))
                    .pl(px(6.))
                    .pr(px(14.))
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .rounded_full()
                    .cursor_pointer()
                    .bg(text.opacity(0.08))
                    .border_1()
                    .border_color(text.opacity(0.1))
                    .hover(|s| s.bg(text.opacity(0.16)))
                    .tooltip(crate::console::tip(crate::i18n::t("Torna all'app")))
                    .on_click(move |_, _, cx| nav.update(cx, |n, cx| n.leave_console(cx)))
                    .child(div().size(px(26.)).rounded_full().flex().items_center().justify_center().bg(accent).child(icon("headphones", 15., black())))
                    .child(div().text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).text_color(text).child(crate::i18n::tr("Flying back"))),
            )
            .child(window_drag(div().id("console-drag").flex_1().h(px(38.))))
            .when(!SYSTEM_WINDOW_BUTTONS, |d| d.child(window_controls("cs", maximized, text, text2)))
    }

    fn show_collection(&mut self, source: Source, name: Option<String>, cx: &mut Context<Self>) -> AnyElement {
        self.collection.update(cx, |c, cx| c.show(source, name, cx));
        cached(&self.collection)
    }

    fn page(&mut self, cx: &mut Context<Self>) -> AnyElement {
        let route = self.nav.read(cx).page_route();
        if route != Route::Settings {
            self.settings_shown = false;
        }
        let text3 = self.look.read(cx).scheme.text3;
        match route {
            Route::Home => cached(&self.home),
            Route::Album { id, name } => self.show_collection(Source::Album(id), Some(name), cx),
            Route::Playlist { id, name, local } => {
                self.show_collection(if local { Source::Local(id) } else { Source::Playlist(id) }, Some(name), cx)
            }
            Route::Liked => self.show_collection(Source::Liked, None, cx),
            Route::Downloads => self.show_collection(Source::Downloads, None, cx),
            Route::Artist { id, name } => {
                self.artist.update(cx, |a, cx| a.show(id, name, cx));
                cached(&self.artist)
            }
            Route::Search => cached(&self.search),
            Route::Library => cached(&self.library_page),
            Route::Chat => cached(&self.chat),
            Route::Lyrics => cached(&self.lyrics_page),
            Route::Console => cached(&self.console),
            Route::Settings => {
                // Read again what it shows each time it opens.
                if !self.settings_shown {
                    self.settings_shown = true;
                    self.settings.update(cx, |s, cx| s.refresh(cx));
                }
                cached(&self.settings)
            }
            other => div()
                .size_full()
                .pt(px(80.))
                .px(px(28.))
                .flex()
                .flex_col()
                .gap(px(6.))
                .child(div().text_size(px(28.)).font_weight(FontWeight::BOLD).child(match other {
                    Route::Settings => crate::i18n::tr("Impostazioni"),
                    _ => "",
                }))
                .child(div().text_color(text3).child(crate::i18n::tr("Questa pagina non è ancora stata portata nella versione nativa.")))
                .into_any_element(),
        }
    }
}

impl Lfly {
    /// App.svelte's two LFly Connect dialogs: a device asking to control this computer, and this
    /// computer pairing with a device of another account. Both show the code to compare.
    fn update_dialog(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        use crate::updater::{UpdateState, UpdaterModel};
        let updater = UpdaterModel::try_entity(cx)?;
        let (open, state) = {
            let m = updater.read(cx);
            (m.prompt_open, m.state.clone())
        };
        if !open {
            return None;
        }
        let (update, progress, failed) = match state {
            UpdateState::Available(u) => (u, None, None),
            UpdateState::Downloading(u, p) => (u, Some(p), None),
            UpdateState::Failed(e, Some(u)) => (u, None, Some(e)),
            _ => return None,
        };
        let s = self.look.read(cx).scheme.clone();
        let (accent, on) = (s.accent.hsla(1.), s.on_accent.hsla(1.));
        let btn = |id: &'static str, label: SharedString, primary: bool, disabled: bool| {
            div()
                .id(id)
                .flex_1()
                .min_h(px(40.))
                .flex()
                .items_center()
                .justify_center()
                .rounded_full()
                .text_size(px(13.))
                .font_weight(FontWeight::SEMIBOLD)
                .when(disabled, |d| d.opacity(0.45))
                .when(!disabled, |d| d.cursor_pointer())
                .when(primary, |d| d.bg(accent).text_color(on))
                .when(!primary, |d| {
                    d.bg(s.text.opacity(0.08))
                        .text_color(s.text)
                        .border_1()
                        .border_color(s.glass_border)
                        .hover(|d| d.bg(s.text.opacity(0.14)))
                        .active(|d| d.bg(s.text.opacity(0.25)))
                })
                .child(label)
        };
        let (u1, u2) = (updater.clone(), updater);
        let downloading = progress.is_some();
        let notes: String = update.notes.lines().take(6).collect::<Vec<_>>().join("\n");
        let primary_label: SharedString = match progress {
            Some(p) => crate::i18n::trf("Scarico… {0}%", &[&((p * 100.).round() as u32)]).into(),
            None => crate::i18n::tr("Aggiorna ora").into(),
        };
        Some(
            crate::motion::scrim_in(div()
                .id("update-scrim")
                .absolute()
                .inset_0()
                .occlude()
                .bg(black().opacity(0.42))
                .flex()
                .items_center()
                .justify_center()
                .p(px(16.))
                .child(crate::motion::card_in(
                    div()
                        .w(px(440.))
                        .pt(px(26.))
                        .px(px(24.))
                        .pb(px(22.))
                        .rounded(px(28.))
                        .bg(s.surface.hsla(0.95))
                        .border_1()
                        .border_color(s.glass_border)
                        .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(24.)), blur_radius: px(60.), spread_radius: px(0.), inset: false }])
                        .flex()
                        .flex_col()
                        .gap(px(12.))
                        .child(
                            div()
                                .flex()
                                .items_center()
                                .gap(px(12.))
                                .child(div().size(px(40.)).rounded_full().flex().items_center().justify_center().bg(accent).child(icon("download", 18., on)))
                                .child(
                                    div()
                                        .flex()
                                        .flex_col()
                                        .child(div().text_size(px(17.)).font_weight(FontWeight::BOLD).text_color(s.text).child(crate::i18n::trf("LFly {0} disponibile", &[&update.version])))
                                        .child(div().text_size(px(12.5)).text_color(s.text2).child(crate::i18n::trf("Versione attuale: {0}", &[&env!("CARGO_PKG_VERSION")]))),
                                ),
                        )
                        .when(!notes.is_empty(), |d| {
                            d.child(div().p(px(12.)).rounded(px(14.)).bg(s.text.opacity(0.05)).text_size(px(12.5)).line_height(px(18.)).text_color(s.text2).child(notes))
                        })
                        .when_some(progress, |d, p| {
                            d.child(
                                div()
                                    .h(px(6.))
                                    .w_full()
                                    .rounded_full()
                                    .bg(s.text.opacity(0.12))
                                    .overflow_hidden()
                                    // The fill glides to each new step (a spring keeps its pace between them).
                                    .child(div().h_full().rounded_full().bg(accent).with_spring("upd-fill", SpringAnimation::new(crate::motion::SMOOTH).to(p.clamp(0., 1.)), |d, v| {
                                        d.w(relative(v.clamp(0., 1.)))
                                    })),
                            )
                        })
                        .when_some(failed, |d, e| d.child(div().text_size(px(12.)).text_color(rgb(0xff6b6b)).child(e)))
                        .child(
                            div()
                                .flex()
                                .gap(px(10.))
                                .w_full()
                                .child(btn("upd-later", crate::i18n::tr("Più tardi").into(), false, downloading).when(!downloading, |b| b.on_click(move |_, _, cx| u1.update(cx, |u, cx| u.put_off(cx)))))
                                .child(btn("upd-now", primary_label, true, downloading).when(!downloading, |b| b.on_click(move |_, _, cx| u2.update(cx, |u, cx| u.install(cx))))),
                        ),
                    "update-card",
                )), "update-in")
                .into_any_element(),
        )
    }

    fn pair_dialog(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let connect = crate::connect::ConnectModel::try_entity(cx)?;
        let (request, pairing) = {
            let c = connect.read(cx);
            (c.request.clone(), c.pairing.clone())
        };
        let s = self.look.read(cx).scheme.clone();
        let (accent, on) = (s.accent.hsla(1.), s.on_accent.hsla(1.));
        let (badge, title, text, code, asking) = match (request, pairing) {
            (Some(r), _) => (
                "phone",
                crate::i18n::trf("{0} vuole controllare questo computer", &[&r.device_name]),
                crate::i18n::trf("Accetta solo se il codice è lo stesso che vedi su {0}.", &[&r.device_name]),
                r.code,
                true,
            ),
            (None, Some((name, code))) => (
                "devices",
                crate::i18n::trf("Abbinamento con {0}", &[&name]),
                crate::i18n::trf("Accetta questo computer su {0}. Il codice deve essere lo stesso su entrambi gli schermi.", &[&name]),
                code,
                false,
            ),
            _ => return None,
        };
        let btn = |id: &'static str, label: &'static str, primary: bool| {
            div()
                .id(id)
                .flex_1()
                .max_w(px(if asking { 400. } else { 200. }))
                .min_h(px(40.))
                .flex()
                .items_center()
                .justify_center()
                .rounded_full()
                .text_size(px(13.))
                .font_weight(FontWeight::SEMIBOLD)
                .cursor_pointer()
                .when(primary, |d| d.bg(accent).text_color(on))
                .when(!primary, |d| d.bg(s.text.opacity(0.08)).text_color(s.text).border_1().border_color(s.glass_border).hover(|d| d.bg(s.text.opacity(0.14))).active(|d| d.bg(s.text.opacity(0.25))))
                .child(label)
        };
        let (c1, c2, c3) = (connect.clone(), connect.clone(), connect);
        let actions = if asking {
            div()
                .flex()
                .justify_center()
                .gap(px(10.))
                .w_full()
                .child(btn("pair-no", crate::i18n::tr("Rifiuta"), false).on_click(move |_, _, cx| c1.update(cx, |c, cx| c.answer(false, cx))))
                .child(btn("pair-yes", crate::i18n::tr("Accetta"), true).on_click(move |_, _, cx| c2.update(cx, |c, cx| c.answer(true, cx))))
        } else {
            div().flex().justify_center().w_full().child(btn("pair-cancel", crate::i18n::tr("Annulla"), false).on_click(move |_, _, cx| c3.update(cx, |c, cx| c.cancel(cx))))
        };
        Some(
            crate::motion::scrim_in(div()
                .id("pair-scrim")
                .absolute()
                .inset_0()
                .occlude()
                .bg(black().opacity(0.42))
                .flex()
                .items_center()
                .justify_center()
                .p(px(16.))
                .child(crate::motion::card_in(
                    div()
                        .w(px(400.))
                        .pt(px(28.))
                        .px(px(26.))
                        .pb(px(22.))
                        .rounded(px(30.))
                        .bg(s.surface.hsla(0.94))
                        .border_1()
                        .border_color(s.glass_border)
                        .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(24.)), blur_radius: px(60.), spread_radius: px(0.), inset: false }])
                        .flex()
                        .flex_col()
                        .items_center()
                        .text_center()
                        .child(
                            div()
                                .size(px(52.))
                                .mb(px(14.))
                                .rounded_full()
                                .flex()
                                .items_center()
                                .justify_center()
                                .bg(accent)
                                .shadow(vec![BoxShadow { color: accent.opacity(0.4), offset: point(px(0.), px(8.)), blur_radius: px(24.), spread_radius: px(0.), inset: false }])
                                .child(crate::icons::icon(badge, 22., on)),
                        )
                        .child(div().mb(px(8.)).text_size(px(19.)).line_height(px(23.75)).font_weight(FontWeight::BOLD).text_color(s.text).child(title))
                        .child(div().mb(px(20.)).line_height(px(19.5)).text_color(s.text2).child(text))
                        .child(div().mb(px(22.)).flex().justify_center().gap(px(8.)).children(code.chars().enumerate().map(|(k, d)| {
                            let digit = div()
                                .w(px(50.))
                                .h(px(62.))
                                .flex()
                                .items_center()
                                .justify_center()
                                .rounded(px(16.))
                                .bg(s.text.opacity(0.09))
                                .border_1()
                                .border_color(s.glass_border)
                                .text_size(px(30.))
                                .font_weight(FontWeight::BOLD)
                                .text_color(s.text)
                                .child(d.to_string());
                            // The digits come in one after the other.
                            crate::motion::appear(digit, ("pair-digit", k as u64), crate::motion::stagger(k + 1))
                        })))
                        .child(actions),
                    "pair-card",
                )), "pair-in")
                .into_any_element(),
        )
    }

    fn where_pill(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        if let Some(social) = crate::social::SocialModel::try_entity(cx) {
            let jam = social.read(cx).jam.clone();
            if jam.is_active() {
                let (bg, fg) = (rgb(0x22c55e), black());
                let label = match &jam {
                    crate::social::JamSession::Host { friend_name, .. } => {
                        crate::i18n::trf("Jam con {0} · Host", &[friend_name])
                    }
                    crate::social::JamSession::Guest { host_name, .. } => {
                        crate::i18n::trf("Jam con {0} · Ospite", &[host_name])
                    }
                    crate::social::JamSession::Idle => String::new(),
                };
                let nav = self.nav.clone();
                let s_leave = social.clone();
                return Some(
                    div()
                        .absolute()
                        .left_0()
                        .right_0()
                        .bottom(px(12. + 76. + 8.))
                        .flex()
                        .justify_center()
                        .child(crate::motion::appear(
                            div()
                                .id("jam-where-pill")
                                .occlude()
                                .flex()
                                .items_center()
                                .gap(px(8.))
                                .py(px(5.))
                                .pl(px(11.))
                                .pr(px(6.))
                                .rounded_full()
                                .bg(bg)
                                .text_color(fg)
                                .text_size(px(12.))
                                .font_weight(FontWeight::SEMIBOLD)
                                .shadow(vec![BoxShadow { color: Hsla::from(bg).opacity(0.4), offset: point(px(0.), px(6.)), blur_radius: px(20.), spread_radius: px(0.), inset: false }])
                                .cursor_pointer()
                                .on_click(move |_, _, cx| nav.update(cx, |n, cx| n.go(Route::Chat, cx)))
                                .child(crate::icons::icon("radio", 13., fg))
                                .child(label)
                                .child(crate::connect::bars(fg, 10., None))
                                .child(
                                    div()
                                        .id("jam-pill-leave")
                                        .px(px(8.))
                                        .py(px(2.))
                                        .rounded_full()
                                        .bg(black().opacity(0.16))
                                        .text_size(px(11.))
                                        .font_weight(FontWeight::BOLD)
                                        .cursor_pointer()
                                        .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                                        .on_click(move |_, _, cx| {
                                            cx.stop_propagation();
                                            s_leave.update(cx, |s, cx| s.leave_jam(cx));
                                        })
                                        .child(crate::i18n::tr("Esci")),
                                ),
                            "jam-where-in",
                            0,
                        ))
                        .into_any_element(),
                );
            }
        }
        let following = crate::connect::ConnectModel::try_entity(cx)?.read(cx).following.clone()?;
        // Spotify's green strip: where the music plays, in its colour.
        let (accent, on) = (crate::connect::green(), black());
        let ui = self.ui.clone();
        Some(
            div()
                .absolute()
                .left_0()
                .right_0()
                .bottom(px(12. + 76. + 8.))
                .flex()
                .justify_center()
                .child(crate::motion::appear(
                    div()
                        .id("where")
                        .occlude()
                        .flex()
                        .items_center()
                        .gap(px(7.))
                        .py(px(6.))
                        .pl(px(10.))
                        .pr(px(14.))
                        .rounded_full()
                        .bg(accent)
                        .text_color(on)
                        .text_size(px(12.))
                        .font_weight(FontWeight::SEMIBOLD)
                        .shadow(vec![BoxShadow { color: accent.opacity(0.4), offset: point(px(0.), px(6.)), blur_radius: px(20.), spread_radius: px(0.), inset: false }])
                        .cursor_pointer()
                        .on_click(move |_, _, cx| ui.update(cx, |u, cx| u.toggle_panel(crate::ui::SidePanel::Devices, cx)))
                        .child(crate::icons::icon(crate::connect::kind_icon(&following.kind), 13., on))
                        .child(crate::i18n::trf("In riproduzione su {0}", &[&following.name]))
                        .child(crate::connect::bars(on, 10., None)),
                    "where-in",
                    0,
                ))
                .into_any_element(),
        )
    }
}

/// The store key of the window's size (this window's own: Tauri does not keep one).
const WINDOW_KEY: &str = "native-window";

/// The window's last size and whether it was maximized.
fn saved_window() -> Option<(f32, f32, bool)> {
    let v = lfly_core::store::get(WINDOW_KEY).ok().flatten()?;
    let n = |k: &str| v.get(k).and_then(|x| x.as_f64()).map(|x| x as f32);
    Some((n("width")?, n("height")?, v.get("maximized").and_then(|m| m.as_bool()).unwrap_or(false)))
}

/// LFLY_ROUTE's pages (`examples/ids.rs` prints real ids).
fn test_route(r: &str) -> Option<Route> {
    let (k, id) = r.split_once(':').unwrap_or((r, ""));
    match k {
        "home" => Some(Route::Home),
        "search" => Some(Route::Search),
        "liked" => Some(Route::Liked),
        "downloads" => Some(Route::Downloads),
        "library" => Some(Route::Library),
        "chat" => Some(Route::Chat),
        "settings" => Some(Route::Settings),
        "lyrics" => Some(Route::Lyrics),
        "console" => Some(Route::Console),
        "nowplaying" => Some(Route::NowPlaying),
        "album" => Some(Route::Album { id: id.into(), name: String::new() }),
        "playlist" => Some(Route::Playlist { id: id.into(), name: String::new(), local: false }),
        "local" => Some(Route::Playlist { id: id.into(), name: String::new(), local: true }),
        "artist" => Some(Route::Artist { id: id.into(), name: String::new() }),
        _ => None,
    }
}

/// Sets [slot] to [v]; true when it changed (the view must then be told: cached views draw again
/// only when notified).
fn put<T: PartialEq>(slot: &mut T, v: T) -> bool {
    if *slot == v {
        return false;
    }
    *slot = v;
    true
}

/// A child view laid out at its parent's size and redrawn only when it changed.
fn cached<V: Render>(e: &Entity<V>) -> AnyElement {
    e.clone().cached(StyleRefinement::default().size_full()).into_any_element()
}

/// App.svelte's fold: cubic-bezier(0.32, 0.72, 0, 1), 460 ms.
const FOLD: crate::motion::CubicBezier = crate::motion::CubicBezier::new(0.32, 0.72, 0., 1.);

impl Render for Lfly {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // Modalità Ambient: asked from the menu, opened here (it needs the window); while it is
        // open it is all the window draws.
        if crate::standby::take_request(cx) {
            crate::standby::open(self.core.clone(), self.model.clone(), self.lyrics_data.clone(), self.covers_all.clone(), window, cx);
        }
        // (Nothing left to play: back to the window, as the phone leaves Ambient.)
        if crate::standby::view(cx).is_some() && self.model.read(cx).current().is_none() {
            crate::standby::close(window, cx);
        }
        if let Some(sb) = crate::standby::view(cx) {
            return div().size_full().relative().font_family(self.font.clone()).bg(black()).child(sb).child(self.toasts.clone()).children(self.pair_dialog(cx)).children(crate::web_runtime::dialog(&self.look.read(cx).scheme.clone(), cx)).into_any_element();
        }
        let size = content_size(window);
        let scene_img = self.look.update(cx, |l, cx| l.scene(size, cx));
        let scene_change = self.scene_swap.track(scene_img.as_ref().map_or(0, |i| i.id()), scene_img.clone(), crate::motion::ARRIVE_MS);
        if scene_change.is_some() {
            window.request_animation_frame();
        }
        let scene_t = scene_change.as_ref().map_or(1., |(p, _)| crate::motion::enter(*p));
        let scene_prev = scene_change.and_then(|(_, prev)| prev);
        let scene_layer = |b: Arc<Image>| div().absolute().inset_0().child(img(b).size_full().object_fit(ObjectFit::Fill));
        let (bg, text) = {
            let s = &self.look.read(cx).scheme;
            (s.bg.hsla(1.), s.text)
        };
        let (win_w, win_h) = (f32::from(size.width), f32::from(size.height));
        let (panel, sidebar_wide) = {
            let u = self.ui.read(cx);
            (u.panel, u.sidebar_wide)
        };
        let side_wide = self.ui.read(cx).side_wide(win_w);
        // ui.compact: a window 900 px wide or less; the panel then floats over the page.
        let compact = win_w <= 900.;

        // App.svelte: --side-w: clamp(232px, 19vw, 280px), 88 px folded; --panel-w:
        // clamp(288px, 24vw, 360px); both columns ease to their width.
        let side_target = if side_wide { (win_w * 0.19).clamp(232., 280.) } else { 88. };
        let panel_target = if panel.is_some() && !compact { (win_w * 0.24).clamp(288., 360.) } else { 0. };
        let side = self.side_w.get_or_insert(Tween::still(side_target));
        let reduce = crate::prefs::Prefs::reduce_motion(cx);
        let fold_ms = if reduce { 1. } else { 460. };
        side.retarget(side_target, fold_ms, &FOLD);
        let side_w = side.value(&FOLD);
        let pw = self.panel_w.get_or_insert(Tween::still(panel_target));
        pw.retarget(panel_target, fold_ms, &FOLD);
        let panel_w = pw.value(&FOLD);
        if panel_target > 0. {
            self.panel_open_w = panel_target;
        }
        let folding = self.side_w.is_some_and(|t| t.running()) || self.panel_w.is_some_and(|t| t.running());

        // The panel's content flies in from 24 px to the right (260 ms) and back out.
        let panel_open = panel.is_some();
        if panel_open != self.panel_shown {
            self.panel_shown = panel_open;
            self.panel_motion = Some((std::time::Instant::now(), panel_open));
        }
        let panel_t = match self.panel_motion {
            Some((at, opening)) => {
                let p = if reduce { 1. } else { (at.elapsed().as_secs_f64() / 0.26).min(1.) };
                if p >= 1. {
                    self.panel_motion = None;
                    None
                } else {
                    let e = crate::motion::CUBIC_OUT;
                    Some(if opening { e.at(p) } else { e.at(1. - p) } as f32)
                }
            }
            None => None,
        };
        let show_panel = panel_open || panel_t.is_some();

        self.sidebar.update(cx, |s, cx| {
            if put(&mut s.wide, side_wide) | put(&mut s.can_toggle, !compact && !(sidebar_wide && !side_wide)) {
                cx.notify();
            }
        });
        self.right_panel.update(cx, |r, cx| {
            if put(&mut r.floating, compact) {
                cx.notify();
            }
        });
        let stage_w = win_w - side_w - panel_w;
        // The pages lay themselves out for the width they are going to have: while the columns
        // fold (460 ms) they reflow once, not on every frame (Home's tiles jumped 3 → 2 → 1
        // columns and its shelves re-snapped whenever a panel opened or the sidebar folded).
        let page_w = win_w - side_target - panel_target;
        let bar_w = (stage_w - 24.).min(1180.);
        // The sizes the views lay themselves out by; a change redraws them.
        self.bar.update(cx, |b, cx| {
            if put(&mut b.width, bar_w) {
                cx.notify();
            }
        });
        self.home.update(cx, |h, cx| {
            if put(&mut h.width, win_w) | put(&mut h.page_width, page_w) {
                cx.notify();
            }
        });
        self.collection.update(cx, |c, cx| {
            if put(&mut c.width, win_w) {
                cx.notify();
            }
        });
        self.library_page.update(cx, |l, cx| {
            if put(&mut l.page_width, page_w) {
                cx.notify();
            }
        });
        self.settings.update(cx, |s, cx| {
            if put(&mut s.page_width, page_w) {
                cx.notify();
            }
        });
        self.search.update(cx, |s, cx| {
            if put(&mut s.width, win_w) | put(&mut s.page_width, page_w) {
                cx.notify();
            }
        });
        self.chat.update(cx, |c, cx| {
            if put(&mut c.page_width, page_w) {
                cx.notify();
            }
        });
        self.artist.update(cx, |a, cx| {
            if put(&mut a.width, win_w) | put(&mut a.page_width, page_w) | put(&mut a.height, win_h) {
                cx.notify();
            }
        });
        self.now_playing.update(cx, |n, cx| {
            if put(&mut n.width, win_w) | put(&mut n.height, win_h) {
                cx.notify();
            }
        });
        self.lyrics_page.update(cx, |l, cx| {
            if put(&mut l.width, win_w) | put(&mut l.page_width, page_w) | put(&mut l.height, win_h) {
                cx.notify();
            }
        });
        let retheme = crate::console::set_theme(&self.look.read(cx).scheme);
        // The Console has the whole window.
        self.console.update(cx, |c, cx| {
            if put(&mut c.page_width, win_w) | put(&mut c.height, win_h) || retheme {
                cx.notify();
            }
            if retheme {
                c.repaint(cx);
            }
        });

        // The full player flies in from 60 px below and fades (420 ms, cubicOut), and back out.
        let on_np = self.nav.read(cx).route == Route::NowPlaying;
        if on_np != self.np_shown {
            self.np_shown = on_np;
            self.np_motion = Some((std::time::Instant::now(), on_np));
            if on_np {
                self.now_playing.update(cx, |n, _| n.opened());
            }
        }
        let np_t = match self.np_motion {
            Some((at, opening)) => {
                let p = if reduce { 1. } else { (at.elapsed().as_secs_f64() / 0.42).min(1.) };
                if p >= 1. {
                    self.np_motion = None;
                    None
                } else {
                    let e = crate::motion::CUBIC_OUT;
                    Some(if opening { e.at(p) } else { e.at(1. - p) } as f32)
                }
            }
            None => None,
        };
        let page_route = self.nav.read(cx).page_route();
        let page_t = match &self.page_at {
            Some((r, _)) if *r != page_route => {
                // The live row's bars belonged to the page before.
                crate::track_row::eq_begin();
                self.page_at = Some((page_route, std::time::Instant::now()));
                Some(0.)
            }
            Some((_, at)) => {
                // A short fade only under reduce motion.
                let ms = if reduce { crate::motion::MICRO_MS } else { crate::motion::NAV_MS };
                let p = (at.elapsed().as_secs_f32() * 1000. / ms as f32).min(1.);
                (p < 1.).then(|| crate::motion::enter(p))
            }
            None => {
                // The first page is simply there.
                self.page_at = Some((page_route, std::time::Instant::now() - std::time::Duration::from_secs(1)));
                None
            }
        };
        // On: the page comes in from the right; back: from the left.
        let page_dir = if reduce { 0. } else { f32::from(self.nav.read(cx).dir) };
        // The live row's bars (track_row::eq_overlay): this view redraws 30 times a second for
        // them, the page under them is not drawn again.
        let accent = self.look.read(cx).scheme.accent.hsla(1.);
        let eq_moving = !reduce && { let m = self.model.read(cx); m.playing() && m.active };
        // Not under the full player: the overlay is not drawn there.
        if eq_moving && self.nav.read(cx).route != Route::NowPlaying && crate::track_row::eq_shown() && !self.eq_tick {
            self.eq_tick = true;
            cx.spawn(async move |this, cx| {
                cx.background_executor().timer(std::time::Duration::from_millis(33)).await;
                let _ = this.update(cx, |this, cx| {
                    this.eq_tick = false;
                    cx.notify();
                });
            })
            .detach();
        }
        if np_t.is_some() || panel_t.is_some() || folding || page_t.is_some() {
            window.request_animation_frame();
        }
        let show_np = on_np || np_t.is_some();
        // Under the full player the shell is not drawn at all: its glass and bar would be
        // drawn, captured and blurred for nothing.
        // The Console is a mode of its own: the whole window, no sidebar, top bar or player bar;
        // the headphones at the top left lead back.
        let console_mode = self.nav.read(cx).route == Route::Console && !on_np;
        // Into the Console and back: the one coming fades in (from a little lower) over the
        // other's place, which is already gone.
        if console_mode != self.console_shown {
            self.console_shown = console_mode;
            self.console_motion = Some((std::time::Instant::now(), console_mode));
        }
        let console_t = match self.console_motion {
            Some((at, entering)) => {
                let p = (at.elapsed().as_secs_f32() * 1000. / crate::motion::NAV_MS as f32).min(1.);
                if p >= 1. {
                    self.console_motion = None;
                    None
                } else {
                    window.request_animation_frame();
                    Some((crate::motion::enter(p), entering))
                }
            }
            None => None,
        };
        let shell_t = console_t.filter(|c| !c.1).map_or(1., |c| c.0);
        let console_in_t = console_t.filter(|c| c.1).map_or(1., |c| c.0);
        let mode_rise = if reduce { 0. } else { crate::motion::ENTER_RISE * 2. };
        let show_shell = (!on_np || np_t.is_some()) && !console_mode;

        let (nb, nf) = (self.nav.clone(), self.nav.clone());
        let flowing = crate::flow::Flow::active(self.look.read(cx));
        let mut root = div()
            .size_full()
            .relative()
            .font_family(self.font.clone())
            .bg(bg)
            .text_color(text)
            // The mouse's side buttons move back and forward, as in a browser.
            .on_mouse_down(MouseButton::Navigate(NavigationDirection::Back), move |_, _, cx| nb.update(cx, |n, cx| n.go_back(cx)))
            .on_mouse_down(MouseButton::Navigate(NavigationDirection::Forward), move |_, _, cx| nf.update(cx, |n, cx| n.go_forward(cx)));
        if show_shell {
            let top = self.top_bar(window, panel_open, cx);
            let page = self.page(cx);
            let t = panel_t.unwrap_or(1.);
            let mut panel_el = show_panel.then(|| {
                div()
                    .absolute()
                    .top_0()
                    .bottom_0()
                    .left(px(24. * (1. - t)))
                    .w_full()
                    .opacity(t)
                    .child(cached(&self.right_panel))
            });
            let mut shell = div()
                .absolute()
                .inset_0()
                .when(shell_t < 1., |d| d.opacity(shell_t).top(px(mode_rise * (1. - shell_t))).bottom(px(-mode_rise * (1. - shell_t))))
                .flex()
                .child(div().w(px(side_w)).flex_none().h_full().pt(px(12.)).pb(px(12.)).pl(px(12.)).child(cached(&self.sidebar)))
                .child(
                    div()
                        .relative()
                        .flex_1()
                        .min_w_0()
                        .h_full()
                        .child(match page_t {
                            Some(t) => div()
                                .size_full()
                                .relative()
                                .left(px(page_dir * crate::motion::NAV_SHIFT * (1. - t)))
                                .opacity(t)
                                .child(page)
                                .into_any_element(),
                            None => page,
                        })
                        .child(crate::track_row::eq_overlay(accent, eq_moving))
                        .child(top)
                        // App.svelte `.bottom`: 12 px from the edges, at most 1180 px, centred.
                        .child(
                            div()
                                .absolute()
                                .left(px(12.))
                                .right(px(12.))
                                .bottom(px(12.))
                                .h(px(76.))
                                .flex()
                                .justify_center()
                                .child(div().relative().h_full().w_full().max_w(px(1180.)).occlude().child(cached(&self.bar))),
                        )
                        // PlayerBar.svelte `.where`: the device this computer controls, above the bar.
                        .children(self.where_pill(cx)),
                );
            if !compact {
                // `.right`: its own column, 12 px in from the top, right and bottom.
                shell = shell.child(
                    div()
                        .w(px(panel_w))
                        .flex_none()
                        .h_full()
                        .overflow_hidden()
                        .child(div().relative().h_full().w(px(self.panel_open_w.max(panel_w).max(1.))).pt(px(12.)).pr(px(12.)).pb(px(12.)).children(panel_el.take().map(|p| {
                            div().relative().size_full().child(p)
                        }))),
                );
            }
            root = root
                // The scene (scene.rs), painted again only on change; Copertina dinamica flows.
                .when(flowing, |d| d.child(div().absolute().inset_0().child(cached(&self.flow))))
                .when(!flowing, |d| d.children(scene_prev.clone().map(scene_layer)).children(scene_img.clone().map(|b| scene_layer(b).opacity(scene_t))))
                .child(shell);
            if compact && show_panel {
                // Narrow window: the panel floats over the page; around it, a veil that closes it.
                let ui = self.ui.clone();
                root = root
                    .child(
                        div()
                            .id("panel-veil")
                            .absolute()
                            .inset_0()
                            .bg(black().opacity(0.32 * t))
                            .occlude()
                            .on_click(move |_, _, cx| ui.update(cx, |u, cx| u.set_panel(None, cx))),
                    )
                    .child(
                        div()
                            .absolute()
                            .top_0()
                            .bottom_0()
                            .right_0()
                            .w(px(372f32.min(win_w)))
                            .p(px(12.))
                            .child(div().relative().size_full().occlude().children(panel_el.take())),
                    );
            }
        }
        if console_mode {
            root = root
                .when(flowing, |d| d.child(div().absolute().inset_0().child(cached(&self.flow))))
                .when(!flowing, |d| d.children(scene_prev.clone().map(scene_layer)).children(scene_img.clone().map(|b| scene_layer(b).opacity(scene_t))))
                .child(
                    div()
                        .absolute()
                        .inset_0()
                        .when(console_in_t < 1., |d| d.opacity(console_in_t).top(px(mode_rise * (1. - console_in_t))).bottom(px(-mode_rise * (1. - console_in_t))))
                        .child(div().absolute().inset_0().child(cached(&self.console)))
                        .child(self.console_strip(window, cx)),
                );
        }
        if show_np {
            let t = np_t.unwrap_or(1.);
            root = root.child(
                div()
                    .absolute()
                    .left_0()
                    .right_0()
                    .top(px(60. * (1. - t)))
                    .h(px(win_h))
                    .opacity(t)
                    .occlude()
                    .child(self.now_playing.clone()),
            );
        }
        // Over everything: the toast (lower over the full player) and the menu.
        self.toasts.update(cx, |t, _| t.raised = !on_np);
        let origin = content_origin(window);
        self.menu.update(cx, |m, _| {
            m.size = size;
            m.origin = origin;
        });
        let content = root
            .child(self.dj_island.clone())
            .child(self.toasts.clone())
            .child(self.menu.clone())
            .children(self.pair_dialog(cx))
            .children(self.update_dialog(cx))
            .children(crate::delete_account::view(cx))
            .children(crate::web_runtime::dialog(&self.look.read(cx).scheme.clone(), cx));
        // Client-decorated Linux windows need WindowBorder for resize handles and cursors;
        // shadow_size(0) keeps the opaque window flush with zero black margin.
        gpui_kit::component::window_border().shadow_size(px(0.)).resize_hit_size(px(8.)).child(content).into_any_element()
    }
}

/// The main window is open: from here on a panic is only logged.
static OPENED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// The Windows release has no console: its log goes to `lfly/lfly.log` in the cache folder (only
/// the last run's), panics included.
fn log_to_file(logger: &mut env_logger::Builder) {
    let file = lfly_core::cache_dir().map(|d| d.join("lfly")).and_then(|dir| {
        std::fs::create_dir_all(&dir).ok()?;
        std::fs::File::create(dir.join("lfly.log")).ok()
    });
    if let Some(file) = file {
        logger.target(env_logger::Target::Pipe(Box::new(file)));
    }
    let default = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        log::error!("{info}");
        if !OPENED.load(std::sync::atomic::Ordering::Relaxed) && std::thread::current().name() == Some("main") {
            cannot_start(&info.to_string());
        }
        default(info);
    }));
}

/// Says why LFly does not start: on Windows in a box, as nobody sees its stderr.
fn cannot_start(why: &str) {
    let text = i18n::trf("LFly non parte: {0}", &[&why]);
    eprintln!("{text}");
    #[cfg(windows)]
    {
        #[link(name = "user32")]
        extern "system" {
            fn MessageBoxW(owner: *mut std::ffi::c_void, text: *const u16, caption: *const u16, kind: u32) -> i32;
        }
        const MB_ICONERROR: u32 = 0x10;
        let wide = |s: &str| s.encode_utf16().chain([0]).collect::<Vec<u16>>();
        let (text, caption) = (wide(&text), wide("LFly"));
        // On a thread of its own: the box runs a message loop, and GPUI's windows live on this one.
        let _ = std::thread::spawn(move || {
            // SAFETY: two NUL-terminated strings that outlive the call; no owner window.
            unsafe { MessageBoxW(std::ptr::null_mut(), text.as_ptr(), caption.as_ptr(), MB_ICONERROR) }
        })
        .join();
    }
}

/// One LFly at a time on Windows: a second start brings the open window to the front and ends,
/// as two would play over each other and write the same files. Waits a little for one that is
/// closing or has no window yet. An update is not held back: its installer ends the old one.
#[cfg(windows)]
fn only_one() {
    use std::ffi::c_void;
    #[link(name = "kernel32")]
    extern "system" {
        fn CreateMutexW(attributes: *const c_void, owner: i32, name: *const u16) -> *mut c_void;
        fn GetLastError() -> u32;
        fn CloseHandle(handle: *mut c_void) -> i32;
    }
    #[link(name = "user32")]
    extern "system" {
        fn FindWindowW(class: *const u16, title: *const u16) -> *mut c_void;
        fn IsIconic(window: *mut c_void) -> i32;
        fn ShowWindow(window: *mut c_void, how: i32) -> i32;
        fn SetForegroundWindow(window: *mut c_void) -> i32;
    }
    const ERROR_ALREADY_EXISTS: u32 = 183;
    const SW_RESTORE: i32 = 9;
    let wide = |s: &str| s.encode_utf16().chain([0]).collect::<Vec<u16>>();
    // GPUI's window class, and the title given in `main`.
    let (name, class, title) = (wide("Local\\org.sonora.lfly"), wide("Zed::Window"), wide("LFly"));
    for _ in 0..30 {
        // SAFETY: NUL-terminated strings that outlive the calls; handles only as Windows gave them.
        unsafe {
            let mutex = CreateMutexW(std::ptr::null(), 0, name.as_ptr());
            if mutex.is_null() || GetLastError() != ERROR_ALREADY_EXISTS {
                // Kept open: Windows closes it when this process ends, however it ends.
                return;
            }
            CloseHandle(mutex);
            let window = FindWindowW(class.as_ptr(), title.as_ptr());
            if !window.is_null() {
                if IsIconic(window) != 0 {
                    ShowWindow(window, SW_RESTORE);
                }
                SetForegroundWindow(window);
                std::process::exit(0);
            }
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
    std::process::exit(0);
}

fn main() {
    // Before the log, which would start the other one's file over.
    #[cfg(windows)]
    only_one();
    let mut logger = env_logger::Builder::from_env(env_logger::Env::default().default_filter_or("info"));
    if cfg!(all(windows, not(debug_assertions))) {
        log_to_file(&mut logger);
    }
    logger.init();
    // The language first: the core's messages and the DJ read it too.
    i18n::set_lang(i18n::saved());
    if cfg!(windows) {
        // Moves an older version's start with the session to where it works.
        lfly_core::settings::autostart();
    }
    let (core, updates) = match Core::new() {
        Ok(c) => c,
        Err(e) => {
            log::error!("LFly cannot start: {e}");
            cannot_start(&e.to_string());
            std::process::exit(1);
        }
    };
    gpui_kit::application().with_assets(icons::Assets).run(move |cx: &mut App| {
        if let Err(e) = cx.text_system().add_fonts(FONTS.iter().map(|f| std::borrow::Cow::Borrowed(*f)).collect()) {
            log::warn!("fonts: {e}");
        }
        gpui_kit::init(cx);
        gpui_kit::component::Theme::change(gpui_kit::component::ThemeMode::Dark, None, cx);
        // LFLY_SIZE=WxH (test runs): another window size; otherwise the size it had last time.
        let test_size = std::env::var("LFLY_SIZE").ok().and_then(|v| v.split_once('x').and_then(|(w, h)| Some((w.parse().ok()?, h.parse().ok()?))));
        let saved = test_size.is_none().then(saved_window).flatten();
        let (w, h) = test_size.or(saved.map(|s| (s.0, s.1))).unwrap_or((1100., 720.));
        let bounds = Bounds::centered(None, size(px(w.max(720.)), px(h.max(480.))), cx);
        let options = WindowOptions {
            window_bounds: Some(if saved.is_some_and(|s| s.2) { WindowBounds::Maximized(bounds) } else { WindowBounds::Windowed(bounds) }),
            window_min_size: Some(size(px(720.), px(480.))),
            // Not "lfly" while the Tauri app is the shipped one: the two windows stay apart (KWin rules).
            app_id: Some("lfly-native".into()),
            // The title bar is ours (TitleBar draws the buttons); no second one from the system.
            window_decorations: Some(WindowDecorations::Client),
            ..gpui_kit::component::TitleBar::window_options()
        };
        let options = WindowOptions {
            titlebar: options.titlebar.map(|t| TitlebarOptions {
                // Not drawn (the bar is ours): Alt+Tab, the taskbar and screen sharing show it.
                // macOS stays as it was: its title bar is a real one.
                title: (!cfg!(target_os = "macos")).then(|| "LFly".into()),
                traffic_light_position: Some(point(px(MAC_TRAFFIC_LIGHTS.0), px(MAC_TRAFFIC_LIGHTS.1))),
                ..t
            }),
            ..options
        };
        let model = cx.new(|cx| PlayerModel::new(core.clone(), updates, cx));
        crate::dj::DjModel::new(core.clone(), cx);
        gpui_kit::open_window(options, cx, |window, cx| cx.new(|cx| Lfly::new(core, model, window, cx)))
            .expect("window");
        OPENED.store(true, std::sync::atomic::Ordering::Relaxed);
        cx.activate(true);
    });
}

/// Whether what moves should keep moving: the window is on screen, in front or not (the
/// platform says when it is not presented: minimized, suspended by the compositor). A window
/// only behind the focus, beside the one in use, is still watched.
pub(crate) fn presented(window: &Window) -> bool {
    window.is_visible() || std::env::var_os("LFLY_FORCE_ACTIVE").is_some()
}

/// Whether the window is the one being used.
fn has_focus(window: &Window) -> bool {
    window.is_window_active() || std::env::var_os("LFLY_FORCE_ACTIVE").is_some()
}
