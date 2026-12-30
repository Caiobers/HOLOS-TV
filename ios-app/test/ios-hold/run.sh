#!/bin/bash
# Prova do "segurar" no simulador (precisa de macOS com Xcode e xcodegen).
# Compara a página de um commit antigo ($1, padrão origin/main) com a desta pasta. $2: iPhone ou iPad.
set -euo pipefail
cd "$(dirname "$0")"
APP=$(cd ../.. && pwd)
OLD=$(mktemp -d)
git -C "$APP" worktree add --detach "$OLD" "${1:-origin/main}" >/dev/null
(cd "$OLD/ios-app" && npm ci --silent && npx vite build --outDir /tmp/dist-antes --emptyOutDir >/dev/null)
(cd "$APP" && npx vite build --outDir /tmp/dist-novo --emptyOutDir >/dev/null)
git -C "$APP" worktree remove --force "$OLD"
node server.mjs /tmp/dist-antes /tmp/dist-novo > /tmp/toques.log 2>&1 &
trap "kill $!" EXIT
xcodegen generate --quiet
ID=$(xcrun simctl list devices available -j | KIND="${2:-iPhone}" python3 -c 'import json,sys,os
d=[x for k,v in sorted(json.load(sys.stdin)["devices"].items()) if "iOS" in k for x in v if os.environ["KIND"] in x["name"]]
print(d[-1]["udid"])')
xcrun simctl bootstatus "$ID" -b >/dev/null
set +e
xcodebuild test -project Prova.xcodeproj -scheme Prova -destination "id=$ID" -derivedDataPath build/dd -resultBundlePath build/r.xcresult > build/x.log 2>&1
R=$?
grep -E "RESULTADO|falhas=|error:|Test Case.*(passed|failed)" build/x.log
echo "--- toques"; cat /tmp/toques.log
exit $R
