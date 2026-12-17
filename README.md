<div align="center">

# extract-xiso

**Xbox image toolkit**

Make, convert, and open Xbox ISOs — from your phone.

<br>

[![Android CI](https://img.shields.io/github/actions/workflow/status/Nazatric/extract-xiso-android/android-ci.yml?branch=master&label=CI&color=98D070)](https://github.com/Nazatric/extract-xiso-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/github/v/release/Nazatric/extract-xiso-android?label=release&color=98D070)](https://github.com/Nazatric/extract-xiso-android/releases)
[![License](https://img.shields.io/badge/license-custom-12140F)](https://github.com/Nazatric/extract-xiso-android/blob/master/LICENSE.TXT)

<br>

**[⬇️ Download Extract-Xiso.Apk](https://github.com/Nazatric/extract-xiso-android/releases/latest)** · [📦 All releases](https://github.com/Nazatric/extract-xiso-android/releases) · **[💚 Sponsor](https://nazatric.github.io/extract-xiso-android/sponsor.html)**

<br>

<p>
  <img src="docs/setup.jpg" width="340" alt="Choose a source, a destination and a format, then press Start">
  &nbsp;
  <img src="docs/converting.jpg" width="340" alt="The queue running a job with live progress and speed">
</p>

</div>

---

## Quick start

1. Download **[Extract-Xiso.Apk](https://github.com/Nazatric/extract-xiso-android/releases/latest)** — one install for both **arm32 and arm64** phones, **Android 8.0 (Oreo) and newer**.
2. Open it — if Android asks, allow installs from this source.
3. Pick a source (an `.iso` / `.xiso`, or a folder with `default.xex` in it), choose where things should go, and press **Start**.

> [!TIP]
> **Something misbehaving?** Install the [debug build](https://github.com/Nazatric/extract-xiso-android/releases/tag/debug) — it installs beside the release app, records what actually happened, and saves the logs from **Settings → Export Debug Logs** so you can attach them to an issue. The release APK itself has no logging, and that is on purpose.

## Features

- **📀 Six formats** — XISO ⇄ folder extract, plus GOD, CCI, CSO and ZAR whenever you need them.
- **⚡ Properly fast** — a parallel native engine underneath; extracts sail along at around 300 MB/s.
- **🛡️ Nothing watching you** — release builds carry no analytics, no log files, no creep. CI double-checks the APK to keep it honest.
- **📂 Folder in, ISO out** — point it at a `default.xex` folder and it builds you a clean, verified image.
- **✅ Done means verified** — every job re-reads what it wrote and checksums it before calling itself finished.
- **🔎 A quick look first** — file count, size and sensible formats, before you commit to anything.
- **📱 Runs on the phone you already own** — Android 8.0 through the current release, 32-bit or 64-bit, and CI boots one emulator per Android version from 8.0 to 13 to prove it.

<details>
<summary><b>💻 Desktop CLI</b> — the original extract-xiso, if you prefer a terminal (click to expand)</summary>

<br>

Prefer the command line? This repo still builds the classic tool for Windows, macOS and Linux. It runs in four modes:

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
<summary><b>🛠️ Development</b> — engine tests, app builds and what CI does (click to expand)</summary>

<br>

Everything a contributor needs — the short version:

```
native/          portable C++ engine
  src/core/        ISO/XDVDFS, GOD, CCI, CSO, ZAR readers/writers + job runner
  src/android/     SAF storage backend and JNI surface
  src/api/         C API used by the engine tests
  tests/           round-trip suite (no fixtures needed)
  third_party/     LZ4, Zstandard, ZArchive
android/         Kotlin + Jetpack Compose (Material 3) app
```

**Engine tests** — run anywhere, no Android SDK required:

```sh
cmake -S native -B build-native -DXISO_BUILD_TESTS=ON
cmake --build build-native -j
ctest --test-dir build-native --output-on-failure
```

**The app** — needs JDK 21, Android SDK 37.1 and NDK 27.2:

```sh
cd android
./gradlew :app:assembleArm64Release :app:assembleUniversalRelease
```

Out of the box those release APKs are **unsigned** — pass your own
`-PreleaseStoreFile=…` signing properties to sign them properly. CI signs its
artifacts with the project keystore when one is configured, so anything it
publishes installs straight away.

On every push CI runs the unit tests for both variants, lint, and the native
suite under sanitizers, then uploads signed `arm64-v8a`, `universal` and `debug`
APKs. Two gates guard the release: the APK fails the build if a single
debug-telemetry string sneaks into the dex, and again if the universal APK is
missing either `armeabi-v7a` or `arm64-v8a`. Pushes to `master` also refresh the
[debug pre-release](https://github.com/Nazatric/extract-xiso-android/releases/tag/debug),
which is the same debug APK published for testers.

A separate `compat-smoke` job then boots an emulator for Android 8.0, 9, 10, 11,
12 and 13, installs **both** the debug APK and the R8-minified release APK that
ships, launches the app, and fails the build if the process dies, if the crash
buffer names it, or if the main screen never comes up. A tag cannot publish
until that matrix is green — the "Android 8.0+" claim is measured, not assumed.

</details>

---

<div align="center">

[License](https://github.com/Nazatric/extract-xiso-android/blob/master/LICENSE.TXT) · [Issues](https://github.com/Nazatric/extract-xiso-android/issues)

</div>
