# Changelog

All notable changes to **LFly** (`org.sonora.android`).

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow the app's `versionName`.

> **Newer versions (v1.9 – v1.10.2.7 and desktop-v0.2.0 – desktop-v0.3.1):** see the [**GitHub Releases**](https://github.com/Marianusus/LFly/releases) page for full per-release notes.

## [1.8] — 2026-11-07

**LFly for computer, and your library on both.** Updates directly over v1.3.1–v1.7.1 and keeps your data.

### Added

- **LFly for computer** (Linux, Windows, macOS; installers in the `desktop-v0.1.1` release): YouTube Music, lyrics word by word, the phone's themes and Liquid Glass, downloads, Automix, Discord, Spotify import, Spicetify Marketplace themes. It speaks LFly Connect: control the phone from the computer, move the music between them, and the watch sees it too.
- **Library sync with the computer** (Settings → Account): favourites, playlists and history stay the same on phone and computer while both are on the same Wi-Fi with the same YouTube Music account. Nothing to set up; deletions travel too. Only devices of your account get it, never ones paired with a code.
- **Sync through Google Drive** (optional, same place): for phone and computer far apart; needs a one-time Google Cloud setup (see the computer app's README).

### Fixed

- **LFly Connect**: a phone now reaches a computer that announces IPv6 or loopback addresses too (it picks the network's IPv4 address).

## [1.7.1] — 2026-11-06

**Cast that plays, an equalizer that works everywhere, and USB DACs.** Updates directly over v1.3.1–v1.7 and keeps your data.

### Added

- **USB DAC output** (Android 14+, at the bottom of the equalizer): songs reach the DAC in their own format, without Android's resampling, bit-perfect when the equalizer is on Flat. The DAC sets the volume: turn it down before enabling.

### Fixed

- **Cast**: choosing a Chromecast or Cast speaker now moves the music there. The phone keeps the queue (next, previous, shuffle, autoplay) and serves each song to the Cast device over your Wi-Fi, downloads included; play, pause and seek work from the app, and picking the phone again brings the music back. No second Cast notification, and disconnecting closes the player on the TV.
- **Equalizer**: the band sliders and the bass knob follow your finger instead of jumping or sticking.
- **Equalizer**: the sound is now shaped by LFly itself instead of the phone's audio effects, which some phones (Samsung's among them) overrode; it sounds the same on every output, rounds off loud peaks instead of distorting, and on Flat leaves the audio untouched.

## [1.7] — 2026-11-06

**Your watch, your other devices, Spotify and Discord, and a living background.** Updates directly over v1.3.1–v1.6.1 and keeps your data.

### Added

- **Wear OS app**, bundled with the phone app: a Spotify-style player with the cover, controls, volume on the crown, your library and playlists, the queue, the device picker, and a tile. The watch can also play the music itself on Bluetooth earbuds.
- **LFly Connect**: see the other LFly players on your network and move the music between them, as with Spotify Connect.
- **Spotify account** (Settings → Account): sign in on Spotify's own page and import every playlist; your Liked Songs join your favourites. A second import updates the playlists instead of copying them.
- **Discord**: show what you are listening to on your profile, as LFly or as Spotify, with the cover.
- **Merge playlists**: from a playlist's menu, add the songs of other playlists, without duplicates.
- **Dynamic cover** appearance: the playing cover, blurred and slowly flowing behind the whole app, the lyrics and Ambient.

### Changed

- **Settings** rebuilt like the iPhone's: a short list of topics, each on its own page.
- **Songs start faster**: YouTube Music and the lossless source are asked together, and a lossless source that does not answer is left alone for ten minutes instead of making every song wait.
- **Ambient**: a tap brings the controls up over the cover, so the lyric stays readable.
- **Output icons** show the kind of device you are playing on.

### Fixed

- Covers that went blank after reinstalling LFly (songs whose downloaded files were deleted) come back from the internet.

> The Spotify and Discord features use your own session, as their web and mobile apps do. Neither service offers an official way for an app like LFly to do this, so use them at your own risk.

## [1.6.1] — 2026-11-04

**Move your data between installs.** Updates directly over v1.3.1–v1.6.

### Added

- **Export data / Import data** (Settings → General → Data): one `.lfly` file with your playlists, favourites, history, stats, mixes, playlist Mix settings, followed artists, dislikes, settings and Automix analyses. Importing replaces this install's data and restarts LFly. Downloaded songs, voices and the YouTube Music sign-in are not included.

## [1.6] — 2026-11-04

**Your YouTube Music account, transition effects and a club DJ.** Updates directly over v1.3.1–v1.5 and keeps your data.

### Added

- **YouTube Music account**: sign in on Google's own page inside the app (LFly never sees the password). Several accounts and Brand channels, encrypted on the phone and never backed up. Settings → Music → YouTube Music account.
- **Library sync**: your YouTube Music playlists come in as LFly playlists and Liked Music joins your favourites. The heart likes the song on YouTube Music too, and songs added to an imported playlist are added there.
- **Transition effects**, as in Spotify's Mix editor: echo, delay, reverb and noise, vinyl stop and spinback, beat loops and a loop roll. Auto mixes use them.
- **Opening animation**: the new icon draws itself, once per launch.
- **Timed YouTube Music lyrics**, line by line, when YouTube has them.

### Changed

- **New app icon**, adaptive and themed.
- **DJ**: always mixes like a club DJ, picks songs that match in tempo and key, and talks at every new block.
- **Saved mixes** work like playlists: rename, reorder, add or remove songs, Mix.
- **Queue**: hold a song to move it; hold it still to open its menu.
- **Home**: a compact resume card and cleaner section titles.
- **Playlist analysis** keeps going when you leave the app and never starts over.

### Fixed

- No second heard twice at the start of a mix.
- The DJ's voice no longer goes silent after the first block, and autoplay no longer takes over.
- The YouTube Music and YouTube captions lyrics sources found nothing for YouTube songs.

## [1.5] — 2026-11-03

**DJ mixing, playlist Mix and a talking DJ.** Updates directly over v1.3.1–v1.4 and keeps your data.

### Added

- **Automix**: on-device beat tracking (Beat This) lines up the bars of two songs. A mix runs for 16 bars (8, 4 or 2 when there is no room), at most 35 seconds and a fifth of the song, over the outgoing song's outro. The next song's intro plays in full and its drop lands as the old song leaves. Tempos up to 10% apart are matched, then eased back at 0.5% per second.
- **Transition styles**: Auto, Fade, Bass swap, EQ swap, Filter and Rise (Settings → Music → Playback & Queue). Bass swap and EQ swap keep both songs at full level and hand them over with a three-band EQ and resonant filters.
- **Playlist Mix**: a **Mix** button in your own playlists, a row with both songs' BPM and Camelot key between every two songs, and **Smart reorder** by tempo and key.
- **Transition editor**: both waveforms with the mix shaded, drag-to-bar mix points, presets drawn as their curves (Auto, Fade, Rise, Blend, Wave, Melt, Slam, No transition), length in bars, beatmatching, custom volume, EQ and filters, preview, undo and redo.
- **DJ**: themed blocks that start from your most played songs and flow by tempo and style, introduced by a voice in a Siri-style island under the camera. The card sits under "For you" on Home.
- **Natural DJ voices**: Piper neural voices in Italian, English and Romanian, downloaded on demand (about 60–70 MB each) and then used offline; Google network voices and the phone's voices as fallback. Settings → Music → Playback & Queue → DJ voice.
- **Sleep timer** and **playback speed** in the player menu, and an optional crossfade.
- The seek bar shows where the next mix will happen.

### Changed

- **Playlist screen**: artwork, title and owner, then one action row with download, Mix, shuffle and a round Play button; slimmer song rows, with favourites in the ⋯ menu.
- **Media3** 1.5.0 → 1.8.0, which fixes a crash on speed changes.
- Settings pickers (language, country, transition style) now have an opaque background.

### Fixed

- No gap any more when one song hands over to the next, and no flam when the next song comes in: the second player starts muted and lines itself up first, and tempo changes no longer drain the audio buffer.
- A beat the tracker missed no longer shifts the bar count during a mix.

### Assets

- `LFly-v1.5.apk` — universal, **147,783,302 bytes**, SHA-256 `f916624609d2be734d5ac46728eab4d00bded7086042eae4bc65ed2743c6c08b`
- `LFly-v1.5-arm64.apk` — arm64-v8a only, **73,165,108 bytes**, SHA-256 `d517c4f47f23f7cbd327a61d237c6419aa79a1ed1b8b2b7ab75f183c6844e7a5`
- `versionCode 7` / `versionName 1.5`. **672 unit tests green**; release APKs verified with `apksigner` (v1/v2/v3) and `zipalign`. The APKs are larger than 1.4 because they carry the beat-tracking model and the on-device voice engine.

### Install

```bash
adb install -r "LFly-v1.5.apk"          # universal
adb install -r "LFly-v1.5-arm64.apk"    # smaller, arm64 phones
```

Debug builds (v1.0–v1.3, and the development builds) still need the one-time uninstall described under 1.3.1.

## [1.4] — 2026-11-01

**Android Auto, ambient mode and new settings.** Updates directly over v1.3.1 and v1.3.2 and keeps your data.

### Added

- **Android Auto**: browse Home, Favorites, Playlists and Downloads, with History, Charts and Mixes inside Home, plus search. Playback uses the same queue and source choice as the phone. Tested on the Desktop Head Unit, not in a real car. An APK installed outside Google Play needs **Unknown sources** in Android Auto's developer settings.
- **Ambient mode**: a StandBy-style landscape screen with the cover, a large clock and animated synced lyrics. Open it by rotating the phone with the full player open, or from the ⋯ menu. The screen stays on while it is open.
- **Rotation setting**: Settings → Appearance → *Open Ambient by rotating your phone*.
- **Developer info** under Settings → General, with the app version read from the build.

### Changed

- **Settings**: rebuilt as an Apple-style grouped list. Options are unchanged. Tapping anywhere on a toggle row now switches it.
- **Controllers**: stop from an external controller now pauses, and repeat and shuffle can no longer be changed from outside the app.

### Fixed

- **Search keyboard**: it closes when you pick a track and no longer appears over the full player or reopens when the screen is recreated.

### Assets

- `LFly-v1.4.apk` — universal, **50,714,149 bytes**, SHA-256 `612d36180319be245b0f3fbd9318ad148bb261143eff049dbd9b59bcbc6fad9a`
- `LFly-v1.4-arm64.apk` — arm64-v8a only, **28,857,158 bytes**, SHA-256 `cdedb779258ccbb76b99db1cb5bc14e0cff85ae5f3958134eab8eafccdc580c8`
- `versionCode 6` / `versionName 1.4`. **541 unit tests green**; release APKs verified with `apksigner` (v1/v2/v3) and `zipalign`.

### Install

```bash
adb install -r "LFly-v1.4.apk"          # universal
adb install -r "LFly-v1.4-arm64.apk"    # smaller, arm64 phones
```

Debug builds (v1.0–v1.3) still need the one-time uninstall described under 1.3.1.

## [1.3.2] — 2026-11-01

**Reliability and player fixes** — recommended over v1.3.1. Updates directly over v1.3.1 and keeps your data.

### Added

- **Audio source choice on downloaded tracks**: the YouTube Music / Monochrome picker now also appears on downloaded and locally matched tracks. While online, a pinned source plays instead of the local copy; offline, the local copy keeps playing; Auto restores the local copy.

### Changed

- **Full player**: removed the collapse arrow and the top handle. Close the player with the Android Back button or gesture.

### Fixed

- **Library data protection**: favorites, playlists, history, stats, mixes, followed artists and the download list are synced to disk with a backup. An unreadable file is recovered from its backup and kept aside instead of being overwritten by the next save.
- **Save order**: an older snapshot can no longer overwrite a newer one.
- **Wrong track playing**: a slow artwork load from a previous request can no longer replace the track you just selected.
- **Tap-through on the full player**: taps on empty areas no longer reach the screen underneath.
- **Endless loading**: a connection lost mid-response now returns an error to search, lyrics and import calls.
- **Service binding leak**: one long-lived connection instead of a new one per track.
- **Prefetch**: the data source is closed on errors too.
- **Party**: guests must introduce themselves before commands are accepted, and artwork from peers is limited to web URLs.

### Assets

- `LFly-v1.3.2.apk` — universal, **50,656,468 bytes**, SHA-256 `4a49711013dbb63203aaeabe493d91d440ec7e39be925943ad46120c748adc1d`
- `LFly-v1.3.2-arm64.apk` — arm64-v8a only, **28,803,573 bytes**, SHA-256 `e704dfc5cb58b8f2a7739033dfb1b55e6486d08a86004ef3002948758f0196fb`
- `versionCode 5` / `versionName 1.3.2`. **516 unit tests green**; release APKs verified with `apksigner` (v1/v2/v3) and `zipalign`.

### Install

```bash
adb install -r "LFly-v1.3.2.apk"          # universal
adb install -r "LFly-v1.3.2-arm64.apk"    # smaller, arm64 phones
```

Debug builds (v1.0–v1.3) still need the one-time uninstall described under 1.3.1.

## [1.3.1] — 2026-10-28

**Release-signing build** — recommended over v1.3.

- **New release signing key**: RSA 4096, certificate SHA-256 `c3052d60d391f706351f16074900d5b3790ea67cf4250aa2548475438c7c1644`, separate from the Android debug key.
- `assembleRelease` with `debuggable=false`; APK Signature Scheme **v1 + v2 + v3**.
- **`useLegacyPackaging`** for native libraries: smaller, more compatible APKs.
- **Two assets**:
  - `LFly-v1.3.1.apk` — universal, **50,652,372 bytes**, SHA-256 `2b046deebeefe52480e5c544501b5cf6b3446118de5d4b4d671f9af8bfffa160`
  - `LFly-v1.3.1-arm64.apk` — arm64-v8a only, **28,799,477 bytes**, SHA-256 `52b8d18b6b2b0d364fc7a007cd6709970abbac3f0c933c60b24c16a47d5fdee0`
- **Breaking for previous debug users (v1.0–v1.3)**: uninstall `org.sonora.android` before installing v1.3.1; the signing key changed. Uninstalling removes app data (favorites, downloads, history). New installs are unaffected.
- Same feature set as v1.3. `versionCode 4` / `versionName 1.3.1`.
- **502 unit tests green**; release APK verified with `apksigner` (v1/v2/v3) and `zipalign`.

### Install

```bash
adb uninstall org.sonora.android   # only when upgrading from a debug build (v1.0–v1.3)
adb install -r "LFly-v1.3.1.apk"          # universal
adb install -r "LFly-v1.3.1-arm64.apk"    # smaller, arm64 phones
```

## [1.3] — 2026-10-23

> **Superseded by 1.3.1.** v1.3 is debug-signed; uninstall it before installing v1.3.1.

**LFly v1.3** · `versionCode 3` · `minSdk 26` / `targetSdk 35` · 502 unit tests green.

This release rolls up everything built since **v1.1**: the Now Playing V2 redesign, the new Home, editorial library collections, the offline-lyrics manager, multi-artist/search work, the BitChord-style queue and menus, real Liquid Glass chrome, and a large batch of playback and stability fixes.

### Now Playing V2

- **Full-bleed artwork** — the sharp cover dissolves into a full-screen blurred copy of the same artwork (`DstIn` mask from 76%) with a continuous scrim across the cover/controls boundary. No hard edge, no colour band.
- **Measured marquee title** — long titles scroll BitChord-style instead of being clipped or mis-centred.
- **Karaoke lyric strip above the timeline** — word-by-word accent sweep with glow, animated line changes (slide, fade, micro-scale), respecting *Highlight lines* and *Reduce motion*.
- **Inline queue that morphs** — the cover shrinks into the 48 dp header thumbnail, the queue takes the cover's place, and the transport deck stays visible. One 420 ms progress drives the transition; **Clear** removes all upcoming tracks; drag works in both *Next* and *Radio*.
- **BitChord-style track menu** — shared by the player, rows and search: artwork header, flat grouped actions, download state, play-next/queue, open album/artist, an **Information** sub-page (album, release year, duration, plays, source, type), EQ/DSP, share and source.
- **Metadata resolution** — `/player` Android, VisionOS and iOS clients are tried independently; release year is resolved from the album header first, then album detail/search; 24 h caching only when the year is known, with retry when the menu opens.
- **Audio-output sheet** — flat output rows, active output disabled with a check, system volume, Equalizer/DSP and a Cast sub-menu with disconnect. Refreshes on audio callbacks, headset/HDMI/ACL/noisy broadcasts and delayed re-reads.
- **Held track menu** — compact long-press overlay, distinct from the ⋯ sheet, with contextual actions for playlist/queue removal and *Play now*.
- **Artist credits** — multi-artist parsing (`ArtistCredits`) that never splits names such as *Tyler, The Creator*, *Earth, Wind & Fire* or *R&B*; inline links are active only in the large player, with *Open artist* still available as an explicit action.
- **Artist hero fade** — the YouTube artist photo now dissolves into a blurred 64 dp copy inside the 420 dp hero, with a continuous scrim into the canvas, a 140 dp top scrim and a white back arrow.

### Home

- **Apple-design hierarchy** — “Your listening, now”: resume hero, 3×3 paginated *Most played* shelf, On Repeat, a single *For you* rail (mixes + recommendations), and Italy/Europe chart tabs.
- **Resume hero morph** — the hero is hidden while a track is playing and shrinks/fades into the mini player when *Resume* is tapped.
- **Real Liquid Glass (opt-in)** — backdrop-sampled blur, saturation, highlight, shadow and lens refraction on API 33+ (blur + highlight on API 31–32), with a dedicated Home backdrop to avoid the recursive-backdrop crash fixed in this cycle.
- **BitChord-style chrome** — 64 dp now-playing dock and tab pill, separate search circle, drag bubble with haptic tick, immediate tap lift, `sharedBounds` fold and track-change slide.
- **Accessibility and layout** — 12 sp minimum content type, one column at font scale ≥ 1.3, WCAG-contrast foregrounds, no state conveyed by colour alone, decorative artwork hidden from TalkBack, coherent skeletons and actionable empty states.

### Library & collections

- **One editorial “sleeve” layout** for albums, playlists, YouTube albums/playlists, mixes, favorites, history and downloads: collapsible top bar, hero sleeve, metadata, expandable description, localized stats and a flat track list.
- **Flat content, glass chrome** — per-row glass cards removed; glass stays on top bars, buttons and sheets. Rows use 48 dp targets, quick favorite and a download action in the menu.
- **Collection actions** — download the whole collection with aggregate progress, add it to the queue, jump to the current track and an empty state that leads to search.
- **Album covers restored** — local and YouTube albums show track numbers plus artwork; playlists show artwork only.
- **Favorites, history and downloads** use the same layout, including reorder handles, collection download and a “now playing” thread.

### Offline lyrics

- **New Settings → Music → Download → Offline lyrics screen**, listing only tracks downloaded by the app (local files and the existing offline list are untouched).
- **Per-track state** — `Lyrics · source`, missing, not found, fetching, error.
- **Per-track source picker** — *Automatic* or an explicit source; the override is persisted (`lyrics_source_<id>`) and shared by the player and automatic downloads. Choosing a source starts the fetch immediately.
- **Actions** — download, re-download, remove with confirmation, filters *All / With lyrics / Without lyrics* and **Download missing (N)**.
- **Persistence** — JSON sidecars in `filesDir/downloaded_lyrics/`; the player reads them before the network, so lyrics are available in airplane mode. Fetching runs outside the audio semaphore and cannot fail a download. The global “Download lyrics too” toggle is unchanged.

### Downloads & favorites

- **Favorites are never pruned** by download cleanup, and `provider="Local"` copies are mapped back to their catalog identity.
- **Dead local paths are repaired** — missing `streamUrl`/cover is cleared and the provider is restored (`yt_` → YouTube) without removing the heart.
- **Canonical track identity** — when a downloaded/local copy matches by title/artist, `PlayableTrackFor` keeps the catalog identity and takes only stream/cover from the local match; fuzzy lookup is skipped when an exact download exists. Player and mini player now use a canonical favorite lookup, so the heart reflects the real state.
- **Download manager** — per-track and whole-collection downloads with aggregate progress, canonical matching, lyrics sidecars and safe cleanup.

### Search & artist pages

- **Typeahead** — up to four YouTube Music completions (170 ms debounce), a `Search "text"` row and local matches from recents. Results start only on Enter/tap, not on every pause.
- **Recent entities** — tracks, albums, artists and playlists with cover/type, plus confirmed queries; single removal and *Clear* (`search_history.json`, max 20). Tapping a track plays it; albums/artists/playlists open their page; a query re-runs.
- **Artist search** — InnerTube artist filter with continuation, merged/deduplicated results and correct top-artist resolution; `openArtist` uses the ID when available, otherwise an exact-name search with fallback.
- **Cleaner YouTube results** — generic `YouTube Music` / `YouTube Music - Topic` authors are discarded, `Artist - Track` titles are split, and singles/albums inherit artist, album title and cover from the header.
- **Search tab behaviour** — every tap on the Search tab returns to the root, clears the field and opens the keyboard.

### Queue, playback & stability

- **Shuffle fix** — `ShuffleIndexMath` keeps the queue order stable when playing next/adding to the queue.
- **Queue morph** — a single title block moves/scales from under the cover to the compact header; no duplicated title or fade-out/fade-in.
- **Lyrics overlay fix** — the player chrome fades to zero while lyrics are open and the lyrics view gets `zIndex(6f)`, so controls no longer appear over the verses.
- **LyricsPlus fix** — an all-zero timestamp response falls back to plain static lyrics instead of a broken sync.
- **Playback** — full-length stream resolution (no 30 s previews as the primary path), rotating endpoint pool with health tracking and transparent failover, asynchronous N+1 prefetch/pre-cache, autoplay recommendations.
- **Audio routing** — local output selection (phone, Bluetooth, wired, USB, HDMI) with state, fallback and cleanup when a device disappears.
- **Party (from v1.1)** — synchronized group listening with nearby/QR/code join, host-controlled permissions, clock handshake, drift correction and per-device delay.

### Design, accessibility & localization

- AMOLED-first theme, four appearance modes, artwork-derived adaptive accent, opt-in real Liquid Glass, reduced-motion support, semantic light/dark colours and WCAG-aware foreground selection.
- Minimum 44–48 dp targets, flat content surfaces, glass reserved for chrome and sheets, no state signalled by colour alone.
- Italian, English and Romanian UI strings, including the new collection, download and offline-lyrics screens.
- Shared `Modifier.artworkBottomFade` used by both the player hero and the artist hero.

### Performance

- Collection, library and artist screens no longer receive `PlaybackState` at 4 Hz; they receive only `currentTrackId` / `isPlaying`.
- `TrackAnchor` moved out of snapshot state; long-press controllers and `DownloadUiState` stabilized; `ArtistLinks` and favorite/download lookups memoized.
- Home isolated from the position ticker; player artist callback stabilized; queue rows use plain text.
- Album/artist/YouTube detail state cleared and request-tokenized to prevent stale content; metadata cached only when complete.

### Build & verification

- **502 unit tests**, 0 failures, 0 errors, 0 skipped.
- `:app:assembleDebug` green.
- Installed and version-verified on `R5CWA292N5R` (Galaxy S23 Ultra, SM-S918B): `versionName=1.3`, `versionCode=3`.
- Debug-signed APK, package `org.sonora.android`, Android 8.0+ (API 26+).

### Install

```bash
adb install -r "LFly-v1.3.apk"
```

### Known limitations

- **Cast** discovery/connection UI is ready, but remote Cast playback is not implemented yet (needs `RemoteMediaClient` plus a LAN HTTP proxy for protected/YouTube streams).
- The inactive `BitchordPlayerScreen` / `BitMesh` experiments remain in the tree for reference and are not wired to `MainScreen`.

### Credits

- Lyrics engine adapted from [sonorahq/sonora](https://github.com/sonorahq/sonora) (GPL-3.0).
- Inline queue and bottom-chrome interaction adapted from [BitChord](https://github.com/kushagrasinghx/BitChord) (GPL-3.0).
- Backdrop/Liquid Glass engine: [Kyant0/backdrop](https://github.com/Kyant0/backdrop) (Apache-2.0).
- Audio streaming via the public [Monochrome](https://monochrome.tf) HiFi API; YouTube Music via public InnerTube endpoints.

**License:** GPL-3.0 · Not affiliated with YouTube, Spotify, Monochrome or sonorahq.

## [1.1] — 2026-10-16

- **Party** — synchronized group listening: nearby/QR/6-character join, host-controlled guest permissions, clock handshake, 1.5 s heartbeat, align burst, smooth drift correction via playback-speed nudges and remote pause/play from notification, lock screen, Quick Settings and Bluetooth.
- Playback-sync and control fixes since v1.0.0.

## [1.0.0] — 2026-10-14

- Initial public release: native Kotlin/Compose/Media3 player, Monochrome HiFi + YouTube Music streaming, word-level lyrics, background/lock-screen playback, Spotify import, local music and the Liquid-Glass UI.
