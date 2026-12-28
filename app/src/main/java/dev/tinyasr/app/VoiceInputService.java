package dev.tinyasr.app;

import android.Manifest;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Voice-only IME frontend. The existing recognition service owns audio, ASR and LID. */
@android.annotation.SuppressLint("InlinedApi") // Only constant extra keys/values are used below API 34.
public class VoiceInputService extends InputMethodService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Dropdown language;
    private List<String> languageTags = Collections.singletonList("auto");
    private long languageEpoch;
    private boolean languagesLoading;
    private Button start, cancel, copy, backspace, space, enter, more, setup;
    private TextView status, preview;
    private boolean repeated;
    private final Runnable repeatDelete = new Runnable() {
        @Override public void run() {
            repeated = true; edit(R.id.imeBackspace);
            if (backspace.isPressed() && backspace.isEnabled()) main.postDelayed(this, 50);
        }
    };
    private SpeechRecognizer recognizer;
    private Binding active;
    private long editorEpoch;
    private boolean listening;
    private boolean sensitive, needsSetup;

    /** Ties a result to the original editor; cancellation also rejects late callbacks. */
    static final class Binding {
        final InputConnection connection;
        final long epoch;
        boolean valid = true, switchKeyboard;
        Binding(InputConnection connection, long epoch) { this.connection = connection; this.epoch = epoch; }
        boolean accepts(InputConnection current, long currentEpoch) {
            return valid && connection != null && connection == current && epoch == currentEpoch;
        }
    }

    static boolean sensitive(int type) {
        int kind = type & InputType.TYPE_MASK_CLASS, variation = type & InputType.TYPE_MASK_VARIATION;
        return kind == InputType.TYPE_NULL || kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                || kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD);
    }

    @Override public View onCreateInputView() {
        android.content.Context themed = new android.view.ContextThemeWrapper(this, R.style.AppTheme);
        View view = getLayoutInflater().cloneInContext(themed).inflate(R.layout.voice_input, new android.widget.FrameLayout(this), false);
        if (Build.VERSION.SDK_INT >= 26) {
            // Android 15+ draws the bar transparent over the keyboard, so the color only matters before it.
            if (Build.VERSION.SDK_INT < 35) getWindow().getWindow().setNavigationBarColor(getColor(R.color.surface));
            androidx.core.view.WindowCompat.getInsetsController(getWindow().getWindow(), view).setAppearanceLightNavigationBars(
                    (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES);
        }
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(view, getString(R.string.voice_ime_name));
        language = new Dropdown(view.findViewById(R.id.imeLanguageLayout), view.findViewById(R.id.imeLanguage), this::saveLanguageChoice);
        start = view.findViewById(R.id.imeStart);
        cancel = view.findViewById(R.id.imeCancel);
        copy = view.findViewById(R.id.imeCopy);
        backspace = view.findViewById(R.id.imeBackspace);
        space = view.findViewById(R.id.imeSpace);
        enter = view.findViewById(R.id.imeEnter);
        more = view.findViewById(R.id.imeMore);
        setup = view.findViewById(R.id.imeSetup);
        for (Button key : new Button[]{backspace, space, enter}) key.setOnClickListener(v -> {
            if (v == backspace && repeated) { repeated = false; return; } // the hold already deleted
            edit(v.getId());
        });
        // Holding Backspace repeats; plain taps and TalkBack activation still go through onClick.
        backspace.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) { repeated = false; main.postDelayed(repeatDelete, 400); }
            else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) main.removeCallbacks(repeatDelete);
            return false;
        });
        copy.setOnClickListener(v -> copyPreview());
        status = view.findViewById(R.id.imeStatus);
        preview = view.findViewById(R.id.imePreview);
        // Keep the newest words visible as dictation grows; older lines stay reachable by scrolling.
        preview.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        preview.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(android.text.Editable s) { preview.post(() -> preview.bringPointIntoView(preview.length())); }
        });
        languageTags = Collections.singletonList("auto");
        languagesLoading = true;
        language.setItems(Collections.singletonList(getString(R.string.voice_language_auto)));
        language.setSelection(0);
        start.setOnClickListener(v -> { if (active == null) begin(); else if (listening) finishListening(); });
        cancel.setOnClickListener(v -> { abort(); render(getString(R.string.voice_cancelled)); });
        View keyboard = view.findViewById(R.id.imeKeyboard);
        keyboard.setOnClickListener(v -> requestKeyboard());
        androidx.appcompat.widget.TooltipCompat.setTooltipText(keyboard, getString(R.string.voice_keyboard));
        androidx.appcompat.widget.TooltipCompat.setTooltipText(backspace, getString(R.string.voice_backspace));
        androidx.appcompat.widget.TooltipCompat.setTooltipText(more, getString(R.string.voice_options));
        setup.setOnClickListener(v -> openSetup());
        more.setOnClickListener(v -> {
            androidx.appcompat.widget.PopupMenu menu = new androidx.appcompat.widget.PopupMenu(v.getContext(), v);
            menu.getMenuInflater().inflate(R.menu.voice_input, menu.getMenu());
            menu.setOnMenuItemClickListener(item -> { openSetup(); return true; });
            menu.show();
        });
        // Keep keys clear of system IME buttons even when the window reports no bottom inset.
        final int bottomPadding = view.getPaddingBottom();
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            int padding = (int) (12 * getResources().getDisplayMetrics().density);
            v.setPadding(padding + bars.left, padding, padding + bars.right, Math.max(bottomPadding, padding + bars.bottom));
            return insets;
        });
        render(getString(sensitive ? R.string.voice_sensitive : R.string.voice_idle));
        return view;
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInput(EditorInfo editor, boolean restarting) {
        abort(); editorEpoch++; sensitive = editor == null || sensitive(editor.inputType);
        super.onStartInput(editor, restarting);
        render(getString(sensitive ? R.string.voice_sensitive : R.string.voice_idle));
    }

    @Override public void onStartInputView(EditorInfo editor, boolean restarting) {
        super.onStartInputView(editor, restarting);
        refreshVoiceLanguages();
        render(getString(sensitive ? R.string.voice_sensitive : R.string.voice_idle));
    }

    @Override public void onFinishInputView(boolean finishingInput) { abort(); super.onFinishInputView(finishingInput); }
    @Override public void onFinishInput() { abort(); editorEpoch++; super.onFinishInput(); }
    @Override public void onWindowHidden() { main.removeCallbacks(repeatDelete); abort(); super.onWindowHidden(); }
    @Override public void onDestroy() { languageEpoch++; abort(); super.onDestroy(); }
    @Override public void onUpdateSelection(int oldStart, int oldEnd, int newStart, int newEnd, int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, candidatesStart, candidatesEnd);
        if (active != null && (oldStart != newStart || oldEnd != newEnd)) {
            abort(); render(getString(R.string.voice_editor_changed));
        }
    }

    private boolean current(Binding request) {
        return active == request && isInputViewShown() && !sensitive && request.accepts(getCurrentInputConnection(), editorEpoch);
    }

    private void saveLanguageChoice(int position) {
        if (position >= 0 && position < languageTags.size()) {
            getSharedPreferences("tinyasr", MODE_PRIVATE).edit()
                    .putString("ime_language_tag", languageTags.get(position)).apply();
        }
    }

    private void refreshVoiceLanguages() {
        if (language == null) return;
        Dropdown target = language;
        long epoch = ++languageEpoch;
        languagesLoading = true;
        NativeWatch.io.execute(() -> {
            List<String> tags = new ArrayList<>();
            tags.add("auto");
            try {
                tags.addAll(ModelCatalog.installedLanguages(ModelStore.catalog(this)));
            } catch (RuntimeException ignored) { }
            main.post(() -> {
                if (epoch != languageEpoch || language != target) return;
                languagesLoading = false;
                List<String> labels = new ArrayList<>();
                labels.add(getString(R.string.voice_language_auto));
                for (String tag : tags.subList(1, tags.size())) {
                    Locale locale = Locale.forLanguageTag(tag.replace('_', '-'));
                    String name = locale.getDisplayName(locale);
                    labels.add(name.isEmpty() ? tag : name + " (" + tag + ")");
                }
                android.content.SharedPreferences prefs = getSharedPreferences("tinyasr", MODE_PRIVATE);
                int legacy = prefs.getInt("ime_language", 0);
                String wanted = prefs.getString("ime_language_tag",
                        legacy == 1 ? "ar" : legacy == 2 ? "auto" : "en");
                languageTags = tags;
                language.setItems(labels);
                language.setSelection(Math.max(0, tags.indexOf(wanted)));
                needsSetup = tags.size() == 1;
                render(getString(sensitive ? R.string.voice_sensitive
                        : needsSetup ? R.string.voice_models : R.string.voice_idle));
            });
        });
    }

    private void begin() {
        if (languagesLoading) return;
        if (sensitive || !isInputViewShown() || getCurrentInputConnection() == null) return;
        if (pendingText()) { render(getString(R.string.voice_pending_text)); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needsSetup = true; render(getString(R.string.voice_permission)); return;
        }
        int position = language.selectedPosition();
        if (position < 0 || position >= languageTags.size()) return;
        String choice = languageTags.get(position);
        saveLanguageChoice(position);
        preview.setText(""); needsSetup = false;
        Binding request = new Binding(getCurrentInputConnection(), editorEpoch);
        active = request;
        render(getString(R.string.voice_preparing));
        if (!"auto".equals(choice)) { listen(request, choice, false); return; }
        NativeWatch.io.execute(() -> {
            try {
            java.util.List<ModelCatalog.Pack> packs = ModelStore.catalog(this);
            String tag = ModelCatalog.autoLanguage(packs, Locale.getDefault().toLanguageTag());
            main.post(() -> {
                if (!current(request)) return;
                if (tag == null) recognitionError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE);
                else listen(request, tag, true);
            });
            } catch (RuntimeException error) {
                main.post(() -> { if (current(request)) recognitionError(SpeechRecognizer.ERROR_CLIENT); });
            }
        });
    }

    RecognitionListener listener(Binding request) {
        return new RecognitionListener() {
                public void onReadyForSpeech(Bundle p) {
                    if (!current(request)) return;
                    listening = true;
                    if (request.switchKeyboard) finishListening();
                    else render(getString(R.string.voice_listening));
                }
                public void onBeginningOfSpeech() { }
                public void onRmsChanged(float rms) { }
                public void onBufferReceived(byte[] buffer) { }
                public void onEndOfSpeech() { if (current(request)) { listening = false; render(getString(request.switchKeyboard ? R.string.voice_switch_finishing : R.string.voice_finishing)); } }
                public void onError(int error) {
                    if (current(request)) recognitionError(error);
                }
                public void onResults(Bundle result) {
                    if (!current(request)) return;
                    ArrayList<String> values = result == null ? null : result.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = values == null || values.isEmpty() ? "" : values.get(0);
                    if (text == null || text.trim().isEmpty()) { recognitionError(SpeechRecognizer.ERROR_NO_MATCH); return; }
                    InputConnection editor = request.connection;
                    abort(); // Reject further callbacks before changing the editor selection.
                    boolean inserted = false;
                    try {
                    CharSequence selected = editor.getSelectedText(0), before = editor.getTextBeforeCursor(1, 0);
                    String prefix = (selected == null || selected.length() == 0) && before != null && before.length() > 0
                            && !Character.isWhitespace(before.charAt(0)) && "([{\n".indexOf(before.charAt(0)) < 0
                            && ".,،;:!?؟)]}".indexOf(text.charAt(0)) < 0 ? " " : "";
                    inserted = editor.commitText(prefix + text, 1);
                    } catch (RuntimeException ignored) { /* Keep the final text available for explicit Copy. */ }
                    if (!inserted) preview.setText(text);
                    render(getString(inserted ? R.string.voice_inserted : R.string.voice_insert_failed));
                    if (inserted) switchIfRequested(request);
                }
                public void onPartialResults(Bundle partial) {
                    if (!current(request)) return;
                    if (partial == null) return;
                    ArrayList<String> values = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (values != null && !values.isEmpty()) preview.setText(values.get(0));
                }
                public void onEvent(int type, Bundle params) { }
        };
    }

    private void listen(Binding request, String tag, boolean auto) {
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this, new ComponentName(this, TinyAsrRecognitionService.class));
            recognizer.setRecognitionListener(listener(request));
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            if (auto) {
                intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
            }
            recognizer.startListening(intent);
        } catch (RuntimeException error) { recognitionError(SpeechRecognizer.ERROR_CLIENT); }
    }

    private void recognitionError(int error) {
        Binding request = active;
        abort();
        // Our provider reports missing packs as ERROR_CLIENT before API 31.
        needsSetup = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                || error == SpeechRecognizer.ERROR_CLIENT;
        render(getString(error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ? R.string.voice_models
                : error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? R.string.voice_permission
                : error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ? R.string.voice_no_speech
                : R.string.voice_error, error));
        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) switchIfRequested(request);
    }

    private void switchIfRequested(Binding request) {
        if (request != null && request.switchKeyboard && isInputViewShown() && !sensitive
                && request.connection == getCurrentInputConnection() && request.epoch == editorEpoch) switchKeyboard();
    }

    private boolean pendingText() { return active == null && preview != null && preview.length() > 0; }

    void copyPreview() {
        if (!pendingText() || sensitive || !isInputViewShown()) return;
        try {
            android.content.ClipData clip = android.content.ClipData.newPlainText("dictation", preview.getText());
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            if (Build.VERSION.SDK_INT >= 24) clip.getDescription().setExtras(extras);
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(clip);
            preview.setText("");
            render(getString(R.string.copied));
        } catch (RuntimeException error) { render(getString(R.string.voice_copy_failed)); }
    }

    private void openSetup() {
        if (active != null) return;
        if (pendingText()) { render(getString(R.string.voice_pending_text)); return; }
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    void requestKeyboard() {
        if (active == null) {
            if (pendingText()) render(getString(R.string.voice_pending_text));
            else switchKeyboard();
            return;
        }
        active.switchKeyboard = true;
        if (listening) finishListening();
        else render(getString(R.string.voice_switch_finishing));
    }

    private void finishListening() {
        listening = false;
        try {
            recognizer.stopListening();
            render(getString(active != null && active.switchKeyboard ? R.string.voice_switch_finishing : R.string.voice_finishing));
        } catch (RuntimeException error) { recognitionError(SpeechRecognizer.ERROR_CLIENT); }
    }

    /** Deferred switching waits for successful insertion or a no-speech outcome; overridden by the harness. */
    void switchKeyboard() {
        boolean switched = false;
        if (Build.VERSION.SDK_INT >= 28) switched = switchToPreviousInputMethod();
        else {
            android.os.IBinder token = getWindow().getWindow().getAttributes().token;
            if (token != null) switched = ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).switchToLastInputMethod(token);
        }
        if (!switched) ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showInputMethodPicker();
    }

    static boolean hasEditorAction(EditorInfo info) {
        if (info == null || (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return false;
        if (info.actionLabel != null && info.actionLabel.length() > 0) return true;
        int action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        return action >= EditorInfo.IME_ACTION_GO && action <= EditorInfo.IME_ACTION_PREVIOUS;
    }

    private InputConnection editingConnection() {
        EditorInfo info = getCurrentInputEditorInfo();
        return active == null && !pendingText() && isInputViewShown() && info != null && (info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_NULL
                ? getCurrentInputConnection() : null;
    }

    void edit(int key) {
        InputConnection editor = editingConnection();
        if (editor == null) return;
        try {
            boolean accepted;
            if (key == R.id.imeBackspace) {
                // Let the editor handle selection/Unicode deletion without reading its text (including passwords).
                sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DEL); return;
            } else if (key == R.id.imeSpace) accepted = editor.commitText(" ", 1);
            else if (key == R.id.imeEnter) {
                EditorInfo info = getCurrentInputEditorInfo();
                accepted = hasEditorAction(info) ? editor.performEditorAction(
                        info.actionLabel != null && info.actionLabel.length() > 0 ? info.actionId : info.imeOptions & EditorInfo.IME_MASK_ACTION)
                        : editor.commitText("\n", 1);
            } else return;
            if (!accepted) render(getString(R.string.voice_edit_failed));
        } catch (RuntimeException error) { render(getString(R.string.voice_edit_failed)); }
    }

    private void abort() {
        if (active != null) active.valid = false;
        active = null; listening = false; needsSetup = false;
        if (recognizer != null) {
            SpeechRecognizer old = recognizer; recognizer = null;
            old.cancel(); old.destroy();
        }
        if (preview != null) preview.setText("");
    }

    private void render(String message) {
        if (status == null) return;
        if (!android.text.TextUtils.equals(status.getText(), message)) status.setText(message);
        start.setText(active == null ? R.string.voice_start : R.string.voice_stop);
        start.setContentDescription(getString(active == null ? R.string.voice_start_description : R.string.voice_stop_description));
        start.setEnabled(!sensitive && !languagesLoading && (active == null || listening));
        boolean recoverable = !sensitive && pendingText();
        cancel.setEnabled(active != null || recoverable);
        language.setEnabled(active == null && !languagesLoading);
        copy.setVisibility(recoverable ? View.VISIBLE : View.GONE);
        copy.setEnabled(recoverable);
        more.setEnabled(active == null);
        setup.setVisibility(needsSetup ? View.VISIBLE : View.GONE);
        boolean editable = editingConnection() != null;
        backspace.setEnabled(editable); space.setEnabled(editable); enter.setEnabled(editable);
        EditorInfo info = getCurrentInputEditorInfo();
        boolean action = hasEditorAction(info);
        CharSequence label = action ? (info.actionLabel != null && info.actionLabel.length() > 0 ? info.actionLabel
                : getTextForImeAction(info.imeOptions & EditorInfo.IME_MASK_ACTION)) : getString(R.string.voice_enter);
        enter.setText(label);
        enter.setContentDescription(action ? label : getString(R.string.voice_enter_description));
    }
}
