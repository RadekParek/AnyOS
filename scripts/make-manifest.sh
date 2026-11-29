#!/usr/bin/env bash
set -euo pipefail

# Inventories whatever backend APKs are present in app/src/main/assets/backends/
# and writes manifest.json. Unlike the strict generator in prepare-backends.sh it
# never fails the job: a backend that could not be built is simply left out, so
# the AnyOS APK always ships with a valid, readable manifest.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${ANYOS_BACKENDS_OUT_DIR:-$ROOT_DIR/app/src/main/assets/backends}"
ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"
mkdir -p "$OUT_DIR"

AAPT2=""
if [ -x "$ANDROID_SDK/cmdline-tools/latest/bin/aapt2" ]; then
  AAPT2="$ANDROID_SDK/cmdline-tools/latest/bin/aapt2"
fi
if [ -z "$AAPT2" ]; then
  AAPT2="$(ls -1d "$ANDROID_SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1)/aapt2"
  [ -x "$AAPT2" ] || AAPT2=""
fi
if [ -z "$AAPT2" ]; then
  AAPT2="$(command -v aapt2 || true)"
fi

if [ -z "$AAPT2" ]; then
  echo "::warning::aapt2 not found - writing an empty backend manifest"
  printf '{\n  "schema": 1,\n  "cores": []\n}\n' > "$OUT_DIR/manifest.json"
  exit 0
fi

echo "Using aapt2: $AAPT2"
AAPT2_BIN="$AAPT2" OUT_DIR_ENV="$OUT_DIR" python3 - <<'PY'
import hashlib, json, os, re, subprocess
from pathlib import Path

aapt2 = os.environ["AAPT2_BIN"]
out_dir = Path(os.environ["OUT_DIR_ENV"])
cores = []
for pid in ["ps5", "ps4", "pc", "ios", "xbox", "switch"]:
    apk = out_dir / f"{pid}.apk"
    if not apk.is_file():
        print(f"  [{pid}] not staged - omitted from manifest")
        continue
    badging = subprocess.run([aapt2, "dump", "badging", str(apk)],
                             capture_output=True, text=True, errors="replace").stdout
    m_pkg = re.search(r"package:\s+name='([^']+)'\s+versionCode='([^']*)'\s+versionName='([^']*)'", badging)
    if not m_pkg:
        print(f"  [{pid}] badging unreadable - omitted from manifest")
        continue
    pkg_name, ver_code, ver_name = m_pkg.group(1), int(m_pkg.group(2) or "1"), m_pkg.group(3)
    m_act = re.search(r"launchable-activity:\s+name='([^']+)'", badging)
    launch_act = m_act.group(1) if m_act else ""

    activities = []
    tree = subprocess.run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)],
                          capture_output=True, text=True, errors="replace").stdout
    pending = False
    for line in tree.splitlines():
        s = line.strip()
        if s.startswith("E: activity"):
            pending = True
            continue
        if s.startswith("E: "):
            pending = False
        if pending and "android:name" in s:
            named = re.search(r'android:name\(0x[0-9a-f]+\)="([^"]+)"', s)
            if named:
                activities.append(named.group(1))
                pending = False

    h = hashlib.sha256()
    with apk.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    cores.append({
        "platformId": pid,
        "assetPath": f"backends/{pid}.apk",
        "packageName": pkg_name,
        "launchActivity": launch_act,
        "versionCode": ver_code,
        "versionName": ver_name,
        "sizeBytes": apk.stat().st_size,
        "sha256": h.hexdigest(),
        "activities": activities,
    })
    print(f"  [{pid}] {pkg_name} {ver_name} ({ver_code}) {apk.stat().st_size} bytes launch={launch_act or '-'}")

(out_dir / "manifest.json").write_text(json.dumps({"schema": 1, "cores": cores}, indent=2) + "\n", encoding="utf-8")
print(f"Wrote {out_dir / 'manifest.json'} with {len(cores)} core(s)")
PY
