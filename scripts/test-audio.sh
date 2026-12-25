#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
jar="$sdk/platforms/android-34/android.jar"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/dev/tinyasr/app"
printf '%s\n' 'package dev.tinyasr.app; class Engine { static final int CHUNK_SAMPLES=1600; }' > "$tmp/dev/tinyasr/app/Engine.java"
printf '%s\n' 'package dev.tinyasr.app; class TinyAsr {
 static int nativePinFast(){return 0;} static long nativeFileNew(long m,String l,long d,int b){return 0;}
 static void nativeFilePush(long f,float[]p,int n){} static void nativeFileFinish(long f){}
 static String nativeFileNext(long f){return null;} static String nativeFileLang(long f){return null;}
 static float nativeFileProgress(long f){return 0;}
 static void nativeFileFree(long f){} }' > "$tmp/dev/tinyasr/app/TinyAsr.java"
javac -cp "$jar" -d "$tmp/classes" "$tmp/dev/tinyasr/app/"*.java \
 "$root/app/src/main/java/dev/tinyasr/app/Transcriber.java" \
 "$root/app/src/main/java/dev/tinyasr/app/Transcript.java" \
 "$root/app/src/main/java/dev/tinyasr/app/MicCapture.java" \
 "$root/app/src/main/java/dev/tinyasr/app/WavRecorder.java" "$root/tests/AudioDecodeTest.java"
java -ea -Xmx128m -cp "$tmp/classes:$jar" dev.tinyasr.app.AudioDecodeTest "$tmp"
