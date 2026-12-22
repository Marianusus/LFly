//! Where the window is (Tauri: nav.svelte.ts): a route and its history, back and forward.

use gpui_kit::*;

#[derive(Clone, Debug, PartialEq)]
#[allow(dead_code)]
pub enum Route {
    Home,
    Search,
    Library,
    /// Friends, 1-to-1 Chat, Now Listening and Chat Jam (chat_page.rs).
    Chat,
    /// The DJ console page (console.rs).
    Console,
    Liked,
    Downloads,
    Playlist { id: String, name: String, local: bool },
    Artist { id: String, name: String },
    Album { id: String, name: String },
    Lyrics,
    NowPlaying,
    Settings,
}

impl Route {
    /// The sidebar item it belongs to (Sidebar.svelte `keyOf`).
    pub fn key(&self) -> String {
        match self {
            Route::Playlist { id, .. } => format!("playlist:{id}"),
            Route::Home => "home".into(),
            Route::Search => "search".into(),
            Route::Library => "library".into(),
            Route::Chat => "chat".into(),
            Route::Console => "console".into(),
            Route::Liked => "liked".into(),
            Route::Downloads => "downloads".into(),
            Route::Artist { .. } => "artist".into(),
            Route::Album { .. } => "album".into(),
            Route::Lyrics => "lyrics".into(),
            Route::NowPlaying => "nowplaying".into(),
            Route::Settings => "settings".into(),
        }
    }
}

pub struct Nav {
    back: Vec<Route>,
    forward: Vec<Route>,
    pub route: Route,
    /// Which way the last move went (1 on, -1 back), for the page's slide.
    pub dir: i8,
}

impl Nav {
    pub fn new() -> Self {
        Self { back: Vec::new(), forward: Vec::new(), route: Route::Home, dir: 1 }
    }

    pub fn go(&mut self, route: Route, cx: &mut Context<Self>) {
        if route == self.route {
            return;
        }
        self.back.push(std::mem::replace(&mut self.route, route));
        self.forward.clear();
        self.dir = 1;
        cx.notify();
    }

    /// The page to show under the full player: the one it was opened from.
    pub fn page_route(&self) -> Route {
        if self.route == Route::NowPlaying {
            self.back.iter().rev().find(|r| **r != Route::NowPlaying).cloned().unwrap_or(Route::Home)
        } else {
            self.route.clone()
        }
    }

    /// Out of the Console's full screen (its headphones): back to the page it was opened from.
    pub fn leave_console(&mut self, cx: &mut Context<Self>) {
        let to = self.back.iter().rev().find(|r| !matches!(r, Route::Console | Route::NowPlaying)).cloned().unwrap_or(Route::Home);
        self.go(to, cx);
    }

    pub fn can_back(&self) -> bool {
        !self.back.is_empty()
    }

    pub fn can_forward(&self) -> bool {
        !self.forward.is_empty()
    }

    pub fn go_back(&mut self, cx: &mut Context<Self>) {
        if let Some(r) = self.back.pop() {
            self.forward.push(std::mem::replace(&mut self.route, r));
            self.dir = -1;
            cx.notify();
        }
    }

    pub fn go_forward(&mut self, cx: &mut Context<Self>) {
        if let Some(r) = self.forward.pop() {
            self.back.push(std::mem::replace(&mut self.route, r));
            self.dir = 1;
            cx.notify();
        }
    }
}
