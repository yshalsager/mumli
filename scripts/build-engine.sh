#!/usr/bin/env bash
# Builds tinyasr (https://github.com/dkaraush/tinyasr, GPL-3.0-or-later) for
# Android arm64 and stages the static library, header and model packs.
#
# Needs: git, gzip, rustup, and the Android NDK (only for the final .so, which
# Gradle builds through CMake).
set -euo pipefail

REV="d3834d1ef2eaee087522bed93b2a01e93cf98518"

root="$(cd "$(dirname "$0")/.." && pwd)"
src="$root/build/tinyasr"
target=aarch64-linux-android
abi=arm64-v8a
# CI emulator only; ordinary/small builds remain arm64.
if [ "${TINYASR_TEST_X86_64:-0}" = 1 ]; then target=x86_64-linux-android; abi=x86_64; fi
out="$root/app/src/main/cpp/prebuilt/$abi"

if [ ! -d "$src/.git" ]; then
    mkdir -p "$src"
    git -C "$src" init -q
    git -C "$src" remote add origin https://github.com/dkaraush/tinyasr.git
fi
if [ "$(git -C "$src" rev-parse -q --verify HEAD 2>/dev/null || true)" != "$REV" ]; then
    git -C "$src" fetch -q --depth 1 origin "$REV"
    git -C "$src" checkout -q --detach FETCH_HEAD
fi

# Compile the checked-in source, including local patches. Update vendors explicitly.
# The pinned checkout supplies only the model assets.

rustup target add "$target"
CARGO_TARGET_DIR="$root/build/native" cargo build --manifest-path "$root/native/Cargo.toml" \
    --locked --release --target "$target"

mkdir -p "$out"
cp "$root/build/native/$target/release/libtinyasr_android.a" "$out/libtinyasr.a"

# Model packs (uncompressed .tzf + Silero VAD) for the "full" flavor.
assets="$root/app/src/full/assets/models"
mkdir -p "$assets"
gzip -dc "$src/models/ar.tzf.gz" > "$assets/ar.tzf"
gzip -dc "$src/models/en-ru-uk.tzf.gz" > "$assets/en-ru-uk.tzf"
gzip -dc "$src/models/silero_vad.onnx.gz" > "$assets/silero_vad.onnx"

# The small flavor includes the detector; ASR language packs are still imported.
lid_assets="$root/app/src/main/assets/models"
mkdir -p "$lid_assets"
gzip -dc "$src/models/tinylid.bin.gz" > "$lid_assets/tinylid.bin"

echo "tinyasr $REV ready: $out/libtinyasr.a"
echo "models ready: $assets"
