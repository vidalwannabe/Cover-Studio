#!/bin/bash
set -e
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/opt/jdk-17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
echo "sdk.dir=$ANDROID_HOME" > local.properties

VER=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
NAME="artwork_fetcher_${VER}.apk"

./gradlew --no-daemon clean assembleRelease
APK="app/build/outputs/apk/release/$NAME"
mv app/build/outputs/apk/release/artwork_fetcher-release.apk "$APK"

D=$(ls -d /run/user/1000/gvfs/sftp:host=*/storage/emulated/0 2>/dev/null | head -1)
if [ -n "$D" ]; then
  cp "$APK" "$D/Documents/$NAME.part" && mv "$D/Documents/$NAME.part" "$D/Documents/$NAME"
  echo "APK copiado para Documents/$NAME no celular"
else
  echo "Celular não montado. APK em $(pwd)/$APK"
fi
