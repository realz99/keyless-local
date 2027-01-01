#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./prepare-model.sh
export CARGO_TARGET_DIR="$PWD/build/rust"
mkdir -p build
: "${JUNIT:=build/junit.jar}" "${HAMCREST:=build/hamcrest.jar}"
test -f "$JUNIT" || curl -fsSL https://repo.maven.apache.org/maven2/junit/junit/4.13.2/junit-4.13.2.jar -o "$JUNIT"
test -f "$HAMCREST" || curl -fsSL https://repo.maven.apache.org/maven2/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar -o "$HAMCREST"
K=app/kotlin/app/keyless/local
kotlinc "$K/speech/Polish.kt" "$K/bubble/Fields.kt" test/PolishTest.kt -classpath "$JUNIT:$HAMCREST" -d build/tests.jar
kotlin -classpath "build/tests.jar:$JUNIT:$HAMCREST" org.junit.runner.JUnitCore app.keyless.local.PolishTest
cargo test --locked --release --manifest-path native/Cargo.toml
python3 test/assets.py
