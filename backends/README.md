# AnyOS Integrated Emulator Backends

This directory holds the 6 platform emulator backend repositories integrated into AnyOS.
During an AnyOS build (`scripts/prepare-backends.sh` / `.github/workflows/android.yml`), all 6
backends are compiled/patched/packaged into `app/src/main/assets/backends/*.apk` along with an
auto-generated `manifest.json`, producing a single offline all-in-one `AnyOS.apk`.

| Platform | Directory | Upstream Repository | Package ID | Direct-Boot Protocol |
| --- | --- | --- | --- | --- |
| **PlayStation 4** | `bachata-s4-plus/` | `erickmendes22/Bachata-S4-Plus` | `com.bachatas4.android` | `ACTION_VIEW` + `game_path` / `pkg_uri` handoff |
| **PlayStation 5** | `kytyps5-plus/` | `erickmendes22/KytyPS5Plus-Android` | `com.kytyps5.plus` | Patched `MainActivity` (`com.kytyps5.plus.LAUNCH_GAME` + `EXTRA_GAME_PATH`) -> boots directly into `GameActivity` |
| **PC (Windows)** | `gamehub-lite-plus/` | `Joshingtonn123/gamehub-lite-Plus` | `gamehub.lite.Plus` | Built via `patch.sh`; launches `gamehub.lite.Plus.LAUNCH_GAME` (`localGameId`) or `ACTION_VIEW` |
| **iPhone OS (iOS)** | `hyperhle-reborn/` | `KlugKlugTG/HyperHLE-Reborn` | `org.hyperhle.reborn` | Patched `MainActivity` + Rust `SDL_main(argc, argv)` (`org.hyperhle.reborn.LAUNCH_GAME` + `EXTRA_GAME_PATH`) -> boots `.ipa`/`.app` directly without picker |
| **Xbox 360** | `x360-mobile/` | `Ashnar2602/X360-Mobile---OFFICIAL` | `emu.x360mobile.com` | Official signed APK (`ACTION_VIEW` + SAF document URI grant) |
| **Nintendo Switch / Switch 2** | `eden-nx2-android/` | `JaviiDeveloper/eden-nx2-android` | `dev.eden.nx2` | `EmulationActivity` (`EXTRA_EXEFS_PATH = "exefs_path"` for loose folders or `ACTION_VIEW` `application/octet-stream` for `.nsp`/`.xci`/`.nup`/`.nro`) |

## Licensing

Each subdirectory retains its own upstream `LICENSE` file (GPL-2.0, GPL-3.0, MPL-2.0, etc.).
Because Android isolates each backend APK in its own package and process (needed for conflicting
SDL2/SDL3 runtimes, custom Vulkan drivers, and signed binary-only packages), AnyOS activates
embedded backend APKs via Android's `PackageInstaller` offline from `assets/backends/` on first launch.
