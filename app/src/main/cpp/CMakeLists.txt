cmake_minimum_required(VERSION 3.22.1)
project(tinyasr_jni C)

# Prebuilt Rust static library + header, produced by scripts/build-engine.sh.
set(TINYASR_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/tinyasr)
set(TINYASR_LIB ${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/libtinyasr.a)
if(NOT EXISTS ${TINYASR_LIB})
    message(FATAL_ERROR "${TINYASR_LIB} is missing: run scripts/build-engine.sh first")
endif()

add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION ${TINYASR_LIB})

# libopus encodes recordings; only the encoder is used, so its neural extensions stay off.
set(OPUS_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/opus)
set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
add_subdirectory(${OPUS_DIR} opus EXCLUDE_FROM_ALL)

add_library(tinyasr_jni SHARED tinyasr_jni.c opus_jni.c)
target_include_directories(tinyasr_jni PRIVATE ${TINYASR_DIR}/include)
target_compile_options(tinyasr_jni PRIVATE -Wall -Wextra -O2)
target_link_libraries(tinyasr_jni PRIVATE tinyasr opus android log dl m)
target_link_options(tinyasr_jni PRIVATE
  -Wl,-z,max-page-size=16384
  -Wl,--gc-sections
  -Wl,--exclude-libs,ALL)
