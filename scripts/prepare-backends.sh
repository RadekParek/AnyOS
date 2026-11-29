#!/usr/bin/env bash
set -euo pipefail

# AnyOS Backend Builder & Packager
# Prepares all 6 integrated emulator backend APKs into app/src/main/assets/backends/
# and writes app/src/main/assets/backends/manifest.json with verified package metadata.
#
# Usage:
#   ./scripts/prepare-backends.sh all              # Prepare all 6 backends + manifest.json
#   ./scripts/prepare-backends.sh ps5              # Build patched KytyPS5 Plus APK -> ps5.apk
#   ./scripts/prepare-backends.sh pc               # Build GameHub Lite Plus APK -> pc.apk
#   ./scripts/prepare-backends.sh ios              # Build patched HyperHLE Reborn APK -> ios.apk
#   ./scripts/prepare-backends.sh ps4              # Build Bachata S4+ + Direct-Boot trampoline -> ps4.apk
#   ./scripts/prepare-backends.sh xbox             # Fetch official signed X360 Mobile APK -> xbox.apk
#   ./scripts/prepare-backends.sh switch           # Fetch Eden SX2A APK -> switch.apk
#   ./scripts/prepare-backends.sh manifest         # Generate manifest.json from staged APKs

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${ANYOS_BACKENDS_OUT_DIR:-$ROOT_DIR/app/src/main/assets/backends}"
WORK_ROOT="${ANYOS_BACKENDS_WORK_DIR:-/tmp/anyos-backend-build}"
ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"

mkdir -p "$OUT_DIR" "$WORK_ROOT"

# Network fetches on GitHub-hosted runners occasionally drop the connection;
# retry with backoff instead of failing the whole All-in-One build.
fetch() {
  local url="$1" out="$2"
  curl -fsSL --retry 6 --retry-delay 5 --retry-all-errors \
    --connect-timeout 30 --max-time 1800 "$url" -o "$out"
}

ensure_sdkmanager() {
  if [ -x "$ANDROID_SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    echo "$ANDROID_SDK/cmdline-tools/latest/bin/sdkmanager"
    return 0
  fi
  local existing
  existing="$(ls -1 "$ANDROID_SDK"/cmdline-tools/*/bin/sdkmanager 2>/dev/null | tail -n 1 || true)"
  if [ -n "$existing" ] && [ -x "$existing" ]; then
    echo "$existing"
    return 0
  fi
  echo "Bootstrapping Android SDK command-line tools into $ANDROID_SDK..." >&2
  mkdir -p "$ANDROID_SDK/cmdline-tools" "$WORK_ROOT"
  curl -fsSL "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip" -o "$WORK_ROOT/cmdtools.zip"
  unzip -q "$WORK_ROOT/cmdtools.zip" -d "$WORK_ROOT/cmdtools_tmp"
  rm -rf "$ANDROID_SDK/cmdline-tools/latest"
  mv "$WORK_ROOT/cmdtools_tmp/cmdline-tools" "$ANDROID_SDK/cmdline-tools/latest"
  rm -rf "$WORK_ROOT/cmdtools.zip" "$WORK_ROOT/cmdtools_tmp"
  echo "$ANDROID_SDK/cmdline-tools/latest/bin/sdkmanager"
}

install_sdk() {
  local sdkm
  sdkm="$(ensure_sdkmanager)"
  yes | "$sdkm" --sdk_root="$ANDROID_SDK" --licenses >/dev/null || true
  "$sdkm" --sdk_root="$ANDROID_SDK" --install "$@" >/dev/null
  echo "Installed Android SDK packages: $*"
}

find_build_tool() {
  local tool="$1"
  if command -v "$tool" >/dev/null 2>&1; then
    command -v "$tool"
    return 0
  fi
  local bt
  bt="$(ls -1d "$ANDROID_SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
  if [ -n "$bt" ] && [ -x "$bt/$tool" ]; then
    echo "$bt/$tool"
    return 0
  fi
  echo "ERROR: Required Android SDK build-tool '$tool' not found under $ANDROID_SDK" >&2
  return 1
}

ensure_debug_keystore() {
  local ks="$HOME/.android/debug.keystore"
  if [ ! -f "$ks" ]; then
    mkdir -p "$HOME/.android"
    keytool -genkeypair -v \
      -keystore "$ks" \
      -storepass android \
      -alias androiddebugkey \
      -keypass android \
      -keyalg RSA \
      -keysize 2048 \
      -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
  fi
  echo "$ks"
}

ensure_apktool() {
  local jar="$WORK_ROOT/apktool_2.12.1.jar"
  if [ ! -f "$jar" ]; then
    curl -fsSL "https://github.com/iBotPeaches/Apktool/releases/download/v2.12.1/apktool_2.12.1.jar" -o "$jar"
  fi
  local wrapper="$WORK_ROOT/bin/apktool"
  mkdir -p "$WORK_ROOT/bin"
  cat > "$wrapper" <<EOF
#!/usr/bin/env bash
exec java -Xmx4096m -jar "$jar" "\$@"
EOF
  chmod +x "$wrapper"
  export PATH="$WORK_ROOT/bin:$PATH"
}

build_ps5() {
  echo "=== [PS5] Building KytyPS5 Plus with AnyOS Direct-Boot patch ==="
  local work="$WORK_ROOT/ps5"
  rm -rf "$work" && mkdir -p "$work/native/3rdparty/SDL3" "$work/native/3rdparty/libadrenotools/src/hook"

  local base_apk="$work/KytyPS5-Plus-0.1.0.apk"
  fetch "https://github.com/erickmendes22/KytyPS5Plus-Android/releases/download/0.1.0/KytyPS5-Plus-0.1.0.apk" "$base_apk"

  unzip -q "$base_apk" "lib/arm64-v8a/*" -d "$work/extracted"
  cp -f "$work/extracted/lib/arm64-v8a/libmain.so" "$work/native/libmain.so"
  cp -f "$work/extracted/lib/arm64-v8a/libSDL3.so" "$work/native/3rdparty/SDL3/libSDL3.so"
  for hook in "$work/extracted/lib/arm64-v8a"/lib*hook*.so; do
    [ -f "$hook" ] && cp -f "$hook" "$work/native/3rdparty/libadrenotools/src/hook/"
  done

  local ks
  ks="$(ensure_debug_keystore)"

  pushd "$ROOT_DIR/backends/kytyps5-plus/android" >/dev/null
  echo "sdk.dir=$ANDROID_SDK" > local.properties
  chmod +x ./gradlew
  KYTY_KEYSTORE_FILE="$ks" \
  KYTY_KEYSTORE_PASSWORD=android \
  KYTY_KEY_ALIAS=androiddebugkey \
  KYTY_KEY_PASSWORD=android \
    ./gradlew --no-daemon assembleRelease \
      -PkytyNativeDir="$work/native" \
      -PkytyVersionCode=101 \
      -PkytyVersionName="0.1.0-anyos"
  local built
  built="$(ls -1 app/build/outputs/apk/release/*.apk | head -n 1)"
  cp -f "$built" "$OUT_DIR/ps5.apk"
  rm -rf app/build .gradle local.properties
  popd >/dev/null
  echo "=== [PS5] Ready: $OUT_DIR/ps5.apk ($(du -h "$OUT_DIR/ps5.apk" | cut -f1)) ==="
}

build_pc() {
  echo "=== [PC] Building GameHub Lite Plus from backends/gamehub-lite-plus ==="
  ensure_apktool
  local work="$WORK_ROOT/pc"
  rm -rf "$work" && mkdir -p "$work"
  cp -a "$ROOT_DIR/backends/gamehub-lite-plus/." "$work/"

  pushd "$work" >/dev/null
  mkdir -p apk
  fetch "https://github.com/Producdevity/gamehub-lite/releases/download/v5.1.0-patch/GameHub-5.1.0.apk" apk/GameHub-5.1.0.apk

  if ls extension/*.java >/dev/null 2>&1; then
    local android_jar="$ANDROID_SDK/platforms/android-34/android.jar"
    if [ ! -f "$android_jar" ]; then
      android_jar="$(ls -1 "$ANDROID_SDK"/platforms/android-*/android.jar | sort -V | tail -n 1)"
    fi
    local d8
    d8="$(find_build_tool d8)"
    mkdir -p ext_classes ext_dex
    javac -source 8 -target 8 -cp "$android_jar" -d ext_classes extension/*.java
    "$d8" --release --output ext_dex $(find ext_classes -name '*.class')
    export EXTENSION_DEX_PATH="$work/ext_dex/classes.dex"
  fi

  chmod +x ./patch.sh
  ./patch.sh
  cp -f output/GameHub-Lite-Plus.apk "$OUT_DIR/pc.apk"
  popd >/dev/null
  rm -rf "$work"
  echo "=== [PC] Ready: $OUT_DIR/pc.apk ($(du -h "$OUT_DIR/pc.apk" | cut -f1)) ==="
}

build_ios() {
  echo "=== [iOS] Building HyperHLE Reborn with AnyOS Direct-Boot patch ==="
  local work="$WORK_ROOT/ios"
  rm -rf "$work" && mkdir -p "$work"

  # Fetch upstream Android release zip (provides bundled CJK fonts + fallback native libs if Rust NDK build is skipped)
  local rel_zip="$work/HyperHLE_Android_AArch64.zip"
  fetch "https://github.com/KlugKlugTG/HyperHLE-Reborn/releases/download/v1.4.10/HyperHLE_Android_AArch64.zip" "$rel_zip"
  mkdir -p "$work/rel"
  unzip -q "$rel_zip" -d "$work/rel"
  local upstream_apk
  upstream_apk="$(find "$work/rel" -name '*.apk' | head -n 1)"

  cp -a "$ROOT_DIR/backends/hyperhle-reborn/." "$work/src/"

  # src/paths.rs uses include_str!("../HyperHLE_apps/README.txt"); the Rust
  # compile fails outright if the file is not present in the checkout.
  mkdir -p "$work/src/HyperHLE_apps"
  if [ ! -f "$work/src/HyperHLE_apps/README.txt" ]; then
    echo "Drop .ipa / .app bundles here to run them in HyperHLE." > "$work/src/HyperHLE_apps/README.txt"
  fi

  # Restore full font set from upstream APK assets into touchHLE_fonts/
  mkdir -p "$work/apk_assets"
  unzip -q "$upstream_apk" "assets/touchHLE_fonts/*" "lib/arm64-v8a/*" -d "$work/apk_assets" || true
  if [ -d "$work/apk_assets/assets/touchHLE_fonts" ]; then
    cp -n "$work/apk_assets/assets/touchHLE_fonts/"* "$work/src/touchHLE_fonts/" 2>/dev/null || true
  fi

  if [ "${ANYOS_BUILD_HYPERHLE_RUST:-0}" = "1" ] && command -v cargo >/dev/null 2>&1; then
    echo "Building native libtouchHLE.so from patched Rust source..."
    pushd "$work/src" >/dev/null
    # Hydrate vendor submodules at exact upstream pinned commits
    hydrate_pinned() {
      local dir="$1" url="$2" sha="$3"
      rm -rf "$dir"
      git init -q "$dir"
      git -C "$dir" remote add origin "$url"
      git -C "$dir" fetch --depth 1 origin "$sha"
      git -C "$dir" checkout -q FETCH_HEAD
    }
    hydrate_pinned vendor/stb https://github.com/nothings/stb.git 9f1776a36d2a3d63c52f705c3a84b372cfed4340
    hydrate_pinned vendor/dynarmic https://github.com/KlugKlugTG/dynarmic.git 03aaaecf7f90789fe2418ac34444e623bfa4f5c2
    git -C vendor/dynarmic submodule update --init --recursive --depth 1 || true
    hydrate_pinned vendor/openal-soft https://github.com/kcat/openal-soft.git 23c8a35505fe6ab7a5c87754911a133b23ac75cf
    hydrate_pinned vendor/libxml2 https://github.com/GNOME/libxml2.git 02d577715e1951cf114ca4e9adaf5605156c4f4c
    hydrate_pinned vendor/SDL https://github.com/libsdl-org/SDL.git 07d0f51fa292895443f563f0cbde4cb3802d87fa

    if [ ! -d vendor/boost ]; then
      fetch "https://archives.boost.io/release/1.81.0/source/boost_1_81_0.7z" "$work/boost.7z"
      7z -ovendor x "$work/boost.7z" >/dev/null
      mv vendor/boost_1_81_0 vendor/boost
    fi

    # Install CMake 3.31.6 (CMake 4.x on newer runners rejects legacy <3.5 subprojects)
    curl -fsSL -o "$work/cmake.tar.gz" "https://github.com/Kitware/CMake/releases/download/v3.31.6/cmake-3.31.6-linux-x86_64.tar.gz"
    tar -xzf "$work/cmake.tar.gz" -C "$work"
    export PATH="$work/cmake-3.31.6-linux-x86_64/bin:$PATH"
    export CMAKE="$work/cmake-3.31.6-linux-x86_64/bin/cmake"
    export CMAKE_POLICY_VERSION_MINIMUM=3.5

    local ndk_dir="$ANDROID_SDK/ndk/25.2.9519653"
    if [ ! -d "$ndk_dir" ]; then
      install_sdk "ndk;25.2.9519653"
    fi
    echo "sdk.dir=$ANDROID_SDK" > android/local.properties
    mkdir -p target/aarch64-linux-android/release/deps
    unset GITHUB_RUN_ID GITHUB_EVENT_NAME GITHUB_REPOSITORY GITHUB_REF_NAME || true
    ANDROID_NDK="$ndk_dir" \
    ANDROID_NDK_HOME="$ndk_dir" \
    ANDROID_NDK_ROOT="$ndk_dir" \
    CMAKE="$work/cmake-3.31.6-linux-x86_64/bin/cmake" \
    CMAKE_POLICY_VERSION_MINIMUM=3.5 \
      cargo ndk -t arm64-v8a -p 21 -o android/app/jniLibs build --release \
        --lib --no-default-features \
        --features "touchHLE_openal_soft_wrapper/static,touchHLE_libxml2_wrapper/static,sdl2/bundled"
    ANDROID_NDK_ROOT="$ndk_dir" \
    CMAKE="$work/cmake-3.31.6-linux-x86_64/bin/cmake" \
    CMAKE_POLICY_VERSION_MINIMUM=3.5 \
      gradle -p android assembleRelease --no-daemon
    cp -f android/app/build/outputs/apk/release/HyperHLE-Reborn-release.apk "$OUT_DIR/ios.apk"
    popd >/dev/null
  else
    echo "Packaging HyperHLE Reborn Android frontend with AnyOS Direct-Boot Intent handler..."
    ensure_apktool
    local decoded="$work/decoded"
    apktool d -f "$upstream_apk" -o "$decoded"

    # Compile patched MainActivity.java against SDLActivity & Android SDK and inject updated classes
    local android_jar
    android_jar="$(ls -1 "$ANDROID_SDK"/platforms/android-*/android.jar | sort -V | tail -n 1)"
    local d8 zipalign apksigner ks
    d8="$(find_build_tool d8)"
    zipalign="$(find_build_tool zipalign)"
    apksigner="$(find_build_tool apksigner)"
    ks="$(ensure_debug_keystore)"

    mkdir -p "$work/java_classes" "$work/java_dex"
    javac -source 8 -target 8 -cp "$android_jar" -d "$work/java_classes" \
      "$work/src/android/app/src/main/java/org/libsdl/app/"*.java \
      "$work/src/android/app/src/main/java/org/touchhle/android/"*.java
    "$d8" --release --output "$work/java_dex" $(find "$work/java_classes" -name '*.class' | grep 'org/touchhle/android/MainActivity')

    # Patch AndroidManifest.xml package to deterministic org.hyperhle.reborn and enable ACTION_VIEW + LAUNCH_GAME
    python3 - "$decoded/AndroidManifest.xml" <<'PY'
import sys, re
from pathlib import Path
p = Path(sys.argv[1])
s = p.read_text(encoding='utf-8')
old_pkg_m = re.search(r'package="([^"]+)"', s)
old_pkg = old_pkg_m.group(1) if old_pkg_m else 'org.hyperhle.reborn'
s = re.sub(r'package="[^"]+"', 'package="org.hyperhle.reborn"', s, count=1)
s = s.replace(f'android:authorities="{old_pkg}.provider"', 'android:authorities="org.hyperhle.reborn.provider"')
if 'MANAGE_EXTERNAL_STORAGE' not in s:
    s = s.replace('<application', '<uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE"/>\n    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE"/>\n    <application', 1)
inject_filters = """            <intent-filter>
                <action android:name="org.hyperhle.reborn.LAUNCH_GAME"/>
                <category android:name="android.intent.category.DEFAULT"/>
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.VIEW"/>
                <category android:name="android.intent.category.DEFAULT"/>
                <category android:name="android.intent.category.BROWSABLE"/>
                <data android:mimeType="*/*"/>
            </intent-filter>
        </activity>"""
if 'org.hyperhle.reborn.LAUNCH_GAME' not in s:
    s = s.replace('</activity>', inject_filters, 1)
p.write_text(s, encoding='utf-8')
PY

    # Replace MainActivity smali with freshly compiled smali/dex via secondary dex slot
    find "$decoded" -path '*/org/touchhle/android/MainActivity*.smali' -delete
    local next_dex_idx=2
    while [ -f "$decoded/classes${next_dex_idx}.dex" ] || [ -d "$decoded/smali_classes${next_dex_idx}" ]; do
      next_dex_idx=$((next_dex_idx + 1))
    done

    apktool b "$decoded" -o "$work/unsigned.apk"
    cp "$work/java_dex/classes.dex" "$work/classes${next_dex_idx}.dex"
    (cd "$work" && zip -q -0 "$work/unsigned.apk" "classes${next_dex_idx}.dex")
    "$zipalign" -f -p 4 "$work/unsigned.apk" "$work/aligned.apk"
    "$apksigner" sign --ks "$ks" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
      --out "$OUT_DIR/ios.apk" "$work/aligned.apk"
  fi
  rm -rf "$work"
  echo "=== [iOS] Ready: $OUT_DIR/ios.apk ($(du -h "$OUT_DIR/ios.apk" | cut -f1)) ==="
}

PS4_BASE_URL="https://github.com/erickmendes22/Bachata-S4-Plus/releases/download/0.2.7/Bachata-S4-Plus-v0.2.7.apk"
PS4_TRAMPOLINE_CLASS="com/anyos/bridge/Ps4DirectBootActivity"

write_ps4_trampoline_smali() {
  local dest="$1"
  mkdir -p "$dest/com/anyos/bridge"
  cat > "$dest/com/anyos/bridge/Ps4DirectBootActivity.smali" <<'SMALI'
.class public Lcom/anyos/bridge/Ps4DirectBootActivity;
.super Landroid/app/Activity;
.source "Ps4DirectBootActivity.java"

# AnyOS Direct-Boot trampoline injected into ps4.apk.
# Receives the game to boot from AnyOS, powers up the internal EmulationService
# session directly (no library / detail screen), then hands the UI to the
# emulator Activity which attaches to that already-running session.

# direct methods
.method public constructor <init>()V
    .locals 0
    invoke-direct {p0}, Landroid/app/Activity;-><init>()V
    return-void
.end method

.method protected onCreate(Landroid/os/Bundle;)V
    .locals 10
    invoke-super {p0, p1}, Landroid/app/Activity;->onCreate(Landroid/os/Bundle;)V

    const-string v0, ""
    move-object v3, v0   # gamePath
    move-object v4, v0   # gameId
    move-object v5, v0   # vulkanDriver
    move-object v6, v0   # sessionName

    invoke-virtual {p0}, Landroid/app/Activity;->getIntent()Landroid/content/Intent;
    move-result-object v1
    if-eqz v1, :extras_done

    :try_start_0
    const-string v2, "game_path"
    invoke-virtual {v1, v2}, Landroid/content/Intent;->getStringExtra(Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2
    if-eqz v2, :gp_done
    move-object v3, v2
    :gp_done

    const-string v2, "game_id"
    invoke-virtual {v1, v2}, Landroid/content/Intent;->getStringExtra(Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2
    if-eqz v2, :gi_done
    move-object v4, v2
    :gi_done

    const-string v2, "vulkan_driver"
    invoke-virtual {v1, v2}, Landroid/content/Intent;->getStringExtra(Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2
    if-eqz v2, :vd_done
    move-object v5, v2
    :vd_done

    const-string v2, "title"
    invoke-virtual {v1, v2}, Landroid/content/Intent;->getStringExtra(Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2
    if-eqz v2, :tt_done
    move-object v6, v2
    :tt_done

    # If no filesystem path was supplied fall back to the incoming data URI.
    invoke-virtual {v3}, Ljava/lang/String;->length()I
    move-result v2
    if-nez v2, :path_ready
    invoke-virtual {v1}, Landroid/content/Intent;->getData()Landroid/net/Uri;
    move-result-object v2
    if-eqz v2, :path_ready
    invoke-virtual {v2}, Landroid/net/Uri;->toString()Ljava/lang/String;
    move-result-object v2
    if-eqz v2, :path_ready
    const-string v7, "file://"
    const-string v8, ""
    invoke-virtual {v2, v7, v8}, Ljava/lang/String;->replace(Ljava/lang/CharSequence;Ljava/lang/CharSequence;)Ljava/lang/String;
    move-result-object v3
    :path_ready
    :try_end_0
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_0} :catch_0

    goto :extras_done
    :catch_0
    nop
    :extras_done

    # Persist the selected Vulkan driver where the PS4 core reads it.
    :try_start_1
    invoke-virtual {v5}, Ljava/lang/String;->length()I
    move-result v2
    if-lez v2, :prefs_done
    const-string v7, "emulator_settings"
    const/4 v8, 0x0
    invoke-virtual {p0, v7, v8}, Landroid/content/Context;->getSharedPreferences(Ljava/lang/String;I)Landroid/content/SharedPreferences;
    move-result-object v7
    invoke-interface {v7}, Landroid/content/SharedPreferences;->edit()Landroid/content/SharedPreferences$Editor;
    move-result-object v7
    const-string v8, "vulkan_driver"
    invoke-interface {v7, v8, v5}, Landroid/content/SharedPreferences$Editor;->putString(Ljava/lang/String;Ljava/lang/String;)Landroid/content/SharedPreferences$Editor;
    move-result-object v7
    invoke-interface {v7}, Landroid/content/SharedPreferences$Editor;->apply()V
    :prefs_done
    :try_end_1
    .catch Ljava/lang/Throwable; {:try_start_1 .. :try_end_1} :catch_1

    goto :prefs_ok
    :catch_1
    nop
    :prefs_ok

    # 1) Bring up the emulator UI task so it attaches to the session below.
    :try_start_2
    new-instance v7, Landroid/content/Intent;
    const-string v8, "android.intent.action.MAIN"
    invoke-direct {v7, v8}, Landroid/content/Intent;-><init>(Ljava/lang/String;)V
    invoke-virtual {p0}, Landroid/app/Activity;->getPackageName()Ljava/lang/String;
    move-result-object v8
    const-string v9, "com.bachatas4.android.MainActivity"
    invoke-virtual {v7, v8, v9}, Landroid/content/Intent;->setClassName(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
    const/high16 v8, 0x10000000
    invoke-virtual {v7, v8}, Landroid/content/Intent;->addFlags(I)Landroid/content/Intent;
    const-string v8, "anyos_direct_boot"
    const/4 v9, 0x1
    invoke-virtual {v7, v8, v9}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Z)Landroid/content/Intent;
    invoke-virtual {p0, v7}, Landroid/app/Activity;->startActivity(Landroid/content/Intent;)V
    :try_end_2
    .catch Ljava/lang/Throwable; {:try_start_2 .. :try_end_2} :catch_2

    goto :main_started
    :catch_2
    nop
    :main_started

    # 2) Start the internal emulation session straight from the game path.
    :try_start_3
    new-instance v7, Landroid/content/Intent;
    const-string v8, "com.bachatas4.android.action.START_EMULATION"
    invoke-direct {v7, v8}, Landroid/content/Intent;-><init>(Ljava/lang/String;)V
    invoke-virtual {p0}, Landroid/app/Activity;->getPackageName()Ljava/lang/String;
    move-result-object v8
    const-string v9, "com.bachatas4.android.service.EmulationService"
    invoke-virtual {v7, v8, v9}, Landroid/content/Intent;->setClassName(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
    const-string v8, "game_id"
    invoke-virtual {v7, v8, v4}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
    const-string v8, "game_path"
    invoke-virtual {v7, v8, v3}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
    const-string v8, "vulkan_driver"
    invoke-virtual {v7, v8, v5}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
    const-string v8, "title"
    invoke-virtual {v7, v8, v6}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
    invoke-virtual {p0, v7}, Landroid/content/Context;->startService(Landroid/content/Intent;)Landroid/content/ComponentName;
    :try_end_3
    .catch Ljava/lang/Throwable; {:try_start_3 .. :try_end_3} :catch_3

    goto :session_started
    :catch_3
    nop
    :session_started

    invoke-virtual {p0}, Landroid/app/Activity;->finish()V
    return-void
.end method
SMALI
}

inject_ps4_trampoline() {
  local decoded="$1"
  local smali_root
  smali_root="$(ls -1d "$decoded"/smali_classes* 2>/dev/null | sort -V | tail -n 1)"
  [ -n "$smali_root" ] || smali_root="$decoded/smali"
  [ -d "$smali_root" ] || return 1
  write_ps4_trampoline_smali "$smali_root"
  [ -f "$smali_root/com/anyos/bridge/Ps4DirectBootActivity.smali" ] || return 1

  python3 - "$decoded/AndroidManifest.xml" <<'PY'
import sys
from pathlib import Path

manifest = Path(sys.argv[1])
xml = manifest.read_text(encoding="utf-8")
if "com.anyos.bridge.Ps4DirectBootActivity" in xml:
    raise SystemExit(0)
activity = """        <activity
            android:name="com.anyos.bridge.Ps4DirectBootActivity"
            android:exported="true"
            android:excludeFromRecents="true"
            android:noHistory="true"
            android:theme="@android:style/Theme.Translucent.NoTitleBar">
            <intent-filter>
                <action android:name="com.anyos.bridge.PS4_DIRECT_BOOT"/>
                <category android:name="android.intent.category.DEFAULT"/>
            </intent-filter>
        </activity>
"""
if "</application>" not in xml:
    raise SystemExit("AndroidManifest.xml has no </application>")
xml = xml.replace("</application>", activity + "    </application>", 1)
manifest.write_text(xml, encoding="utf-8")
PY
}

repack_stored_native_libs() {
  # apktool re-compresses lib/*.so; Bachata ships them uncompressed with
  # extractNativeLibs=false, so restore stored (4-byte aligned) native libs.
  local unsigned="$1" stored="$2"
  local stage libs
  stage="$(mktemp -d)"
  libs="$(mktemp)"
  unzip -q "$unsigned" -d "$stage"
  rm -rf "$stage/META-INF"
  find "$stage" -maxdepth 1 \( -name '*.RSA' -o -name '*.SF' -o -name '*.MF' \) -delete
  rm -f "$stored"
  ( cd "$stage" && zip -q -r -X "$stored" . -x "lib/*" )
  if [ -d "$stage/lib" ]; then
    ( cd "$stage" && find lib -type f -print > "$libs" )
    if [ -s "$libs" ]; then
      ( cd "$stage" && zip -q -0 -X "$stored" -@ < "$libs" )
    fi
  fi
  rm -rf "$stage" "$libs"
}

build_ps4() {
  echo "=== [PS4] Building Bachata S4+ with AnyOS Direct-Boot trampoline ==="
  ensure_apktool
  local work="$WORK_ROOT/ps4"
  rm -rf "$work" && mkdir -p "$work"

  local base_apk="$work/base.apk"
  fetch "$PS4_BASE_URL" "$base_apk"

  local zipalign apksigner ks
  zipalign="$(find_build_tool zipalign)"
  apksigner="$(find_build_tool apksigner)"
  ks="$(ensure_debug_keystore)"

  if ! apktool d -f "$base_apk" -o "$work/decoded" >/dev/null 2>&1; then
    echo "::warning::PS4 apktool decode failed — shipping unpatched ps4.apk (no direct boot)"
    cp -f "$base_apk" "$OUT_DIR/ps4.apk"
    rm -rf "$work"
    return 0
  fi

  if ! inject_ps4_trampoline "$work/decoded"; then
    echo "::warning::PS4 trampoline injection failed — shipping unpatched ps4.apk (no direct boot)"
    cp -f "$base_apk" "$OUT_DIR/ps4.apk"
    rm -rf "$work"
    return 0
  fi

  if ! apktool b "$work/decoded" -o "$work/unsigned.apk" >/dev/null 2>&1; then
    echo "::warning::PS4 apktool rebuild failed — shipping unpatched ps4.apk (no direct boot)"
    cp -f "$base_apk" "$OUT_DIR/ps4.apk"
    rm -rf "$work"
    return 0
  fi

  repack_stored_native_libs "$work/unsigned.apk" "$work/stored.apk"
  "$zipalign" -f -p 4 "$work/stored.apk" "$work/aligned.apk"
  "$apksigner" sign --ks "$ks" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out "$OUT_DIR/ps4.apk" "$work/aligned.apk"

  local aapt2
  aapt2="$(find_build_tool aapt2)"
  if ! "$aapt2" dump xmltree --file AndroidManifest.xml "$OUT_DIR/ps4.apk" \
    | grep -q "Ps4DirectBootActivity"; then
    echo "::warning::PS4 trampoline missing from rebuilt manifest — falling back to unpatched APK"
    cp -f "$base_apk" "$OUT_DIR/ps4.apk"
  fi

  rm -rf "$work"
  echo "=== [PS4] Ready: $OUT_DIR/ps4.apk ($(du -h "$OUT_DIR/ps4.apk" | cut -f1)) ==="
}

fetch_xbox() {
  echo "=== [Xbox 360] Fetching official signed X360 Mobile APK ==="
  local url
  url="$(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["releases"][0]["apk"]["url"])' "$ROOT_DIR/backends/x360-mobile/update-manifest.json")"
  local expected_sha
  expected_sha="$(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["releases"][0]["apk"]["sha256"])' "$ROOT_DIR/backends/x360-mobile/update-manifest.json")"
  fetch "$url" "$OUT_DIR/xbox.apk"
  local actual_sha
  actual_sha="$(sha256sum "$OUT_DIR/xbox.apk" | awk '{print $1}')"
  if [ "$actual_sha" != "$expected_sha" ]; then
    echo "ERROR: X360 Mobile SHA-256 mismatch ($actual_sha != $expected_sha)" >&2
    exit 1
  fi
  echo "=== [Xbox 360] Ready & SHA-256 verified: $OUT_DIR/xbox.apk ($(du -h "$OUT_DIR/xbox.apk" | cut -f1)) ==="
}

fetch_switch() {
  echo "=== [Switch] Fetching Eden SX2A v0.3.3 APK ==="
  fetch "https://github.com/JaviiDeveloper/eden-nx2-android/releases/download/nx2-android-v0.3.3/eden-sx2a-v0.3.3.apk" \
    "$OUT_DIR/switch.apk"
  echo "=== [Switch] Ready: $OUT_DIR/switch.apk ($(du -h "$OUT_DIR/switch.apk" | cut -f1)) ==="
}

generate_manifest() {
  echo "=== Generating verified app/src/main/assets/backends/manifest.json ==="
  local aapt2 apksigner
  aapt2="$(find_build_tool aapt2)"
  apksigner="$(find_build_tool apksigner)"

  for id in ps5 ps4 pc ios xbox switch; do
    local apk="$OUT_DIR/${id}.apk"
    if [ ! -f "$apk" ]; then
      echo "ERROR: Missing backend APK: $apk" >&2
      exit 1
    fi
    "$apksigner" verify "$apk"
  done

  AAPT2_BIN="$aapt2" OUT_DIR_ENV="$OUT_DIR" python3 - <<'PY'
import hashlib, json, os, re, subprocess
from pathlib import Path

aapt2 = os.environ["AAPT2_BIN"]
out_dir = Path(os.environ["OUT_DIR_ENV"])

cores = []
for pid in ["ps5", "ps4", "pc", "ios", "xbox", "switch"]:
    apk = out_dir / f"{pid}.apk"
    badging = subprocess.check_output([aapt2, "dump", "badging", str(apk)], text=True, errors="replace")
    m_pkg = re.search(r"package:\s+name='([^']+)'\s+versionCode='([^']*)'\s+versionName='([^']*)'", badging)
    if not m_pkg:
        raise SystemExit(f"Could not parse package badging for {apk}")
    pkg_name, ver_code, ver_name = m_pkg.group(1), int(m_pkg.group(2) or "1"), m_pkg.group(3)
    m_act = re.search(r"launchable-activity:\s+name='([^']+)'", badging)
    launch_act = m_act.group(1) if m_act else ""

    # Enumerate declared <activity> entries so AnyOS can auto-detect a dedicated
    # emulation/game Activity for cores that ship no public launcher Intent.
    activities = []
    try:
        tree = subprocess.check_output(
            [aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)],
            text=True, errors="replace",
        )
    except subprocess.CalledProcessError:
        tree = ""
    pending_activity = False
    for line in tree.splitlines():
        stripped = line.strip()
        if stripped.startswith("E: activity"):
            pending_activity = True
            continue
        if stripped.startswith("E: "):
            pending_activity = False
        if pending_activity and "android:name" in stripped:
            named = re.search(r'android:name\(0x[0-9a-f]+\)="([^"]+)"', stripped)
            if named:
                activities.append(named.group(1))
                pending_activity = False
    h = hashlib.sha256()
    with apk.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    entry = {
        "platformId": pid,
        "assetPath": f"backends/{pid}.apk",
        "packageName": pkg_name,
        "launchActivity": launch_act,
        "versionCode": ver_code,
        "versionName": ver_name,
        "sizeBytes": apk.stat().st_size,
        "sha256": h.hexdigest(),
        "activities": activities,
    }
    cores.append(entry)
    print(f"  [{pid}] package={pkg_name} version={ver_name} ({ver_code}) size={entry['sizeBytes']} launch={launch_act}")

manifest_path = out_dir / "manifest.json"
manifest_path.write_text(json.dumps({"schema": 1, "cores": cores}, indent=2) + "\n", encoding="utf-8")
print(f"Wrote {manifest_path}")
PY
}

cmd="${1:-all}"
case "$cmd" in
  install-sdk)
    shift
    install_sdk "$@"
    ;;
  ps5) build_ps5 ;;
  pc) build_pc ;;
  ios) build_ios ;;
  ps4) build_ps4 ;;
  xbox) fetch_xbox ;;
  switch) fetch_switch ;;
  fetch-prebuilt)
    # PS4 is built in-tree now (apktool + direct-boot trampoline), only the
    # signed third-party Xbox / Switch releases are fetched verbatim.
    fetch_xbox
    fetch_switch
    ;;
  manifest) generate_manifest ;;
  all)
    build_ps5
    build_pc
    build_ps4
    build_ios
    fetch_xbox
    fetch_switch
    generate_manifest
    ;;
  *)
    echo "Unknown command: $cmd" >&2
    exit 1
    ;;
esac
