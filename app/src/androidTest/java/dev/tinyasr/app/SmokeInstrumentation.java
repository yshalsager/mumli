package dev.tinyasr.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.net.Uri;
import android.os.Bundle;
import java.io.*;
import java.util.Arrays;

/** Platform-only smoke test: no test framework/dependency required. Use an owned emulator. */
public final class SmokeInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        result.putString("class", getClass().getName());
        result.putString("test", "decoderAndBundledDetector");
        result.putInt("numtests", 1); result.putInt("current", 1);
        sendStatus(1, result);
        File dir = null;
        try {
            check(android.os.Build.HARDWARE.equals("ranchu") || android.os.Build.HARDWARE.equals("goldfish"),
                    "Run this test only on a fresh owned emulator");
            transcriptEvents();
            Context target = getTargetContext();
            dir = new File(target.getCacheDir(), "smoke-" + System.nanoTime());
            check(dir.mkdirs(), "test directory");
            File audio = new File(dir, "stereo.m4a");
            try (InputStream in = getContext().getAssets().open("stereo.m4a");
                 OutputStream out = new FileOutputStream(audio)) {
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) != -1) out.write(b, 0, n);
            }
            java.util.List<Integer> decodeProgress = new java.util.ArrayList<>();
            float[] decoded = Transcriber.decode(audio, new Transcriber.Cancellation(), (decoding, percent) -> {
                check(decoding && percent >= -1 && percent <= 100, "invalid codec progress");
                decodeProgress.add(percent);
            });
            check(decodeProgress.get(0) == -1 && decodeProgress.get(decodeProgress.size() - 1) == 100,
                    "codec progress did not complete");
            check(decoded.length >= 15600 && decoded.length <= 17100, "stereo duration: " + decoded.length);
            double energy = 0;
            for (float sample : decoded) energy += sample * sample;
            check(energy / decoded.length > 0.0001 && energy / decoded.length < 0.1, "PCM encoding/level");
            long lid = TinyAsr.nativeLidLoadAsset(target.getAssets());
            check(lid != 0, "APK detector load");
            try {
                java.util.List<String> langs = Arrays.asList(TinyAsr.nativeLidLanguages(lid));
                check(langs.containsAll(Arrays.asList("ar", "en", "other")), "detector classes");
                check(TinyAsr.nativeLidPredict(lid, decoded, decoded.length, "ar,en,other") != null, "detector inference");
            } finally { TinyAsr.nativeLidFree(lid); }
            final File privateDir = new File(dir, "isolated-files");
            check(privateDir.mkdirs(), "isolated model directory");
            Context isolated = new ContextWrapper(getContext()) {
                @Override public File getFilesDir() { return privateDir; }
            };
            File vad = new File(ModelStore.dir(isolated), ModelStore.VAD);
            byte[] previous = new byte[]{1,2,3,4,5,6};
            try (OutputStream out = new FileOutputStream(vad)) { out.write(previous); }
            ModelStore.installBundled(isolated);
            check(vad.length() == previous.length, "Full install replaced an existing import");
            File invalid = new File(dir, ModelStore.VAD);
            try (OutputStream out = new FileOutputStream(invalid)) { out.write(new byte[]{1,2,3,4}); }
            check(!TinyAsr.nativeValidateModel(invalid.getAbsolutePath(), true), "invalid VAD accepted");
            try {
                ModelStore.importUri(isolated, Uri.fromFile(invalid));
                throw new AssertionError("invalid import published");
            } catch (IOException expected) { }
            try (InputStream in = new FileInputStream(vad)) {
                byte[] kept = new byte[previous.length];
                check(in.read(kept) == kept.length && Arrays.equals(kept, previous), "working VAD lost");
            }
            appLanguages(target);
            voiceDeclaration(target);
            sharingProvider(target);
            runOnMainSync(() -> { try { voiceListener(target); accessibilityLayouts(target); } catch (Exception e) { throw new RuntimeException(e); } });
            lifecycleAndPendingIntake(target);
            result.putString("stream", "Android decoder/detector/storage, IME declaration, capture visibility, single Activity and pending intake passed\n");
            sendStatus(0, result);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stack", android.util.Log.getStackTraceString(error));
            result.putString("shortMsg", error.toString());
            sendStatus(-2, result);
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (dir != null) remove(dir);
        }
    }

    private void transcriptEvents() throws Exception {
        StringBuilder committed = new StringBuilder();
        java.util.List<String> partials = new java.util.ArrayList<>();
        Transcript.Sink sink = new Transcript.Sink() {
            public void commit(String text) { committed.append(text); }
            public void partial(String text) { partials.add(text); }
        };
        Transcript.dispatch(null, sink);
        Transcript.dispatch("[]", sink);
        Transcript.dispatch("""
                [null, {"type":"language","lang":"ar"}, {"type":"eou"},
                 {"type":"commit","words":[null,{}, {"text":"مرحبا"},
                     {"text":"،","join":true}, {"text":"world"}]},
                 {"type":"partial","open":[{"text":"hello"}],"tail":[{"text":"!","join":true}]},
                 {"type":"partial","tail":[{"text":"next"}]},
                 {"type":"partial"}, {"type":"commit"}]
                """, sink);
        check("مرحبا، world".contentEquals(committed), "committed words/glue changed");
        check(partials.equals(Arrays.asList("hello!", "next", "")), "partial replacement/clear changed");
        StringBuilder file = new StringBuilder("hello");
        Transcriber.appendChunk(file, """
                [null, {}, {"text":"!","join":true}, {"text":"مرحبا"}]
                """);
        Transcriber.appendChunk(file, "[{\"text\":\"،\",\"join\":true}]");
        check("hello! مرحبا،".contentEquals(file), "cross-chunk word glue changed");
        check(Transcript.join(null).isEmpty(), "missing words must stay empty");
        try {
            Transcript.dispatch("not json", sink);
            throw new AssertionError("malformed transcript was silently accepted");
        } catch (org.json.JSONException expected) { }
    }

    private void accessibilityLayouts(Context target) {
        for (String language : new String[]{"en", "ar"}) {
            android.content.res.Configuration config = new android.content.res.Configuration(target.getResources().getConfiguration());
            config.setLocale(java.util.Locale.forLanguageTag(language)); config.fontScale = 2f;
            Context themed = new android.view.ContextThemeWrapper(target.createConfigurationContext(config), R.style.AppTheme);
            android.view.View keyboard = android.view.LayoutInflater.from(themed).inflate(R.layout.voice_input, new android.widget.FrameLayout(themed), false);
            keyboard.findViewById(R.id.imeCopy).setVisibility(android.view.View.VISIBLE);
            keyboard.findViewById(R.id.imeSetup).setVisibility(android.view.View.VISIBLE);
            float density = themed.getResources().getDisplayMetrics().density;
            check(keyboard.getPaddingBottom() >= (int) (48 * density), "keyboard keys crowd system navigation controls");
            keyboard.measure(android.view.View.MeasureSpec.makeMeasureSpec((int) (320 * density), android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec((int) (500 * density), android.view.View.MeasureSpec.AT_MOST));
            keyboard.layout(0, 0, keyboard.getMeasuredWidth(), keyboard.getMeasuredHeight());
            for (int id : new int[]{R.id.imeStart, R.id.imeCancel, R.id.imeCopy, R.id.imeKeyboard, R.id.imeSetup,
                    R.id.imeSpace, R.id.imeEnter, R.id.imeBackspace, R.id.imeMore}) {
                android.widget.TextView button = keyboard.findViewById(id);
                check(button.getHeight() >= (int) (48 * density), "small keyboard touch target: " + id);
                if (button.length() == 0) {
                    check(!android.text.TextUtils.isEmpty(button.getContentDescription()), "unlabeled keyboard icon");
                } else {
                    android.text.Layout text = button.getLayout();
                    check(text != null && text.getHeight() <= button.getHeight() - button.getCompoundPaddingTop() - button.getCompoundPaddingBottom(),
                            "keyboard label clipped at 200% font: " + language + " " + id);
                    for (int line = 0; line < text.getLineCount(); line++) check(text.getEllipsisCount(line) == 0, "keyboard label ellipsized");
                }
            }
            check(keyboard.findViewById(R.id.imePreview).getAccessibilityLiveRegion() == android.view.View.ACCESSIBILITY_LIVE_REGION_NONE,
                    "partial dictation must not be a live announcement");
        }
    }

    private void accessibilityMain(Activity activity) {
        for (int id : new int[]{R.id.modelsHeading, R.id.transcribeHeading, R.id.transcriptHeading}) {
            check(androidx.core.view.ViewCompat.isAccessibilityHeading(activity.findViewById(id)), "missing heading semantics: " + id);
        }
        check(!((com.google.android.material.button.MaterialButton) activity.findViewById(R.id.live)).isCheckable(),
                "Live is a command, not a toggle selection");
        check(!((com.google.android.material.button.MaterialButton) activity.findViewById(R.id.pick)).isCheckable(),
                "Audio file is a command, not a toggle selection");
        for (int id : new int[]{R.id.rec, R.id.live, R.id.copy, R.id.saveBtn, R.id.shareBtn, R.id.prog}) {
            check(!android.text.TextUtils.isEmpty(activity.findViewById(id).getContentDescription()), "missing spoken action/progress label: " + id);
        }
    }

    private void appLanguages(Context target) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.app.LocaleConfig config = new android.app.LocaleConfig(target);
            check(config.getStatus() == android.app.LocaleConfig.STATUS_SUCCESS, "missing app-language configuration");
            android.os.LocaleList locales = config.getSupportedLocales();
            java.util.Set<String> languages = new java.util.HashSet<>();
            for (int i = 0; i < locales.size(); i++) languages.add(locales.get(i).toLanguageTag());
            check(languages.equals(new java.util.HashSet<>(Arrays.asList("en", "ar"))),
                    "system language picker advertises untranslated locales: " + languages);
        }
        android.content.res.Configuration config = new android.content.res.Configuration(target.getResources().getConfiguration());
        config.setLocale(java.util.Locale.forLanguageTag("ar"));
        Context arabic = target.createConfigurationContext(config);
        check("تسجيل".equals(arabic.getString(R.string.record)), "Arabic UI resources not packaged");
        check(arabic.getResources().getConfiguration().getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL,
                "Arabic UI does not use RTL");
    }

    private void voiceDeclaration(Context target) throws Exception {
        android.content.ComponentName name = new android.content.ComponentName(target, VoiceInputService.class);
        android.content.pm.ServiceInfo info = target.getPackageManager().getServiceInfo(name, 0);
        check(info.exported && "android.permission.BIND_INPUT_METHOD".equals(info.permission), "IME protection");
        android.view.inputmethod.InputMethodManager manager = (android.view.inputmethod.InputMethodManager)
                target.getSystemService(Context.INPUT_METHOD_SERVICE);
        boolean found = false;
        for (android.view.inputmethod.InputMethodInfo method : manager.getInputMethodList()) {
            if (!name.equals(method.getComponent())) continue;
            found = true;
            check(method.getSubtypeCount() == 1 && "voice".equals(method.getSubtypeAt(0).getMode()), "voice subtype");
        }
        check(found, "system did not discover voice IME");
    }

    private void sharingProvider(Context target) throws Exception {
        File shared = ShareFiles.newTranscript(target, "shared text");
        File snapshot = ShareFiles.newSnapshot(target, "private snapshot");
        File neighbor = new File(target.getCacheDir(), "shared-exports-other"); neighbor.mkdirs();
        File outside = new File(neighbor, "private.txt");
        try (OutputStream out = new FileOutputStream(outside)) { out.write(1); }
        try {
            Uri uri = ShareFiles.shareUri(target, shared);
            try (InputStream in = target.getContentResolver().openInputStream(uri)) {
                check(in != null && in.read() == 's', "shared file not readable");
            }
            for (File blocked : new File[]{outside, snapshot}) {
                try { ShareFiles.shareUri(target, blocked); throw new AssertionError("private path was shareable"); }
                catch (IllegalArgumentException expected) { }
            }
        } finally { shared.delete(); ShareFiles.discardSnapshot(target, snapshot); outside.delete(); neighbor.delete(); }
    }

    public static final class VoiceHarness extends VoiceInputService {
        android.view.inputmethod.InputConnection editor;
        android.view.inputmethod.EditorInfo info = new android.view.inputmethod.EditorInfo();
        int switches, deletes;
        VoiceHarness(Context context) { attachBaseContext(context); }
        @Override public boolean isInputViewShown() { return true; }
        @Override public android.view.inputmethod.InputConnection getCurrentInputConnection() { return editor; }
        @Override public android.view.inputmethod.EditorInfo getCurrentInputEditorInfo() { return info; }
        @Override void switchKeyboard() { switches++; }
        @Override public void sendDownUpKeyEvents(int key) {
            check(key == android.view.KeyEvent.KEYCODE_DEL, "wrong deletion key"); deletes++;
        }
    }

    private static void voiceField(VoiceHarness service, String name, Object value) throws Exception {
        java.lang.reflect.Field field = VoiceInputService.class.getDeclaredField(name);
        field.setAccessible(true); field.set(service, value);
    }

    private static android.speech.RecognitionListener request(VoiceHarness service) throws Exception {
        java.lang.reflect.Field field = VoiceInputService.class.getDeclaredField("editorEpoch"); field.setAccessible(true);
        VoiceInputService.Binding binding = new VoiceInputService.Binding(service.editor, field.getLong(service));
        voiceField(service, "active", binding);
        return service.listener(binding);
    }

    private void voiceListener(Context target) throws Exception {
        VoiceHarness service = new VoiceHarness(target);
        service.info.inputType = android.text.InputType.TYPE_CLASS_TEXT;
        android.widget.TextView preview = new android.widget.TextView(target);
        android.widget.Button copy = new android.widget.Button(target);
        voiceField(service,"preview",preview); voiceField(service,"copy",copy);
        voiceField(service,"status",new android.widget.TextView(target));
        for (String name : new String[]{"start", "cancel", "backspace", "space", "enter", "more", "setup"}) {
            voiceField(service, name, new android.widget.Button(target));
        }
        android.content.Context themed = new android.view.ContextThemeWrapper(target, R.style.AppTheme);
        voiceField(service,"language",new Dropdown(new com.google.android.material.textfield.TextInputLayout(themed),
                new com.google.android.material.textfield.MaterialAutoCompleteTextView(themed), p -> {}));
        int[] commits = {0}; String[] inserted = {null}; boolean[] accept = {true};
        java.lang.reflect.InvocationHandler editor = (proxy, method, args) -> {
            switch (method.getName()) {
                case "commitText": commits[0]++; inserted[0]=args[0].toString(); return accept[0];
                case "getTextBeforeCursor": return "word";
                case "getSelectedText": return "";
                default: return method.getReturnType()==boolean.class ? Boolean.TRUE : null;
            }
        };
        Class<?>[] interfaces = {android.view.inputmethod.InputConnection.class};
        service.editor = (android.view.inputmethod.InputConnection) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(),interfaces,editor);
        Bundle result = new Bundle(); result.putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION,
                new java.util.ArrayList<>(Arrays.asList("hello")));
        android.speech.RecognitionListener listener = request(service);
        listener.onPartialResults(result);
        check(commits[0]==0 && preview.getText().toString().equals("hello"),"partial inserted into editor");
        listener.onResults(result); listener.onResults(result);
        check(commits[0]==1 && " hello".equals(inserted[0]),"final was not inserted exactly once");
        listener=request(service); service.onFinishInput(); listener.onResults(result);
        check(commits[0]==1,"cancelled final inserted");
        listener=request(service);
        service.editor=(android.view.inputmethod.InputConnection)java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(),interfaces,editor);
        listener.onResults(result); check(commits[0]==1,"final inserted into replacement editor");
        service.onFinishInput(); listener=request(service);
        service.onUpdateSelection(0,0,1,1,-1,-1); listener.onResults(result);
        check(commits[0]==1,"cursor change accepted stale final");
        accept[0]=false; listener=request(service); listener.onResults(result);
        check(commits[0]==2 && preview.getText().toString().equals("hello") && copy.isEnabled(),"rejected insert lost Copy fallback");
        android.view.inputmethod.EditorInfo password = new android.view.inputmethod.EditorInfo();
        password.inputType=android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;
        service.onStartInput(password,true); request(service).onResults(result);
        check(commits[0]==2 && !copy.isEnabled(),"password field accepted speech or retained old preview");
        service.onFinishInput();
        service.onStartInput(service.info, false);
        accept[0] = true;
        listener = request(service); service.requestKeyboard(); listener.onResults(result);
        check(commits[0] == 3 && service.switches == 1, "keyboard switched without finishing exactly one insert");
        accept[0] = false;
        listener = request(service); service.requestKeyboard(); listener.onResults(result);
        check(commits[0] == 4 && service.switches == 1 && copy.getVisibility() == android.view.View.VISIBLE,
                "failed insertion switched away from recoverable text");
        service.requestKeyboard();
        check(service.switches == 1 && preview.length() > 0, "second switch discarded rejected text");
        service.edit(R.id.imeBackspace);
        check(service.deletes == 0, "editing key ignored pending recovery text");
        service.onStartInput(service.info, true);
        service.edit(R.id.imeBackspace);
        check(service.deletes == 1 && commits[0] == 4, "Backspace did not delegate to the editor");
        service.onFinishInput();
    }

    /** Uses the framework Delete implementation, not the counter-only callback harness above. */
    private static final class EditorVoiceHarness extends VoiceInputService {
        final android.view.inputmethod.InputConnection editor;
        final android.view.inputmethod.EditorInfo info;
        EditorVoiceHarness(Activity activity, android.widget.EditText field) {
            attachBaseContext(activity);
            info = new android.view.inputmethod.EditorInfo();
            editor = field.onCreateInputConnection(info);
        }
        @Override public boolean isInputViewShown() { return true; }
        @Override public android.view.inputmethod.InputConnection getCurrentInputConnection() { return editor; }
        @Override public android.view.inputmethod.EditorInfo getCurrentInputEditorInfo() { return info; }
    }

    private void voiceBackspace(Activity activity) {
        android.widget.EditText[] field = new android.widget.EditText[1];
        EditorVoiceHarness[] keyboard = new EditorVoiceHarness[1];
        android.view.View[] previousFocus = new android.view.View[1];
        runOnMainSync(() -> {
            previousFocus[0] = activity.getCurrentFocus();
            field[0] = new android.widget.EditText(activity);
            field[0].setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field[0].setShowSoftInputOnFocus(false);
            android.view.ViewGroup root = activity.findViewById(R.id.root);
            root.addView(field[0], new android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        });
        try {
            runOnMainSync(() -> {
                check(field[0].requestFocus() && field[0].hasFocus(), "real deletion editor did not focus");
                keyboard[0] = new EditorVoiceHarness(activity, field[0]);
                check(keyboard[0].editor != null, "real editor did not create an input connection");
            });
            waitForIdleSync();
            String[] inputs = {"keep selected", "A😀", "مرحبا"};
            String[] expected = {"keep ", "A", "مرحب"};
            for (int i = 0; i < inputs.length; i++) {
                final int index = i;
                runOnMainSync(() -> {
                    field[0].setText(inputs[index]);
                    if (index == 0) field[0].setSelection(5, inputs[index].length());
                    else field[0].setSelection(inputs[index].length());
                    check(field[0].hasFocus(), "deletion editor lost focus");
                    keyboard[0].edit(R.id.imeBackspace);
                });
                waitForIdleSync(); // Delete is delivered through the editor's real ViewRoot input queue.
                runOnMainSync(() -> check(expected[index].contentEquals(field[0].getText()),
                        "framework Backspace failed case " + index + ": " + field[0].getText()));
            }
        } finally {
            runOnMainSync(() -> {
                ((android.view.ViewGroup) field[0].getParent()).removeView(field[0]);
                if (previousFocus[0] != null) previousFocus[0].requestFocus();
            });
            waitForIdleSync();
        }
    }

    /** Places a different component above MainActivity to exercise external task reuse. */
    public static final class CoverActivity extends Activity {
        @Override public void onCreate(Bundle state) {
            super.onCreate(state);
            android.widget.TextView text = new android.widget.TextView(this);
            text.setText("Test cover"); setContentView(text);
        }
    }

    private void lifecycleAndPendingIntake(Context target) throws Exception {
        File models = ModelStore.dir(target);
        File pack = new File(models, "smoke-" + System.nanoTime() + ".tzf");
        File vad = new File(models, ModelStore.VAD);
        File latePack = new File(models, "late-" + System.nanoTime() + ".tzf");
        boolean createdVad = !vad.exists();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(new FileOutputStream(pack))) {
            out.writeBytes("TZF7"); out.writeInt(Integer.reverseBytes(1));
            out.writeShort(Short.reverseBytes((short) 7)); out.writeBytes("n_langs");
            out.writeInt(Integer.reverseBytes(2)); out.writeInt(Integer.reverseBytes(2));
            out.writeShort(Short.reverseBytes((short) 6)); out.writeBytes("lang.0");
            out.writeShort(Short.reverseBytes((short) 2)); out.writeBytes("en");
            out.writeShort(Short.reverseBytes((short) 6)); out.writeBytes("lang.1");
            out.writeShort(Short.reverseBytes((short) 2)); out.writeBytes("ar");
        }
        if (createdVad) try (OutputStream out = new FileOutputStream(vad)) { out.write(1); }
        java.util.concurrent.atomic.AtomicReference<Activity> latest = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Bundle> savedState = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean holdNewIo = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Runnable> fileStopped = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch releaseNewIo = new java.util.concurrent.CountDownLatch(1);
        Prefs testPrefs = new Prefs(target);
        String oldText = testPrefs.lastText(), oldMeta = testPrefs.lastMeta();
        java.util.concurrent.atomic.AtomicInteger creations = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger resumes = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch paused = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch returned = new java.util.concurrent.CountDownLatch(1);
        android.app.Application application = (android.app.Application) target.getApplicationContext();
        android.app.Application.ActivityLifecycleCallbacks callbacks = new android.app.Application.ActivityLifecycleCallbacks() {
            public void onActivityCreated(Activity a, Bundle b) {
                if (a instanceof MainActivity) {
                    creations.incrementAndGet(); latest.set(a);
                    if (holdNewIo.get()) try {
                        java.lang.reflect.Field field=MainActivity.class.getDeclaredField("io");field.setAccessible(true);
                        ((java.util.concurrent.ExecutorService)field.get(a)).execute(()->{
                            try { releaseNewIo.await(); } catch(InterruptedException error){Thread.currentThread().interrupt();}
                        });
                    } catch(ReflectiveOperationException error){throw new RuntimeException(error);}
                }
            }
            public void onActivityResumed(Activity a) {
                if (a instanceof MainActivity && resumes.incrementAndGet() > 1) returned.countDown();
            }
            public void onActivityPaused(Activity a) { if (a instanceof MainActivity) paused.countDown(); }
            public void onActivityStarted(Activity a) {}
            public void onActivityStopped(Activity a) {
                if (a instanceof MainActivity && a.isChangingConfigurations()) {
                    Runnable action = fileStopped.getAndSet(null); if (action != null) action.run();
                }
            }
            public void onActivitySaveInstanceState(Activity a, Bundle b) { if(a instanceof MainActivity)savedState.set(new Bundle(b)); }
            public void onActivityDestroyed(Activity a) {}
        };
        application.registerActivityLifecycleCallbacks(callbacks);
        Activity main = null;
        File captured = null;
        try {
            // Emulator-only permission grant; never alter a physical device or an unrelated package.
            try (android.os.ParcelFileDescriptor command = getUiAutomation().executeShellCommand(
                    "pm grant " + target.getPackageName() + " android.permission.RECORD_AUDIO");
                 InputStream output = new android.os.ParcelFileDescriptor.AutoCloseInputStream(command)) {
                byte[] bytes = new byte[1024]; while (output.read(bytes) != -1) { }
            }
            main = startActivitySync(new android.content.Intent(target, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            final Activity activity = main;
            modelReady(activity);
            runOnMainSync(() -> accessibilityMain(activity));
            voiceBackspace(activity);
            runOnMainSync(()->{
                try {
                    java.lang.reflect.Method busy=MainActivity.class.getDeclaredMethod("setBusy",boolean.class,String.class);busy.setAccessible(true);
                    busy.invoke(activity,true,"held Activity-owned work");
                    testPrefs.modelsChanged();
                    check(!activity.findViewById(R.id.importBtn).isEnabled() && activity.findViewById(R.id.prog).getVisibility()==android.view.View.VISIBLE,
                            "model notification unlocked unrelated Activity work");
                    busy.invoke(activity,false,null);
                } catch(ReflectiveOperationException error){throw new RuntimeException(error);}
            });
            modelReady(activity);
            long deadline;
            runOnMainSync(() -> {
                try {
                    java.lang.reflect.Field pending = MainActivity.class.getDeclaredField("sharePending"); pending.setAccessible(true);
                    pending.set(activity, true); // A held input copy survives Live's result callback.
                    java.lang.reflect.Method result = MainActivity.class.getDeclaredMethod("onResult", String.class, String.class);
                    result.setAccessible(true); result.invoke(activity, "test transcript", "Live");
                    for (int id : new int[]{R.id.pick, R.id.rec, R.id.live, R.id.importBtn}) {
                        check(!activity.findViewById(id).isEnabled(), "pending intake unlocked an operation");
                    }
                    check(activity.findViewById(R.id.prog).getVisibility() == android.view.View.VISIBLE, "pending copy lost progress");
                    pending.set(activity, false);
                    result.invoke(activity, "test transcript", "Live");
                    check(activity.findViewById(R.id.rec).isEnabled(), "completed intake kept controls locked");
                } catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
            });
            savePickerState(target, activity);
            testPrefs.setNotificationsAsked(); // the permission dialog would cover the screen
            runOnMainSync(() -> activity.findViewById(R.id.rec).performClick());
            deadline = android.os.SystemClock.elapsedRealtime() + 5000;
            while (!RecordingService.isRecording() && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(20);
            check(RecordingService.isRecording(), "microphone did not start");
            java.lang.reflect.Field recorder = RecordingService.class.getDeclaredField("recorder"); recorder.setAccessible(true);
            java.lang.reflect.Field recordingFile = OpusRecorder.class.getDeclaredField("file"); recordingFile.setAccessible(true);
            captured = (File) recordingFile.get(recorder.get(null));
            long headers = captured.length();
            deadline = android.os.SystemClock.elapsedRealtime() + 5000;
            while (captured.length() <= headers && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(20);
            check(captured.length() > headers, "microphone delivered no audio");
            runOnMainSync(() -> activity.startActivity(new android.content.Intent()
                    .setClassName(getContext().getPackageName(), CoverActivity.class.getName())));
            check(paused.await(10, java.util.concurrent.TimeUnit.SECONDS), "cover did not pause MainActivity");
            getUiAutomation().waitForIdle(100, 10000);
            java.lang.reflect.Field visible = MainActivity.class.getDeclaredField("visible"); visible.setAccessible(true);
            deadline = android.os.SystemClock.elapsedRealtime() + 10000;
            while ((boolean) visible.get(activity) && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(20);
            check(!(boolean) visible.get(activity), "MainActivity never stopped");
            runOnMainSync(() -> {});
            captureBarrier(activity);
            check(RecordingService.isRecording(), "recording stopped when the screen was hidden");
            runOnMainSync(() -> RecordingService.stop(target, false, null));
            deadline = android.os.SystemClock.elapsedRealtime() + 10000;
            while (RecordingService.active && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(20);
            check(!RecordingService.active, "recording did not stop");
            java.util.concurrent.CountDownLatch modelDone=new java.util.concurrent.CountDownLatch(1);
            ModelStore.submit(target,()->{
                try(InputStream in=new FileInputStream(pack)){ModelStore.copyBounded(in,latePack);}
                catch(IOException error){throw new RuntimeException(error);}
                finally{modelDone.countDown();}
            });
            check(modelDone.await(10,java.util.concurrent.TimeUnit.SECONDS),"background model change did not finish");
            target.startActivity(new android.content.Intent(target, MainActivity.class)
                    .setAction("dev.tinyasr.TEST_EXTERNAL_OPEN")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            check(returned.await(10, java.util.concurrent.TimeUnit.SECONDS), "external launch did not return to MainActivity");
            waitForIdleSync();
            modelReady(activity);
            runOnMainSync(()->{
                try {
                    java.lang.reflect.Field files=MainActivity.class.getDeclaredField("packFiles");files.setAccessible(true);
                    check(((java.util.List<?>)files.get(activity)).contains(latePack),"reattached observer missed a completed model change");
                } catch(ReflectiveOperationException error){throw new RuntimeException(error);}
            });
            check(creations.get() == 1, "external launch created a second native owner Activity");
            check(!RecordingService.isRecording(), "returning restarted capture automatically");
            check(testPrefs.saveResult("retained transcript", "File"), "persist recreation fixture");
            waitForIdleSync();
            runOnMainSync(activity::recreate);
            deadline = android.os.SystemClock.elapsedRealtime() + 10000;
            while (latest.get() == activity && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(20);
            check(latest.get() != activity, "Activity was not recreated");
            main = latest.get();
            final Activity replacement = main;
            modelReady(replacement);
            runOnMainSync(() -> ((MainActivity) replacement).languageDropdown().pick(2));
            waitForIdleSync();
            runOnMainSync(() -> {
                try {
                    java.lang.reflect.Method refresh=MainActivity.class.getDeclaredMethod("refreshModels");refresh.setAccessible(true);refresh.invoke(replacement);
                } catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
            });
            modelReady(replacement);
            runOnMainSync(() -> check("ar".equals(((MainActivity) replacement).languageDropdown().selectedItem()),
                    "catalogue refresh reused stale restored language"));
            holdNewIo.set(true);
            runOnMainSync(replacement::recreate);
            main = replacementAfter(replacement, latest);
            final Activity unready = main;
            runOnMainSync(unready::recreate);
            main = replacementAfter(unready, latest);
            check(pack.getAbsolutePath().equals(savedState.get().getString("selected_pack"))
                    && "ar".equals(savedState.get().getString("selected_language")),"unready recreation lost pending pack/language restore");
            holdNewIo.set(false); releaseNewIo.countDown();
            modelReady(main);
            final Activity finalActivity = main;
            runOnMainSync(() -> check("ar".equals(((MainActivity) finalActivity).languageDropdown().selectedItem()),
                    "repeated recreation changed requested language"));
            runOnMainSync(() -> check(((android.widget.TextView) finalActivity.findViewById(R.id.out)).getText()
                    .toString().equals("retained transcript"), "recreation lost the durable result"));
            main = fileRecreation(main, latest, fileStopped);
            main = fileDrainRecreation(main, latest);
            main = fileTerminalRecreation(main, latest, fileStopped, false);
            main = fileTerminalRecreation(main, latest, fileStopped, true);
            main = liveDrainRecreation(main, latest);
            main = emptyLiveRecreation(main, latest);
        } finally {
            holdNewIo.set(false); releaseNewIo.countDown();
            if (main != null) { final Activity activity = main; runOnMainSync(activity::finish); waitForIdleSync(); }
            application.unregisterActivityLifecycleCallbacks(callbacks);
            testPrefs.saveResult(oldText, oldMeta);
            if (captured != null) captured.delete();
            pack.delete(); latePack.delete(); if (createdVad) vad.delete();
        }
    }

    private Activity fileRecreation(Activity previous, java.util.concurrent.atomic.AtomicReference<Activity> latest,
            java.util.concurrent.atomic.AtomicReference<Runnable> stopped) throws Exception {
        File fixture = File.createTempFile("retained-file-", ".wav", previous.getCacheDir());
        java.util.concurrent.atomic.AtomicReference<FileTask> task = new java.util.concurrent.atomic.AtomicReference<>();
        runOnMainSync(() -> {
            FileTask file = ((MainActivity) previous).fileTask();
            task.set(file);
            file.job = new Transcriber.Cancellation(); file.finished = false; file.source = fixture;
            file.stage = FileTask.Stage.RECOGNIZING; file.percent = 37; file.changed.run();
            android.widget.ProgressBar bar = previous.findViewById(R.id.prog);
            check(!bar.isIndeterminate() && bar.getProgress() == 37, "file progress not rendered");
            stopped.set(() -> { check(file.changed == null, "progress listener survived stop"); file.percent = 52; });
        });
        Transcriber.Cancellation token = task.get().job;
        runOnMainSync(previous::recreate);
        Activity replacement = replacementAfter(previous, latest);
        try {
            runOnMainSync(() -> {
                FileTask file = ((MainActivity) replacement).fileTask();
                check(file == task.get() && file.job == token && !token.cancelled && file.busy(),
                        "recreation replaced or cancelled the file job");
                android.widget.ProgressBar bar = replacement.findViewById(R.id.prog);
                check(bar.getVisibility() == android.view.View.VISIBLE && !bar.isIndeterminate() && bar.getProgress() == 52,
                        "recreation restored stale hierarchy progress");
                check(!replacement.findViewById(R.id.importBtn).isEnabled() && !replacement.findViewById(R.id.pick).isEnabled(),
                        "recreated screen unlocked conflicting work");
                android.widget.TextView status = replacement.findViewById(R.id.status);
                String spoken = status.getText().toString();
                java.util.concurrent.atomic.AtomicInteger statusChanges = new java.util.concurrent.atomic.AtomicInteger();
                android.text.TextWatcher watcher = new android.text.TextWatcher() {
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    public void onTextChanged(CharSequence s, int start, int before, int count) { statusChanges.incrementAndGet(); }
                    public void afterTextChanged(android.text.Editable s) {}
                };
                status.addTextChangedListener(watcher);
                file.percent = 64; file.changed.run();
                status.removeTextChangedListener(watcher);
                check(bar.getProgress() == 64, "replacement did not receive subsequent progress");
                check(statusChanges.get() == 0 && spoken.contentEquals(status.getText()), "percentage repeated the TalkBack status");
                android.widget.TextView percentage = replacement.findViewById(R.id.filePercent);
                check(percentage.getVisibility() == android.view.View.VISIBLE && percentage.getText().toString().equals(replacement.getString(R.string.file_progress, 64)),
                        "visual percentage lost");
                check(percentage.getImportantForAccessibility() == android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                        "percentage duplicates the accessible progress bar");
                android.view.accessibility.AccessibilityNodeInfo node = bar.createAccessibilityNodeInfo();
                // The platform ProgressBar exposes a range to TalkBack only from API 24.
                if (android.os.Build.VERSION.SDK_INT >= 24) check(node.getRangeInfo() != null && node.getRangeInfo().getCurrent() == 64, "progress range not exposed to TalkBack");
                file.stage = FileTask.Stage.DONE; file.percent = 100; file.finished = true;
                file.result = new Transcriber.Result("file completed after resize", "en", 1, 2); file.meta = "File";
                file.changed.run();
                check(((android.widget.TextView) replacement.findViewById(R.id.out)).getText().toString()
                        .equals("file completed after resize"), "completion stayed bound to destroyed screen");
                check(bar.getVisibility() == android.view.View.GONE, "finished file retained busy progress");
            });
            return replacement;
        } finally { fixture.delete(); }
    }

    private Activity fileDrainRecreation(Activity previous, java.util.concurrent.atomic.AtomicReference<Activity> latest) throws Exception {
        File fixture = File.createTempFile("pending-drain-", ".wav", previous.getCacheDir());
        java.util.concurrent.atomic.AtomicReference<FileTask> task = new java.util.concurrent.atomic.AtomicReference<>();
        runOnMainSync(() -> {
            FileTask file = ((MainActivity) previous).fileTask();
            task.set(file);
            file.job = new Transcriber.Cancellation(); file.finished = false; file.result = null; file.error = null;
            file.source = file.pending = fixture; file.drainingLive = true;
            file.stage = FileTask.Stage.WAITING; file.percent = -1; file.changed.run();
        });
        runOnMainSync(previous::recreate);
        Activity replacement = replacementAfter(previous, latest);
        try {
            runOnMainSync(() -> {
                FileTask file = ((MainActivity) replacement).fileTask();
                check(file == task.get() && file.drainingLive && file.pending == fixture && !file.job.cancelled,
                        "recreation lost pending Live drain");
                check(file.stage == FileTask.Stage.WAITING && fixture.exists(), "file ran before capture drained");
                // The native execution check is in the host suite; release this controlled UI fixture without loading its fake model.
                file.pending = null; file.drainingLive = false; file.stage = FileTask.Stage.RECOGNIZING;
                file.percent = 40; file.emit();
                check(((android.widget.ProgressBar) replacement.findViewById(R.id.prog)).getProgress() == 40,
                        "replacement remained blocked after Live drain");
                file.finished = true; file.stage = FileTask.Stage.DONE;
                file.result = new Transcriber.Result("after drain", "en", 1, 2); file.meta = "File"; file.emit();
            });
            modelReady(replacement); return replacement;
        } finally { fixture.delete(); }
    }

    private Activity fileTerminalRecreation(Activity previous, java.util.concurrent.atomic.AtomicReference<Activity> latest,
            java.util.concurrent.atomic.AtomicReference<Runnable> stopped, boolean failure) throws Exception {
        check(new Prefs(previous).saveResult("older saved transcript", "Old"), "terminal fixture prefs");
        waitForIdleSync();
        File fixture = File.createTempFile("terminal-file-", ".wav", previous.getCacheDir());
        java.util.concurrent.atomic.AtomicReference<FileTask> task = new java.util.concurrent.atomic.AtomicReference<>();
        runOnMainSync(() -> {
            FileTask file = ((MainActivity) previous).fileTask();
            task.set(file);
            file.job = new Transcriber.Cancellation(); file.finished = false; file.source = fixture; file.pending = null;
            file.stage = FileTask.Stage.RECOGNIZING; file.percent = 37; file.result = null; file.error = null; file.emit();
            stopped.set(() -> {
                check(file.changed == null, "old screen still owns file listener");
                file.finished = true; file.stage = FileTask.Stage.DONE;
                file.result = failure ? null : new Transcriber.Result("", "en", 1, 2);
                file.meta = "File"; file.error = failure ? "terminal fixture failed" : null;
            });
        });
        runOnMainSync(previous::recreate);
        Activity replacement = replacementAfter(previous, latest);
        try {
            modelReady(replacement);
            assertFileTerminal(replacement, failure);
            runOnMainSync(replacement::recreate);
            replacement = replacementAfter(replacement, latest);
            modelReady(replacement); assertFileTerminal(replacement, failure);
            return replacement;
        } finally { stopped.set(null); fixture.delete(); }
    }

    private Activity liveDrainRecreation(Activity previous, java.util.concurrent.atomic.AtomicReference<Activity> latest) throws Exception {
        Prefs prefs = new Prefs(previous);
        check(prefs.saveResult("before Live finished", "Old"), "Live fixture prefs"); waitForIdleSync();
        java.util.concurrent.atomic.AtomicReference<FileTask> task = new java.util.concurrent.atomic.AtomicReference<>();
        runOnMainSync(() -> {
            FileTask file = ((MainActivity) previous).fileTask();
            if (file.finished) file.consume(); task.set(file);
            file.drainingLive = true; file.emit();
        });
        runOnMainSync(previous::recreate);
        Activity replacement = replacementAfter(previous, latest);
        java.util.concurrent.CountDownLatch delivered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Throwable> failed = new java.util.concurrent.atomic.AtomicReference<>();
        NativeWatch.io.execute(() -> {
            try {
                check(prefs.saveResult("final words produced after resize", "Live"), "save final Live result");
                // Match stopLive ordering: preference callbacks precede release of the native drain gate.
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    try {
                        task.get().drainingLive = false;
                        task.get().liveResult("final words produced after resize", null);
                    } catch (Throwable error) { failed.set(error); }
                    finally { delivered.countDown(); }
                });
            } catch (Throwable error) { failed.set(error); delivered.countDown(); }
        });
        check(delivered.await(10, java.util.concurrent.TimeUnit.SECONDS), "Live drain delivery timed out");
        if (failed.get() != null) throw new AssertionError("Live drain delivery failed", failed.get());
        modelReady(replacement);
        runOnMainSync(() -> check(((android.widget.TextView) replacement.findViewById(R.id.out)).getText().toString()
                .equals("final words produced after resize"), "replacement missed final Live words"));
        return replacement;
    }

    private Activity emptyLiveRecreation(Activity previous, java.util.concurrent.atomic.AtomicReference<Activity> latest) throws Exception {
        check(new Prefs(previous).saveResult("older saved transcript", "Old"), "empty Live fixture prefs");
        waitForIdleSync();
        runOnMainSync(() -> ((MainActivity) previous).fileTask().liveResult("", null));
        assertFileTerminal(previous, false);
        Activity current = previous;
        for (int i = 0; i < 2; i++) {
            runOnMainSync(current::recreate);
            current = replacementAfter(current, latest);
            modelReady(current); assertFileTerminal(current, false);
        }
        return current;
    }

    private void assertFileTerminal(Activity activity, boolean failure) {
        runOnMainSync(() -> {
            String status = ((android.widget.TextView) activity.findViewById(R.id.status)).getText().toString();
            check(failure ? status.contains("terminal fixture failed") : status.equals(activity.getString(R.string.status_nothing)),
                    "retained file outcome overwritten by preferences/catalogue: " + status);
            if (!failure) check(((android.widget.TextView) activity.findViewById(R.id.out)).getText().toString()
                    .equals(activity.getString(R.string.empty_state)), "empty completion restored older transcript");
        });
    }

    private void savePickerState(Context target, Activity activity) throws Exception {
        java.lang.reflect.Field path=MainActivity.class.getDeclaredField("pendingSave");path.setAccessible(true);
        java.lang.reflect.Field disposable=MainActivity.class.getDeclaredField("pendingSaveDisposable");disposable.setAccessible(true);
        java.lang.reflect.Method busy=MainActivity.class.getDeclaredMethod("setBusy",boolean.class,String.class);busy.setAccessible(true);
        java.lang.reflect.Method result=MainActivity.class.getDeclaredMethod("handleDocumentResult",int.class,int.class,android.content.Intent.class);result.setAccessible(true);
        for(boolean heldWork:new boolean[]{false,true}) {
            File snapshot=ShareFiles.newSnapshot(target,"picker fixture"), destination=File.createTempFile("picker-result-",".txt",target.getCacheDir());
            try {
                runOnMainSync(()->{
                    try {
                        path.set(activity,snapshot.getAbsolutePath());disposable.setBoolean(activity,false);
                        busy.invoke(activity,heldWork,null);
                        check(!activity.findViewById(R.id.saveBtn).isEnabled(),"pending picker allowed duplicate Save");
                        result.invoke(activity,1004,Activity.RESULT_CANCELED,null);
                        check(activity.findViewById(R.id.saveBtn).isEnabled()!=heldWork,"picker cancel left Save locked or unlocked other work");
                        path.set(activity,snapshot.getAbsolutePath());busy.invoke(activity,heldWork,null);
                        result.invoke(activity,1004,Activity.RESULT_OK,new android.content.Intent().setData(Uri.fromFile(destination)));
                        check(activity.findViewById(R.id.saveBtn).isEnabled()!=heldWork,"picker success left Save locked or unlocked other work");
                        if(heldWork)check(!activity.findViewById(R.id.importBtn).isEnabled(),"picker result unlocked unrelated operation");
                        busy.invoke(activity,false,null);
                    } catch(ReflectiveOperationException error){throw new RuntimeException(error);}
                });
                long deadline=android.os.SystemClock.elapsedRealtime()+5000;
                while(snapshot.exists()&&android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(20);
                check(!snapshot.exists()&&destination.length()>0,"accepted picker export did not finish");
            } finally { ShareFiles.discardSnapshot(target,snapshot);destination.delete(); }
        }
    }

    private Activity replacementAfter(Activity previous, java.util.concurrent.atomic.AtomicReference<Activity> latest) throws Exception {
        long deadline=android.os.SystemClock.elapsedRealtime()+10000;
        while(latest.get()==previous && android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(20);
        check(latest.get()!=previous,"Activity was not recreated");
        waitForIdleSync(); return latest.get();
    }

    private void modelReady(Activity activity) throws Exception {
        long deadline=android.os.SystemClock.elapsedRealtime()+10000;
        java.util.concurrent.atomic.AtomicBoolean ready=new java.util.concurrent.atomic.AtomicBoolean();
        do {
            waitForIdleSync();
            runOnMainSync(()->ready.set(activity.findViewById(R.id.rec).isEnabled()));
            if(!ready.get())Thread.sleep(20);
        } while(!ready.get()&&android.os.SystemClock.elapsedRealtime()<deadline);
        check(ready.get(),"asynchronous catalogue/languages did not become ready");
    }

    private void captureBarrier(Activity activity) throws Exception {
        java.lang.reflect.Field capture = MainActivity.class.getDeclaredField("capture"); capture.setAccessible(true);
        ((java.util.concurrent.ExecutorService) capture.get(activity)).submit(() -> {}).get(10, java.util.concurrent.TimeUnit.SECONDS);
        waitForIdleSync();
    }

    private static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        file.delete();
    }
}
