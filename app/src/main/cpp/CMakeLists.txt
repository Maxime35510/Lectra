cmake_minimum_required(VERSION 3.22)

# Lectra's native Whisper library: whisper.cpp built from a pinned, hash-verified
# release archive, wrapped by a small JNI layer (whisper_jni.cpp).
project(lectra_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Transcription is unusably slow without optimisation, so debug APKs are
# optimised too (later -O flags override the -O0 of the Debug configuration).
add_compile_options(-O3 -ffunction-sections -fdata-sections)

include(FetchContent)

# whisper.cpp v1.9.5 (2026-10-06), commit d1be6fde11ac6e0407606b4e42fe72d34add8037.
# The archive is verified by SHA-256 before it is used.
FetchContent_Declare(
    whisper
    URL https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.5.tar.gz
    URL_HASH SHA256=ff1a9053feb509ff9d7729703355541ae9690073a6b1c40eb692c962e0dc1720
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# ARMv8.2 with dot-product and FP16 instructions: supported by arm64 phones
# since about 2018, including the owner's Snapdragon 8 Elite.
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
# ggml's own thread pool; avoids shipping the OpenMP runtime.
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

FetchContent_MakeAvailable(whisper)

add_library(lectra_whisper SHARED whisper_jni.cpp)
target_link_libraries(lectra_whisper PRIVATE whisper log android)
target_compile_options(lectra_whisper PRIVATE -fvisibility=hidden -Wall -Wextra)
target_link_options(lectra_whisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
