#!/usr/bin/env bash
# Build FineNotes Viwoods Companion with the Android SDK's command-line
# tools: no Gradle. Needs build-tools 34 and platform android-33 under
# $ANDROID_HOME (default ~/Android/Sdk), and a JDK with jdk.compiler.
#
# Notes on the toolchain:
#  - javac 25 cannot target release 11, so classes are Java 17.
#  - d8 8.2 (build-tools 34) crashes on the MethodParameters javac 21+
#    writes for an inner class's hidden outer parameter: no non-static
#    inner or anonymous classes in src/ (lambdas and static nested ones
#    are fine).
#  - String concatenation is compiled inline, not with invokedynamic.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-33/android.jar"
JAVAC=(java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -nowarn -XDstringConcat=inline -encoding UTF-8)
OUT=build/finenotes-viwoods-companion.apk
# A release (./build.sh release) is signed with the release key, kept
# outside the repository: $RELEASE_KEYSTORE, its password in the file
# $RELEASE_KEYSTORE_PASS (defaults under ~/.config/finenotes-viwoods-companion).
# Anything else is signed with a local debug key.
MODE="${1:-debug}"

rm -rf build && mkdir -p build/stubs build/classes build/dex
# Viwoods' framework classes: compiled to link against, never packaged.
"${JAVAC[@]}" -classpath "$JAR" -d build/stubs $(find stubs -name '*.java')
"${JAVAC[@]}" -classpath "$JAR:build/stubs" -d build/classes $(find src -name '*.java')
(cd build/stubs && zip -q -r ../stubs.jar .)
"$BT/d8" --min-api 30 --lib "$JAR" --classpath build/stubs.jar --output build/dex $(find build/classes -name '*.class')
"$BT/aapt2" link --manifest AndroidManifest.xml -I "$JAR" -o build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ "$MODE" = release ]; then
  KS="${RELEASE_KEYSTORE:-$HOME/.config/finenotes-viwoods-companion/release.jks}"
  PASS="${RELEASE_KEYSTORE_PASS:-$HOME/.config/finenotes-viwoods-companion/release.pass}"
  VERSION=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
  OUT="build/finenotes-viwoods-companion-$VERSION.apk"
  "$BT/apksigner" sign --ks "$KS" --ks-pass "file:$PASS" --out "$OUT" build/aligned.apk
else
  KS=debug.keystore
  if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias companion \
      -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=FineNotes Viwoods Companion" >/dev/null 2>&1
  fi
  "$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out "$OUT" build/aligned.apk
fi
echo "built $OUT"
