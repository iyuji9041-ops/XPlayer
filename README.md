# X Player

A modern, high-performance Android video, music, and stream player powered by **LibVLC**, **Jetpack Compose**, **yt-dlp**, and **FFmpeg**.

## Features

- **LibVLC Core Engine**: Play MP4, MKV, AVI, FLV, MOV, WebM, HEVC, and network streams with hardware or software decoding.
- **Floating Pill Navigation & Fast Pager**: Smooth swipeable 3-tab dock (**Videos**, **Downloads**, **Music**) with instant switching.
- **Smart Unfinished Video & Folder Highlighting**: Automatically highlights folders and videos with unfinished playback and resume timestamps.
- **Background Audio / Podcast Mode**: Tap the earphone icon in the player to listen to videos in the background with lock-screen & notification controls (`-15s`, `+15s`, Play/Pause, Speed).
- **Full Music Player Control UI**: Interactive seekbar, speed selector, `-15s`/`+15s` skip, shuffle, repeat modes, queue view, and persistent media notification.
- **Stream & Downloader (`yt-dlp` + `FFmpeg`)**: Analyze links across platforms, view real stream file sizes, download with embedded/external Closed Captions (CC), and update `yt-dlp` via OTA.
- **Private Vault**: AES-256-GCM encrypted vault backed by Android KeyStore with PIN and recovery question support.
- **Themes & Full Settings**: Deep AMOLED Dark, Material Dark, and Light Mode, subtitle text scaling, audio boost (200%), audio delay sync, folder exclusion, and gesture controls.

## Tech Stack

- **Language**: Kotlin 2.3.21
- **Build System**: Gradle 9.6.0, AGP 9.5.0, JDK 25
- **Video Engine**: LibVLC (`org.videolan.android:libvlc-all`)
- **Downloader Engine**: `youtubedl-android` (`yt-dlp` + `FFmpeg`)
- **UI**: Jetpack Compose + Material 3
- **Min SDK**: 26 (Android 8.0+)
- **Compile / Target SDK**: 37 (Android 17)

## Privacy Policy

See [PRIVACY_POLICY.md](PRIVACY_POLICY.md).
