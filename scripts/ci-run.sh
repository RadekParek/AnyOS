#!/usr/bin/env bash
set -o pipefail

LOG_FILE="$(mktemp)"
trap 'rm -f "$LOG_FILE"' EXIT

"$@" 2>&1 | tee "$LOG_FILE"
rc=${PIPESTATUS[0]}

if [ "$rc" -ne 0 ]; then
  echo "=== Command failed with exit code $rc: $* ==="
  grep -E -i "error:|\[ERROR\]|Exception|FAILED|CMake Error|unresolved reference" "$LOG_FILE" | tail -n 5 | while IFS= read -r line; do
    clean="${line//%/%%}"
    clean="${clean//$'\r'/}"
    [ -n "$clean" ] && echo "::error::[ERR] $clean"
  done
  tail -n 4 "$LOG_FILE" | while IFS= read -r line; do
    clean="${line//%/%%}"
    clean="${clean//$'\r'/}"
    [ -n "$clean" ] && echo "::error::[TAIL] $clean"
  done
  exit "$rc"
fi
