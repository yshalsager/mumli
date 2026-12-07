#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/android/content"
printf '%s\n' 'package android.content; public class Context {public static final int MODE_PRIVATE=0;private final SharedPreferences p;public Context(SharedPreferences p){this.p=p;}public Context getApplicationContext(){return this;}public SharedPreferences getSharedPreferences(String n,int m){return p;}}' > "$tmp/android/content/Context.java"
javac -cp "$sdk/platforms/android-34/android.jar" -d "$tmp/classes" "$tmp/android/content/Context.java" \
    "$root/app/src/main/java/dev/tinyasr/app/Prefs.java" "$root/tests/PrefsTest.java"
java -ea -cp "$tmp/classes:$sdk/platforms/android-34/android.jar" dev.tinyasr.app.PrefsTest
