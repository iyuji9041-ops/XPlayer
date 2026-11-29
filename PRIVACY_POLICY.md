# Privacy Policy for X Player

**Effective Date:** November 29, 2026  
**App Editions & Package IDs:**
- **X Player Pro (Downloader Edition):** `com.xplayer.play`
- **X Player (Player-Only Edition):** `com.zaswix.xplayer`

X Player respects your privacy and is designed to operate completely on your device without ads, analytics SDKs, or cloud tracking.

## 1. Information and Permissions We Use

### Local Media Storage Access
- **Permissions:** `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, `READ_MEDIA_IMAGES` (and `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` on older Android versions).
- **Purpose:** Used solely to scan and display your device's video folders, audio tracks, and downloaded media inside X Player, and to delete media files only when you explicitly confirm deletion.
- **Storage:** Playback resume positions and folder exclusion preferences are stored locally on your device using Android `SharedPreferences` and are never transmitted externally.

### Private Vault (AES-256-GCM)
- Videos moved into the Private Vault are encrypted locally using **AES-256-GCM** with cryptographic keys managed by the **Android KeyStore**.
- Your Vault PIN, recovery question/answer hashes (PBKDF2-HMAC-SHA256), and encrypted media files stay exclusively in your app-private storage and are never uploaded or shared.

### Online Stream & Downloader (`yt-dlp` & `FFmpeg`)
- **Permission:** `INTERNET`, `ACCESS_NETWORK_STATE`.
- When you paste or enter a media URL in the Stream & Downloader screen, metadata extraction, subtitle retrieval, and downloading are executed locally on your device using `yt-dlp` and `FFmpeg`.
- Network requests go directly from your device to the URL/platform you requested or to GitHub Releases when you manually tap **OTA Update** to update `yt-dlp`. X Player does not route your URLs through any developer-owned server.

### Background Playback & Notifications
- **Permissions:** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`, `WAKE_LOCK`.
- Used only to keep music or background video-audio (podcast mode) playing reliably and to display playback controls on your notification shade and lock screen.

## 2. Data Sharing and Third Parties
- X Player contains **no advertising SDKs**, **no behavioral analytics**, and **no crash-telemetry trackers**.
- We do not sell, rent, or share any personal data with third parties.

## 3. Data Deletion and Control
- You can clear all watched video history and resume markers at any time via **Settings → Wipe Playback Cache**.
- You can restore or permanently delete encrypted Vault items inside the **Private Vault** screen, or uninstall the app to remove all app-private data.

## 4. Contact
For questions or issues regarding this Privacy Policy, please open an issue on the [XPlayer GitHub Repository](https://github.com/iyuji9041-ops/XPlayer).
