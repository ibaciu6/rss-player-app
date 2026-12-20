#!/usr/bin/env bash
# Manual APK build (no Gradle): aapt2 -> kotlinc -> d8 -> zipalign -> apksigner.
# Used because this environment's proxy breaks sdkmanager/Gradle dependency
# resolution; the Gradle files in this repo build the same app normally.
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-$PWD/toolchain/jdk}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-$PWD/toolchain/android-sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KOTLINC="$PWD/toolchain/kotlinc/bin/kotlinc"
KOTLIN_STDLIB="$PWD/toolchain/kotlinc/lib/kotlin-stdlib.jar"
OUT="$PWD/build"
mkdir -p "$OUT"

echo "== resources =="
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
# aapt2 needs a package attribute; AGP supplies it from namespace, so
# inject it into a build copy and keep the source manifest AGP-clean.
sed 's|<manifest |<manifest package="ro.ibaciu.player" |' \
  app/src/main/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -A app/src/main/assets \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 2 --version-name 1.1 \
  "$OUT/res.zip"

echo "== kotlin =="
"$KOTLINC" -classpath "$ANDROID_JAR" -jvm-target 17 \
  -d "$OUT/classes.jar" \
  app/src/main/java/ro/ibaciu/player/AdBlocker.kt \
  app/src/main/java/ro/ibaciu/player/MainActivity.kt

echo "== dex =="
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$OUT" \
  "$OUT/classes.jar" "$KOTLIN_STDLIB"

echo "== package =="
cd "$OUT"
zip -q app-unsigned.apk classes.dex
"$BT/zipalign" -f 4 app-unsigned.apk app-aligned.apk

if [ ! -f "$OUT/debug.keystore" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$OUT/debug.keystore" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$OUT/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/player-app-debug.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT/player-app-debug.apk" | head -3
ls -lh "$OUT/player-app-debug.apk"
echo "APK: $OUT/player-app-debug.apk"
