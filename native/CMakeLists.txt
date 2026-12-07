cmake_minimum_required(VERSION 3.18)
project(xiso_engine C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)
if(NOT CMAKE_BUILD_TYPE AND NOT CMAKE_CONFIGURATION_TYPES)
  set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
endif()

option(XISO_BUILD_TESTS "Build the native engine test suite" ON)
option(XISO_JNI "Build the JNI bridge (Android only)" OFF)

# Release-only: thin LTO across the engine plus hidden visibility, so the
# shipped libxiso_engine.so keeps exactly what the JNI surface touches.
# AGP builds the release variants with CMAKE_BUILD_TYPE=Release; host test
# builds are not Android and never see these flags.
set(XISO_LTO_FLAGS)
if(ANDROID AND CMAKE_BUILD_TYPE STREQUAL "Release")
  set(XISO_LTO_FLAGS -flto=thin -fvisibility=hidden)
endif()

set(TP "${CMAKE_CURRENT_SOURCE_DIR}/third_party")

# ---------------------------------------------------------------- third party
add_library(lz4 STATIC
  ${TP}/lz4/lib/lz4.c
  ${TP}/lz4/lib/lz4hc.c
  ${TP}/lz4/lib/lz4frame.c
  ${TP}/lz4/lib/xxhash.c
)
target_include_directories(lz4 PUBLIC ${TP}/lz4/lib)
# No LZ4_STATIC_LINKING_ONLY: that only unlocks the unreleased API, and lz4frame.c
# redefines it itself, which clang reports as a macro redefinition. The engine
# uses the stable LZ4F_*, LZ4_compressBound/_decompress_safe and LZ4_compress_HC.

file(GLOB ZSTD_COMMON ${TP}/zstd/lib/common/*.c)
file(GLOB ZSTD_COMPRESS ${TP}/zstd/lib/compress/*.c)
file(GLOB ZSTD_DECOMPRESS ${TP}/zstd/lib/decompress/*.c)
file(GLOB ZSTD_DICT ${TP}/zstd/lib/dictBuilder/*.c)
add_library(zstd STATIC ${ZSTD_COMMON} ${ZSTD_COMPRESS} ${ZSTD_DECOMPRESS} ${ZSTD_DICT})
target_include_directories(zstd PUBLIC ${TP}/zstd/lib ${TP}/zstd/lib/common)
# The vendored tree has no MASM/ASM variants; keep the portable C paths.
target_compile_definitions(zstd PUBLIC ZSTD_MULTITHREAD=1 ZSTD_LEGACY_SUPPORT=0 ZSTD_DISABLE_ASM=1)

# sha_256.c is C89; compile it through the C compiler (C++ requires a cast fix).
add_library(zarchive_sha STATIC ${TP}/zarchive/src/sha_256.c)
target_include_directories(zarchive_sha PUBLIC ${TP}/zarchive/src)

add_library(zarchive STATIC
  ${TP}/zarchive/src/zarchivewriter.cpp
  ${TP}/zarchive/src/zarchivereader.cpp
)
target_link_libraries(zarchive PUBLIC zarchive_sha)
target_include_directories(zarchive PUBLIC ${TP}/zarchive ${TP}/zarchive/include ${TP}/zarchive/zarchive)
target_link_libraries(zarchive PUBLIC zstd)

# --------------------------------------------------------------------- engine
file(GLOB XISO_CORE_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/src/core/*.cpp)
file(GLOB XISO_API_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/src/api/*.cpp)

add_library(xiso_engine STATIC ${XISO_CORE_SOURCES} ${XISO_API_SOURCES})
target_include_directories(xiso_engine PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/src)
target_link_libraries(xiso_engine PUBLIC lz4 zstd zarchive)

if(ANDROID)
  target_compile_options(xiso_engine PRIVATE -O3 -ffunction-sections -fdata-sections ${XISO_LTO_FLAGS})
else()
  target_compile_options(xiso_engine PRIVATE -O3)
endif()

if(XISO_LTO_FLAGS)
  foreach(target lz4 zstd zarchive_sha zarchive)
    target_compile_options(${target} PRIVATE ${XISO_LTO_FLAGS})
  endforeach()
endif()

# arm64: enable the ARMv8 crypto/NEON feature set so SHA-1 and the stream
# paths can use the wide SIMD/crypto instructions available on every
# arm64-v8a device the APK ships to.
if(ANDROID AND CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
  target_compile_options(xiso_engine PRIVATE -march=armv8-a+crypto)
endif()

if(XISO_JNI)
  # Android-only: SAF platform backend + JNI surface.  Built as a shared
  # library that the APK loads as libxiso_engine.so.
  #
  # The engine is compiled without RTTI or exceptions, which keeps the shipped
  # binary small and is the Android default for NDK code.  The host test build
  # above keeps both, so every error path is still checked there.
  foreach(target xiso_engine zarchive zarchive_sha)
    target_compile_options(${target} PRIVATE -fno-exceptions -fno-rtti)
  endforeach()
  add_library(xiso_jni SHARED
    ${CMAKE_CURRENT_SOURCE_DIR}/src/android/android_platform.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/src/android/xiso_jni.cpp
  )
  target_link_libraries(xiso_jni PRIVATE xiso_engine log)
  target_link_options(xiso_jni PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    -Wl,-z,max-page-size=16384
    -Wl,--build-id=sha1
    ${XISO_LTO_FLAGS}
  )
  target_compile_options(xiso_jni PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections ${XISO_LTO_FLAGS})
  set_target_properties(xiso_jni PROPERTIES OUTPUT_NAME "xiso_engine")
endif()

# ---------------------------------------------------------------------- tests
if(XISO_BUILD_TESTS)
  enable_testing()
  add_executable(xiso_tests ${CMAKE_CURRENT_SOURCE_DIR}/tests/test_main.cpp)
  target_link_libraries(xiso_tests PRIVATE xiso_engine)
  add_test(NAME xiso_tests COMMAND xiso_tests)
endif()
