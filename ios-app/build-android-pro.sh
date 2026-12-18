#!/bin/bash
# Holos TV Pro (Android TV): a interface do iPad empacotada para TV, com player Media3.
# Uso: ./build-android-pro.sh            -> Holos TV Pro (com.lumen.holostv.pro)
#      ./build-android-pro.sh solto      -> edição solta, sem Caio/Luana (com.lumen.holostv.pro.solto)
# Precisa: Node 22+, JDK 21, Android SDK (platforms;android-37.0, build-tools;36) em $ANDROID_HOME ou /opt/sdk.
# A chave de assinatura fica fora do repositório (HOLOS_PRO_KS; padrão /mnt/project-files/dev/pro-build/pro.jks).
set -euo pipefail
cd "$(dirname "$0")"
ED=${1:-}
export ANDROID_HOME=${ANDROID_HOME:-/opt/sdk}
echo "sdk.dir=$ANDROID_HOME" > android/local.properties
if [ "$ED" = solto ]; then
  npx vite build --mode solto
  export HOLOS_APPID=com.lumen.holostv.pro.solto NAME="Holos TV Pro Solto"
else
  npx vite build
  export HOLOS_APPID=com.lumen.holostv.pro NAME="Holos TV Pro"
fi
export HOLOS_VC=$(( ( $(date +%s) - $(date -d 2026-01-01 +%s) ) / 60 ))
export HOLOS_VN="1.0.$(date +%y%m%d.%H%M) Pro"
npx -y -p node@24 node node_modules/@capacitor/cli/bin/capacitor sync android
(cd android && ./gradlew assembleRelease --no-daemon -q)
mkdir -p out
cp android/app/build/outputs/apk/release/app-release.apk "out/$NAME.apk"
ls -la "out/$NAME.apk"
