# Dragon — Android YouTube Downloader

Native **Android** companion to [yt-cli-downloader](https://github.com/TusharKumar1007/yt-cli-downloader), built with **Kotlin**, **Jetpack Compose (Material 3)**, and an embedded **Python 3.11** engine via **Chaquopy**.

> **Status:** Stage 2 verified on Android 13 (`arm64-v8a`). Stage 3 (persistence, history & resilience) in progress.

---

## Features (Stage 2)

- **Single Video (MP4) Downloads**
  - Progressive MP4 first (`mp4_primary`) for instant zero-mux saves.
  - Automatic fallback to H.264 (`avc1`) + AAC (`mp4a`) adaptive streams, merged losslessly with Android's native **`MediaMuxer`**.
  - Multi-client fallback (`default` → `ANDROID_VR` → `IOS` → `TV_SIMPLY` → `TV` → `MWEB` → `WEB`) with retries for transient mobile TLS/EOF drops.
  - Exported to **`Downloads/Dragon/`** via Android Scoped Storage (`MediaStore`).
- **Standalone Audio (MP3) Downloads**
  - Downloads the best available audio-only stream and converts it to **192 kbps `.mp3`** (`libmp3lame`) via `dev.ffmpegkit-maintained:ffmpeg-kit-audio`.
  - Exported to **`Music/Dragon/`** (`audio/mpeg`).
- **Background Service & Controls**
  - `ForegroundService` (`dataSync`) with live progress notification and **Cancel** action (cancels both Python downloads and FFmpeg conversion).
- **YouTube Share Sheet Integration**
  - `Share → Dragon` directly from the YouTube app reuses the existing app window (`singleTask`) and auto-fetches available qualities.
- **Material 3 UI**
  - Dark & Light themes, branded Dragon adaptive icon (`assets/dragon.svg`), **Diagnostics** screen, and optional **Developer mode** logs.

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
app\build\outputs\apk\debug\app-debug.apk
```

---

## Project Layout

```text
yt-downloader-android/
├── assets/                          # Brand icons (dragon.svg, dragon.png, dragon.ico)
├── gradle/                          # Version catalog & Gradle wrapper
└── app/src/main/
    ├── java/com/dragon/downloader/
    │   ├── bridge/                  # ChaquopyPythonEngine & JSON payload parser
    │   ├── domain/                  # Models & PythonEngine interface
    │   ├── logging/                 # DevLogger
    │   ├── media/                   # Mp4Muxer (native) & AudioConverter (FFmpegKit)
    │   ├── service/                 # DownloadForegroundService & DownloadController
    │   ├── storage/                 # MediaStoreExporter (Scoped Storage)
    │   └── ui/                      # Compose screens, navigation, theme, ViewModel
    └── python/
        ├── android_adapter.py       # Android-safe pytubefix adapter
        └── dragon_core/             # Vendored pure-Python subset from desktop v2.0.0
```

---

## Roadmap

- [x] **Stage 0** — Architecture, compatibility & distribution audit
- [x] **Stage 1** — Compose M3 foundation + Chaquopy `pytubefix 11.5.0` bridge
- [x] **Stage 2** — Single video (MP4), standalone audio (MP3), Foreground Service, Share Intent
- [ ] **Stage 3** — Persistence (settings & download history), offline detection, retry & UX polish
- [ ] **Stage 4** — Playlist preview/selective download, batch queue & local media tools
- [ ] **Stage 5** — Signed release APK, ABI splits, ProGuard/R8 & open-source license notices

---

## Distribution & Legal Notice

This project is intended for **direct APK distribution (e.g., GitHub Releases)** rather than Google Play, as third-party YouTube downloading conflicts with YouTube's Terms of Service and Google Play policies. Users are solely responsible for ensuring they have the rights or permission to download any content.

*Source code licensed under the MIT License.*
