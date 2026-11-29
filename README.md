# AnyOS

**AnyOS** is an all-in-one Android console OS frontend modeled after the **PlayStation 5 Main Menu**. It ships **all 6 console & OS emulator backends built inside the repository (`backends/`) and bundled offline inside `AnyOS.apk`**, extracts real game icons automatically, and boots games directly into their matching backend when you press **Play Game**.

---

## Integrated Emulator Backends (`backends/`)

| Platform | Integrated Backend | Repository Path | Runtime Package & Direct-Boot Route |
| :--- | :--- | :--- | :--- |
| **PlayStation 5** | **KytyPS5 Plus** | `backends/kytyps5-plus` | `com.kytyps5.plus` — `com.kytyps5.plus.LAUNCH_GAME` straight into `GameActivity` |
| **PlayStation 4** | **Bachata S4+** | `backends/bachata-s4-plus` | `com.bachatas4.android` — `ACTION_VIEW` / `game_path` launch |
| **PC (Windows)** | **GameHub Lite+** | `backends/gamehub-lite-plus` | `gamehub.lite.Plus` — `gamehub.lite.Plus.LAUNCH_GAME` (`GameDetailActivity`) & `.exe` URI launch |
| **iOS** | **HyperHLE Reborn** | `backends/hyperhle-reborn` | `org.hyperhle.reborn` — `org.hyperhle.reborn.LAUNCH_GAME` staging `.ipa`/`.app` directly into `SDL_main(argc, argv)` |
| **Xbox 360** | **X360 Mobile** | `backends/x360-mobile` | `emu.x360mobile.com` — `ACTION_VIEW` with granted `content://` URI & path |
| **Nintendo Switch / Switch 2** | **Eden SX2A** | `backends/eden-nx2-android` | `dev.eden.nx2` — `EmulationActivity` (`application/octet-stream` `content://` URI or `exefs_path`) |

---

## Highlights

- **Authentic PS5 Main Menu UI (Adaptive Landscape & Portrait)**
  - Top-left **`Games` | `Media` | `Cores`** category bar with live search (`⌕`), quick import (`+`), setup (`⚙`), and digital clock.
  - Signature **PS5 Top Game Icon Rail** with rounded-square game tiles, double-ring white/glow focus frame, inline active game label, and end-of-rail **`Game Library`** 3×3 grid tile.
  - Full-bleed **PS5 Atmospheric Hero Stage** with dynamic cover/fanart backdrop, cinema vignettes, platform readiness pill, **`Play Game`** white pill button, **`•••`** Options menu, and frosted-glass Integrated Backend card.
  - Full **Gamepad / D-Pad navigation** (`D-Pad Left/Right` on rail, `L1/R1` platform filter, `A/Cross` Play Game, `Y/Triangle` Game Options).
- **Automatic Multi-Format Game Icon & Metadata Extraction**
  - **PS5 / PS4**: Reads `sce_sys/icon0.png`, `pic1.png` / `pic0.png`, `param.json` (PS5), and binary `param.sfo` (PS4), plus embedded PNG icons inside `.pkg` archives.
  - **iOS (`.ipa` / `.app`)**: Parses XML & binary `Info.plist` (`CFBundleDisplayName`, icon entries), extracts the sharpest icon inside `Payload/*.app/`, and converts Apple **CgBI** (`CgBI` chunk, BGR premultiplied + raw deflate) PNGs into standard Android RGBA PNGs.
  - **PC (`.exe`)**: Parses PE32 / PE32+ `.rsrc` resource directories (`RT_GROUP_ICON` + `RT_ICON`) to extract embedded high-DPI PNG or DIB icons directly from Windows executables.
  - **Nintendo Switch**: Extracts JPEG icons & titles from `.nro` `ASET` trailers, sidecar `icon.jpg`/`cover.png`, and Switch 2 `exefs/` folders.
  - **Xbox 360**: Scans STFS / GOD / XEX headers for embedded PNG thumbnails and sidecar cover art.
  - **Custom Artwork & Crisp Fallback Covers**: Pick custom icons or 1080p hero backgrounds from **`•••`**, with stylized console cover badges generated automatically if a raw dump has no embedded art.
- **Offline All-in-One APK Packaging**
  - All 6 backend APKs are stored uncompressed inside `assets/backends/*.apk` alongside SHA-256 verified `manifest.json`.
  - On first launch of a platform, AnyOS streams the embedded backend APK directly into Android's `PackageInstaller.Session` completely offline and **automatically boots your selected game the moment activation completes**.

---

## Building `AnyOS.apk`

### 1. Stage all 6 integrated backend APKs + `manifest.json`

```bash
./scripts/prepare-backends.sh all
```

*(Set `ANYOS_BUILD_HYPERHLE_RUST=1` when NDK `25.2.9519653`, Boost `1.81.0`, Rust `aarch64-linux-android`, and `cargo-ndk@3.5.4` are installed to compile `libtouchHLE.so` from `backends/hyperhle-reborn/src`.)*

### 2. Assemble the all-in-one `AnyOS.apk`

```bash
gradle :app:assembleDebug --no-daemon
cp app/build/outputs/apk/debug/app-debug.apk out/AnyOS.apk
```

### Continuous Integration

`.github/workflows/android.yml` builds `backend-ps5`, `backend-pc`, and `backend-ios` in parallel, stages `ps4.apk`, `xbox.apk`, and `switch.apk` with `apksigner` & SHA-256 verification, assembles the unified `out/AnyOS.apk`, verifies its signature and embedded cores, and uploads the `AnyOS-apk` artifact.

---

## Legal

AnyOS does **not** ship, host, or link to copyrighted BIOS/firmware files, cryptographic keys, or game ROMs/IPAs/ISOs. The **Media** tab links solely to official publisher stores.
