# Keyboard dictation and voice input

Mumli is an experimental, pre-production app; no migration from earlier TinyASR packages is promised. The `small` variant needs imported ASR packs and Silero VAD; `full` bundles Arabic, en/ru/uk and VAD. Both bundle the trusted language detector directly in the APK. Detector imports are rejected.

## Mumli Voice Input

1. Import English/Arabic ASR packs and Silero VAD if using `small`.
2. Tap **Enable voice keyboard / microphone**, grant microphone permission, and enable **Mumli Voice Input** in Android's input-method settings.
3. Open an ordinary text field and choose Mumli Voice Input in the keyboard switcher. Some OEM pickers expose auxiliary voice inputs only while a keyboard is visible.
4. Select **English**, **العربية**, or **Auto**, then tap **Start**. **Stop** finishes and inserts final text; **Cancel** discards only the pending utterance.
5. Use **Backspace**, **Space** and **Enter** for small corrections. Enter follows the field's action (Search, Send, Next, Done, Previous or Go); otherwise it inserts a newline. A no-enter-action flag is respected. Recognition completion never sends the field automatically.
6. **Keyboard** returns to the previous input method or opens the picker. During dictation it first requests a final result and switches after insertion succeeds, or when there is no speech to insert. If insertion fails, Mumli stays open with the final text and a **Copy** button; Copy or Cancel resolves it before continuing.
7. **⋮ → Setup / models** opens the app. A direct Setup button also appears for missing permission/models. Copy is normally hidden; it is a recovery action for rejected insertion.

No listening starts automatically. Partial text stays in the panel, not the editor. Final text is inserted once through `InputConnection.commitText()`. Editor changes/restarts, cursor movement and leaving the IME still cancel the request; late results cannot target a replacement editor. The in-panel Keyboard button uses the finish-before-switch path instead. Rejected text must be copied or explicitly discarded with Cancel before the in-panel controls let you switch keyboards, open Setup or start another utterance. Copy clears the recovery preview only after the clipboard accepts it; a copy failure keeps the text for retry. External editor changes or hiding the IME still clear this temporary preview. Nothing is automatically placed on the clipboard.

Editing keys are disabled while preparing, listening, finishing or awaiting recovery of rejected text. Cancel remains available to discard a pending utterance or rejected result; control positions do not change between capture states. Backspace forwards Android's normal Delete key so the target editor handles its own selection and Unicode/emoji rules. It does not inspect password text or calculate a UTF-16 deletion length. Password fields block dictation, not ordinary explicit editing; unsupported `TYPE_NULL` fields leave the typing-keyboard escape available. Backspace repeat-on-hold, Undo, cursor keys and spoken editing commands are not implemented.

The IME explicitly uses Mumli's recognition service; changing Android's default provider is not required. Auto works on API 23+ through the provider's string-based switch options; API 34+ also supports framework language-detection callbacks. This is not a full typing keyboard and cannot replace Gboard/Samsung's proprietary microphone provider. Actual Delete-key handling, custom-editor actions, microphone attribution, Arabic/emoji editing and TalkBack still require device testing.

## Language selection

- A single-language request follows the keyboard's language, not filename order
  or the language selected inside the tinyasr activity.
- Exact model tags win (`ar-EG`); otherwise a base language is used (`en-US` →
  `en`, `ar-SA` → `ar`). Languages come from bounded TZF1–TZF7 metadata reads,
  not filename guesses or a stale preference cache.
- Unsupported requested languages return a language error, never unrelated text.
- On Android 14+, select English and Arabic in WM Keyboard's dictation languages
  so it requests language switching. The switch flag authorizes routing; its
  optional allowed-language list restricts choices. With no list, installed
  detector-supported languages are eligible. A normal fixed-language request
  does not load or run the detector.
- Detection-only requests run LID and report detection on API 34+, but keep the
  primary decoder. A detection allow-list by itself never authorizes switching.
- Balanced uses the thresholds below; high precision requires 90% confidence,
  quick response 60%. A zero switch budget or zero initial active window prevents
  switching. Positive budgets still allow only one switch per utterance. Support
  checks list installed on-device languages; downloads are offline imports only.

## What automatic selection means

The service starts in the caller's primary language, preserving its dialect.
It checks 1, 2, then 5 seconds of speech at confidence thresholds 85%, 75%, and
60%, respectively, and stops checking after a confident answer. Silence is
filtered using upstream's noise-floor filter. Probability is restricted to the
requested, installed languages the detector supports, **including `other`** so
uncertainty does not force a language. On Stop, an undecided recording gets one
final check on all available filtered speech (0.5–5 seconds, threshold 60%), even
if it stopped between polling intervals. Very short or still-uncertain recordings
retain the primary requested language.

If the detected language differs, the old native session is freed, the correct
pack is loaded, and the complete buffered prefix is replayed. Partial text may
change; final text is returned only after finishing. If an alternate pack cannot
load, the service restores the primary pack and replays the prefix rather than
failing a usable dictation (provided the primary pack is still available).
Buffering is capped at 30 seconds, after which an undecided recording keeps
its primary language.

This selects **one language per dictation utterance**, not per word. A recording
ends on Stop, after four seconds without audible activity, or after 60 seconds.
Another utterance can choose another language. It does not promise mixed
English/Arabic spelling in one sentence, and it does not detect Arabic dialects.
A dialect explicitly requested by the caller is retained when Arabic is chosen.
The activity's Live/File language dropdown remains independent of keyboard/IME
routing. Activity capture is foreground-only: leaving or recreating the screen
stops it, retains recorded WAVs and finalizes Live text. It never silently starts
recording again on return. See [the Android 2.5 changes](ANDROID_2_5.md).

## Performance and ownership

- One process-wide dictation worker owns the service's native model/session
  handles. The microphone thread only captures and queues audio.
- Stop drains already queued audio, including pending language checks; Cancel
  discards it. Capture is joined before declaring the queue drained, including
  a callback already in flight when Stop arrives. A 64-chunk queue (up to 6.4
  seconds) reports an audio error on overload rather than silently dropping audio.
- One ASR pack and the detector stay warm for two minutes between requests,
  including service destruction/rebinding while the app process remains alive.
  WM Keyboard calls `destroy()` after each request, so service-local caching
  would not suffice. No foreground service, notification or keep-alive is added;
  Android remains free to evict the cached process. The idle deadline starts at
  the last request's cleanup; support-only bind/unbind cycles do not extend it.
  Changing pack reloads ASR weights. File size/mtime changes invalidate the
  cached ASR model. Files changed during selection/loading are rejected instead
  of caching old weights under a new timestamp. The bundled detector is immutable
  for the life of the process. An application-level memory callback frees caches
  even when the recognition service is unbound. Idle expiry also frees them;
  merely hiding the activity does not. The idle cache retains no Service/Context
  or per-request audio objects.
- A cold detector loads while microphone capture is already running. A normal
  single-language request avoids detector work, detection windows and replay.
- Probe frame energies are computed once, not rescanned on each check.
- Cancel and terminal callbacks retire the request before accepting the next one;
  the native worker still serializes session cleanup. Canceled requests cannot
  publish a final result, including when canceled during native finish. Replay
  uses cancellable 100 ms chunks and publishes one corrected partial, not a
  burst of UI updates.
- Logs contain model-load and ASR/LID timing totals, not transcript/audio content.

Host measurements (Ryzen 5 3600, release Rust and actual JNI; three benchmark runs,
five predictions per window per run; synthetic audio, **not an accuracy benchmark**).
The range shows run-to-run variation on this shared machine:

| Operation | Measured time |
|---|---:|
| Detector cold load | 87–391 ms |
| Detect 1 s audio, median | 31–47 ms |
| Detect 2 s audio, median | 64–84 ms |
| Detect 5 s audio, median | 173–243 ms |
| ASR cold load | 210–368 ms |
| Session creation with resident ASR weights | 0.37–0.80 ms |

A separate two-clip real-speech smoke check measured ASR RTF **0.20 English**
(2.74 s audio) and **0.22 Arabic** (6.03 s audio), i.e. about 4.5–5× real time on
this host. English reached LID confidence 0.858 at 2 s speech. Arabic needed the
final check (0.782 on 1.6 s filtered speech); its first-second confidence was
only 0.593. This demonstrates why uncertain short utterances may correct at Stop,
not that general detection or transcription accuracy is guaranteed.

Public sample sources (downloaded only to ignored `build/`, not packaged):
[English](https://raw.githubusercontent.com/Uberi/speech_recognition/master/examples/english.wav),
[Arabic recitation](https://everyayah.com/data/Alafasy_128kbps/001001.mp3).

Phone timings and general English/Arabic detection accuracy still need real-device
validation. Per-request log lines (`tinyasr`) include audio duration, ASR time,
and detector time for that purpose. ASR time includes replay when switching.

## Checks

```sh
scripts/test-language-routing.sh
python3 scripts/test-recognition-service.py
scripts/test-engine.sh
scripts/test-mic-capture.sh
scripts/test-audio.sh
scripts/test-storage.sh
scripts/test-native-watch.sh
scripts/test-preferences.sh
# After ./gradlew hostTestClasspath:
scripts/test-live-drain.sh
scripts/test-voice-policy.sh
scripts/test-voice-input.sh
# After scripts/build-engine.sh; Linux, JDK headers and a C compiler:
nice -n 10 scripts/test-native-language.sh
```

Tests cover legacy/new metadata, malformed headers, exact/base routing,
replacement/renamed packs, bounded speech windows, native probability restriction
and bounds, warm caches, native thread ownership, audio replay/draining, queue
overflow, Stop-time detection, immediate restarts, canceled finish, concurrent
replacement, optional-switch failure, switch-list authorization, in-flight
capture at Stop, detection-only requests, support queries, speech callback order,
recreated-Activity native ownership, cold-share deferral, Auto restoration,
unsaved transcript retention, IME password/editor/cancellation policy,
process-cache service rebinds, idle expiry, and memory-pressure
eviction after unbinding. Native checks also reject zero model
dimensions. Android stand-ins do not replace an actual WM Keyboard test.

## Source and redistribution

- tinyasr: `bfa610543c0dbd6aade7ef7a186986462ea380e7`.
- tinylid runtime: `dc720ee2289ff0cbf5959a888294be1b928ac072`, with local
  validation rejecting zero-width/empty model dimensions.
- Detector model: the file shipped by the pinned tinyasr revision.

**Local experimental build only:** the separate tinylid repository currently
has no declared license. Clarify permission before redistributing this build;
see `NOTICE`. Release publishing is blocked and CI APK uploads are disabled
until that is resolved. Gradle requires the staged detector asset rather than
silently building an APK without it. Nothing was uploaded or published.
