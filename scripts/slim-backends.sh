#!/usr/bin/env bash
set -euo pipefail

# AnyOS backend slimming
#
# Two jobs:
#  1. Report what every bundled core actually contains (largest entries), so
#     the payload can be trimmed where it really is.
#  2. Drop native ABI slices no Android phone runs (x86 / x86_64 / riscv64 /
#     mips), keeping armeabi-v7a (32-bit) and arm64-v8a (64-bit), then re-align
#     and re-sign the core so it still installs.
#
# Every step is guarded: if a core cannot be re-packed and re-signed safely,
# its original APK is kept untouched and the build carries on.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${ANYOS_BACKENDS_OUT_DIR:-$ROOT_DIR/app/src/main/assets/backends}"
WORK_ROOT="${ANYOS_BACKENDS_WORK_DIR:-/tmp/anyos-backend-build}"
ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"
KEEP_ABIS="${ANYOS_KEEP_ABIS:-arm64-v8a armeabi-v7a}"

human() { numfmt --to=iec "$1" 2>/dev/null || echo "$1 B"; }

find_build_tool() {
  local tool="$1"
  local bt
  bt="$(ls -1d "$ANDROID_SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
  if [ -n "$bt" ] && [ -x "$bt/$tool" ]; then
    echo "$bt/$tool"
    return 0
  fi
  if command -v "$tool" >/dev/null 2>&1; then
    command -v "$tool"
    return 0
  fi
  return 1
}

ensure_debug_keystore() {
  local ks="$HOME/.android/debug.keystore"
  if [ ! -f "$ks" ]; then
    mkdir -p "$HOME/.android"
    keytool -genkeypair -v \
      -keystore "$ks" \
      -storepass android -alias androiddebugkey -keypass android \
      -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
  fi
  echo "$ks"
}

if [ ! -d "$OUT_DIR" ]; then
  echo "::notice::no staged backends in $OUT_DIR - nothing to slim"
  exit 0
fi

ZIPALIGN="$(find_build_tool zipalign || true)"
APKSIGNER="$(find_build_tool apksigner || true)"
echo "zipalign: ${ZIPALIGN:-none}"
echo "apksigner: ${APKSIGNER:-none}"

mkdir -p "$WORK_ROOT/slim"

ALIGN_ARGS=()
probe="$WORK_ROOT/slim-probe"
if [ -n "$ZIPALIGN" ]; then
  rm -rf "$probe"
  mkdir -p "$probe"
  printf 'anyos' > "$probe/probe.txt"
  (cd "$probe" && zip -q probe.zip probe.txt)
  if "$ZIPALIGN" -f -P 16 4 "$probe/probe.zip" "$probe/out.zip" >/dev/null 2>&1; then
    ALIGN_ARGS=(-P 16 4)
  elif "$ZIPALIGN" -f -p "$probe/probe.zip" "$probe/out.zip" >/dev/null 2>&1; then
    ALIGN_ARGS=(-p)
    echo "::warning::zipalign has no -P 16 support; using 4 KB page alignment"
  else
    echo "::warning::zipalign is unusable here - keeping backends as staged"
    ZIPALIGN=""
  fi
  rm -rf "$probe"
fi

KS=""
if [ -n "$ZIPALIGN" ] && [ -n "$APKSIGNER" ]; then
  KS="$(ensure_debug_keystore)"
fi

before_total=0
after_total=0

for apk in "$OUT_DIR"/*.apk; do
  [ -f "$apk" ] || continue
  name="$(basename "$apk" .apk)"
  before=$(stat -c%s "$apk")
  before_total=$((before_total + before))

  # Report where the bytes are: the six largest entries of this core.
  biggest="$(unzip -l "$apk" 2>/dev/null \
    | awk 'NR > 3 && NF > 3 && $1 ~ /^[0-9]+$/ { printf "%s\t%s\n", $1, $4 }' \
    | sort -rn | head -n 6 \
    | awk -F'\t' '{ printf "%s=%s; ", $2, $1 }' || true)"
  echo "  [$name] $(human "$before") biggest: $biggest"
  if [ "$before" -gt 20000000 ]; then
    echo "::notice::[$name] $(human "$before") top entries: $biggest"
  fi

  mapfile -t abis < <(unzip -Z1 "$apk" | sed -n 's#^lib/\([^/]*\)/.*#\1#p' | sort -u)
  drop=()
  keep_hit=0
  for abi in "${abis[@]}"; do
    case " $KEEP_ABIS " in
      *" $abi "*) keep_hit=1 ;;
      *) drop+=("$abi") ;;
    esac
  done

  if [ "$keep_hit" -eq 0 ] || [ "${#drop[@]}" -eq 0 ] || [ -z "$KS" ]; then
    echo "  [$name] kept (ABIs: ${abis[*]:-none}, $(human "$before"))"
    after_total=$((after_total + before))
    continue
  fi

  work="$WORK_ROOT/slim/$name"
  rm -rf "$work"
  mkdir -p "$work"
  cp -f "$apk" "$work/pruned.apk"

  for abi in "${drop[@]}"; do
    zip -q -d "$work/pruned.apk" "lib/$abi/*" >/dev/null 2>&1 || true
  done
  # Any signature left behind by the original package is now invalid.
  zip -q -d "$work/pruned.apk" \
    'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/*.DSA' 'META-INF/*.EC' >/dev/null 2>&1 || true

  after="$before"
  ok=0
  if "$ZIPALIGN" -f "${ALIGN_ARGS[@]}" "$work/pruned.apk" "$work/aligned.apk" >/dev/null 2>&1 \
    && "$APKSIGNER" sign \
         --ks "$KS" --ks-pass pass:android --key-pass pass:android \
         --ks-key-alias androiddebugkey \
         --out "$work/signed.apk" "$work/aligned.apk" >/dev/null 2>&1 \
    && "$APKSIGNER" verify "$work/signed.apk" >/dev/null 2>&1 \
    && "$ZIPALIGN" -c "${ALIGN_ARGS[@]}" "$work/signed.apk" >/dev/null 2>&1; then
    ok=1
    after=$(stat -c%s "$work/signed.apk")
  fi

  if [ "$ok" -eq 1 ] && [ "$after" -lt "$before" ] \
    && [ "$(unzip -Z1 "$work/signed.apk" | grep -c '^lib/' || true)" -gt 0 ]; then
    cp -f "$work/signed.apk" "$apk"
    echo "  [$name] $(human "$before") -> $(human "$after") (dropped: ${drop[*]})"
    echo "::notice::[$name] dropped ${drop[*]}: $(human "$before") -> $(human "$after")"
    after_total=$((after_total + after))
  else
    echo "::warning::[$name] could not be slimmed safely - keeping the original ($(human "$before"))"
    after_total=$((after_total + before))
  fi

  rm -rf "$work"
done

saved=$((before_total - after_total))
echo "Backends: $(human "$before_total") -> $(human "$after_total") (saved $(human "$saved"))"
echo "::notice::Backends $(human "$before_total") -> $(human "$after_total") (saved $(human "$saved"))"
