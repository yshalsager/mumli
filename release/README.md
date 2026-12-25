# Mumli release assets

Mumli 1.0 (code 1) is the first public release; versioning starts there. Earlier TinyASR experiments are not an upgrade or migration contract.

Releases are cut by CI: bump `versionName`/`versionCode` in `app/build.gradle`, commit, then push a matching tag (`git tag v1.0 && git push origin v1.0`). The `release` workflow builds the engine and both APKs, signs them with the keystore stored in the repository secrets (`SIGNING_KEYSTORE_BASE64`, `SIGNING_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`) and publishes the files below. It then uploads `mumli-full.aab` to the Google Play production track, where it goes to review and rolls out (service account in `PLAY_SERVICE_ACCOUNT_JSON`), with `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt` as the release notes, so write those before tagging. The upload is its own job: if it fails, **Re-run failed jobs** retries it with the same signed bundle. `release/make-release.sh <version>` is what it runs; it refuses to publish without a keystore (`ALLOW_DEBUG_SIGNED=1` allows a throwaway debug-signed build) or when the version does not match `app/build.gradle`. The keystore is the app's update identity: keep an offline backup, because a lost key means users cannot update.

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
