#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./prepare-model.sh
export CARGO_TARGET_DIR="$PWD/build/rust"
mkdir -p build
for m in en-es-it-pt.tzf silero_vad.onnx tinypar.tpar; do
  gzip -dc "app/assets/models/$m.packed" > "build/$m"
done
cargo run --release --locked --manifest-path native/Cargo.toml --example smoke -- build/en-es-it-pt.tzf build/silero_vad.onnx build/tinypar.tpar "$@"
