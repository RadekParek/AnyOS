#!/usr/bin/env bash
set -o pipefail

LOG_FILE="$(mktemp)"
trap 'rm -f "$LOG_FILE"' EXIT

"$@" 2>&1 | tee "$LOG_FILE"
rc=${PIPESTATUS[0]}

if [ "$rc" -ne 0 ]; then
  echo "=== Command failed with exit code $rc: $* ==="
  grep -E -i -A 2 "CMake Error|error\[E|error:|panicked|unresolved reference|Exception:" "$LOG_FILE" \
    | grep -v -E "Execution failed for task|FAILURE: Build failed|^--$" \
    | tail -n 6 | while IFS= read -r line; do
      clean="${line//%/%%}"
      clean="${clean//$'\r'/}"
      [ -n "$clean" ] && echo "::error::[ERR] $clean"
    done
  tail -n 3 "$LOG_FILE" | while IFS= read -r line; do
    clean="${line//%/%%}"
    clean="${clean//$'\r'/}"
    [ -n "$clean" ] && echo "::error::[TAIL] $clean"
  done
  exit "$rc"
fi
