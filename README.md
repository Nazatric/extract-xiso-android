<div align="center">

# extract-xiso

**Xbox image toolkit**

Create, convert, and extract Xbox ISO images — right on your phone.

<br>

[![Android CI](https://img.shields.io/github/actions/workflow/status/Nazatric/extract-xiso-android/android-ci.yml?branch=master&label=CI&color=98D070)](https://github.com/Nazatric/extract-xiso-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/github/v/release/Nazatric/extract-xiso-android?label=release&color=98D070)](https://github.com/Nazatric/extract-xiso-android/releases)
[![License](https://img.shields.io/badge/license-custom-12140F)](https://github.com/Nazatric/extract-xiso-android/blob/master/LICENSE.TXT)

<br>

**[⬇️ Download Extract-Xiso.Apk](https://github.com/Nazatric/extract-xiso-android/releases/latest)** · [📦 All releases](https://github.com/Nazatric/extract-xiso-android/releases)

<br>

<img src="docs/screenshot.jpg" alt="extract-xiso on Android — dark UI with lime-green accents" width="360">

</div>

---

## Quick start

1. Download **[Extract-Xiso.Apk](https://github.com/Nazatric/extract-xiso-android/releases/latest)** — one universal APK for **arm32 and arm64**, Android 13+.
2. Install it (your launcher may ask to allow installs from this source).
3. Pick a source — an `.iso` / `.xiso` file, or a folder containing `default.xex` — choose a destination folder, press **Start**.

## Features

- **📀 Six formats** — XISO ⇄ folder extract, plus GOD, CCI, CSO and ZAR conversions.
- **⚡ Native speed** — parallel C++ engine with a pipelined I/O core; extracts run at ~300 MB/s.
- **🛡️ Zero telemetry** — release builds ship no log button, no tap tracking, no file writes (CI greps the dex to prove it).
- **📂 Folder to ISO** — point at a `default.xex` folder and get a verified, sector-sorted image.
- **✅ Verified outputs** — every job re-reads its result and checksums it before reporting success.
- **🔎 Peek before you convert** — fast source probe shows file count, size and available targets up front.

<details>
<summary><b>💻 Desktop CLI</b> — the original extract-xiso utility (click to expand)</summary>

<br>

The repository still builds the classic command-line tool for Windows, macOS and Linux. It runs in four modes:

### Create `-c`

```sh
# halo-2.iso in the current directory from ./halo-2
./extract-xiso -c ./halo-2

# explicit output path
./extract-xiso -c ./halo-ce /home/me/games/halo-ce.iso
```

### List `-l`

```sh
./extract-xiso -l ./halo-ce.iso
./extract-xiso -l ./halo-2.iso ./halo-ce.iso
```

### Rewrite `-r`

```sh
./extract-xiso -r ./halo-ce.iso
./extract-xiso -r ./halo-ce.iso ./halo-2.iso
```

### Extract `-x`

```sh
# default target: ./halo-ce/
./extract-xiso ./halo-ce.iso

# explicit target directory
./extract-xiso ./halo-2.iso -d /home/games/halo-2/
```

### Options

```
-d <directory>   extract/rewrite target directory
-D               rewrite mode: delete the old xiso after processing
-h               print help and exit
-m               disable automatic .xbe media-enable patching (not recommended)
-q               quiet (suppress non-error output)
-Q               silent (suppress all output)
-s               skip the $SystemUpdate folder
-v               print version and exit
```

</details>

<details>
<summary><b>🛠️ Development</b> — engine tests, app builds, CI (click to expand)</summary>

<br>

```
native/          portable C++ engine
  src/core/        ISO/XDVDFS, GOD, CCI, CSO, ZAR readers/writers + job runner
  src/android/     SAF storage backend and JNI surface
  src/api/         C API used by the engine tests
  tests/           round-trip suite (no fixtures needed)
  third_party/     LZ4, Zstandard, ZArchive
android/         Kotlin + Jetpack Compose (Material 3) app
```

**Engine tests** (host, no Android SDK needed):

```sh
cmake -S native -B build-native -DXISO_BUILD_TESTS=ON
cmake --build build-native -j
ctest --test-dir build-native --output-on-failure
```

**App** (JDK 21, Android SDK 37.1, NDK 27.2):

```sh
cd android
./gradlew :app:assembleArm64Release :app:assembleUniversalRelease
```

Release APKs are **unsigned** unless you pass your own `-PreleaseStoreFile=…`
signing properties; CI signs its artifacts with the project keystore when one is
configured, and always with a key that installs on a device.

Every push runs unit tests for both variants, lint, the native suite with
sanitizers, then publishes signed `arm64-v8a`, `universal` and `debug` APKs as
workflow artifacts. The release dex is gated: the run fails if any debug-telemetry
marker is found in it, and again if the universal APK is missing either
`armeabi-v7a` or `arm64-v8a`.

</details>

---

<div align="center">

The desktop `extract-xiso` CLI was created by [*in*](mailto:in@fishtank.com) and is maintained by the [XboxDev organization](https://github.com/XboxDev/XboxDev). This repository adds the portable engine and the Android app.

[License](https://github.com/Nazatric/extract-xiso-android/blob/master/LICENSE.TXT) · [Issues](https://github.com/Nazatric/extract-xiso-android/issues)

</div>
