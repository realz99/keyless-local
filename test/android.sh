#!/usr/bin/env bash
# Optional Robolectric tests. Run ./build.sh and ./test.sh first.
set -euo pipefail
cd "$(dirname "$0")/.."
B="$PWD/build"
KL=$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib
D="$B/android-test"
mkdir -p "$D/deps" "$D/classes/com/android/tools"
while read -r sha path; do
    base=https://repo.maven.apache.org/maven2
    if [[ $path == androidx/* ]]; then base=https://dl.google.com/dl/android/maven2; fi
    name=${path##*/}
    jar="$D/deps/${name%.*}.jar"
    if [[ ! -f "$jar" ]]; then
        curl -fsSL --retry 2 "$base/$path" -o "$D/download"
        if [[ $path == *.aar ]]; then
            unzip -p "$D/download" classes.jar > "$jar"
        else
            mv "$D/download" "$jar"
        fi
    fi
    printf '%s  %s\n' "$sha" "$jar" | sha256sum -c --quiet -
done < test/android-deps.sha256
cat > "$D/classes/com/android/tools/test_config.properties" <<CONFIG
android_resource_apk=$B/Keyless-Local-Plus-1.0.2.apk
android_merged_manifest=$PWD/app/AndroidManifest.xml
android_custom_package=app.keyless.local.plus
android_merged_assets=$PWD/app/assets
android_merged_resources=$PWD/app/res
CONFIG
CP="$D/classes:$D/deps/*:${JUNIT:-$B/junit.jar}:${HAMCREST:-$B/hamcrest.jar}:$B/kotlin.jar:$B/java.jar:$PWD/vendor/shizuku/*:$KL/kotlin-stdlib.jar"
javac -proc:none -cp "$ANDROID_HOME/platforms/android-36/android.jar:$CP" -d "$D/classes" test/Checks.java
java -Drobolectric.offline=true -Drobolectric.dependency.dir="$D/deps" -cp "$CP" org.junit.runner.JUnitCore Checks
