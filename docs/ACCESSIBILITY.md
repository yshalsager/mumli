# Accessibility and TalkBack

Mumli uses Android Views and Material widgets, including Material's accessible exposed dropdowns. The same shared control/result layouts serve narrow and wide windows. These changes improve the semantics; they are not a claim that the app has passed a real TalkBack audit.

## Implemented

- Models, Transcribe and Transcript are headings, with AndroidX compatibility back to API 23. The voice keyboard has a descriptive pane title instead of a separate branding heading; modal choice sheets expose headings and pane titles.
- Audio file and Live are commands, not checkable toggle selections. Record/Live and keyboard Start/Stop have localized spoken descriptions that follow the current action. Icon-only transcript actions retain spoken names.
- File status is a stable, polite live region: copying, loading, decoding, finding speech, transcribing and terminal outcomes. Percentage-only changes do not replace that text. Percentages remain visible separately; the named progress bar exposes its native numeric range on demand.
- Interim dictation is not a live region. Text remains available to read deliberately; full transcript content is not replaced with a content description. Ready/listening, errors and completion remain available as status announcements.
- Text buttons wrap and have at least 48 dp height; icon buttons have 48 × 48 dp bounds. Setup-banner actions stack so long translated labels do not compete for horizontal space. The keyboard preview stays capped at three visible lines to keep Stop/Cancel reachable; its underlying text is not shortened.
- The baseline light-theme primary was darkened from `#2A6FDB` to `#1B5CBD`: text on the filled-card background improves from 3.71:1 to 4.92:1. Regression checks cover baseline light/dark text pairs at 4.5:1 or better. Android 12+ Activity dynamic colors need separate rendered checks.
- Repeated identical status messages do not reset text. Copying rejected dictation gives status feedback as well as the system clipboard feedback.

No dependency, custom accessibility service, forced accessibility focus, or custom screen-reader gesture was added. Existing password/editor-identity protections are unchanged.

## Automated checks

```sh
python3 -m unittest discover -s tests -p 'test_*.py'
python3 scripts/test-file-task.py
scripts/check-layout.sh
```

The platform smoke instrumentation additionally checks real heading/action semantics, a native accessible progress range, absence of repeated status changes as percentages advance, and keyboard button layout in English/Arabic at 200% font on a 320 dp window. Backspace also has a real, focused EditText test using framework Delete delivery, checking selected text, a supplementary-character emoji and Arabic text. These checks must execute on an owned emulator; compiling them is not execution or a substitute for TalkBack.

## Manual acceptance on an owned device/emulator

1. Enable TalkBack. Navigate by swipe and explore by touch, without relying on sight. Repeat with English and Arabic app UI, RTL, light/dark theme, and 200% font/larger display size.
2. Navigate by headings. Find Models, Transcribe and Transcript; operate both dropdowns and verify their selected value and popup choices. Check Back dismisses a popup/sheet and restores useful focus.
3. Import models and process a file. Hear stage changes rather than every percentage. Focus the progress bar to obtain progress. Rotate/resize during work; ensure completion/error is discoverable without a forced jump into the transcript.
4. Exercise Record and Live: start, Stop, no speech, permission rejection, interruption and failure. Confirm spoken names track the actual action. Check speaker TalkBack feedback is not mistaken for user speech; compare with headphones. Do not promise echo rejection without testing.
5. Read a long transcript, including mixed Arabic/English text. Copy, export and share it. Confirm interim text is not automatically read on every update and final text is still navigable/selectable.
6. Enable the voice keyboard. Test English/Arabic/Auto, Start, Stop/insert, Cancel, failed-insert Copy and ⋮ → Setup. Check Backspace with selections, Arabic marks, emoji families and browser/custom editors: the target editor receives a normal Delete key. Check Space, multiline Enter, field-specific actions and the no-enter-action flag; completion must never auto-send. Editing keys must stay disabled during recognition. Keyboard must finish pending dictation before switching. Failed insertion must stay open with Copy/Cancel, block in-panel actions that would lose it, and retain text if copying fails. Verify password fields block dictation without reading password content during deletion. Check long previews do not make Stop/Cancel unreachable.
7. Operate the main screen with hardware Tab/Shift+Tab/Enter and Switch Access. Check no focus traps, clipped labels or unreachable controls. Run Accessibility Scanner on real rendered screens, including device-generated dynamic palettes.

English/Arabic speech pronunciation also depends on the user's TalkBack/TTS engine and installed voices; app UI translation does not install those voices.

## Official Android sources

- [Principles for improving app accessibility (Views)](https://developer.android.com/guide/topics/ui/accessibility/views/principles-views): meaningful labels, headings, panes and standard accessible actions.
- [Make apps more accessible (Views)](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views): touch targets, text contrast and element descriptions.
- [Test your app's accessibility](https://developer.android.com/guide/topics/ui/accessibility/testing): TalkBack, Scanner and automated/manual evaluation.
- [Android 16 accessibility APIs](https://developer.android.com/about/versions/16/features#accessibility): framework semantics and improved progress reporting. This pass retains platform/AndroidX widgets rather than introducing custom events or deprecated announcement calls.

## Verification limit

Host regression/resource checks, Android builds and lint can be run locally. Real TalkBack speech, focus restoration, scaled layouts and touch exploration remain unverified while `ssh spare` is unavailable. No physical device was used.
