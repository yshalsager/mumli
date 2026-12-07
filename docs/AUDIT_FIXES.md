# Audit fixes — local core 2.4

This records the 2.4 audit closeout. For the later SDK 36/voice-input work, current artifact and platform-test status, see [Android 2.5](ANDROID_2_5.md).

All 18 reported findings have implementation changes and regression checks. No installed models were removed, no device was installed/reset, and nothing was committed, uploaded or published. The separate tinylid runtime still has no declared redistribution licence.

| # | Finding | Fix / check |
|---|---|---|
| 1 | Wrong stereo/decoder PCM | Use codec output rate/channels/encoding. Incremental downmix/resampling; PCM16/float, split frames and rate-conversion tests. |
| 2 | Live Stop loses queued words | Stop/join capture before ending acceptance; queued chunks use session identity, not `live`. Test executes the actual compiled MainActivity callback. |
| 3 | Audio files overwritten | Unique incoming files; recorder-owned files in private `files/recordings`. Retry/share/delete UI; independent export copies; transcripts committed before successful recordings are removed. |
| 4 | Late duration/memory limit | Stream WAV and codec output into bounded 16 kHz samples. Reject over-30-minute WAV from its header before decoding/allocation; test runs under a 128 MiB heap. |
| 5 | WAV chunk bounds | Checked unsigned lengths, format/frame bounds and forward file seeks; reject truncated data. |
| 6 | Destructive model import | Unique staging; expanded copy capped at 256 MiB; native ASR/VAD validation independently of companion file; atomic rename without deleting the old destination. |
| 7 | Full replaces imports | Install bundled defaults only if absent/empty, under the same publication lock. Different model sizes do not authorize replacement. |
| 8 | Stale in-app model cache | Compare ASR and VAD size/mtime before reusing weights; recheck after loading. Test verifies same-path replacement reloads. |
| 9 | Chinese metadata rejected | Preserve total 64 KiB header budget without an invalid 4 KiB per-value cap; cap language codes/requests at 64 characters separately. All 10 pinned upstream packs pass real metadata/native validation. |
| 10 | Microphone error loop | Negative reads terminate/release once and notify the owner. Stop wakes the device before joining; capture uses its own device reference. |
| 11 | Hidden recording I/O errors | WavRecorder reuses MicCapture; write/finalization errors propagate, partial audio is preserved and finalized. Interrupted captures use unknown-length WAV headers and can be repaired before retry/export. |
| 12 | Conflicting UI work | Start guards and busy state account for native/file/capture/pending-intake owners. Live completion cannot unlock a pending shared-file copy. |
| 13 | Missing language-tag parent | Try exact tag then progressively shorter parents, preserving script and never substituting a sibling dialect/script. |
| 14 | Misleading crash marker | Application/process-scoped NativeWatch tracks overlapping operations, checked once at process startup. Safe mode also applies to keyboard requests. It detects interruption, not the cause. |
| 15 | Abandoned file work | Activity destruction cancels queued/decoding/file-piece work and suppresses stale completion callbacks. Native work already inside one call must return first. |
| 16 | Build overwrites engine edits | Build the checked-in vendor. The fetched pin supplies assets only; vendor updates are explicit. |
| 17 | Missing Android/native gates | CI includes host/Rust/JNI/lint and an emulator instrumentation test for real codec output, APK detector, model-write preservation, task reuse and pending-intake ownership. |
| 18 | Dead code | Removed Models, buffer overload, stale language-cache reads/writes, Format/threadCount, unused sharing helper and unused provider XML. |

Additional closeout fixes: MainActivity is singleTask so another external launch cannot free an active Activity's borrowed native model; recorder-owned interrupted WAVs are repaired from stored length; overlapping intake retains its busy ownership. Minor audit issues also fixed: collision-free transcript names, streaming UTF-8 logs, thread-local affinity scratch and Java-visible native model-load errors.

## Checks

```sh
scripts/test-engine.sh
scripts/test-mic-capture.sh
scripts/test-language-routing.sh "$PWD"
scripts/test-audio.sh
nice -n 10 scripts/test-storage.sh
scripts/test-native-watch.sh
python3 scripts/test-recognition-service.py
scripts/check-layout.sh
nice -n 10 env CARGO_TARGET_DIR="$PWD/build/native-host" cargo test \
  --manifest-path native/Cargo.toml --locked -j 2 -p tinyasr -p tinylid -p tinyasr-android
nice -n 10 scripts/test-native-language.sh
nice -n 10 env ANDROID_HOME="$HOME/Android/Sdk" ./gradlew \
  hostTestClasspath assembleSmallDebug lintSmallDebug assembleSmallDebugAndroidTest \
  --no-daemon -Dorg.gradle.workers.max=2
scripts/test-live-drain.sh
```

The platform-only instrumentation runner needs no new test-library dependency. CI builds an x86 emulator library using `TINYASR_TEST_X86_64=1 scripts/build-engine.sh`, then runs `./gradlew -PtestX86 connectedSmallReleaseAndroidTest`. The current matrix covers API 23/36, including a 16 KiB image; 2.4 originally used API 34. Ordinary APK builds remain arm64. Do not run these tests on an existing personal installation; the instrumentation runner is emulator-only.

## Performance recheck

Same Ryzen 5 3600 host, same public English/Arabic clips, two ASR threads. These are host measurements, not phone guarantees.

| Measure | Before | After |
|---|---:|---:|
| English ASR RTF, 2.74 s clip | 0.201 | 0.202 |
| Arabic ASR RTF, 6.03 s clip | 0.222 | 0.224 |
| LID on 1 s audio, median | 28.27 ms | 28.18 ms |
| LID on 2 s audio, median | 57.18 ms | 57.00 ms |
| LID on 5 s audio, median | 153.62 ms | 154.12 ms |
| Warm English session | 0.30–0.34 ms | 0.31–0.33 ms |
| Warm Arabic session | 0.38–0.55 ms | 0.40–0.55 ms |

No material ASR/LID regression is indicated. RTF 0.20 means about five times real time on this host.

A separate six-run decode benchmark used a generated 180-second 48 kHz stereo WAV, identical JVM settings (`-Xmx128m`, two active processors), with the first decode excluded from the timing median:

| Measure | Old whole-file WAV decoder | New streaming decoder |
|---|---:|---:|
| Median decode | 98.60 ms | 101.97 ms |
| Process maximum RSS | 170,496 KiB | 90,968 KiB |

Peak process memory fell about 47%; the extra 3.4 ms per three-minute clip is negligible relative to ASR. Logs and benchmark inputs remain under ignored `build/`.

## Verified artifact

`build/artifacts/tinyasr-core-2.4.apk`: `dev.tinyasr.app.core`, versionCode 9, 5,047,350 bytes. APK signature verifies and its certificate matches 2.3. Verified ARM64 ELF, exact uncompressed detector bytes, and no bundled ASR/VAD. SHA-256: `1b43d53a27a4f9b257918ddcbe58d1776cb7550430587a02cea99da1338a80b0`.

Final independent re-review reported no findings after the lifecycle, recording-recovery, pending-intake, startup-test barrier and tag-bound fixes. Core lint reports 0 errors and 11 warnings.

## Limits / not checked

- ARM core APK, lint and ARM/x86 instrumentation APKs compile locally. Emulator execution was not possible here: the designated `spare` host could not resolve. CI now runs the platform smoke test, but no CI run or real phone result is claimed.
- Microphone routing, cross-app WM Keyboard attribution, device thermal behavior, latency and broad recognition accuracy still need phone testing.
- Recording-write errors and publication failures have host regressions. Real storage-full/power-loss testing was not performed. Audio still in the microphone or filesystem's volatile buffers cannot be guaranteed across power loss.
- A running native call is not interruptible mid-call; cancellation takes effect at the next boundary.
- NativeWatch cannot distinguish native abort, OS process eviction, or other abrupt termination. Two interruptions pause recognition as a recovery heuristic, not a diagnosis.
