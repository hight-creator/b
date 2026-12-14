#!/usr/bin/env bash
# Builds out/bakusai-viewer.apk with the Android SDK command-line tools only (no Gradle, no AndroidX).
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] || { echo "ANDROID_HOME is not set"; exit 1; }
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLAT="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
AJ="$PLAT/android.jar"
echo "build-tools: $BT"; echo "platform:    $PLAT"

rm -rf build out
mkdir -p build/classes build/dex out

# 1. manifest -> apk skeleton (no resources at all)
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
  --min-sdk-version 19 --target-sdk-version 28 --version-code 1 --version-name 1.0

# 2. java -> class -> dex
javac -encoding UTF-8 --release 8 -Xlint:-options -cp "$AJ" -d build/classes $(find src -name '*.java')
"$BT/d8" --release --min-api 19 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)

# 3. align + sign (fixed key in the repo, so updates install over older builds)
"$BT/zipalign" -f -p 4 build/base.apk build/aligned.apk
"$BT/apksigner" sign --ks release.jks --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 19 --out out/bakusai-viewer.apk build/aligned.apk
"$BT/apksigner" verify out/bakusai-viewer.apk
ls -l out/bakusai-viewer.apk
