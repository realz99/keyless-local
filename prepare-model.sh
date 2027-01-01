#!/usr/bin/env bash
# Restore the original compressed TinyASR pack locally, with no network access.
set -euo pipefail
cd "$(dirname "$0")"
model=app/assets/models/en-es-it-pt.tzf.packed
expected=7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20
check_pack() {
    printf '%s  %s\n' "$expected" "$1" | sha256sum -c --status -
}
if [[ -f "$model" ]] && check_pack "$model"; then
    exit 0
fi
mkdir -p build
part=$(mktemp build/speech-model.XXXXXXXX)
trap 'rm -f -- "$part"' EXIT
cat model-parts/en-es-it-pt.tzf.packed.[0-9][0-9] > "$part"
if ! check_pack "$part"; then
    echo "Model checksum failed. Restore all ten files in model-parts and try again." >&2
    exit 1
fi
mv -f -- "$part" "$model"
