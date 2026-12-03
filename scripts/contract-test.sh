#!/usr/bin/env bash
# Contract tests of :core against a real, throw-away pinvr v0.6 (LAN only).
#   scripts/contract-test.sh <pinvr-source-dir> [pinvr-binary]
# Without a binary, pinvr is built from the source dir with `cargo build` (needs Rust + network for crates).
# TEST_CMD overrides the test command (default: ./gradlew :core:contractTest).
set -euo pipefail
SRC=$(cd "$1" && pwd)
BIN=${2:-}
HERE=$(cd "$(dirname "$0")/.." && pwd)
if [ -z "$BIN" ]; then
  (cd "$SRC" && cargo build)
  BIN="$SRC/target/debug/pinvr"
fi
"$BIN" --version 2>/dev/null | grep -q "0\.6\." || { echo "pinvr binary is not v0.6 ($("$BIN" --version 2>&1))"; exit 2; }
ENVF=$(mktemp)
LOG=$(mktemp)
python3 "$HERE/scripts/nvr-fixture.py" --pinvr "$BIN" --nvr-src "$SRC" --env-out "$ENVF" >"$LOG" 2>&1 &
FIX=$!
trap 'kill $FIX 2>/dev/null; wait $FIX 2>/dev/null; rm -f "$ENVF" "$LOG"' EXIT
for _ in $(seq 1 120); do grep -q "FIXTURE READY" "$LOG" && break; kill -0 $FIX 2>/dev/null || { cat "$LOG"; exit 1; }; sleep 1; done
grep -q "FIXTURE READY" "$LOG" || { echo "fixture did not get ready"; cat "$LOG"; exit 1; }
# shellcheck disable=SC1090
source "$ENVF"
cd "$HERE"
eval "${TEST_CMD:-./gradlew :core:contractTest}"
