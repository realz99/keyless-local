#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./prepare-model.sh
BT="$ANDROID_HOME/build-tools/36.0.0"
A="$ANDROID_HOME/platforms/android-36/android.jar"
KL=$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib
B="${OUT_DIR:-$PWD/build}"
mkdir -p "$B"
rm -rf "$B"/{gen,java,dex}
mkdir "$B"/{gen,java,dex}
"$BT/aapt2" compile --dir app/res -o "$B/res.zip"
"$BT/aapt2" link --manifest app/AndroidManifest.xml --java "$B/gen" -I "$A" --min-sdk-version 30 --target-sdk-version 36 --custom-package app.keyless.local --version-code 3 --version-name 1.0.2 -A app/assets -0 packed -o "$B/raw.apk" "$B/res.zip"
javac --release 11 -d "$B/java" $(find "$B/gen" -name '*.java')
SHIZUKU=$(printf ":%s" vendor/shizuku/*.jar)
kotlinc -J-Xmx768m app/kotlin -jvm-target 11 -classpath "$A:$B/java$SHIZUKU" -d "$B/kotlin.jar"
jar cf "$B/java.jar" -C "$B/java" .
"$BT/d8" -JXmx768m --release --lib "$A" --min-api 30 --output "$B/dex" "$B/kotlin.jar" "$B/java.jar" "$KL/kotlin-stdlib.jar" "$KL/annotations-13.0.jar" vendor/shizuku/*.jar
cd "$B"
(cd dex && zip -q -0 ../raw.apk classes*.dex)
zip -q -0 raw.apk lib/*/*.so
"$BT/zipalign" -P 16 -f 4 raw.apk aligned.apk
umask 077
if [[ ! -e local.jks ]]; then
  openssl rand -hex 24 > signing.pass
  keytool -genkeypair -keystore local.jks -storepass:file signing.pass -alias keylesslocal -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Keyless Local Plus"
fi
"$BT/apksigner" sign --ks local.jks --ks-pass file:signing.pass --out Keyless-Local-Plus-1.0.2.apk aligned.apk
"$BT/apksigner" verify --verbose --print-certs Keyless-Local-Plus-1.0.2.apk
"$BT/zipalign" -c -P 16 4 Keyless-Local-Plus-1.0.2.apk
