# LiteTube TV

Lightweight YouTube client built for **Android 4.2+ (API 17)** Smart TVs & TV Boxes.

## Features
- **Android 4.2 Compatibility:** MultiDex + custom TLS 1.2 `SSLSocketFactory` for OkHttp, Glide, and ExoPlayer.
- **Categories & Subcategories:**
  - **Home** (mixed/random & trending feed)
  - **Movies** (Country-wise)
  - **Drama** (Country-wise)
  - **Songs** (Country-wise)
  - **Cartoons** (Series-wise)
  - **News** (Country-wise)
  - **Sports** (Sport-wise)
- **In-App Player:** ExoPlayer with `480p`, `720p60fps`, `1080p60fps` quality selector, automatic fallback streams, Backward/Play-Pause/Forward, Volume -/+/Mute, and expandable **More Videos** drawer.
- **Remote & Mouse Support:** Full D-pad focus highlights and mouse/air-mouse click & hover support.
- **Live Update:** Built-in `UpdateManager` checking `version.json` from this repository.

## Updating the App on TV
1. Increment `versionCode` and `versionName` in `app/build.gradle`.
2. Build the APK (`gradle assembleDebug` or `assembleRelease`).
3. Upload the new APK to a GitHub Release and update `version.json` in `main`.
4. Click **Live Update** in the TV app sidebar.
