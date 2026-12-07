#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
classes="$root/app/build/intermediates/javac/smallDebug/compileSmallDebugJavaWithJavac/classes"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cp="$classes:$sdk/platforms/android-36/android.jar:$(< "$root/app/build/host-test-classpath.txt")"
javac -cp "$cp" -d "$tmp/classes" "$root/tests/VoicePolicyTest.java"
java -ea -cp "$tmp/classes:$cp" dev.tinyasr.app.VoicePolicyTest
