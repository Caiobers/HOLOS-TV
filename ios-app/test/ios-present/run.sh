#!/bin/bash
# Roda a prova no simulador do iPad (precisa de macOS com Xcode).
set -euo pipefail
cd "$(dirname "$0")"
OUT=$(mktemp -d)/Prova.app
mkdir -p "$OUT"
xcrun -sdk iphonesimulator swiftc -target "$(uname -m)-apple-ios17.0-simulator" -o "$OUT/Prova" \
  main.swift ../../plugins/holos-vlc/ios/Sources/HolosVlcPlugin/HolosPresent.swift
cat > "$OUT/Info.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>com.lumen.prova</string><key>CFBundleExecutable</key><string>Prova</string>
<key>CFBundleName</key><string>Prova</string><key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string><key>CFBundleShortVersionString</key><string>1.0</string>
<key>MinimumOSVersion</key><string>17.0</string><key>UILaunchScreen</key><dict/>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
</dict></plist>
P
ID=$(xcrun simctl list devices available -j | python3 -c 'import json,sys
d=[x for k,v in sorted(json.load(sys.stdin)["devices"].items()) if "iOS" in k for x in v if "iPad" in x["name"]]
print(d[-1]["udid"])')
xcrun simctl bootstatus "$ID" -b >/dev/null
xcrun simctl install "$ID" "$OUT"
xcrun simctl launch --console-pty "$ID" com.lumen.prova | tee /tmp/prova.log
grep -q 'falhas_do_novo=0' /tmp/prova.log
