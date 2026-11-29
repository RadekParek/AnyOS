#!/usr/bin/env bash
set -o pipefail

# Runs a build command, streams its output to the Actions log, and on failure
# republishes the most actionable lines as ::error:: annotations so the run can
# be inspected with:
#   gh api repos/<owner>/<repo>/check-runs/<id>/annotations
# (GitHub keeps only the first 10 workflow-command annotations per step.)

LOG_FILE="$(mktemp)"
trap 'rm -f "$LOG_FILE"' EXIT

"$@" 2>&1 | tee "$LOG_FILE"
rc=${PIPESTATUS[0]}

if [ "$rc" -ne 0 ]; then
  echo "=== Command failed with exit code $rc: $* ==="
  {
    # 1. Kotlin/Java compiler diagnostics ("e: file:///.../X.kt:42:5 …").
    grep -E "^(e|w): file:///.*\.(kt|java|xml)" "$LOG_FILE" || true
    # 2. Rust / C / CMake hard failures (kept narrow so identifiers that merely
    #    contain "Error" — e.g. NSFileWriteOutOfSpaceError — are not matched).
    grep -E "error(\[E[0-9]+\])?: |^error: could not compile|CMake Error|panicked at|unresolved reference|Exception in thread|Fatal error|^FAILURE:" "$LOG_FILE" || true
    # 3. Anything that looks like a hard failure but was not caught above.
    grep -E -i "fatal|undefined reference|No such file or directory" "$LOG_FILE" || true
  } \
    | grep -v -E "Execution failed for task|FAILURE: Build failed|^\s*$|^\s*[0-9]+\s*\||^\s*\^\s*$" \
    | head -n 6 | while IFS= read -r line; do
      clean="${line//%/%%}"
      clean="${clean//$'\r'/}"
      [ -n "$clean" ] && echo "::error::[ERR] $clean"
    done
  # Always publish the very end of the log (newlines encoded) so the real failure
  # is visible even when the matching lines above are noisy.
  tail -c 1500 "$LOG_FILE" | tr '\n' ' ' | tr -s ' ' | while IFS= read -r line; do
    clean="${line//%/%%}"
    clean="${clean//$'\r'/}"
    [ -n "$clean" ] && echo "::error::[REPORT] $clean"
  done
  tail -n 3 "$LOG_FILE" | while IFS= read -r line; do
    clean="${line//%/%%}"
    clean="${clean//$'\r'/}"
    [ -n "$clean" ] && echo "::error::[TAIL] $clean"
  done
  exit "$rc"
fi
