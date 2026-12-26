#!/bin/bash
# Builds carhome.apk on Linux or macOS (build.ps1 is the Windows twin).
set -euo pipefail
cd "$(dirname "$0")"
# Point these at your own JDK 17 and Android SDK (build-tools 34, platform 34).
SDK=${ANDROID_SDK:-$HOME/tools/android-build/sdk}
BT=${BUILD_TOOLS:-$SDK/build-tools/34.0.0}
JAR=$SDK/platforms/android-34/android.jar
KEYS=${KEYS:-keys}
[ -n "${JDK:-}" ] && export JAVA_HOME=$(dirname "$JDK") PATH="$JDK:$PATH"
fp=$(openssl x509 -in "$KEYS/platform.x509.pem" -noout -fingerprint -sha256 | cut -d= -f2 | tr -d :)
[ "$fp" = C8A2E9BCCF597C2FB6DC66BEE293FC13F2FC47EC77BC6B2B0D52C11F51192AB8 ] || { echo "Platform certificate mismatch"; exit 1; }
# Offline voice commands: Vosk (Apache 2.0) and JNA, which it needs.
get() { # name url sha256
  [ -f "libs/$1.aar" ] || { mkdir -p libs && curl -sfL "$2" -o "libs/$1.aar"; }
  [ "$(openssl dgst -sha256 -r "libs/$1.aar" | cut -d' ' -f1)" = "$3" ] || { echo "libs/$1.aar is not the expected file"; exit 1; }
  mkdir -p "out/$1" && (cd "out/$1" && jar xf "../../libs/$1.aar")
}
mvn=https://repo1.maven.org/maven2
get vosk $mvn/com/alphacephei/vosk-android/0.3.75/vosk-android-0.3.75.aar ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad
# JNA 5.13: newer ones crash the d8 of build-tools 34.
get jna $mvn/net/java/dev/jna/jna/5.13.0/jna-5.13.0.aar 3a03daf5a7212201c3a9b44f734dfc9babb3addcb5cbfa639f9f535e887925c0
python3 -c 'import shutil; [shutil.rmtree(p, ignore_errors=True) for p in ("out/classes", "out/dex")]'
mkdir -p out/classes out/dex out/gen
"$BT/aapt2" compile --dir res -o out/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java out/gen -o out/base.apk out/res.zip
javac -encoding UTF-8 --release 11 -classpath "$JAR:out/vosk/classes.jar:out/jna/classes.jar" -d out/classes $(find src out/gen -name '*.java')
jar cf out/classes.jar -C out/classes .
"$BT/d8" --release --min-api 31 --lib "$JAR" --output out/dex out/classes.jar out/vosk/classes.jar out/jna/classes.jar
# 32-bit only: the box runs its system apps that way, and so must an app that shares their user id.
mkdir -p out/native/lib/armeabi-v7a
cp out/vosk/jni/armeabi-v7a/libvosk.so out/jna/jni/armeabi-v7a/libjnidispatch.so out/native/lib/armeabi-v7a/
jar uf out/base.apk -C out/dex classes.dex -C out/native lib
"$BT/zipalign" -f 4 out/base.apk out/aligned.apk
"$BT/apksigner" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" --out carhome.apk out/aligned.apk
"$BT/apksigner" verify carhome.apk
echo "BUILD OK $(stat -c %s carhome.apk)"
