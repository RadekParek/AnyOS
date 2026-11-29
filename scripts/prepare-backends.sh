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
#   ./scripts/prepare-backends.sh ps4              # Fetch Bachata S4+ APK -> ps4.apk
#   ./scripts/prepare-backends.sh xbox             # Fetch official signed X360 Mobile APK -> xbox.apk
#   ./scripts/prepare-backends.sh switch           # Fetch Eden SX2A APK -> switch.apk
#   ./scripts/prepare-backends.sh manifest         # Generate manifest.json from staged APKs

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${ANYOS_BACKENDS_OUT_DIR:-$ROOT_DIR/app/src/main/assets/backends}"
WORK_ROOT="${ANYOS_BACKENDS_WORK_DIR:-/tmp/anyos-backend-build}"
ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"

mkdir -p "$OUT_DIR" "$WORK_ROOT"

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
  curl -fsSL "https://github.com/erickmendes22/KytyPS5Plus-Android/releases/download/0.1.0/KytyPS5-Plus-0.1.0.apk" -o "$base_apk"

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
  curl -fsSL "https://github.com/Producdevity/gamehub-lite/releases/download/v5.1.0-patch/GameHub-5.1.0.apk" -o apk/GameHub-5.1.0.apk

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
  curl -fsSL "https://github.com/KlugKlugTG/HyperHLE-Reborn/releases/download/v1.4.10/HyperHLE_Android_AArch64.zip" -o "$rel_zip"
  mkdir -p "$work/rel"
  unzip -q "$rel_zip" -d "$work/rel"
  local upstream_apk
  upstream_apk="$(find "$work/rel" -name '*.apk' | head -n 1)"

  cp -a "$ROOT_DIR/backends/hyperhle-reborn/." "$work/src/"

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
      curl -fsSL -o "$work/boost.7z" "https://archives.boost.io/release/1.81.0/source/boost_1_81_0.7z"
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

fetch_ps4() {
  echo "=== [PS4] Fetching Bachata S4+ v0.2.7 APK ==="
  curl -fsSL "https://github.com/erickmendes22/Bachata-S4-Plus/releases/download/0.2.7/Bachata-S4-Plus-v0.2.7.apk" \
    -o "$OUT_DIR/ps4.apk"
  echo "=== [PS4] Ready: $OUT_DIR/ps4.apk ($(du -h "$OUT_DIR/ps4.apk" | cut -f1)) ==="
}

fetch_xbox() {
  echo "=== [Xbox 360] Fetching official signed X360 Mobile APK ==="
  local url
  url="$(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["releases"][0]["apk"]["url"])' "$ROOT_DIR/backends/x360-mobile/update-manifest.json")"
  local expected_sha
  expected_sha="$(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["releases"][0]["apk"]["sha256"])' "$ROOT_DIR/backends/x360-mobile/update-manifest.json")"
  curl -fsSL "$url" -o "$OUT_DIR/xbox.apk"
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
  curl -fsSL "https://github.com/JaviiDeveloper/eden-nx2-android/releases/download/nx2-android-v0.3.3/eden-sx2a-v0.3.3.apk" \
    -o "$OUT_DIR/switch.apk"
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
  ps4) fetch_ps4 ;;
  xbox) fetch_xbox ;;
  switch) fetch_switch ;;
  fetch-prebuilt)
    fetch_ps4
    fetch_xbox
    fetch_switch
    ;;
  manifest) generate_manifest ;;
  all)
    build_ps5
    build_pc
    build_ios
    fetch_ps4
    fetch_xbox
    fetch_switch
    generate_manifest
    ;;
  *)
    echo "Unknown command: $cmd" >&2
    exit 1
    ;;
esac
