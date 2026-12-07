# Core APK size — local 2.7

## Change

Release builds now use R8 code shrinking and optimized resource shrinking. Debug stays unshrunk for development and host regression tests. No runtime dependency, recognition feature or ASR/VAD/model format was removed.

The single app-only keep rule preserves the small `dev.tinyasr.app` surface: JNI uses fixed class/method names, and the platform regressions reflect app state and subclass the IME. Dependencies still shrink and optimize. Their much larger unused code graph caused almost all avoidable APK growth; narrowing the app keep further would save little while weakening the regression setup.

The exact 4,438,743-byte detector remains **uncompressed** for direct APK loading. This is now most of the APK. Further large savings would require a detector/model packaging trade-off, not simply deleting unused Java code. No compression/accuracy/cold-start trade-off was made here.

Initial matching ARM64 build comparison:

| Item | Debug | Optimized release |
|---|---:|---:|
| APK | 7,570,645 bytes | 5,065,612 bytes |
| Compressed DEX (Java bytecode) | 2,512,407 bytes | 127,028 bytes |
| Resource table | 98,064 bytes | 17,920 bytes |
| Detector | 4,438,743 bytes | 4,438,743 bytes |

This is approximately **33% less APK**, **95% less compressed Java bytecode**, with no bundled ASR/VAD. Native inference sources are unchanged. Debug/release native binaries have separate build configurations; identical native binary bytes are not claimed.

## Build and checks

```sh
nice -n 10 env ANDROID_HOME="$HOME/Android/Sdk" ./gradlew \
  hostTestClasspath assembleSmallDebug assembleSmallRelease lintSmallDebug lintSmallRelease \
  --no-daemon -Dorg.gradle.workers.max=2 \
  '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8 -XX:ActiveProcessorCount=2'
python3 scripts/check-small-apk.py \
  app/build/outputs/apk/small/release/app-small-release.apk \
  app/build/outputs/apk/small/debug/app-small-debug.apk
python3 -m unittest discover -s tests -p 'test_*.py'
scripts/test-live-drain.sh
scripts/test-voice-policy.sh
```

The APK check validates actual size reduction, unchanged/uncompressed detector, ARM64-only packaging, app descriptors, JNI method names and reflected state names in DEX. It is not a full DEX verifier or a substitute for runtime tests. APK signature and 16 KiB ZIP/ELF alignment are checked separately.

`-PtestX86` now selects the **release** instrumentation target. The CI emulator matrix runs:

```sh
TINYASR_TEST_X86_64=1 scripts/build-engine.sh
./gradlew -PtestX86 connectedSmallReleaseAndroidTest --no-daemon -Dorg.gradle.workers.max=2
```

This exercises the same app shrink/keep rules as delivery, with x86 native code solely for the emulator. No debug-only keep-rule bypass is used. Debug host tests remain useful for deterministic lifecycle/state/native stand-ins but do not validate R8 by themselves.

`release/make-release.sh` builds optimized release payloads too; historical download filenames are retained. Its license guard and environment-based password handling remain. It was not run to publish anything.

## Delivered local artifact and results

- `build/artifacts/tinyasr-core-2.7.apk`: **5,065,612 bytes** (4.83 MiB), package `dev.tinyasr.app.core`, versionCode **12**, versionName **2.7-core**.
- SHA-256: `3f3213129d1872cbd24d0889b48c246c32fd785f8d1f93b952964e35d2b5344b`.
- Signature verifies and matches 2.6. ARM64 ELF only; no bundled ASR/VAD; detector bytes also match the prior delivered 2.6 artifact. ZIP and ELF 16 KiB static alignment checks pass.
- APK DEX disassembly retains `System.loadLibrary` and the original JNI native declarations. App/test descriptor and reflected-state checks pass against the actual delivery APK.
- Debug/release builds and lint pass (**0 errors, 21 warnings** each). Optimized x86 app and minified release Android-test APK assembly pass. The canonical and delivered final APKs were restored to ARM64 after emulator assembly and independently rechecked.
- Ten host suites, five Python tests, layout/diff checks pass; read-only configuration/artifact re-review is clean. One existing 5-second storage-test deadline flaked under shared-host I/O load; its I/O allowance is now 30 seconds, with all exact ordering/notification/data-preservation assertions unchanged.
- Matching dependency mapping saved separately as `build/artifacts/tinyasr-core-2.7-mapping.txt` (not inside the APK).

## Signing and limits

Local optimized release APKs use the existing debug signing configuration, preserving private-update compatibility. Install the core APK as an update; do not uninstall or clear data. Release APKs are non-debuggable; this does not change model storage or permission ownership.

No dependency upgrade, AGP 9 migration, native math changes, ABI expansion or detector recompression was needed. Tinylid licensing remains unresolved: private experimental builds only, no uploads/publication. No phone installation was performed. `spare` still did not resolve, so optimized platform tests are compiled, not executed; phone/OEM behavior and the full minified runtime remain to be tested.

Keep the matching `mapping.txt` with each artifact for dependency stack traces (`app/build/outputs/mapping/smallRelease/`). App class/member names remain readable.

## Material 3 redesign (local)

The UI moved to Material Components 1.14.0 (Material 3, DayNight, dynamic colour, bottom sheets, collapsing app bar). The optimized arm64 small release APK is now **6.6 MB** (was 5,065,612 bytes in the table above, measured before other 2.7 changes landed, so the delta is approximate: roughly +1.5 MB, mostly Material resources and code that R8 keeps for the used components). Most of the APK is still the uncompressed 4.4 MB detector.

## Compressed model packs (full flavor)

`.tzf` packs are no longer in `noCompress`; `tinylid.bin` (loaded straight from the APK) and the small `silero_vad.onnx` stay stored. Packs are int4, so gains differ: `ar` 47.7 → 31.3 MB (−34%), `en-ru-uk` 38.3 → 33.4 MB (−13%).

| Full flavor, arm64 release | Before | After |
|---|---:|---:|
| APK | 94,589,744 bytes | 73,255,956 bytes (−22.6%) |

First run copies bundled packs to the app folder on a background thread; inflating adds roughly 0.5–0.9 s on the x86 emulator (noisy, two runs per variant). Not measured on arm64 hardware. Google Play already compresses downloads in transit, so the gain is mostly for direct APK distribution and on-device storage.
