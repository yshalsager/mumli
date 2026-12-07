# Mumli release assets

Mumli has not shipped to production. Versioning starts at **1.0 / code 1**. Earlier TinyASR experiments are not an upgrade or migration contract.

`release/make-release.sh <version>` builds optimized ARM64 APKs, signs them, and would upload the assets below. **Publication is blocked until tinylid runtime redistribution rights are clarified**; this script is not needed for local builds.

| Asset | Contents |
|---|---|
| `mumli-small.apk` | engine and trusted detector; import ASR and VAD yourself |
| `mumli-full.apk` | engine, detector, Arabic, en/ru/uk and VAD |
| `ar.tzf` | Arabic pack |
| `en-ru-uk.tzf` | English, Russian and Ukrainian pack |
| `silero_vad.onnx` | required voice activity detector |
| `checksums.txt` | SHA-256 of release assets |

Application IDs are `com.yshalsager.mumli.small` and `com.yshalsager.mumli`. No data reset, installation or migration is performed by the build. Android may reject versionCode 1 over a higher-code experimental Mumli installation; handle that explicitly rather than silently deleting app data.

ASR packs are independent of app versions and are not all English-first. The language list is read from model metadata. See [`docs/MODELS.md`](../docs/MODELS.md) and [`NOTICE`](../NOTICE) for model details and licensing obligations.
