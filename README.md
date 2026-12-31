# IPTV Lite TV

An ultra-lightweight, text-only Android TV M3U IPTV player built in Kotlin with XML layouts (no Jetpack Compose) and AndroidX Media3 (ExoPlayer). Designed to keep the minified release APK strictly under **10 MB** (typically ~3–6 MB) and run smoothly on low-RAM Android TV devices (400–700 MB RAM).

## Features

- **Text-Only, Zero-Image UI**: No channel logos, thumbnails, or video previews are loaded or cached, keeping RAM and APK size minimal.
- **M3U Playlists & Direct `.m3u8` HLS Streams**: Smart URL and manifest detection supports multi-channel `.m3u` playlists (`.m3u8`, `.ts`, `.mpd`, `.mp4` channels) as well as direct `.m3u8` / HLS links (played immediately and added as `Direct Stream`).
- **Fast Overlay Channel List**: High-contrast, D-Pad and keyboard-focused `RecyclerView` overlaid on the left side of the video surface.
- **Low-RAM Optimizations**:
  - Zero-regex streaming M3U/M3U8 parser (`BufferedReader` line-by-line) with interned category strings.
  - Tuned Media3 `DefaultLoadControl` (4s min / 12s max buffer, 8 MB target buffer cap).
  - Direct `SurfaceView` via `AspectRatioSurfaceLayout` (no `media3-ui` bloat).
  - Direct `HttpURLConnection` playlist downloader (no OkHttp/Retrofit/Glide/AppCompat/Compose).
- **Persistent State**: Saves the M3U playlist URL (`SharedPreferences`), caches the playlist locally, and auto-plays the last played channel on launch.
- **Filtering & Error Recovery**: Category (`group-title`) switching, fast text search filter, minimal buffering indicator, and automatic exponential-backoff stream retry (plus automatic `BehindLiveWindow` and extensionless HLS fallback recovery).

## Keyboard & D-Pad Controls

| Key | Action |
|---|---|
| `Enter` / `Space` / `DPAD_CENTER` | Toggle channel list overlay, or play selected channel when list is open |
| `Escape` / `Backspace` / `KEYCODE_BACK` | Open channel list when hidden; exit app when list is already open |
| `Up` / `Down` Arrows | Navigate channel list when open; zap channels when hidden |
| `Left` / `Right` Arrows | Switch `group-title` categories in list (or seek `-10s`/`+10s` on seekable VOD when hidden) |
| `+` / `=` / `Numpad +` / `VOLUME_UP` | Volume Up (displays `0%–100%` OSD) |
| `-` / `Numpad -` / `VOLUME_DOWN` | Volume Down (displays `0%–100%` OSD) |
| `M` / `VOLUME_MUTE` | Mute / Unmute |

## Building Locally

```bash
./gradlew testReleaseUnitTest assembleRelease
```

The minified release APK is output to:
`app/build/outputs/apk/release/app-release.apk`

## GitHub Actions CI

Pushing to `main` or `master` runs [`.github/workflows/build.yml`](.github/workflows/build.yml), which executes unit tests, builds the R8-minified release APK (`isMinifyEnabled = true`, `isShrinkResources = true`), verifies the APK size is under 10 MB, and uploads the APK as a build artifact.

Optional repository secrets for production signing:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

If signing secrets are omitted, the build falls back to a sideloadable debug-signed release APK.