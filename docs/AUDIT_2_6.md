# Second whole-repository audit fixes — local core 2.6

All nine findings from the follow-up audit are addressed. Existing ASR/VAD files are not migrated, replaced or reset by this update.

| # | Finding | Fix / regression |
|---|---|---|
| 1 | Slow export blocked voice preparation | Dedicated application-lifetime export executor. Metadata/support queries stay on their own worker; fixed-language IME requests skip the metadata hop. Host regression holds export I/O and proves metadata remains runnable. |
| 2 | Model imports lost their UI owner on recreation | Imports, removal and Full defaults use one process-owned model-mutation queue. A pending counter gates controls; lifecycle-bound model-change observers refresh the current catalogue. Activity-owned work has a separate requested-busy flag so notifications cannot unlock it. Tests serialize a real import/removal and verify result/model observers. |
| 3 | Restored language overrode new choices | Saved-state overrides are consumed once; spinner changes update the saved choice. Catalogue readiness gates new work. Platform regression recreates Main, changes en to ar and refreshes the catalogue. |
| 4 | Downloader damaged the old output on failure | TZF1–7 checked before publication; unique staging file, flush/fsync and atomic replacement. Old destination and compressed download survive format/write/rename failures. Four stdlib Python tests cover this and signing without importing Pyrogram or touching account sessions. |
| 5 | IME final listener untested | The production listener is now directly exercised by platform instrumentation with a fake editor: no partial insertion, one final only, cancel, editor/cursor changes, rejected-insert Copy fallback and password blocking. Existing host binding policy tests remain. Platform execution is still pending. |
| 6 | Disposable exports accumulated | New share files live only in `cache/shared-exports`, with a 24-hour best-effort lifetime and cleanup on new sharing; Android may reclaim cache earlier. Save snapshots live privately in `files/export-snapshots`, are removed after success or cancellation of a fresh save, and stay retryable on failure. **Pending text exports** offers retry/confirmed deletion. Cancelling a retry preserves its failed snapshot. Active exports are excluded from the retry list. Legacy permanent exports are not deleted. |
| 7 | Rejected recognition options removed cache expiry | Idle callback removed only after options validation. A service regression checks that rejected options preserve the already-scheduled warm-cache deadline. |
| 8 | Duplicated custom provider and weak containment | Handwritten provider removed. Already-installed AndroidX FileProvider serves only the new share-cache directory; read-only URI grants remain. Platform tests read an intended share and reject neighboring/private snapshot files. Old share links may need re-sharing after update; these are not durable document URLs. |
| 9 | Signing passwords appeared in process arguments | `apksigner` uses environment-based password sources with required-variable checks. Fake-tool regression proves sentinel secrets are absent from argument lists. No real signing credential is read by this test. |

## Data and execution limits

- Microphone/native ownership and model formats are unchanged. Activity recording still stops when hidden/recreated, retaining audio/final text; the IME still starts only on an explicit tap.
- Accepted model changes and exports survive **Activity** destruction, not arbitrary OS process death. Model imports still publish atomically. Failed/unfinished save snapshots remain private and visible under Pending text exports after relaunch.
- Third-party document providers can block an export thread; they no longer block voice preparation or model work. There is no background-service/process-keepalive guarantee.
- Only temporary files owned by the new exporter are cleaned. Existing models, saved recordings, user-chosen destination documents and legacy permanent exports are not swept.
- The listener harness tests production callback logic, not the complete system keyboard selection/focus/permission flow. That still requires an owned emulator/phone.
- Tinylid redistribution licensing is still unresolved. Release publishing and CI uploads remain blocked. No installation, publishing, data reset or commits were performed.

## Local artifact and results

- `build/artifacts/tinyasr-core-2.6.apk`: `dev.tinyasr.app.core`, versionCode **11**, versionName **2.6-core**, **7,570,647 bytes**.
- SHA-256: `beccc49ee98df5bf31d7c9ef78c7c813b775dacc6b8c5bddf83146319589ab7d`.
- Signature verifies and matches core 2.5. ARM64 only; exact uncompressed detector and no bundled ASR/VAD. ZIP/ELF 16 KiB static alignment checks pass.
- All ten host suites plus four Python tests pass. Actual JNI checks validate all ten upstream packs; 19 Rust unit tests and two doctests pass.
- ARM core, ARM/x86 Android-test APK and isolated x86 app assembly pass. Lint: **0 errors, 21 warnings**. Platform tests are compiled, not executed.
- Independent read-only re-review clean after follow-up fixes for pending-language restoration, mutation notification coverage and Save picker control refresh. Additional regressions cover cancelling retries without deleting failed text and keeping unrelated Activity work busy.

## Checks

```sh
python3 -m unittest discover -s tests -p 'test_*.py'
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

The owned-emulator CI matrix remains API 23/36, including a 16 KiB image. `spare` remained DNS-unreachable in this session; do not treat compiled platform regressions as executed platform tests.
