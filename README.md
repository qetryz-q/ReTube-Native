# ReTube Native

A native Android YouTube Music + YouTube client built around a local WebView UI
(`index.html`) and a real **Media3/ExoPlayer** playback service — background play,
lock-screen controls, offline downloads, and a social layer of custom **friend
profile banners, stickers and avatars**.

## Features

- **Music** — YouTube Music home shelves, search with Songs / Albums / Playlists /
  Artists filters, liked songs & library sync (Google sign-in via SAPISID cookie),
  playlists, radio ("My Wave"), queue, shuffle/repeat, crossfade, sleep timer,
  playback speed (0.5×–2×), ±10 s seek, normalizer.
- **Video** — separate video tab with quality picker, SponsorBlock, Return-YouTube-
  Dislikes, captions, chapters, Shorts, channel pages, subscriptions/history.
- **Social (ReTube Cloud)** — unique `#Tag`, custom display name, mood, bio,
  **profile banners with 8 styles, avatar frames, draggable stickers**, friends
  list with live "now playing", Top-5 tracks, reactions over MQTT.
- **Offline** — batch music downloads with progress notification, local file
  import, video downloads, integrity scan & auto-repair.
- **Player service** — Media3 `MediaSessionService` with media notification,
  PiP for video, in-app updater from GitHub Releases.

## Architecture

```
MainActivity (WebView, edge-to-edge, PiP, JS bridge)
   │  http://127.0.0.1:19807/
   ▼
LocalBridgeServer  ──►  BridgeApi  ──►  InnerTube (YouTube/YouTube Music InnerTube JSON APIs)
   │                        │                │
   │                        ├──► CloudApi (ReTube Cloud: profile, banners, friends)
   │                        └──► OfflineManager (downloads, covers, repair)
   ▼
PlayerService (Media3 ExoPlayer, media session, queue, speed)
assets/index.html (music UI) · assets/mytube.html (video UI)
```

- The **web UI** owns layout/themes (8 banner styles, retro skins); the **native
  side** owns playback, networking, downloads and the cloud API.
- `MediaNotifService` and the Compose screens (`BannerUi`, `BannerEditor`,
  `FullPlayer`, `Themes`, `MusicViewModel`) are currently **not wired into any
  activity** — the web UI is the product surface. They are kept as reference
  implementations (the banner/avatar logic mirrors `index.html`).

## Build

CI (GitHub Actions, `.github/workflows/build.yml`) on every push to `main`:

1. `gradle test` — unit tests (`app/src/test`)
2. `gradle assembleDebug`
3. Publishes the APK to the rolling `latest` release

Locally (JDK 17 + Gradle 8.9):

```bash
gradle test
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> **Release notes:** the text shown on the GitHub release *and* inside the
> in-app "New Update Available" dialog comes from [`RELEASE_NOTES.md`](RELEASE_NOTES.md).
> Update that file before each release so users are properly introduced to the changes.

> Debug builds use the committed `app/debug.keystore` (standard Android debug
> key). Release signing is not configured yet — see "Possible next steps".

## Debugging

- In-app: **Settings → Export logs**, or open `http://127.0.0.1:19807/api/debug/log`
  in a browser on the device (bridge serves the last 500 log lines).
- JS console errors are captured into the same log (`JS ERR: ...`).
- Last native crash is written to `filesDir/last_crash.txt` on next launch.

## Possible next steps

- Wire the Compose banner/player screens or delete them (they currently only
  add APK size).
- Unit tests for the InnerTube parsers are the highest-value remaining gap.
- Release build: enable R8 (`isMinifyEnabled = true`), add release signing,
  stop shipping debug APKs.
- Restrict cleartext traffic to `127.0.0.1` via a network security config.
