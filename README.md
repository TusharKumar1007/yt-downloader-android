# Dragon — Android YouTube Downloader

Native **Android** companion to [yt-cli-downloader](https://github.com/TusharKumar1007/yt-cli-downloader), built with **Kotlin**, **Jetpack Compose (Material 3)**, and an embedded **Python 3.11** engine via **Chaquopy**.

> **Status:** **v1.0.1** — verified on Android 9 & Android 13 (`arm64-v8a`). Debug APK ~59.6 MB, R8-shrunk release APK ~44.6 MB.

---

## Screenshots

| Download (Video) | Video Qualities | Audio (MP3) | Download Complete |
| :---: | :---: | :---: | :---: |
| ![Download Video](docs/screenshots/01-download-video.jpg) | ![Video Qualities](docs/screenshots/02-video-qualities.jpg) | ![Audio Qualities](docs/screenshots/03-audio-qualities.jpg) | ![Download Complete](docs/screenshots/04-download-complete.jpg) |

| Queue & Playlists | History | Settings |
| :---: | :---: | :---: |
| ![Queue & Playlists](docs/screenshots/05-queue-playlist.jpg) | ![History](docs/screenshots/06-history.jpg) | ![Settings](docs/screenshots/07-settings.jpg) |

---

## Features (v1.0.0)

- **Single Video (MP4) Downloads**
  - Displays a **16:9 video thumbnail** with a smooth **shimmer loading skeleton & fade-in** (strictly on the single Video/Audio Download screen, backed by an in-memory `LruCache`).
  - Progressive MP4 first (`mp4_primary`) for instant zero-mux saves.
  - Automatic fallback to H.264 (`avc1`) + AAC (`mp4a`) adaptive streams, merged losslessly with Android's native **`MediaMuxer`**.
  - **4 MB bounded HTTP `Range` slices** with 256 KB `read1()` buffering and smooth EMA speed/ETA readout (bypasses YouTube's single-stream and `>= 10 MB` Range CDN throttling for **4–10 MB/s** right from 0%).
  - Prioritizes verified `206 Partial Content` clients (`default` → `ANDROID_VR`) with a **SABR magic-byte guard** rejecting malformed `sabr.malform` payloads before disk write or muxing.
  - Exported to **`Downloads/Dragon/`** via Android Scoped Storage (`MediaStore`).
- **Standalone Audio (MP3) Downloads**
  - Downloads the best available audio-only stream using the same fast 4 MB `Range` downloader and converts it to **192 kbps `.mp3`** (`libmp3lame`, multi-threaded `-threads 0 -compression_level 7`) via `dev.ffmpegkit-maintained:ffmpeg-kit-audio`.
  - Exported to **`Music/Dragon/`** (`audio/mpeg`).
- **Real Pause / Resume & Cancel**
  - HTTP `Range` byte-offset resume backed by persistent `.part` files in app-private storage (`filesDir/dragon_work/`) with exact `Content-Range` start/total verification and disk flushing after every slice.
  - Direct active socket close (`_ACTIVE_RESP`) for instant Pause/Cancel even on slow mobile links, plus full job params carried inside `ACTION_RESUME` intents and `PendingIntent.getForegroundService` on Android 8+.
  - Automatically hides Pause during local post-processing (**Merging MP4**, **Converting MP3**, **Saving**).
- **Playlist Preview & Batch Queue (`Queue` tab)**
  - Pure `pytubefix` playlist loader (no Selenium) capturing real video titles with selective checkboxes (**All / None**).
  - Adding playlist or batch items shows inline confirmation and **auto-scrolls** straight to the **Download Queue / Start Queue** controls.
  - Batch URL input (one link per line) updates queue cards and notifications to the **live video title** as soon as each video connects.
  - Per-item progress bar, percentage, speed/ETA, **Pause / Resume**, **Stop Queue**, and failure skipping with final summary.
- **Bookmarks (`Saved` tab)**
  - Bookmark any single video from **Download**, or save selected/whole playlists from **Queue → Playlist** (`Save Selected` / `Save All`).
  - Displays **actual video titles** (persisted in `filesDir/bookmarks.json` with URL deduplication).
  - Supports single or multi-select downloads with live progress bars, **Pause / Resume / Stop**, **Remove (N)** selected, single delete, and **Clear All** confirmation.
- **Persistence & Resilience**
  - Saves Dark/Light theme, Developer mode, default Video/Audio mode, and up to **100 download history entries** across app restarts.
  - Live connectivity monitor with subtle offline banner and **Retry** actions on failed quality-check/download cards.
- **YouTube Share Sheet Integration**
  - Single video links jump to **Download** and fetch qualities; playlist links (`list=` / `/playlist`) jump directly to **Queue** and auto-load the playlist — reusing the existing app window (`singleTask`).

---

## Tech Stack

- **UI:** Kotlin `2.1.10`, Jetpack Compose (BOM `2025.02.00`), Material 3, Navigation Compose
- **Python Bridge:** Chaquopy `17.2.0`, Python `3.11`, `pytubefix 11.5.0` (+ `aiohttp` pure-Python deps via `--no-deps`, with an Android stub for `nodejs_wheel`)
- **Media:** Android `MediaMuxer` (lossless MP4) + `dev.ffmpegkit-maintained:ffmpeg-kit-audio:8.1.9` (MP3 encoding)
- **Target:** `minSdk 24` (Android 7.0+), `targetSdk 35`, `compileSdk 35`, ABI `arm64-v8a`

---

## Building Locally

### Prerequisites
- **JDK 17+** (tested with OpenJDK 23.0.2)
- **Android SDK** Platform `35` & Build-Tools `35.0.0` (configure `ANDROID_HOME` or a gitignored `local.properties` with `sdk.dir=...`)
- **Python 3.11** on `PATH` (used by Chaquopy during packaging)

### Build & Test Commands
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```
The generated debug APK is written to:
```text
app\build\outputs\apk\debug\Dragon-arm64-debug.apk
```

### Signed Release APK (GitHub Releases)
Signing credentials are read from environment variables (never hardcoded or committed):
```powershell
$env:DRAGON_KEYSTORE_PATH = "C:\path\to\dragon-release.jks"
$env:DRAGON_KEYSTORE_PASSWORD = "YOUR_STORE_PASSWORD"
$env:DRAGON_KEY_ALIAS = "dragon"
$env:DRAGON_KEY_PASSWORD = "YOUR_KEY_PASSWORD"
.\gradlew.bat assembleRelease
```
Output: `app\build\outputs\apk\release\Dragon-arm64.apk` (R8 minified & resource-shrunk, ~44.6 MB).

---

## Project Layout

```text
yt-downloader-android/
├── assets/                          # Brand icons (dragon.svg, dragon.png, dragon.ico)
├── gradle/                          # Version catalog & Gradle wrapper
└── app/src/main/
    ├── java/com/dragon/downloader/
    │   ├── bridge/                  # ChaquopyPythonEngine & JSON payload parser
    │   ├── data/                    # AppPreferences (settings/history) & NetworkMonitor
    │   ├── domain/                  # Models & PythonEngine interface
    │   ├── logging/                 # DevLogger
    │   ├── media/                   # Mp4Muxer (native) & AudioConverter (FFmpegKit)
    │   ├── service/                 # DownloadForegroundService & DownloadController
    │   ├── storage/                 # MediaStoreExporter (Scoped Storage)
    │   └── ui/                      # Download, Queue, History, Diagnostics, Settings
    └── python/
        ├── android_adapter.py       # Android-safe pytubefix adapter (resumable + playlists)
        └── dragon_core/             # Vendored pure-Python subset from desktop v2.0.0
```

---

## Roadmap

- [x] **Stage 0** — Architecture, compatibility & distribution audit
- [x] **Stage 1** — Compose M3 foundation + Chaquopy `pytubefix 11.5.0` bridge
- [x] **Stage 2** — Single video (MP4), standalone audio (MP3), Foreground Service, Share Intent
- [x] **Stage 3** — Persistence (settings & download history), offline detection, retry & Pause/Resume
- [x] **Stage 4** — Playlist preview/selective download, batch queue, live titles & progress bars, playlist share routing, thumbnail preview & shimmer, and Bookmarks (`Saved` tab)
- [x] **Stage 5** — Open-source licenses screen, R8 shrinking, signed release APK config & v1.0.0 packaging

---

## Distribution & Legal Notice

This project is intended for **direct APK distribution (e.g., GitHub Releases)** rather than Google Play, as third-party YouTube downloading conflicts with YouTube's Terms of Service and Google Play policies. Users are solely responsible for ensuring they have the rights or permission to download any content.

*Source code licensed under the MIT License.*
