#!/usr/bin/env bash
# Builds app/libs/yggmobile.aar (embedded Yggdrasil node: yggdrasil-go + yggstack netstack + SOCKS5) with gomobile.
# Needs: Go >= 1.26, Android SDK + NDK (ANDROID_HOME, and ANDROID_NDK_HOME or an NDK under $ANDROID_HOME/ndk).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT/yggmobile"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME=${ANDROID_NDK_LATEST_HOME:-$(ls -d "${ANDROID_HOME:?set ANDROID_HOME}"/ndk/* 2>/dev/null | sort -V | tail -1)}
  export ANDROID_NDK_HOME
fi
[ -d "${ANDROID_NDK_HOME:-}" ] || { echo "No Android NDK found (set ANDROID_NDK_HOME)"; exit 1; }
echo "NDK: $ANDROID_NDK_HOME"
go mod tidy
go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
export PATH="$(go env GOPATH)/bin:$PATH"
go get golang.org/x/mobile/bind@latest
gomobile init
mkdir -p "$ROOT/app/libs"
gomobile bind -target=android/arm64,android/arm,android/amd64 -androidapi 26 -ldflags="-s -w" -trimpath \
  -o "$ROOT/app/libs/yggmobile.aar" .
ls -la "$ROOT/app/libs/yggmobile.aar"
