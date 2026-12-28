<div align="center">

# Mumli (مُملي)

**Offline, on-device speech recognition for Android — no account, no network, nothing uploaded.**

Captions while you speak · transcribe audio files · offline dictation provider and voice-only keyboard

[![build](https://github.com/yshalsager/mumli/actions/workflows/build.yml/badge.svg)](https://github.com/yshalsager/mumli/actions/workflows/build.yml)
![platform](https://img.shields.io/badge/platform-Android%2023%2B%20arm64-3ddc84)
![engine](https://img.shields.io/badge/engine-tinyasr%20(Zipformer%20RNN--T)-b45)
![license](https://img.shields.io/badge/engine%20license-GPL--3.0-blue)
![offline](https://img.shields.io/badge/network-none-critical)

[العربية](README.ar.md)

</div>

---

## Download

<a href="https://play.google.com/store/apps/details?id=com.yshalsager.mumli"><img alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="80"></a>

Google Play has the full build. Signed APKs are on the [latest release](https://github.com/yshalsager/mumli/releases/latest). Application ID `com.yshalsager.mumli` (`.small` for the small build); versioning starts at **1.0**. Earlier TinyASR experiments are not an upgrade or migration path.

| Build | Models |
|---|---|
| `mumli-small.apk` | detector bundled; import ASR packs and VAD yourself |
| `mumli-full.apk` | `ar` + `en-ru-uk` + VAD bundled |

*Android 6.0+ (API 23), **arm64-v8a**.* Install, grant the microphone when asked,
and either use the bundled packs (`full`) or tap **Import models** (`small`) and
pick `*.tzf` files plus `silero_vad.onnx`.

## App language

English and Arabic UI are available through Android 13+ **Settings → System → Languages → App languages → Mumli** (the exact path varies by phone). Android generates this list from the app's supported resources. On older Android versions, the UI follows the device language; no separate in-app UI-language picker is provided. This setting does not change the selected speech-recognition language.

## What it does

| Feature | |
|---|---|
| 🎧 **Audio file** | Any file the phone decodes — m4a, mp3, ogg, wav, flac, 3gp… Transcribed with the full-context pass (best punctuation). |
| 🎙️ **Record** | Capture a note as a small Ogg Opus file (about 7–14 MB per hour, by **Recording quality**), then transcribe it the same way. |
| ⚡ **Live captions** | Engines' streaming mode: committed words stay, the not-yet-final tail is shown in the accent colour and replaced as it firms up. |
| 📤 **Share to Mumli** | *Share* or *Open with* an `audio/*` file from any app and it transcribes immediately. |
| 🎤 **Voice-only keyboard** | Enable Mumli Voice Input, select an installed language or Auto and tap Start. Stop inserts final text; Cancel discards it. Backspace, Space and field-aware Enter handle small edits; Keyboard finishes pending dictation before switching. No automatic listening. See [setup](docs/KEYBOARD_DICTATION.md). |
| 🗣️ **Phone speech engine** | Compatible keyboards/apps use their requested language; optional utterance-level language detection follows the caller's language-switch request. See [keyboard dictation](docs/KEYBOARD_DICTATION.md). |
| 🔒 **Private by construction** | No `INTERNET` permission; recognition stays on-device. Copying, sharing, exporting or inserting into another app is explicit. |
| 💾 **Portable results** | Copy, save a `.txt`, or share through the system sheet. |

## Screenshots

<table>
  <thead>
    <tr>
      <th align="left">English</th>
      <th align="left">Arabic (RTL)</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td>
        <div><strong>Transcript</strong></div>
        <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01_transcript.png" alt="Transcript (EN)" width="300" />
      </td>
      <td>
        <div><strong>Transcript</strong> (النص المفرَّغ)</div>
        <img src="fastlane/metadata/android/ar/images/phoneScreenshots/01_transcript.png" alt="Transcript (AR)" width="300" />
      </td>
    </tr>
    <tr>
      <td>
        <div><strong>Dark mode</strong></div>
        <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02_dark.png" alt="Dark mode (EN)" width="300" />
      </td>
      <td>
        <div><strong>Dark mode</strong> (الوضع الداكن)</div>
        <img src="fastlane/metadata/android/ar/images/phoneScreenshots/02_dark.png" alt="Dark mode (AR)" width="300" />
      </td>
    </tr>
    <tr>
      <td>
        <div><strong>Menu</strong></div>
        <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03_menu.png" alt="Menu (EN)" width="300" />
      </td>
      <td>
        <div><strong>Menu</strong> (القائمة)</div>
        <img src="fastlane/metadata/android/ar/images/phoneScreenshots/03_menu.png" alt="Menu (AR)" width="300" />
      </td>
    </tr>
    <tr>
      <td>
        <div><strong>Voice keyboard</strong></div>
        <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04_keyboard.png" alt="Voice keyboard (EN)" width="300" />
      </td>
      <td>
        <div><strong>Voice keyboard</strong> (لوحة المفاتيح الصوتية)</div>
        <img src="fastlane/metadata/android/ar/images/phoneScreenshots/04_keyboard.png" alt="Voice keyboard (AR)" width="300" />
      </td>
    </tr>
  </tbody>
</table>

The transcript above was produced on the device from a synthetic (eSpeak) Arabic sample; real speech results will differ.

## Documentation

| Document | What's in it |
|---|---|
| [`docs/IDEA.md`](docs/IDEA.md) | The idea, the architecture, and the design decisions behind it |
| [`docs/MODELS.md`](docs/MODELS.md) | Engine and pack reference: sizes, SHA-256, TZF container, architecture |
| [`docs/LIVE_VERIFICATION.md`](docs/LIVE_VERIFICATION.md) | Local verification of streaming mode, and how to tell silence from a language mismatch |
| [`docs/ACCESSIBILITY.md`](docs/ACCESSIBILITY.md) | TalkBack improvements, Android guidance, automated guards and manual acceptance checks |

## How it works

The recognizer is [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) — a
streaming **Zipformer RNN-T / TDT** model with a **Silero VAD** front end and an
end-of-turn head — built from source for Android and wrapped by a small JNI
bridge (`app/src/main/cpp/tinyasr_jni.c`):

```
file  → MediaCodec → 16 kHz mono f32 ─┐
mic   → AudioRecord ──────────────────┤→ engine thread ─→ tinyasr ─→ text
share → content:// ───────────────────┘        (single thread: the C API
                                                is not thread-safe per object)
```

* **One owner thread per engine.** Every native call for a models handle runs there; the UI
  posts jobs and receives callbacks. Live audio is captured on a separate thread
  and handed over in 100 ms chunks with a bounded queue.
* **One resident pack** (~30–40 MB), freed before the next load.
* **Big-core pinning** and the engine's own worker threads, as its header
  recommends (~1.5×).

## Build from source

```bash
# 1. engine -> static lib + packs (needs git, gzip, rustup)
rustup target add aarch64-linux-android
scripts/build-engine.sh

# 2. app (JDK 17, Android SDK 36, NDK 27, CMake 3.22.1)
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleSmallRelease  # -> app/build/outputs/apk/small/release/app-small-release.apk
# Development / host checks only: ./gradlew hostTestClasspath assembleSmallDebug
```

`small` ships the engine and small language detector, but no ASR packs
(`com.yshalsager.mumli.small`, so it installs alongside `full`); `full` also bundles
`ar`, `en-ru-uk` and `silero_vad.onnx`. Optimized small builds are about 6.1 MiB, including the current Material UI.
CI checks host regressions, Rust/JNI, small Android Lint and owned-emulator smoke tests on API 23/36, including a 16 KiB image, stereo decoding, the bundled detector, model-write preservation, IME declaration and foreground microphone lifecycle. Normal/small builds remain arm64; `-PtestX86` and `TINYASR_TEST_X86_64=1` are only for emulator tests. Emulator tests target the optimized release variant. Release uses R8/resource shrinking; a small app-only keep rule preserves JNI names and the state used by instrumentation. The detector stays exact and uncompressed. Local optimized APKs use the development signing certificate; releases are signed by CI. No compatibility or model migration from TinyASR experiment packages is promised. Engine builds compile the checked-in vendored sources (including local patches); updating the upstream vendor is a separate, explicit change.

## Getting the models

A `small` install needs an ASR `*.tzf` pack and `silero_vad.onnx`. The detector is built in; do not import `tinylid.bin`. Model files from [Mumli releases](https://github.com/yshalsager/mumli/releases/latest) are independent of Mumli's app versions.

Or take them from upstream's [`models/`](https://github.com/dkaraush/tinyasr/tree/main/models)
folder (gunzip the `.tzf.gz`). Sizes and SHA-256 values for the pinned revision are
in [`docs/MODELS.md`](docs/MODELS.md).

## Crash recovery

A native crash cannot be caught in Java. A process-scoped marker covers model validation, model loading and File/Live/keyboard operations; overlapping owners cannot clear one another's marker. The previous marker is checked once at process startup, not whenever the screen is recreated. A leftover marker means an interrupted operation, **not proof of a native crash**: Android may have killed the process. Two interruptions pause recognition until **Enable models** is tapped or models are repaired. No speech weights load at startup.

**Copy log** includes Java-visible native model-load errors. **Remove models** clears recognition models, not saved recordings. Models import through bounded (256 MiB expanded), validated staging files and atomic replacement; Full defaults never replace an existing nonempty import just because its size differs.

**Record** keeps going with the screen off or the app in the background: it runs as a microphone foreground service with an ongoing notification (elapsed time and a Stop button), and is started only by tapping Record in the visible app. Live captions are foreground-only: leaving or rotating the screen stops them; returning never starts the microphone automatically. Another app taking the microphone, such as a phone call, ends a recording and keeps its audio. Recordings are kept privately under **Saved recordings** (also after a successful transcript), listed with their date, length and size, where each can be played, transcribed again, saved as an Ogg Opus file, shared or deleted with confirmation. Sharing creates an independent temporary cache copy (best-effort 24-hour lifetime; Android can reclaim cache earlier). Failed or unfinished text saves appear under **Pending text exports** for retry or confirmed deletion. Recordings are written as Ogg Opus pages of about one second each, so a recording cut off by a crash still plays and transcribes up to its last page. Audio intake is bounded to 256 MiB. Files of any length are decoded and streamed into the engine in 1-second chunks, so memory stays small and constant; recordings have no length limit (a full disk ends one and keeps its audio). File copy, decode and transcription survive screen recreation during resizing, with actual decode/recognition percentages and indeterminate setup phases. Leaving the foreground still cancels file work. An already-running native call must return before cancellation can free its resources.

See [the audit fix/check list](docs/AUDIT_FIXES.md) for all 18 fixes, regression commands, performance measurements and remaining device-test limits. The [Android 2.5 follow-up](docs/ANDROID_2_5.md) covers SDK 36 and voice input. The [2.6 audit follow-up](docs/AUDIT_2_6.md) covers all nine later fixes, export retry/cleanup, shared model-job ownership, tests and remaining device limits. [APK optimization](docs/APK_SIZE.md) records a historical pre-production experiment, not a Mumli release.

## Keywords

`android` · `speech-recognition` · `speech-to-text` · `asr` · `stt` ·
`offline` · `on-device` · `privacy` · `no-internet` · `transcription` ·
`dictation` · `voice-typing` · `zipformer` · `rnnt` · `tdt` · `silero-vad` ·
`rust` · `jni` · `arm64` · `recognition-service`

## Legal

Mumli is licensed under **GPL-3.0-or-later** — see [`LICENSE`](LICENSE). The
combined app is GPL-3.0-or-later because it links the engine;
anyone who receives a build is entitled to the corresponding source.

* **Engine and models** — [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr),
  **GPL-3.0-or-later**, including the model files. The prebuilt static library
  and the sources under `third_party/tinyasr/` are that work.
* **Language detector** — tinylid, now part of tinyasr (same license),
  vendored with it in `third_party/tinyasr/`.
* **Training data** — the models were trained primarily on
  [YODAS v3](https://huggingface.co/datasets/espnet/yodas3) (ESPnet,
  [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)).
* **VAD** — [Silero VAD](https://github.com/snakers4/silero-vad), MIT.
* **Recordings** — [libopus](https://opus-codec.org) 1.6.1, BSD-3-Clause, vendored in `third_party/opus/`.
* See [`NOTICE`](NOTICE) for all third-party components.

## Privacy

No data leaves the device; see [`PRIVACY.md`](PRIVACY.md).

## Contributing

Issues and PRs welcome — especially reports from real devices (model, Android
version, and the `Copy log` output make a fix much faster). If you add a
language pack or a UI language, mention it in the PR.
