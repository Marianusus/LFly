//! LFly's core for iPhone, called from Swift through UniFFI: YouTube Music (home, search, albums,
//! playlists), full-length streams in a format AVPlayer plays (AAC first, never Opus/WebM) and
//! synced lyrics. It wraps the desktop's lfly-yt, so both apps resolve songs the same way.
//!
//! A track crosses the bridge as [Song] with its original JSON kept in `raw`, so nothing lfly-yt
//! knows about it is lost on the way back (stream, lyrics).

use std::sync::Arc;

use lfly_yt::{AudioPreference, MediaItem, Track, YtMusic};

uniffi::setup_scaffolding!();

mod connect;
pub use connect::*;

// lfly-core's library, its three-way merge and its sync over LFly Connect, compiled here from the
// desktop's own files (lfly-core itself brings the desktop's audio engine, ONNX and MPRIS, which
// have no place on a phone). One source: a fix there is a fix here. They name each other as
// `crate::library` and so on, hence at the root.
#[path = "../../../desktop/crates/lfly-core/src/lang.rs"]
#[allow(dead_code)]
mod lang;
#[path = "../../../desktop/crates/lfly-core/src/store.rs"]
#[allow(dead_code)]
mod store;
#[path = "../../../desktop/crates/lfly-core/src/library.rs"]
#[allow(dead_code)]
mod library;
#[path = "../../../desktop/crates/lfly-core/src/library_merge.rs"]
#[allow(dead_code)]
mod library_merge;
#[path = "../../../desktop/crates/lfly-core/src/libsync.rs"]
#[allow(dead_code)]
mod libsync;
#[path = "../../../desktop/crates/lfly-core/src/spotify_account.rs"]
#[allow(dead_code)]
mod spotify_account;

#[allow(dead_code)]
mod playlist_mix {
    pub const FILE: &str = "playlist_mixes.json";
    pub fn path(dir: &std::path::Path) -> std::path::PathBuf {
        dir.join(FILE)
    }
}

#[allow(dead_code)]
pub(crate) fn config_dir() -> Option<std::path::PathBuf> {
    std::env::var_os("LFLY_CONFIG_DIR")
        .filter(|v| !v.is_empty())
        .map(std::path::PathBuf::from)
        .or_else(dirs::config_dir)
}

#[allow(dead_code)]
pub(crate) fn data_dir() -> Option<std::path::PathBuf> {
    std::env::var_os("LFLY_DATA_DIR")
        .filter(|v| !v.is_empty())
        .map(std::path::PathBuf::from)
        .or_else(dirs::data_dir)
}

/// The web player's token, as the iPhone's web view read it from open.spotify.com.
#[derive(Debug, Clone, uniffi::Record)]
pub struct SpotifyToken {
    pub access_token: String,
    pub expires_at_ms: Option<i64>,
    pub client_id: Option<String>,
    pub user_agent: String,
}

/// What a Spotify import did.
#[derive(Debug, Clone, uniffi::Record)]
pub struct SpotifySummary {
    pub playlists: u32,
    pub songs: u32,
    pub liked: u32,
    pub new_favorites: u32,
    /// Spotify's account name, when it said.
    pub account_name: Option<String>,
}

/// Brings the Spotify account's playlists (as `spl_<id>`) and Liked Songs (into the favourites)
/// into the library in [library_dir], as the phone and the computer do (lfly-core's
/// spotify_account). [config_dir] keeps the session.
#[uniffi::export(async_runtime = "tokio")]
pub async fn spotify_import(config_dir: String, library_dir: String, sp_dc: String, token: SpotifyToken) -> Result<SpotifySummary> {
    use spotify_account as sa;
    sa::set_config_dir(config_dir.into());
    let mut saved = sa::load().filter(|s| s.sp_dc == sp_dc).unwrap_or_default();
    saved.sp_dc = sp_dc;
    saved.expired = false;
    sa::save(&saved).map_err(|message| CoreError::Failed { message })?;
    let expires = token.expires_at_ms.unwrap_or_else(|| {
        std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64) + 50 * 60_000
    });
    sa::set_token(token.access_token, expires, token.client_id, token.user_agent);
    let http = reqwest::Client::new();
    let summary = sa::sync(&http, std::path::Path::new(&library_dir), |_, _| {}).await.map_err(|e| CoreError::Failed { message: e.to_string() })?;
    Ok(SpotifySummary {
        playlists: summary.playlists as u32,
        songs: summary.songs as u32,
        liked: summary.liked as u32,
        new_favorites: summary.new_favorites as u32,
        account_name: sa::load().and_then(|s| s.name),
    })
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("{message}")]
    Failed { message: String },
}

impl From<lfly_yt::Error> for CoreError {
    fn from(e: lfly_yt::Error) -> Self {
        CoreError::Failed { message: e.to_string() }
    }
}

type Result<T> = std::result::Result<T, CoreError>;

/// A song or video.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Song {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub duration_ms: i64,
    pub cover_url: Option<String>,
    pub is_video: bool,
    /// lfly-yt's own JSON of the track, handed back for streams and lyrics.
    pub raw: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ItemKind {
    Song,
    Album,
    Playlist,
    Artist,
}

/// A card on a shelf or in search results.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Item {
    pub kind: ItemKind,
    /// What opens it: browse id (album, artist) or playlist id; the song's id for songs.
    pub id: String,
    pub title: String,
    pub subtitle: Option<String>,
    pub cover_url: Option<String>,
    pub song: Option<Song>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Shelf {
    pub title: String,
    pub items: Vec<Item>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SearchResult {
    pub top: Option<Item>,
    pub songs: Vec<Song>,
    pub albums: Vec<Item>,
    pub artists: Vec<Item>,
    pub playlists: Vec<Item>,
}

/// An album or playlist page.
#[derive(Debug, Clone, uniffi::Record)]
pub struct SongList {
    pub title: String,
    pub subtitle: Option<String>,
    pub cover_url: Option<String>,
    pub songs: Vec<Song>,
}

/// An artist's page.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Artist {
    pub name: String,
    pub cover_url: Option<String>,
    pub subtitle: Option<String>,
    pub description: Option<String>,
    pub songs: Vec<Song>,
    pub albums: Vec<Item>,
    pub singles: Vec<Item>,
    pub playlists: Vec<Item>,
}

/// The YouTube Music session the sign-in page left (cookies and the page's ids).
#[derive(Debug, Clone, uniffi::Record)]
pub struct Session {
    pub cookie: String,
    pub data_sync_id: Option<String>,
    pub page_id: Option<String>,
    pub auth_user: Option<String>,
    pub visitor_data: Option<String>,
}

/// Who is signed in.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Profile {
    pub name: String,
    pub email: String,
    pub avatar_url: Option<String>,
}

/// A source's health, for the API status in Settings → Avanzate (the phone's ApiHealthSection).
#[derive(Debug, Clone, uniffi::Record)]
pub struct ApiHealth {
    pub name: String,
    /// "ONLINE", "DEGRADED" or "OFFLINE".
    pub status: String,
    pub latency_ms: Option<u64>,
    /// Whether it has been asked at all this session.
    pub used: bool,
    pub last_error: Option<String>,
}

/// A stream to hand to AVPlayer.
#[derive(Debug, Clone, uniffi::Record)]
pub struct AudioStream {
    pub url: String,
    pub mime: String,
    /// Send as the User-Agent header when the source asks for it.
    pub user_agent: Option<String>,
    pub provider: String,
    pub bitrate: u32,
    pub duration_ms: Option<i64>,
}

/// One timed word of a line.
#[derive(Debug, Clone, uniffi::Record)]
pub struct LyricWord {
    pub text: String,
    pub start_ms: i64,
    pub end_ms: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LyricLine {
    pub time_ms: i64,
    pub end_ms: Option<i64>,
    pub text: String,
    /// Real word timings, when the source has them (karaoke without guessing).
    pub words: Vec<LyricWord>,
    /// Background vocals sung over the line.
    pub background: Option<String>,
}

/// A place lyrics come from (lfly-yt's SOURCES), for the source picker.
#[derive(Debug, Clone, uniffi::Record)]
pub struct LyricsSource {
    pub id: String,
    pub label: String,
    pub detail: String,
    /// It times each word.
    pub words: bool,
    /// It needs the listener's PaxSenix key.
    pub needs_key: bool,
}

/// Every lyrics source offered by lfly-yt (including keyed ones).
#[uniffi::export]
pub fn lyrics_sources() -> Vec<LyricsSource> {
    lfly_yt::lyrics::SOURCES
        .iter()
        .map(|s| LyricsSource {
            id: s.id.into(),
            label: s.label.into(),
            detail: s.detail.into(),
            words: s.words,
            needs_key: s.needs_key,
        })
        .collect()
}

/// A regional chart for Europe in the Charts section.
#[derive(Debug, Clone, uniffi::Record)]
pub struct EuropeChart {
    pub code: String,
    pub name: String,
    pub flag: String,
    pub songs: Vec<Song>,
}

/// Charts for the selected country plus top European countries.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ChartsData {
    pub songs: Vec<Song>,
    pub artists: Vec<Item>,
    pub europe: Vec<EuropeChart>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SongLyrics {
    /// Timed lines; empty when only plain text exists.
    pub lines: Vec<LyricLine>,
    pub plain: Option<String>,
    pub source: String,
}

fn song_of(t: &Track) -> Song {
    song(t)
}

fn song(t: &Track) -> Song {
    Song {
        id: t.id.clone(),
        title: t.title.clone(),
        artist: t.artist.clone(),
        album: t.album.clone(),
        duration_ms: t.duration_ms,
        cover_url: t.cover_url.clone(),
        is_video: t.is_video,
        raw: serde_json::to_string(t).unwrap_or_default(),
    }
}

fn track(s: &Song) -> Result<Track> {
    serde_json::from_str(&s.raw).map_err(|e| CoreError::Failed { message: e.to_string() })
}

fn item(m: &MediaItem) -> Option<Item> {
    Some(match m {
        MediaItem::Song(t) => Item {
            kind: ItemKind::Song,
            id: t.id.clone(),
            title: t.title.clone(),
            subtitle: Some(t.artist.clone()),
            cover_url: t.cover_url.clone(),
            song: Some(song(t)),
        },
        MediaItem::Album(a) => Item {
            kind: ItemKind::Album,
            id: a.browse_id.clone()?,
            title: a.title.clone(),
            subtitle: a.artist.clone(),
            cover_url: a.thumbnail_url.clone(),
            song: None,
        },
        MediaItem::Playlist(p) => Item {
            kind: ItemKind::Playlist,
            id: p.detail_id()?.to_string(),
            title: p.title.clone(),
            subtitle: p.author.clone(),
            cover_url: p.thumbnail_url.clone(),
            song: None,
        },
        MediaItem::Artist(a) => Item {
            kind: ItemKind::Artist,
            id: a.browse_id.clone().or_else(|| a.channel_id.clone())?,
            title: a.name.clone(),
            subtitle: a.subtitle.clone(),
            cover_url: a.thumbnail_url.clone(),
            song: None,
        },
    })
}

/// The one object Swift holds: the YouTube Music client and its runtime.
#[derive(uniffi::Object)]
pub struct Core {
    yt: YtMusic,
    http: reqwest::Client,
    /// The account's LFly Connect secret, while signed in.
    secret: std::sync::Mutex<Option<String>>,
    /// Streams already resolved, by song id, with the time (unix s) they stop being good.
    streams: std::sync::Mutex<std::collections::HashMap<String, (AudioStream, u64)>>,
}

fn unix_now() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

/// Duration in milliseconds from `approx_duration_ms`, else from a `dur=<seconds>` URL query param.
fn stream_duration_ms(approx_duration_ms: Option<u64>, url: &str) -> Option<i64> {
    if let Some(ms) = approx_duration_ms.filter(|&d| d > 0).and_then(|d| i64::try_from(d).ok()) {
        return Some(ms);
    }
    let query = url.split_once('?')?.1.split('#').next()?;
    let secs = query
        .split('&')
        .find_map(|kv| kv.strip_prefix("dur="))
        .and_then(|v| v.parse::<f64>().ok())
        .filter(|s| s.is_finite() && *s > 0.0)?;
    Some((secs * 1000.0).round() as i64)
}

/// Until when a stream URL can be reused: googlevideo says it (`expire=`, kept a 10 min
/// margin), other hosts are trusted for 10 minutes.
fn stream_good_until(url: &str) -> u64 {
    let now = unix_now();
    let expire = url
        .split(['?', '&'])
        .find_map(|kv| kv.strip_prefix("expire="))
        .and_then(|v| v.parse::<u64>().ok());
    match expire {
        Some(e) if e > now + 600 => (e - 600).min(now + 4 * 3600),
        Some(_) => now,
        None => now + 600,
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl Core {
    #[uniffi::constructor]
    pub fn new() -> Result<Arc<Self>> {
        let yt = YtMusic::new()?;
        // AVPlayer plays AAC (and Monochrome's AAC/FLAC), not Opus in WebM.
        yt.set_preference(AudioPreference::AacFirst);
        let http = reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(12))
            .connect_timeout(std::time::Duration::from_secs(8))
            .gzip(true)
            .build()
            .map_err(|e| CoreError::Failed { message: e.to_string() })?;
        Ok(Arc::new(Self { yt, http, secret: Default::default(), streams: Default::default() }))
    }

    /// Sets the YouTube Music language (`hl`) and region (`gl`) for catalogue requests.
    pub fn set_locale(&self, hl: String, gl: String) {
        self.yt.set_locale(&hl, &gl);
    }

    pub async fn artist(&self, browse_id: String) -> Result<Artist> {
        let p = self.yt.artist(&browse_id).await?;
        let albums = |v: &[lfly_yt::AlbumSummary]| v.iter().filter_map(|a| item(&MediaItem::Album(a.clone()))).collect();
        Ok(Artist {
            name: p.artist.name.clone(),
            cover_url: p.banner_url.clone().or_else(|| p.artist.thumbnail_url.clone()),
            subtitle: p.monthly_audience.clone().or_else(|| p.subscribers.clone()),
            description: p.description.clone(),
            songs: p.top_songs.iter().map(song).collect(),
            albums: albums(&p.albums),
            singles: albums(&p.singles),
            playlists: p.playlists.iter().filter_map(|x| item(&MediaItem::Playlist(x.clone()))).collect(),
        })
    }

    /// Uses a YouTube Music session (from the sign-in page) for every request, after checking
    /// it with YouTube Music; `None` signs out.
    pub async fn set_session(&self, session: Option<Session>) -> Result<Option<Profile>> {
        let Some(s) = session else {
            self.yt.set_account(None);
            *self.secret.lock().unwrap() = None;
            return Ok(None);
        };
        let account = lfly_yt::Account {
            cookie: s.cookie,
            data_sync_id: s.page_id.clone().or_else(|| lfly_yt::account::normalize_data_sync_id(s.data_sync_id.as_deref())),
            page_id: s.page_id,
            auth_user: s.auth_user,
            visitor_data: s.visitor_data,
        };
        if lfly_yt::account::sapisid_from(&account.cookie).is_none() {
            return Err(CoreError::Failed { message: "no Google session".into() });
        }
        let info = self.yt.account_info(&account).await?;
        *self.secret.lock().unwrap() = account.connect_secret();
        self.yt.set_account(Some(account));
        Ok(Some(Profile { name: info.name, email: info.email, avatar_url: info.avatar_url }))
    }

    /// The signed-in account's liked songs on YouTube Music ("LM").
    pub async fn liked_songs(&self) -> Result<Vec<Song>> {
        Ok(self.yt.playlist("LM").await?.tracks.iter().map(song).collect())
    }

    /// The signed-in account's playlists on YouTube Music.
    pub async fn account_playlists(&self) -> Result<Vec<Item>> {
        Ok(self.yt.library_playlists().await?.into_iter().filter_map(|p| item(&MediaItem::Playlist(p))).collect())
    }

    /// What YouTube Music plays after this song (autoplay, the ∞ in the queue).
    pub async fn up_next(&self, song: Song) -> Result<Vec<Song>> {
        let t = track(&song)?;
        let Some(id) = t.video_id() else { return Ok(Vec::new()) };
        Ok(self.yt.up_next(id).await?.iter().filter(|x| x.id != song.id).map(song_of).collect())
    }

    /// The signed-in account's LFly Connect secret (devices of the same account trust each other).
    pub fn connect_secret(&self) -> Option<String> {
        self.secret.lock().unwrap().clone()
    }

    pub async fn home(&self) -> Result<Vec<Shelf>> {
        let shelves = self.yt.home().await?;
        Ok(shelves
            .iter()
            .map(|s| Shelf { title: s.title.clone(), items: s.items.iter().filter_map(item).collect() })
            .filter(|s| !s.items.is_empty())
            .collect())
    }

    pub async fn search(&self, query: String) -> Result<SearchResult> {
        let r = self.yt.search(&query).await?;
        let wrap = |m: MediaItem| item(&m);
        Ok(SearchResult {
            top: r.top.as_ref().and_then(item),
            songs: r.songs.iter().map(song).collect(),
            albums: r.albums.into_iter().filter_map(|a| wrap(MediaItem::Album(a))).collect(),
            artists: r.artists.into_iter().filter_map(|a| wrap(MediaItem::Artist(a))).collect(),
            playlists: r.playlists.into_iter().filter_map(|p| wrap(MediaItem::Playlist(p))).collect(),
        })
    }

    pub async fn album(&self, browse_id: String) -> Result<SongList> {
        let p = self.yt.album(&browse_id).await?;
        Ok(SongList {
            title: p.album.title.clone(),
            subtitle: p.album.artist.clone(),
            cover_url: p.album.thumbnail_url.clone(),
            // Album tracks often carry no cover of their own: the album's.
            songs: p
                .tracks
                .iter()
                .map(|t| {
                    let mut s = song(t);
                    if s.cover_url.is_none() {
                        s.cover_url = p.album.thumbnail_url.clone();
                    }
                    s
                })
                .collect(),
        })
    }

    pub async fn playlist(&self, id: String) -> Result<SongList> {
        let p = self.yt.playlist(&id).await?;
        Ok(SongList {
            title: p.playlist.title.clone(),
            subtitle: p.playlist.author.clone(),
            cover_url: p.playlist.thumbnail_url.clone(),
            songs: p.tracks.iter().map(song).collect(),
        })
    }

    /// The full-length stream from the chosen source (see [set_playback_source]); one resolved
    /// before (a replay, a prefetch) is reused while its URL is good.
    pub async fn stream(&self, song: Song) -> Result<AudioStream> {
        if let Some(s) = self.cached_stream(&song.id) {
            return Ok(s);
        }
        let s = self.yt.resolve_stream(&track(&song)?).await?;
        let duration_ms = stream_duration_ms(s.approx_duration_ms, &s.url);
        let s = AudioStream {
            url: s.url,
            mime: s.mime,
            user_agent: s.user_agent,
            provider: s.provider,
            bitrate: s.bitrate,
            duration_ms,
        };
        let until = stream_good_until(&s.url);
        let mut cache = self.streams.lock().unwrap_or_else(|e| e.into_inner());
        if cache.len() > 200 {
            let now = unix_now();
            cache.retain(|_, (_, t)| *t > now);
        }
        cache.insert(song.id.clone(), (s.clone(), until));
        Ok(s)
    }

    /// Every stream and lyrics source with its status and last latency.
    pub fn api_health(&self) -> Vec<ApiHealth> {
        self.yt
            .health()
            .into_iter()
            .map(|h| ApiHealth {
                name: h.name,
                status: match h.status {
                    lfly_yt::HealthStatus::Online => "ONLINE",
                    lfly_yt::HealthStatus::Degraded => "DEGRADED",
                    lfly_yt::HealthStatus::Offline => "OFFLINE",
                }
                .into(),
                latency_ms: h.latency_ms,
                used: h.last_checked_ms.is_some(),
                last_error: h.last_error,
            })
            .collect()
    }

    /// Forgets a song's stream (its URL was refused).
    pub fn forget_stream(&self, song_id: String) {
        self.streams.lock().unwrap_or_else(|e| e.into_inner()).remove(&song_id);
    }

    /// Where songs play from first, by the phone's names: "AUTO" (YouTube Music and Monochrome
    /// together, Monochrome preferred if it answers soon after), "YOUTUBE_MUSIC", "MONOCHROME".
    /// Changing it drops the streams resolved so far.
    pub fn set_playback_source(&self, name: String) {
        self.yt.set_playback_source(lfly_yt::PlaybackSource::from_name(&name));
        self.streams.lock().unwrap_or_else(|e| e.into_inner()).clear();
    }

    /// Installs a PO token session minted by the hidden WebView (visitor id, `/player` token,
    /// stream-url token). Without one the player asks YouTube anonymously, as before.
    pub fn set_po_session(&self, visitor: String, player_token: String, stream_token: String) {
        self.yt.set_po_session(visitor, player_token, stream_token);
    }

    /// Forgets the PO token session (Wi-Fi, or BotGuard unavailable).
    pub fn clear_po_session(&self) {
        self.yt.clear_po_session();
    }

    /// Whether YouTube refused the visitor and the WebView should mint a fresh one.
    pub fn take_po_renewal(&self) -> bool {
        self.yt.take_po_renewal()
    }

    fn cached_stream(&self, id: &str) -> Option<AudioStream> {
        let cache = self.streams.lock().unwrap_or_else(|e| e.into_inner());
        cache.get(id).filter(|(_, until)| *until > unix_now()).map(|(s, _)| s.clone())
    }

    /// Applies the listener's lyrics configuration: source order, disabled sources, whether
    /// word-by-word answers take priority, and optional PaxSenix API key.
    pub fn set_lyrics_config(
        &self,
        order: Vec<String>,
        disabled: Vec<String>,
        prefer_words: bool,
        paxsenix_key: Option<String>,
    ) {
        self.yt.set_lyrics_prefs(lfly_yt::lyrics::LyricsPrefs {
            order,
            off: disabled,
            words_first: prefer_words,
            paxsenix_key: paxsenix_key.map(|k| k.trim().to_string()).filter(|k| !k.is_empty()),
        });
    }

    /// Typeahead search suggestions for a partial query.
    pub async fn search_suggestions(&self, query: String) -> Result<Vec<String>> {
        Ok(self.yt.suggestions(&query).await?)
    }

    /// Likes or unlikes a song on YouTube Music when signed in (no-op if signed out or non-YT id).
    pub async fn set_like(&self, song_id: String, liked: bool) -> Result<()> {
        if self.yt.account().is_none() {
            return Ok(());
        }
        let bare = song_id.trim().strip_prefix("yt_").unwrap_or(song_id.trim());
        if !lfly_yt::parse::is_valid_video_id(bare) {
            return Ok(());
        }
        self.yt.rate(&song_id, if liked { Some(true) } else { None }).await?;
        Ok(())
    }

    /// YouTube Music charts (`FEmusic_charts`) for `country` (ISO-3166 alpha-2, e.g. "IT", "US"),
    /// plus top European charts.
    pub async fn charts(&self, country: String) -> Result<ChartsData> {
        let gl = normalize_country(&country);
        const EUROPE: &[(&str, &str, &str)] = &[
            ("IT", "Italia", "🇮🇹"),
            ("GB", "Regno Unito", "🇬🇧"),
            ("FR", "Francia", "🇫🇷"),
            ("DE", "Germania", "🇩🇪"),
            ("ES", "Spagna", "🇪🇸"),
            ("RO", "Romania", "🇷🇴"),
        ];

        let primary_fut = fetch_charts_root(&self.http, &gl);
        let mut europe_futs = tokio::task::JoinSet::new();
        for &(code, name, flag) in EUROPE {
            if code == gl {
                continue;
            }
            let http = self.http.clone();
            europe_futs.spawn(async move {
                let res = fetch_charts_root(&http, code).await;
                (code, name, flag, res)
            });
        }

        let primary_root = primary_fut.await?;
        let (songs, artists) = parse_charts_root(&primary_root);

        let mut europe_map: std::collections::HashMap<&'static str, Vec<Song>> = std::collections::HashMap::new();
        if EUROPE.iter().any(|(c, _, _)| *c == gl) {
            europe_map.insert(
                EUROPE.iter().find(|(c, _, _)| *c == gl).unwrap().0,
                songs.iter().take(15).cloned().collect(),
            );
        }
        while let Some(joined) = europe_futs.join_next().await {
            if let Ok((code, _, _, Ok(root))) = joined {
                let (csongs, _) = parse_charts_root(&root);
                if !csongs.is_empty() {
                    europe_map.insert(code, csongs.into_iter().take(15).collect());
                }
            }
        }
        let europe = EUROPE
            .iter()
            .filter_map(|&(code, name, flag)| {
                europe_map.remove(code).filter(|s| !s.is_empty()).map(|s| EuropeChart {
                    code: code.to_string(),
                    name: name.to_string(),
                    flag: flag.to_string(),
                    songs: s,
                })
            })
            .collect();

        Ok(ChartsData { songs, artists, europe })
    }

    /// The song's lyrics; [source] (an id of [lyrics_sources]) asks that source only, none the
    /// usual race between them all. Uses lock-free per-call dispatch so concurrent calls never race.
    pub async fn lyrics(&self, song: Song, source: Option<String>) -> Result<Option<SongLyrics>> {
        let t = track(&song)?;
        let found = match source.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            Some(only) => self.yt.lyrics_from_source(&t, only).await,
            None => self.yt.lyrics(&t).await,
        };
        let Some(l) = found? else { return Ok(None) };
        Ok(Some(SongLyrics {
            lines: l
                .lines
                .iter()
                .map(|x| LyricLine {
                    time_ms: x.time_ms,
                    end_ms: x.end_ms,
                    text: x.text.clone(),
                    words: x
                        .word_timings
                        .as_ref()
                        .map(|ws| ws.iter().map(|w| LyricWord { text: w.text.clone(), start_ms: w.start_ms, end_ms: w.end_ms }).collect())
                        .unwrap_or_default(),
                    background: x.background.clone(),
                })
                .collect(),
            plain: l.plain_lyrics.clone(),
            source: l.source.clone(),
        }))
    }
}

fn normalize_country(country: &str) -> String {
    let clean: String = country.trim().chars().filter(|c| c.is_ascii_alphabetic()).take(2).collect();
    if clean.len() == 2 {
        clean.to_ascii_uppercase()
    } else {
        "IT".to_string()
    }
}

async fn fetch_charts_root(http: &reqwest::Client, gl: &str) -> Result<serde_json::Value> {
    let body = serde_json::json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": "1.20240722.01.00",
                "hl": "en",
                "gl": gl
            }
        },
        "browseId": "FEmusic_charts"
    });
    let resp = http
        .post("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
        .header("Content-Type", "application/json")
        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
        .header("Origin", "https://music.youtube.com")
        .header("Referer", "https://music.youtube.com/")
        .json(&body)
        .send()
        .await
        .map_err(|e| CoreError::Failed { message: e.to_string() })?;
    let status = resp.status();
    if !status.is_success() {
        return Err(CoreError::Failed { message: format!("FEmusic_charts HTTP {status}") });
    }
    resp.json::<serde_json::Value>()
        .await
        .map_err(|e| CoreError::Failed { message: e.to_string() })
}

fn parse_charts_root(root: &serde_json::Value) -> (Vec<Song>, Vec<Item>) {
    let page = lfly_yt::parse::home_page(root);
    let mut songs = Vec::new();
    let mut seen_songs = std::collections::HashSet::new();
    let mut artists = Vec::new();
    let mut seen_artists = std::collections::HashSet::new();

    for shelf in page.shelves {
        for media in shelf.items {
            match media {
                MediaItem::Song(t) => {
                    if seen_songs.insert(t.id.clone()) {
                        songs.push(song(&t));
                    }
                }
                MediaItem::Artist(_) => {
                    if let Some(it) = item(&media) {
                        if seen_artists.insert(it.id.clone()) {
                            artists.push(it);
                        }
                    }
                }
                _ => {}
            }
        }
    }

    if songs.is_empty() {
        for t in lfly_yt::parse::search_tracks(root) {
            if seen_songs.insert(t.id.clone()) {
                songs.push(song(&t));
            }
        }
    }
    if artists.is_empty() {
        for a in lfly_yt::parse::search_artists(root, 20) {
            if let Some(it) = item(&MediaItem::Artist(a)) {
                if seen_artists.insert(it.id.clone()) {
                    artists.push(it);
                }
            }
        }
    }

    songs.truncate(30);
    artists.truncate(20);
    (songs, artists)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lyrics_sources_exposes_all_sources_with_needs_key() {
        let sources = lyrics_sources();
        assert_eq!(sources.len(), lfly_yt::lyrics::SOURCES.len());
        assert!(sources.iter().any(|s| s.needs_key && s.id == "PAXSENIX_SPOTIFY"));
        assert!(sources.iter().any(|s| s.needs_key && s.id == "PAXSENIX_MUSIXMATCH"));
        assert!(sources.iter().any(|s| !s.needs_key && s.id == "LRCLIB"));
    }

    #[test]
    fn set_lyrics_config_updates_yt_prefs() {
        let core = Core::new().unwrap();
        core.set_lyrics_config(
            vec!["LRCLIB".into(), "GENIUS".into()],
            vec!["KUGOU".into()],
            true,
            Some("  secret-key  ".into()),
        );
        let prefs = core.yt.lyrics_prefs();
        assert_eq!(prefs.order, vec!["LRCLIB", "GENIUS"]);
        assert_eq!(prefs.off, vec!["KUGOU"]);
        assert!(prefs.words_first);
        assert_eq!(prefs.paxsenix_key.as_deref(), Some("secret-key"));
    }

    #[test]
    fn normalize_country_handles_valid_and_invalid() {
        assert_eq!(normalize_country("it"), "IT");
        assert_eq!(normalize_country(" gb "), "GB");
        assert_eq!(normalize_country(""), "IT");
        assert_eq!(normalize_country("1"), "IT");
    }

    #[test]
    fn parse_charts_root_extracts_songs_and_artists() {
        let mock = serde_json::json!({
            "contents": {
                "singleColumnBrowseResultsRenderer": {
                    "tabs": [{
                        "tabRenderer": {
                            "content": {
                                "sectionListRenderer": {
                                    "contents": [{
                                        "musicCarouselShelfRenderer": {
                                            "header": {
                                                "musicCarouselShelfBasicHeaderRenderer": {
                                                    "title": { "runs": [{ "text": "Top songs" }] }
                                                }
                                            },
                                            "contents": [{
                                                "musicResponsiveListItemRenderer": {
                                                    "flexColumns": [
                                                        {
                                                            "musicResponsiveListItemFlexColumnRenderer": {
                                                                "text": {
                                                                    "runs": [{
                                                                        "text": "Test Track",
                                                                        "navigationEndpoint": {
                                                                            "watchEndpoint": { "videoId": "dQw4w9WgXcQ" }
                                                                        }
                                                                    }]
                                                                }
                                                            }
                                                        },
                                                        {
                                                            "musicResponsiveListItemFlexColumnRenderer": {
                                                                "text": { "runs": [{ "text": "Test Artist" }] }
                                                            }
                                                        }
                                                    ]
                                                }
                                            }]
                                        }
                                    }]
                                }
                            }
                        }
                    }]
                }
            }
        });
        let (songs, artists) = parse_charts_root(&mock);
        assert_eq!(songs.len(), 1);
        assert_eq!(songs[0].id, "yt_dQw4w9WgXcQ");
        assert_eq!(songs[0].title, "Test Track");
        assert!(artists.is_empty());
    }

    #[test]
    fn stream_duration_ms_uses_approx_or_dur_query_param() {
        assert_eq!(
            stream_duration_ms(Some(248_000), "https://rr1.googlevideo.com/videoplayback?dur=120.5"),
            Some(248_000)
        );
        assert_eq!(
            stream_duration_ms(None, "https://rr1.googlevideo.com/videoplayback?expire=1700000000&dur=248.661&itag=140"),
            Some(248_661)
        );
        assert_eq!(
            stream_duration_ms(Some(0), "https://example.com/audio?xdur=99&dur=12.5#t=1"),
            Some(12_500)
        );
        assert_eq!(stream_duration_ms(None, "https://example.com/audio?dur=0"), None);
        assert_eq!(stream_duration_ms(None, "https://example.com/audio.mp4"), None);
    }

    #[test]
    fn core_set_locale_updates_yt_client() {
        let core = Core::new().unwrap();
        assert_eq!(core.yt.locale(), ("en".to_string(), "US".to_string()));
        core.set_locale("it".into(), "IT".into());
        assert_eq!(core.yt.locale(), ("it".to_string(), "IT".to_string()));
    }
}
