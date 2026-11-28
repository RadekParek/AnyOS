# AnyOS

**All platforms in one launcher.** AnyOS is an Android front-end: a PS5-style home rail, a library
built from folders you already own, and one tap to hand a game to the right backend.

[![Build AnyOS APK](https://github.com/RadekParek/AnyOS/actions/workflows/android.yml/badge.svg)](https://github.com/RadekParek/AnyOS/actions/workflows/android.yml)

## Download

The APK is built by GitHub Actions. Open **Actions -> Build AnyOS APK -> latest run -> Artifacts**
and download `AnyOS-apk`, or grab it from **Releases** once a `v*` tag is pushed.

Requirements: Android 8.0+ (API 24), arm64 device, ~10 MB install.

## What it does

- **PS5-style home** - horizontal platform rail, large game tiles, hero panel with icon, platform,
size and the exact file path, and a PLAY button.
- **Library** - import one or more folders with the system folder picker. AnyOS walks them, infers the
platform from the file extension, reads `icon0.png` / `icon.png` / `cover.jpg` next to a game when
present, and keeps the result in local storage. Tap the platform badge on any tile to correct it.
- **Store** - the hot-pick list, each row opening the publisher's own store page. No game files are
hosted, mirrored or downloaded by AnyOS.
- **Platforms** - one card per backend with install state, requirements and a link to its source and
releases.
- **Setup** - first-run wizard that asks for file access, a game folder and reports which backends
are installed.

## Backends

AnyOS is a launcher, not an emulator. Each platform runs inside its own app, which you install
separately; AnyOS detects it and sends the game to it, skipping the backend's library screen when
that backend accepts a view intent.

| Platform | Backend | Link |
| --- | --- | --- |
| PlayStation 5 | KytyPS5 Plus (`com.kytyps5.plus`) | https://github.com/erickmendes22/KytyPS5Plus-Android |
| PlayStation 4 | Bachata S4+ | https://github.com/erickmendes22/Bachata-S4-Plus |
| PlayStation 3 | no usable Android core | https://github.com/Joshingtonn123/gamehub-lite-Plus |
| Xbox 360 | X360 Mobile | https://github.com/Ashnar2602/X360-Mobile---OFFICIAL |
| Nintendo Switch | Eden SX2A (`dev.eden.nx2`) | https://github.com/JaviiDeveloper/eden-nx2-android |
| iPhone OS | HyperHLE Reborn | https://github.com/KlugKlugTG/HyperHLE-Reborn |
| PC | Winlator (`com.winlator`) | https://github.com/brunodev85/winlator |

Package ids are guesses for the backends that do not document one. They are plain strings in
`app/src/main/java/com/anyos/launcher/Catalog.kt` - correct one there and the card starts detecting.

Backends are **not** bundled. They are separate projects under their own licences (GPL-2.0,
GPL-3.0, MPL-2.0) with their own native builds, keys and drivers, and two of the links above ship
binaries without matching public source. AnyOS never redistributes them.

## Build locally

JDK 17 and Android SDK 34 are enough; there is no Gradle wrapper in the repo on purpose.

```sh
gradle :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Release builds are signed with the debug key so a sideloadable APK always exists without secrets.
Use your own keystore for distribution.

## Privacy

No accounts, no analytics, no telemetry, no network calls except the store links you tap. The library
is JSON in `SharedPreferences` plus the document URIs Android granted to AnyOS.

## Legal

AnyOS ships no games, ROMs, firmware or console keys, and does not link to any. Use dumps of media
you own. Platform names are trademarks of their owners; this project is not affiliated with Sony,
Microsoft, Nintendo or Apple.

MIT licensed - see [LICENSE](LICENSE).
