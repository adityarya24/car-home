#!/bin/bash
# Builds carmap.apk, the map Car Home shows when no route is running. It is an
# ordinary app, so any key will do; it is signed with the same one as Car Home.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_SDK:-$HOME/tools/android-build/sdk}
BT=${BUILD_TOOLS:-$SDK/build-tools/34.0.0}
JAR=$SDK/platforms/android-34/android.jar
KEYS=${KEYS:-../keys}
[ -n "${JDK:-}" ] && export JAVA_HOME=$(dirname "$JDK") PATH="$JDK:$PATH"
python3 -c 'import shutil; shutil.rmtree("out", ignore_errors=True)'
mkdir -p out/classes out/dex
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -A assets -o out/base.apk
javac -encoding UTF-8 --release 11 -classpath "$JAR" -d out/classes $(find src -name '*.java')
jar cf out/classes.jar -C out/classes .
"$BT/d8" --release --min-api 31 --lib "$JAR" --output out/dex out/classes.jar
jar uf out/base.apk -C out/dex classes.dex
"$BT/zipalign" -f 4 out/base.apk out/aligned.apk
"$BT/apksigner" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" --out carmap.apk out/aligned.apk
"$BT/apksigner" verify carmap.apk
echo "BUILD OK $(stat -c %s carmap.apk)"
