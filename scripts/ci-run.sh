#!/usr/bin/env bash
set -o pipefail

LOG_FILE="$(mktemp)"
trap 'rm -f "$LOG_FILE"' EXIT

"$@" 2>&1 | tee "$LOG_FILE"
rc=${PIPESTATUS[0]}

if [ "$rc" -ne 0 ]; then
  echo "=== Command failed with exit code $rc: $* ==="
  tail -n 35 "$LOG_FILE" | while IFS= read -r line; do
    clean="${line//%/%%}"
    clean="${clean//$'\r'/}"
    [ -n "$clean" ] && echo "::error::$clean"
  done
  exit "$rc"
fi
