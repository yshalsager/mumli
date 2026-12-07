<div align="center">

# Mumli (مُملي)

**Offline, on-device speech recognition for Android — no account, no network, nothing uploaded.**

Captions while you speak · transcribe audio files · offline dictation provider and voice-only keyboard

[![build](https://github.com/ampl0/tinyasr/actions/workflows/build.yml/badge.svg)](https://github.com/ampl0/tinyasr/actions/workflows/build.yml)
![platform](https://img.shields.io/badge/platform-Android%2023%2B%20arm64-3ddc84)
![engine](https://img.shields.io/badge/engine-tinyasr%20(Zipformer%20RNN--T)-b45)
![license](https://img.shields.io/badge/engine%20license-GPL--3.0-blue)
![offline](https://img.shields.io/badge/network-none-critical)

</div>

---

## Development builds

Mumli has not shipped to production. Development starts at **1.0 / versionCode 1** with application ID `com.yshalsager.mumli` (`.small` for the small build). Earlier TinyASR/versioned APKs were experiments, not a Mumli upgrade or migration contract.

| Build | Models |
|---|---|
| `mumli-small.apk` | detector bundled; import ASR packs and VAD yourself |
| `mumli-full.apk` | `ar` + `en-ru-uk` + VAD bundled |

Local experimental builds only: publication remains blocked until tinylid runtime licensing is clarified. No production download is advertised.

*Android 6.0+ (API 23), **arm64-v8a**.* Install, grant the microphone when asked,
and either use the bundled packs (`full`) or tap **Import models** (`small`) and
pick `*.tzf` files plus `silero_vad.onnx`.

## App language

English and Arabic UI are available through Android 13+ **Settings → System → Languages → App languages → Mumli** (the exact path varies by phone). Android generates this list from the app's supported resources. On older Android versions, the UI follows the device language; no separate in-app UI-language picker is provided. This setting does not change the selected speech-recognition language.

## What it does

| Feature | |
|---|---|
| 🎧 **Audio file** | Any file the phone decodes — m4a, mp3, ogg, wav, flac, 3gp… Transcribed with the full-context pass (best punctuation). |
| 🎙️ **Record** | Capture a note, then transcribe it the same way. |
| ⚡ **Live captions** | Engines' streaming mode: committed words stay, the not-yet-final tail is shown in the accent colour and replaced as it firms up. |
| 📤 **Share to Mumli** | *Share* or *Open with* an `audio/*` file from any app and it transcribes immediately. |
| 🎤 **Voice-only keyboard** | Enable Mumli Voice Input, select English/Arabic/Auto and tap Start. Stop inserts final text; Cancel discards it. Backspace, Space and field-aware Enter handle small edits; Keyboard finishes pending dictation before switching. No automatic listening. See [setup](docs/KEYBOARD_DICTATION.md). |
| 🗣️ **Phone speech engine** | Compatible keyboards/apps use their requested language; optional utterance-level language detection follows the caller's language-switch request. See [keyboard dictation](docs/KEYBOARD_DICTATION.md). |
| 🔒 **Private by construction** | No `INTERNET` permission; recognition stays on-device. Copying, sharing, exporting or inserting into another app is explicit. |
| 💾 **Portable results** | Copy, save a `.txt`, or share through the system sheet. |

## Screenshots

<!-- Add files to docs/screenshots/ and uncomment:
<p align="center">
  <img src="docs/screenshots/main.png" width="30%" alt="main screen" />
  <img src="docs/screenshots/live.png" width="30%" alt="live captions" />
</p>
-->

## Documentation

| Document | What's in it |
|---|---|
| [`docs/IDEA.md`](docs/IDEA.md) | The idea, the architecture, and the design decisions behind it |
| [`docs/FORENSIC.md`](docs/FORENSIC.md) | How Telegram's on-device transcription was reverse-engineered, step by step |
| [`docs/MODELS.md`](docs/MODELS.md) | Engine and pack reference: sizes, SHA-256, TZF container, architecture |
| [`docs/AGENT_GUIDE.md`](docs/AGENT_GUIDE.md) | Checklist to reproduce all of this on a future Telegram version |
| [`docs/LIVE_VERIFICATION.md`](docs/LIVE_VERIFICATION.md) | Local verification of streaming mode, and how to tell silence from a language mismatch |
| [`docs/ACCESSIBILITY.md`](docs/ACCESSIBILITY.md) | TalkBack improvements, Android guidance, automated guards and manual acceptance checks |
| [`docs/download_models.py`](docs/download_models.py) | Fetch the packs from Telegram over MTProto |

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

> **Not Telegram's binary.** Reusing `libtmessages.so` cannot work: its
> `JNI_OnLoad` resolves method IDs on Telegram's own Java classes and aborts the
> process in any other app. The cause, the evidence, and the fix are in
> [`docs/FORENSIC.md`](docs/FORENSIC.md) §6.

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
`ar`, `en-ru-uk` and `silero_vad.onnx`. Optimized small builds are about 6.1 MiB, including the current Material UI. Check `NOTICE` before redistributing: the separately vendored tinylid runtime has no declared license.
CI checks host regressions, Rust/JNI, small Android Lint and owned-emulator smoke tests on API 23/36, including a 16 KiB image, stereo decoding, the bundled detector, model-write preservation, IME declaration and foreground microphone lifecycle. Normal/small builds remain arm64; `-PtestX86` and `TINYASR_TEST_X86_64=1` are only for emulator tests. Emulator tests target the optimized release variant. Release uses R8/resource shrinking; a small app-only keep rule preserves JNI names and the state used by instrumentation. The detector stays exact and uncompressed. Local optimized APKs use the development signing certificate; publishing is still license-gated. No compatibility or model migration from TinyASR experiment packages is promised. Engine builds compile the checked-in vendored sources (including local patches); updating the upstream vendor is a separate, explicit change.

## Getting the models

A `small` install needs an ASR `*.tzf` pack and `silero_vad.onnx`. The detector is built in; do not import `tinylid.bin`. Model files from [upstream TinyASR releases](https://github.com/ampl0/tinyasr/releases/latest) are independent of Mumli's app versions; the downloader below fetches the Telegram catalogue.

To fetch them yourself, with your own Telegram account:

```bash
export TG_API_ID=12345 TG_API_HASH=...      # https://my.telegram.org
python3 docs/download_models.py --list                       # catalogue + sizes
python3 docs/download_models.py --lang en,fa,uz,km,es        # download
python3 docs/download_models.py --lang tinylid,silero-vad    # VAD + language ID
```

Verify against the SHA-256 values in [`docs/MODELS.md`](docs/MODELS.md).

## Crash recovery

A native crash cannot be caught in Java. A process-scoped marker covers model validation, model loading and File/Live/keyboard operations; overlapping owners cannot clear one another's marker. The previous marker is checked once at process startup, not whenever the screen is recreated. A leftover marker means an interrupted operation, **not proof of a native crash**: Android may have killed the process. Two interruptions pause recognition until **Enable models** is tapped or models are repaired. No speech weights load at startup.

**Copy log** includes Java-visible native model-load errors. **Remove models** clears recognition models, not saved recordings. Models import through bounded (256 MiB expanded), validated staging files and atomic replacement; Full defaults never replace an existing nonempty import just because its size differs.

Activity capture is foreground-only: leaving or rotating the screen stops it; returning never starts the microphone automatically. Recordings are kept privately until a nonempty transcript has been saved successfully. Failed/interrupted recordings appear under **Saved recordings**, with retry, audio export and confirmed deletion. Sharing creates an independent temporary cache copy (best-effort 24-hour lifetime; Android can reclaim cache earlier). Failed or unfinished text saves appear under **Pending text exports** for retry or confirmed deletion. Audio intake is bounded to 256 MiB. File decoding streams into at most 30 minutes of 16 kHz mono samples. File copy, decode and transcription survive screen recreation during resizing, with actual decode/recognition percentages and indeterminate setup phases. Leaving the foreground still cancels file work. An already-running native call must return before cancellation can free its resources.

See [the audit fix/check list](docs/AUDIT_FIXES.md) for all 18 fixes, regression commands, performance measurements and remaining device-test limits. The [Android 2.5 follow-up](docs/ANDROID_2_5.md) covers SDK 36 and voice input. The [2.6 audit follow-up](docs/AUDIT_2_6.md) covers all nine later fixes, export retry/cleanup, shared model-job ownership, tests and remaining device limits. [APK optimization](docs/APK_SIZE.md) records a historical pre-production experiment, not a Mumli release.

## Keywords

`android` · `speech-recognition` · `speech-to-text` · `asr` · `stt` ·
`offline` · `on-device` · `privacy` · `no-internet` · `transcription` ·
`dictation` · `voice-typing` · `zipformer` · `rnnt` · `tdt` · `silero-vad` ·
`rust` · `jni` · `arm64` · `recognition-service` · `telegram-tinyasr`

## Legal

Mumli is licensed under **GPL-3.0-or-later** — see [`LICENSE`](LICENSE). The
combined app is GPL-3.0 because it links the engine and the language detector;
anyone who receives a build is entitled to the corresponding source.

* **Engine and models** — [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr),
  **GPL-3.0-or-later**, including the model files. The prebuilt static library
  and the sources under `third_party/tinyasr/` are that work.
* **Language detector** — [`dkaraush/tinylid`](https://github.com/dkaraush/tinylid),
  **GPL-3**, vendored in `third_party/tinylid/`.
* **Training data** — the models were trained primarily on
  [YODAS v3](https://huggingface.co/datasets/espnet/yodas3) (ESPnet,
  [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)).
* **VAD** — [Silero VAD](https://github.com/snakers4/silero-vad), MIT.
* No Telegram code ships in the app. See [`NOTICE`](NOTICE).

## Contributing

Issues and PRs welcome — especially reports from real devices (model, Android
version, and the `Copy log` output make a fix much faster). If you add a
language pack or a UI language, mention it in the PR.
