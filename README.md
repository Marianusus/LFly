# LFly — Listen & Fly

**A free, open-source music player for Android and computers. An unofficial YouTube Music client.**
It blends songs on the beat like a DJ, lights up lyrics word by word, and lets friends who are close together hear the same song, each on their own headphones.

*Not affiliated with YouTube or Google. LFly hosts no music; when those services change, some songs may stop playing until an update.*

**Italiano:** LFly è un lettore musicale gratuito e open source per Android e computer. Unisce i brani a tempo come un DJ, accende i testi parola per parola e fa ascoltare insieme gli amici vicini. È un client non ufficiale di YouTube Music. [Sito in italiano](https://lfly-c6a50.web.app)

<p>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-100%25-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Rust" src="https://img.shields.io/badge/Desktop-Rust%20%2B%20GPUI-DEA584?logo=rust&logoColor=white">
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white">
  <img alt="Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white">
  <img alt="Media3" src="https://img.shields.io/badge/Media3-ExoPlayer-FF6D00">
  <img alt="License" src="https://img.shields.io/badge/License-GPL--3.0-blue">
</p>

> **Download**
>
> - **Phone** (Android 8.0+): open the [**latest release**](https://github.com/Marianusus/LFly/releases/latest) and install **`LFly-v…-arm64.apk`** (the plain `LFly-v….apk` is universal, for older phones). Allow installs from your browser or file manager when Android asks. LFly offers its own in-app updates.
> - **Computer**: [**LFly per computer 0.3.1**](https://github.com/Marianusus/LFly/releases/tag/desktop-v0.3.1) — Windows **`…-windows-x64-setup.exe`**, Linux **`….AppImage`** (or `.tar.gz`), Mac (Apple Silicon) **`….dmg`**. Includes in-app updates.
>
> Release-signed (package `org.sonora.android`). Website: [lfly-c6a50.web.app](https://lfly-c6a50.web.app) · [Releases](https://github.com/Marianusus/LFly/releases) · [Changelog](CHANGELOG.md) · [Privacy](PRIVACY.md) · [Terms](TERMS.md).

---

## Screenshots

| Automix Transition Editor | Synced Lyrics & Translation | Party |
|:---:|:---:|:---:|
| <img src="docs/screenshots/01-automix.png" width="240"> | <img src="docs/screenshots/02-lyrics.png" width="240"> | <img src="docs/screenshots/03-party.png" width="240"> |

| Now Playing | Playlist Mix & Liquid Glass | Your Month in LFly |
|:---:|:---:|:---:|
| <img src="docs/screenshots/04-player.png" width="240"> | <img src="docs/screenshots/05-playlist-mix.png" width="240"> | <img src="docs/screenshots/06-month.png" width="240"> |

---

## Features

- **Automix — DJ transitions between songs** — on-device beat, phrase, energy and key analysis lines up the bars of two songs and blends them like a club DJ: up to 16-bar mixes over the outro, the next song's intro played in full and its drop landing as the old song leaves, a three-band EQ and resonant filters, tempo matched up to 10% and eased back afterwards. Styles: Auto, Fade, Bass swap, EQ swap, Filter and Rise. Off the beat it falls back to a filtered crossfade. Off by default: turn it on in Settings.
- **Playlist Mix & Transition Editor** — turn on **Mix** in your own playlists to see every transition with both songs' BPM and Camelot key. **Smart reorder** suggests an order by tempo and key, and the transition editor shows both waveforms: drag the mix point onto any bar, pick a preset drawn as its curve (Auto, Fade, Rise, Blend, Wave, Melt, Slam or no transition), add DJ effects (echo, delay, reverb, vinyl stop, spinback, beat loops), set length and beatmatching, and preview before saving.
- **Full-length streaming** — plays the complete track from YouTube Music with automatic failover across backup sources. A second source, Monochrome, is currently unreliable; when it doesn't answer, LFly uses YouTube Music. 30‑second previews are never used as a primary stream.
- **Word‑level synced lyrics & translation** — karaoke highlighting powered by Kugou (KRC), LRCLIB and YouTube Music/captions, with **translation**, line by line. It uses models on the phone if you have already downloaded them, otherwise Google Translate. Word-by-word timing depends on the song. Includes per-track live sync offset and offline lyric sidecars for downloaded tracks.
- **Party — synchronized group listening** — start a session and nearby friends (Android + LFly) join by tapping the nearby list, a **QR code** or a **6‑character code**. Everyone hears the same track on their own headphones, with clock-synced playback, host-controlled guest permissions and a per-device headphone-delay nudge.
- **DJ** — a radio-style DJ that starts from your most played songs, flows from one song to the next by tempo and style in themed blocks, and introduces them in a Siri-style island. Its voice can be a natural neural voice (Piper, downloaded on demand and then offline), a Google network voice or the phone's own.
- **Chat with friends, Chat Jam & Voice Calls** *(optional LFly account)* — end-to-end encrypted 1-to-1 chat with songs, playlists, photos, voice notes, reactions and 24-hour Notes, **Mix with a friend** from a friend's profile, **Chat Jam** synchronized listening online, and peer-to-peer WebRTC voice calls with simultaneous music + voice mixing. Account deletion is available directly in Settings.
- **Your Month in LFly & Listening Statistics** — monthly listening recaps with a shareable summary card, plus a **Your statistics** section and full breakdown page in Library (All time, This month, and earlier months).
- **LFly for Computer (Windows, Linux, macOS)** — native desktop player written in Rust + GPUI with Liquid Glass, DJ console, synced lyrics, E2E chat, Chat Jam, LFly Connect, and optional Google Drive library sync.
- **LFly Connect, Wear OS & Android Auto** — move and control playback across your phone, computer and Wear OS watch over local Wi-Fi (protocol v2, encrypted); bundled Wear OS companion app; Android Auto browsing and search (enable *Unknown sources* in Android Auto developer settings for installs outside Google Play).
- **Widgets, Song Alarm, Phrase Playlists & Song Recognition** — home screen player and recent-tracks widgets, wake up with a chosen song, create a playlist from a short phrase or mood, and recognize music playing nearby from Search.
- **Liquid‑Glass UI & Appearance** — AMOLED black, Light, Dynamic Cover, and opt-in real backdrop-sampled Liquid Glass chrome; selectable player styles (Classic, Full cover, *Luce sonora*); StandBy-style landscape Ambient mode; in-app 5-band equalizer with bass boost, USB DAC bit-perfect output (Android 14+), Chromecast support, sleep timer, playback speed, and Reduce-Motion support.
- **Fast queue & Offline playback** — asynchronous prefetch and on-disk pre-cache (`SimpleCache`) of the next track, reliable offline downloads with automatic fallback when offline, and local audio playback.
- **Import & Backup** — YouTube Music and Spotify library/playlist import, single-file `.lfly` export/import, and optional Google Drive sync.
- **Localised** — Italian, English and Romanian.

## Tech stack

| Layer | Technology |
|---|---|
| Android / Wear OS | Kotlin, Jetpack Compose (Material 3), Media3 (ExoPlayer, `MediaLibraryService`, `SimpleCache`) |
| Desktop | Rust, GPUI (native GPU rendering, no WebView), `lfly-core` / `lfly-audio` |
| Networking & Sync | OkHttp, Gson, Firebase Auth / Firestore (optional social features), WebRTC, LFly Connect |
| Lyrics & Translation | Custom lyrics engine, Kugou / LRCLIB / YouTube providers, ML Kit Translate & Google Translate |
| On-device Audio AI | Beat This (ONNX Runtime) for beats and downbeats, sherpa-onnx with Piper voices for the DJ |

## Getting started

**Requirements (Android):** JDK 17, Android SDK with `compileSdk 35`, and either Android Studio or the Gradle CLI.

```bash
# Build the debug APK
JAVA_HOME=/usr/lib/jvm/java-17-openjdk ./gradlew assembleDebug

# Install it on a connected device
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> The application id is `org.sonora.android`. For the native desktop app, see [`desktop/native/README.md`](desktop/native/README.md).

## Credits & Acknowledgements

- Lyrics engine adapted from **[sonorahq/sonora](https://github.com/sonorahq/sonora)** (GPL‑3.0), ported from Rust to Kotlin. LFly is an independent project and is **not affiliated** with it.
- The inline queue presentation and the bottom-chrome interaction are adapted from **[BitChord](https://github.com/kushagrasinghx/BitChord)** (GPL‑3.0).
- The lyrics source handling and the Google, Spotify and Discord sign-ins are also adapted from **[BitChord](https://github.com/kushagrasinghx/BitChord)** (GPL‑3.0).
- The motion of the lyrics follows the values used by **[Spicy Lyrics](https://github.com/Spikerko/spicy-lyrics)** (AGPL‑3.0); the code was written from scratch.
- The backdrop/Liquid Glass engine is **[Kyant0/backdrop](https://github.com/Kyant0/backdrop)** (Apache‑2.0), integrated following BitChord/EchoMusic's glass glue (GPL‑3.0).
- Audio streaming uses public YouTube Music InnerTube endpoints and public **[Monochrome](https://monochrome.tf)** endpoints.
- Beat and downbeat tracking uses **[Beat This](https://github.com/CPJKU/beat_this)** (MIT) on **[ONNX Runtime](https://onnxruntime.ai)** (MIT).
- The DJ's natural voices run on **[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)** (Apache‑2.0) with **[Piper](https://github.com/rhasspy/piper)** voice models (MIT), downloaded on demand; each voice keeps the license in its model card.

## Support

If you enjoy LFly and want to support its development:

- ❤️ **The developer** — [paypal.me/MRNASTE](https://www.paypal.me/MRNASTE)
- ☕ **Monochrome** — [ko-fi.com/monochrometf](https://ko-fi.com/monochrometf)

## Disclaimer & Legal

LFly is an **unofficial**, independent open-source project and is **not affiliated** with YouTube, Google, Spotify, Monochrome or sonorahq. It does **not host or distribute** any audio content; it only resolves streams from third‑party sources. Use it responsibly and at your own risk.

- **Privacy policy:** [PRIVACY.md](PRIVACY.md) · [lfly-c6a50.web.app/privacy](https://lfly-c6a50.web.app/privacy)
- **Terms & conditions:** [TERMS.md](TERMS.md) · [lfly-c6a50.web.app/termini](https://lfly-c6a50.web.app/termini)
- **Cookies & account deletion:** [lfly-c6a50.web.app/cookie](https://lfly-c6a50.web.app/cookie) · [lfly-c6a50.web.app/elimina-account](https://lfly-c6a50.web.app/elimina-account)

**Permissions:** besides network access, the DJ downloads its voice models over the network only when you pick one (or on Wi‑Fi when the DJ starts), and stores them on the device. **Party** uses Bluetooth (scan/advertise/connect) and Wi‑Fi/nearby‑devices permissions — plus location on Android 11 and below — solely to discover and pair with nearby devices on your local network. No device location is collected or transmitted, and no audio is relayed between devices. The optional **Song Alarm** uses exact-alarm and full-screen intent permissions only when you schedule an alarm.

## License

Released under the **GNU General Public License v3.0** — see [`LICENSE`](LICENSE).

## Contact

Questions, issues or account requests? Open an issue or write to **Marianusus8@gmail.com**.
