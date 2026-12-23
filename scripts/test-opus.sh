#!/usr/bin/env bash
# Encodes through the bundled libopus on the host and checks the Ogg Opus recordings it writes.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/build/opus-test"
"$root/scripts/build-host-opus.sh" "$out"
javac -d "$out/classes" "$root/app/src/main/java/dev/tinyasr/app/Opus.java" \
    "$root/app/src/main/java/dev/tinyasr/app/OggOpusWriter.java" "$root/tests/OggOpusTest.java"
java -ea -Djava.library.path="$out" -cp "$out/classes" dev.tinyasr.app.OggOpusTest
