#!/usr/bin/env bash
# Builds both APKs and the Play .aab, signs them, and uploads a GitHub release with the app and
# the model packs attached.
#
# Needs: ANDROID_HOME (SDK 36, build-tools 36.1.0, NDK 27, CMake 3.22.1),
#        JDK 17+, the Rust Android target, and an authenticated `gh`.
#
# Usage:
#   export SIGNING_KEYSTORE=/path/to/key.jks SIGNING_PASSWORD=... \
#          SIGNING_KEY_ALIAS=... SIGNING_KEY_PASSWORD=...
#   release/make-release.sh 1.0
set -euo pipefail

VERSION="${1:?usage: make-release.sh <version, e.g. 1.0>}"
TAG="v$VERSION"

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

grep -q "versionName \"$VERSION\"" app/build.gradle \
    || { echo "Release blocked: app/build.gradle versionName is not $VERSION." >&2; exit 1; }

if [ -z "${SIGNING_KEYSTORE:-}" ] && [ "${ALLOW_DEBUG_SIGNED:-0}" != 1 ]; then
    echo "Release blocked: set SIGNING_KEYSTORE (or ALLOW_DEBUG_SIGNED=1 for a throwaway build)." >&2
    exit 1
fi

build_tools="${ANDROID_HOME:?ANDROID_HOME is not set}/build-tools/36.1.0"
assets="$root/release/assets-$VERSION"
mkdir -p "$assets"

echo "==> engine"
scripts/build-engine.sh

echo "==> layouts"
scripts/check-layout.sh

echo "==> apks"
./gradlew assembleRelease bundleFullRelease --no-daemon -Dorg.gradle.workers.max=2

sign() {
    local unsigned="$1" name="$2"
    local out="$assets/$name"
    rm -f "$out"
    if [ -n "${SIGNING_KEYSTORE:-}" ]; then
        : "${SIGNING_PASSWORD:?}" "${SIGNING_KEY_PASSWORD:?}"
        "$build_tools/zipalign" -f -p 4 "$unsigned" "$assets/.aligned.apk"
        "$build_tools/apksigner" sign \
            --ks "$SIGNING_KEYSTORE" \
            --ks-pass env:SIGNING_PASSWORD \
            --ks-key-alias "${SIGNING_KEY_ALIAS:?}" \
            --key-pass env:SIGNING_KEY_PASSWORD \
            --out "$out" "$assets/.aligned.apk"
        rm -f "$assets/.aligned.apk"
    else
        # Nothing to do: gradle already signed it with its debug key.
        echo "   (no SIGNING_KEYSTORE: attaching the debug-signed APK)"
        cp "$unsigned" "$out"
    fi
    "$build_tools/apksigner" verify "$out"
}

sign app/build/outputs/apk/small/release/app-small-release.apk mumli-small.apk
sign app/build/outputs/apk/full/release/app-full-release.apk mumli-full.apk

# Play upload bundle (full flavor only), signed with the same key as the upload key.
if [ -n "${SIGNING_KEYSTORE:-}" ]; then
    aab="$assets/mumli-full.aab"
    cp app/build/outputs/bundle/fullRelease/app-full-release.aab "$aab"
    # Gradle signs release builds with the debug key; Play rejects a bundle with two signers.
    zip -q -d "$aab" 'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/*.EC' 'META-INF/MANIFEST.MF' || true
    jarsigner -sigalg SHA256withRSA -digestalg SHA-256 \
        -keystore "$SIGNING_KEYSTORE" -storepass:env SIGNING_PASSWORD -keypass:env SIGNING_KEY_PASSWORD \
        "$aab" "$SIGNING_KEY_ALIAS" >/dev/null
    jarsigner -verify "$aab" | head -1
    signers=$(unzip -Z1 "$aab" 'META-INF/*.SF' | wc -l)
    [ "$signers" -eq 1 ] || { echo "aab has $signers signers, expected 1" >&2; exit 1; }
fi

echo "==> model packs"
cp app/src/full/assets/models/ar.tzf "$assets/"
cp app/src/full/assets/models/en-ru-uk.tzf "$assets/"
cp app/src/full/assets/models/silero_vad.onnx "$assets/"

echo "==> checksums"
( cd "$assets" && sha256sum ./* > checksums.txt && cat checksums.txt )

echo "==> release $TAG"
gh release create "$TAG" \
    --title "Mumli $VERSION" \
    --notes "Offline speech recognition for Android (arm64).

**Install:** \`mumli-full.apk\` (bundled Arabic + en/ru/uk models) or
\`mumli-small.apk\` (import the .tzf packs and silero_vad.onnx below).

Engine: tinyasr (Zipformer RNN-T, Silero VAD), GPL-3.0-or-later.
Sizes and hashes are documented in docs/MODELS.md; \`checksums.txt\` covers this
release's files." \
    "$assets"/*

echo "==> done: see the release on GitHub"
