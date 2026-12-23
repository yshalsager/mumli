#!/usr/bin/env bash
# Builds the bundled libopus and its JNI bridge for the host into $1/libtinyasr_jni.so.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
out="$1"
mkdir -p "$out"
cmake -S "$root/third_party/opus" -B "$root/build/opus-host" -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
    -DOPUS_INSTALL_PKG_CONFIG_MODULE=OFF -DOPUS_INSTALL_CMAKE_CONFIG_MODULE=OFF > /dev/null
cmake --build "$root/build/opus-host" -j 2 > /dev/null
java_home="${JAVA_HOME:-}"
if [ -z "$java_home" ]; then
    java_home="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
fi
cc -shared -fPIC -O2 -Wall -Wextra -Werror -I"$java_home/include" -I"$java_home/include/linux" -I"$root/third_party/opus/include" \
    "$root/app/src/main/cpp/opus_jni.c" "$root/build/opus-host/libopus.a" -lm -o "$out/libtinyasr_jni.so"
