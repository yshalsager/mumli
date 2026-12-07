#!/usr/bin/env bash
# Requires scripts/build-engine.sh; builds and exercises the same JNI on the host.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
export CARGO_TARGET_DIR="$root/build/native-host"
cargo build --manifest-path "$root/native/Cargo.toml" --release --locked -j 2
out="$root/build/native-language-test"
mkdir -p "$out/android/content/res"
gzip -dc "$root/build/tinyasr/models/ar.tzf.gz" > "$out/ar.tzf"
printf '%s\n' '#include <stdarg.h>' '#include <stdio.h>' '#define ANDROID_LOG_ERROR 6' \
    'static int __android_log_print(int p, const char *tag, const char *fmt, ...) { va_list a; va_start(a, fmt); int n = vfprintf(stderr, fmt, a); va_end(a); return n; }' \
    > "$out/android/log.h"
java_home="${JAVA_HOME:-}"
if [ -z "$java_home" ]; then
    java_home="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
fi
cc -shared -fPIC -O2 -I"$out" -I"$java_home/include" -I"$java_home/include/linux" \
    -I"$root/third_party/tinyasr/include" -I"$root/third_party/tinylid/include" \
    "$root/app/src/main/cpp/tinyasr_jni.c" "$CARGO_TARGET_DIR/release/libtinyasr_android.a" \
    -lpthread -ldl -lm -o "$out/libtinyasr_jni.so"
printf '%s\n' 'package android.content.res; public class AssetManager {}' > "$out/android/content/res/AssetManager.java"
javac -d "$out/classes" "$out/android/content/res/AssetManager.java" \
    "$root/app/src/main/java/dev/tinyasr/app/TinyAsr.java" \
    "$root/app/src/main/java/dev/tinyasr/app/ModelCatalog.java" \
    "$root/tests/NativeLanguageTest.java"
java -ea -Djava.library.path="$out" -cp "$out/classes" dev.tinyasr.app.NativeLanguageTest "$root"
