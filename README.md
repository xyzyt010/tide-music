# 🎵 Tide Music

<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Tide Music Logo" width="110" height="110" style="border-radius: 24px;" />
</p>

<p align="center">
  <strong>A modern, lightweight, high-fidelity Android music player crafted with Jetpack Compose, Media3 ExoPlayer, and Room DB.</strong>
</p>

<p align="center">
  <a href="https://github.com/xyzyt010/tide-music/releases/latest"><img src="https://img.shields.io/badge/Release-Latest%20APK-blue?style=flat-square&logo=android" alt="Download APK" /></a>
  <a href="https://developer.android.com/about/versions/oreo"><img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-brightgreen?style=flat-square&logo=android" alt="Android Version" /></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/UI-Material%203%20Compose-purple?style=flat-square&logo=jetpackcompose" alt="Jetpack Compose" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-orange?style=flat-square" alt="License: MIT" /></a>
</p>

---

## ✨ Overview

**Tide Music** is an elegant, open-source music player engineered for seamless performance and studio-quality sound. Built entirely in modern Kotlin with Jetpack Compose and AndroidX Media3, it combines minimalist Material 3 design with powerful DSP audio enhancements, intelligent non-repeating shuffle, and an integrated offline media downloader.

---

## 🚀 Key Features

### 🎧 High-Fidelity Audio & Smart Volume
* **Media3 ExoPlayer Core**: Zero-lag gapless playback, comprehensive format decoding (FLAC, MP3, WAV, M4A, OGG, AAC), and low battery consumption.
* **🔊 Smart Volume Extra**: Hardware-accelerated DSP loudness enhancer (+3.0 dB clean makeup gain) delivering richer, louder output across phone speakers, Bluetooth earbuds, and car audio without digital clipping.
* **🎛️ Graphic Equalizer**: 10-band equalizer with Bass Boost, 3D Virtualizer, preamp gain controls, and custom device profiles.
* **Notification & Lock Screen Controls**: System media controls with real-time seek bar, album art rendering, and dynamic shuffle toggles.

### 🎲 Hardware-Entropy Smart Shuffle
* **Dynamic Hardware Entropy**: Utilizes real-time device hardware signals (battery voltage variations, thermal states, and nanosecond monotonic clocks) mixed with cryptographic SHA-256 to ensure every shuffle sequence is truly unpredictable.
* **Zero-Repeat Permutation Deck**: Strict Fisher-Yates permutation cycles guarantee that every single song in your library plays exactly once before any track repeats, with seamless boundary reshuffling.
* **Persistent Shuffle State**: Shuffle state and queue ordering persist reliably across pauses, playback restarts, and service recreation.
* **Arbitrary Random Start**: Tapping "Shuffle All" begins on an unpredictable track from your library rather than defaulting to track 1.

### 📜 Synced Dual-Mode Lyrics
* **Fluid Auto-Scroll**: Time-synced LRC lyric engine that smoothly follows audio playback with spring physics.
* **Interactive Gesture Interception**: Scroll manually without disrupting tracking, featuring an instant "Resume" chip.
* **Embedded & Local LRC**: Reads embedded metadata lyrics and auto-detects adjacent `.lrc` files.

### 📥 On-Device Media Downloader
* **High-Bitrate Extraction**: Download offline audio directly into standard MP3/M4A formats.
* **Automatic Lyrics Sync**: Automatically extracts captions and converts them into time-synced `.lrc` lyric files.

### 🎨 Clean Material 3 Interface
* **Spring-Animated Mini Player**: Floating player stretches and expands smoothly into the full player screen.
* **Dynamic Backdrop Glass**: Frosted artwork backgrounds that adapt colors to match the currently playing song.
* **Smart Library**: Fast local storage indexing, tree folder navigation, multi-selection batch actions, and dynamic smart playlists (*Favorites*, *Most Played*, *Recently Added*, *Not Played*).
* **Sleep Timer**: Gentle fade-out countdown timer for evening listening.

---

## 📲 Download & Installation

1. Head to the **[Latest Release](https://github.com/xyzyt010/tide-music/releases/latest)** page.
2. Download the latest `.apk` file onto your Android device.
3. Open the downloaded file and tap **Install** *(if prompted, enable "Install unknown apps" for your browser or file manager)*.
4. Launch **Tide Music**, grant audio storage permissions when requested, and enjoy your music!

---

### 🎛️ Player screen & navigation (1.9.0)

* **Borderless large album art** — the player artwork is now one big 1:1 album-style square (centre-cropped to fill, sized to fit the screen) with no border, outline or shadow around the image. Single-tap opens the full-screen zoomable photo view, and a small download button at the top-right of the player saves the song's image to Pictures/TideMusic.
* **Volume + audio output in the top bar** — the empty space at the top of the player now holds a thin volume slider styled like the seek bar (a hairline at rest that grows slightly longer/thicker with a larger thumb while pressed, then settles thin; no percentage readout) and a small, readable output dropdown: **Auto** (system default) or any single connected output (phone speaker — even while Bluetooth is connected — a Bluetooth headset, wired/USB audio). Android routes one audio stream to exactly one output at a time and mutes the speaker while Bluetooth A2DP is active, so simultaneous speaker+Bluetooth playback is not possible from a normal app (that would require OEM/root dual-audio support); the dropdown therefore switches outputs one at a time, which the platform does honour.
* **Like, not favourite** — the like button is now a clean, minimal thumbs-up (filled fully in the contrast text colour when liked, with a thick outline when not — never the accent highlight colour) in the player, song menus, the Liked playlist tile and the media notification. Previously liked songs and the Favorites playlist keep working unchanged.
* **Calm now-playing bars** — wherever the playing song is identified (song rows, mini-player), five pill-shaped bars rise and fall on slow ~2 s smooth sine cycles (bidirectional, each bar slightly offset), resting at fixed heights when paused.
* **Source link for downloads** — songs downloaded in the app now record their original page (e.g. the YouTube link) in their metadata, preserved across library rescans. Such songs show an “Open on YouTube” button — YouTube icon in the theme accent colour — in the song-details sheet and the ⋯ menu, opening the original page.
* **Two APKs, two bottom bars** — `standard` keeps the classic thin bottom bar (with mini player); `glassDock` replaces it with a small floating glass *island* dock built to Nuvio's floating-bar proportions (centred pill, max 400dp wide, translucent glass surface with only a hairline top edge — no shadow bezel or border — sitting just above the navigation inset). The dock **morphs** scroll-adaptively like Nuvio's: scrolling down in lists collapses it to a smaller icons-only pill (48dp, narrower side margins), scrolling up expands it smoothly to icon + visible small label (64dp). The selected destination expands into a tinted pill, and the dock includes a **Player** tab that opens the separate full-screen player (no mini-player in this flavour). The dock is drawn as an overlay *over* the content (not a reserved bar area), so the area around the pill is see-through and lists scroll behind it. The glass-dock build uses a different package id, so both APKs can be installed side by side.
* **Rust inbuilt, yt-dlp manual** — neither APK bundles yt-dlp (both are ~31MB): downloads use the built-in Rust engine (`rusty_ytdl`, bundled native library preloaded at startup, downloads with live progress) out of the box. yt-dlp is downloaded **manually** from the Download section (⋯ → "Download yt-dlp"): the app downloads the Android CPython stdlib payload for the device ABI plus the latest yt-dlp script (~17MB, with progress), extracts it and runs yt-dlp through youtubedl-android's bundled Python launcher; it is then selectable as the engine for full features/synced lyrics. Rust downloads keep their original audio container when FFmpeg MP3 conversion is unavailable.

---

## 🛠️ Tech Stack

* **UI**: Jetpack Compose & Material Design 3
* **Audio Engine**: AndroidX Media3 (ExoPlayer, MediaSession, AudioFX LoudnessEnhancer)
* **Local Storage**: Room Database & DataStore Preferences
* **Image Loading**: Coil 3 Compose
* **Downloader**: built-in `rusty_ytdl` (Rust, `libtide_ytdl.so`) + optional manually-downloaded standalone yt-dlp binary
* **Architecture**: Clean Architecture with MVVM and Unidirectional Data Flow

---

## 📄 License

This project is licensed under the **[MIT License](LICENSE)** — a permissive open-source license allowing free personal and commercial use, modification, and distribution.

```
Copyright (c) 2026 Tide Music Contributors
```
