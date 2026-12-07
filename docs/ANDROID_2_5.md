# Android guidance follow-up and voice input — 2.5 core

This follows the [18-item audit fixes](AUDIT_FIXES.md). It is not a claim that the app has passed Play review or physical-device testing.

## Recheck fixes

| Gap | Change |
|---|---|
| Capture outlived visible Activity | Record/Live stop in `onStop()`, without automatically restarting. Recorded audio stays recoverable; Live finalizes its transcript. `MicCapture` reports Android policy-silencing and uses privacy-sensitive recording where available. No background-recording foreground service is offered. |
| UI blocked on microphone join/WAV sync/durable markers | Capture acquisition, Stop/join and WAV finalization use a dedicated serial capture executor. Native operation markers and startup recovery run on workers; durable marker commits remain synchronous there. |
| Premature/late speech notifications | Ready remains microphone readiness; beginning is gated by observed audio activity, and end follows capture closure before final processing/results. |
| Untyped external stream extra | Typed `IntentCompat` URI extraction and malformed-extra handling at share intake. Copies are bounded to 256 MiB, cancellable at read boundaries, and use unique staging files. |
| Old SDK/tooling and edge-to-edge | compile/target 36, AGP 8.13.2, Gradle 8.13, Java 17. Views handle system-bar/cutout insets and light-surface icon contrast. minSdk remains 23. |
| Legacy results and recreation | AndroidX `ComponentActivity` and Activity Result launchers; standard configuration recreation. Save selected pack/language, permission action and an export snapshot path, not audio/large transcript bundles. Completed text comes from durable preferences and a lifecycle-bound result observer. Rotation conservatively stops capture; it does not retain a running microphone across Activities. |
| Missing discovery/options | Installed-language recognition-support response; model-download callback reports available/unavailable, never pretends to download. Detection-only requests, three switch sensitivity modes, optional allow-lists, initial window and zero switch budget are parsed. At most one language switch per utterance. |
| Narrow platform CI | Owned-emulator matrix: API 23, API 36, API 36 `google_apis_ps16k`. The last asserts `PAGE_SIZE=16384`. Smoke includes decoding/LID/storage, IME declaration and actual microphone capture stopping on Activity invisibility. Matrix is configured, not run from this workstation. |

### Lifecycle/data protections added during closeout

- Engine generations prevent a destroyed Activity's late cleanup from unloading its replacement's model. A native Live borrow blocks model replacement/unload until its session is freed. Starting new model work during the previous Live teardown returns a retryable error instead of freeing borrowed weights.
- Native Live pointers are invalidated on the owner thread before free, including microphone-join failure. Late capture callbacks cannot push into a freed session.
- Cold audio shares wait for catalogue and selected-language metadata. Deferred Live intake is one file, not a resubmission loop.
- Background cancellation covers pending file copies and native work; stale callbacks cannot unlock a newer operation or leave controls permanently busy. Cancellation cannot interrupt an already-running native call or a blocked third-party stream read until control returns.
- Auto language selection restores by its stored code rather than its display label.
- Live checks transcript-save failure. The failed text remains in process preference memory with an explicit Copy/Export warning; this cannot survive OS process death when storage cannot write. Starting another task may replace the single last result, so export first.
- SAF Save uses an independent, fsynced snapshot prepared off UI. Recreation preserves its path; a missing snapshot reports an error instead of writing unrelated text. Accepted writes run on application-lifetime I/O, not the destroyed Activity's queue; completion uses application-context feedback and does not unlock newer work. A provider/permission failure keeps the snapshot and reports failure. Process eviction still cannot guarantee completion of an in-progress export.

## Voice-only IME

`VoiceInputService` is protected by `BIND_INPUT_METHOD` and declares an auxiliary `voice` subtype. It reuses `TinyAsrRecognitionService`, not a second engine. The user manually enables/selects it and grants microphone permission through the app.

The panel offers English/Arabic/Auto, Start/Stop, Cancel, Copy for rejected inserts, previous keyboard and Setup. No automatic listening, no recording history, no password dictation, no partial insertion. It cancels on editor/selection/window changes, and guards final insertion by original connection identity, editor epoch and request validity. The panel uses existing app colors/standard controls, at least 48 dp targets, scrollability for compact/large-font windows and system insets.

See [setup, routing and limits](KEYBOARD_DICTATION.md). One utterance uses one decoder: this is not reliable English/Arabic code-switching within a sentence and not a voice-command editor.

## Local artifact and completed checks

- `build/artifacts/tinyasr-core-2.5.apk`: package `dev.tinyasr.app.core`, versionCode **10**, versionName **2.5-core**, **7,565,777 bytes**.
- SHA-256: `c651e72b7bf5a5ace27cae8558894fbb87c38d944122d340ebbe06b34015dfb9`.
- Signature verifies, including the API 23 verifier; signing certificate matches core 2.4. Install as an update, not by uninstalling/clearing data.
- ARM64 ELF only; exact uncompressed 4,438,743-byte detector; no bundled ASR/VAD. ZIP 16 KiB check and ELF LOAD alignment pass; this is static validation, not a 16 KiB runtime result.
- Ten host regression suites, layout/diff checks, 19 Rust unit tests and two doctests pass. Actual JNI checks validate all ten pinned upstream packs, including Chinese.
- ARM core, ARM/x86 Android-test APK assembly and isolated x86 emulator app assembly pass. Android Lint: **0 errors, 21 warnings**. Warnings include intentional durable commits, button-bar style/order suggestions, tooling updates and existing resources; they are not a claim of full Android compliance.
- Independent read-only re-review clean after concrete fixes. No emulator/phone execution or installation; no commits, uploads or publication.

## Verification

```sh
scripts/test-engine.sh
scripts/test-mic-capture.sh
scripts/test-language-routing.sh "$PWD"
scripts/test-audio.sh
nice -n 10 scripts/test-storage.sh
scripts/test-native-watch.sh
scripts/test-preferences.sh
python3 scripts/test-recognition-service.py
scripts/check-layout.sh
nice -n 10 env ANDROID_HOME="$HOME/Android/Sdk" ./gradlew \
  hostTestClasspath assembleSmallDebug lintSmallDebug assembleSmallDebugAndroidTest \
  --no-daemon -Dorg.gradle.workers.max=2
scripts/test-live-drain.sh
scripts/test-voice-policy.sh
```

Host stand-ins test protocol/state/ownership behavior; actual compiled Main callbacks and IME policy are exercised against the compiled app classes. They do not prove Android microphone permissions/attribution, OEM input-method switching, editor compatibility or physical latency. `spare` remained DNS-unreachable; no device installation or emulator execution was performed here. The CI platform tests must still run, followed by a phone test of enabling/switching, English/Arabic/Auto, Stop/Cancel, changing fields/selections, password blocking and returning to the previous keyboard.

Native inference sources/model formats are unchanged by this follow-up. Installed ASR/VAD files are not migrated or reset. Only core is built for delivery. Tinylid licensing remains unresolved: local experimental use only, release publication and CI uploads still blocked.
