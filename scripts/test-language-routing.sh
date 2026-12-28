#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
javac -d "$tmp/classes" "$root/app/src/main/java/dev/tinyasr/app/ModelCatalog.java" \
    "$root/app/src/main/java/dev/tinyasr/app/LanguageProbe.java" "$root/tests/LanguageRoutingTest.java" "$root/tests/InstalledVoiceLanguagesTest.java"
java -ea -cp "$tmp/classes" dev.tinyasr.app.LanguageRoutingTest "$tmp" "$@"

java -ea -cp "$tmp/classes" dev.tinyasr.app.InstalledVoiceLanguagesTest
