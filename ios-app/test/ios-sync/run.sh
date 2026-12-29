#!/bin/bash
# Prova de rede da sincronização iPhone ↔ iPad (precisa de macOS com Xcode).
set -euo pipefail
cd "$(dirname "$0")"
SRC=../../plugins/holos-vlc/ios/Sources/HolosVlcPlugin
OUT=$(mktemp -d)/prova
xcrun swiftc -o "$OUT" main.swift "$SRC/HolosSync.swift" "$SRC/HolosCast.swift"
"$OUT"
