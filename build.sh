#!/usr/bin/env bash
# Linux x86_64, Android SDK 36 + NDK r29, JDK 21, Kotlin CLI 2.2.21, Rust stable.
set -euo pipefail
cd "$(dirname "$0")"
./prepare-model.sh
: "${ANDROID_HOME:?Set ANDROID_HOME}" "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"
BT="$ANDROID_HOME/build-tools/36.0.0"
A="$ANDROID_HOME/platforms/android-36/android.jar"
KL=$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib
B="$PWD/build"
mkdir -p "$B"
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$B/rust}"
for pair in aarch64-linux-android:arm64-v8a x86_64-linux-android:x86_64; do
  triple=${pair%:*}; abi=${pair#*:}
  mkdir -p "$B/lib/$abi"
  compiler="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${triple}30-clang"
  RUSTFLAGS="-C linker=$compiler -C link-arg=-Wl,-z,max-page-size=16384" cargo build --manifest-path native/Cargo.toml --locked --release --lib --target "$triple"
  cp "$CARGO_TARGET_DIR/$triple/release/libkeyless_engine.so" "$B/lib/$abi/"
done
./package.sh
