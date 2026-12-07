package dev.tinyasr.app;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.res.Configuration;
import android.content.ContextParams;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Keyboard dictation: one native owner thread, one warm ASR pack, optional utterance language ID. */
@android.annotation.SuppressLint("InlinedApi") // New option/error constants are protocol values, safe on older clients.
public class TinyAsrRecognitionService extends RecognitionService {
    private static final String TAG = "tinyasr";
    private static final long MAX_MS = 60_000;
    private static final long SILENCE_MS = 4_000;
    private static final long KEEP_WARM_MS = 120_000;
    // WM Keyboard destroys its SpeechRecognizer after each request. Keep weights and
    // their owner thread across service rebinds, without retaining any Service/Context.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final AtomicInteger pending = new AtomicInteger();
    private static boolean memoryCallbacksRegistered;
    private volatile Session active;
    private boolean destroyed;

    // Accessed only by worker, including frees and model switches.
    private static long models;
    private static File loadedFile;
    private static long loadedSize, loadedStamp, vadSize, vadStamp;
    private static long lid;
    private static String[] lidLanguages;
    private static final Runnable idleRelease = () -> worker.execute(() -> {
        if (pending.get() == 0) releaseModels();
    });

    @Override
    public void onCreate() {
        super.onCreate();
        registerMemoryCallbacks(getApplicationContext());
    }

    private static void registerMemoryCallbacks(Context application) {
        if (memoryCallbacksRegistered) return;
        application.registerComponentCallbacks(new ComponentCallbacks2() {
            public void onConfigurationChanged(Configuration configuration) {}
            public void onLowMemory() { worker.execute(TinyAsrRecognitionService::releaseModels); }
            public void onTrimMemory(int level) {
                if (level != TRIM_MEMORY_UI_HIDDEN && level >= TRIM_MEMORY_RUNNING_LOW) {
                    worker.execute(TinyAsrRecognitionService::releaseModels);
                }
            }
        });
        memoryCallbacksRegistered = true;
    }

    private static void scheduleIdleRelease() {
        main.post(() -> {
            if (pending.get() == 0) {
                main.removeCallbacks(idleRelease);
                main.postDelayed(idleRelease, KEEP_WARM_MS);
            }
        });
    }

    @Override
    protected void onStartListening(Intent intent, Callback callback) {
        if (active != null || destroyed) {
            try { callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); }
            catch (RemoteException e) { Log.w(TAG, "dictation caller disconnected", e); }
            return;
        }
        Context micContext = this;
        if (Build.VERSION.SDK_INT >= 31) {
            // Must happen synchronously, before RecognitionService checks data delivery.
            micContext = createContext(new ContextParams.Builder()
                    .setNextAttributionSource(callback.getCallingAttributionSource()).build());
        }
        SpeechOptions options;
        try { options = new SpeechOptions(intent); }
        catch (RuntimeException error) {
            try { callback.error(SpeechRecognizer.ERROR_CLIENT); } catch (RemoteException ignored) { }
            return;
        }
        main.removeCallbacks(idleRelease);
        Session session = new Session(callback, micContext, options);
        active = session;
        pending.incrementAndGet();
        worker.execute(session::run);
    }

    @Override
    protected void onStopListening(Callback callback) {
        Session s = active;
        if (s != null && s.callback == callback) s.stop = true;
    }

    @Override
    protected void onCancel(Callback callback) {
        Session s = active;
        if (s != null && (callback == null || s.callback == callback)) {
            s.discard = true;
            s.stop = true;
            active = null; // The executor still serializes its native cleanup before the next request.
        }
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        onCancel(null);
        super.onDestroy();
    }

    private List<ModelCatalog.Pack> catalog() { return ModelStore.catalog(this); }

    @android.annotation.TargetApi(33)
    @Override public void onCheckRecognitionSupport(Intent intent, SupportCallback callback) {
        NativeWatch.io.execute(() -> {
            try {
                SpeechOptions options = new SpeechOptions(intent);
                List<ModelCatalog.Pack> packs = catalog();
                if (!ModelStore.hasVad(this) || ModelCatalog.select(packs, options.language) == null) {
                    callback.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE); return;
                }
                List<String> installed = new ArrayList<>();
                for (ModelCatalog.Pack pack : packs) for (String code : pack.languages) {
                    if (!installed.contains(code)) installed.add(code);
                }
                callback.onSupportResult(new android.speech.RecognitionSupport.Builder()
                        .setInstalledOnDeviceLanguages(installed).build());
            } catch (RuntimeException error) { callback.onError(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT); }
        });
    }

    @android.annotation.TargetApi(34)
    @Override public void onTriggerModelDownload(Intent intent, android.content.AttributionSource caller,
                                                android.speech.ModelDownloadListener listener) {
        NativeWatch.io.execute(() -> {
            try {
                SpeechOptions options = new SpeechOptions(intent);
                if (ModelStore.hasVad(this) && ModelCatalog.select(catalog(), options.language) != null) listener.onSuccess();
                else listener.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE); // Offline: import through Settings.
            } catch (RuntimeException error) { listener.onError(SpeechRecognizer.ERROR_CLIENT); }
        });
    }

    private void load(ModelCatalog.Match match) {
        File file = match.pack.file;
        File vad = ModelStore.vad(this);
        long size = file.length(), stamp = file.lastModified();
        long vs = vad.length(), vt = vad.lastModified();
        if (size != match.pack.size || stamp != match.pack.stamp) {
            throw new IllegalStateException("model changed during selection; retry dictation");
        }
        if (models != 0 && file.equals(loadedFile) && size == loadedSize
                && stamp == loadedStamp && vs == vadSize && vt == vadStamp) return;
        if (models != 0) TinyAsr.nativeFree(models);
        models = 0;
        loadedFile = null;
        long start = SystemClock.elapsedRealtime();
        try { models = TinyAsr.load(file.getAbsolutePath(), vad.getAbsolutePath()); }
        catch (IllegalStateException error) {
            ModelStore.log(this, "dictation model load failed: " + error.getMessage());
            throw error;
        }
        if (models == 0) throw new IllegalStateException("cannot load " + file.getName());
        if (file.length() != size || file.lastModified() != stamp
                || vad.length() != vs || vad.lastModified() != vt) {
            TinyAsr.nativeFree(models);
            models = 0;
            throw new IllegalStateException("model changed while loading; retry dictation");
        }
        boolean supported = false;
        for (int i = 0; i < TinyAsr.nativeLangCount(models); i++) {
            if (match.language.equalsIgnoreCase(TinyAsr.nativeLang(models, i))) supported = true;
        }
        if (!supported) {
            TinyAsr.nativeFree(models);
            models = 0;
            throw new IllegalStateException("model language metadata does not match engine");
        }
        loadedFile = file;
        loadedSize = size;
        loadedStamp = stamp;
        vadSize = vs;
        vadStamp = vt;
        Log.i(TAG, "dictation model load " + file.getName() + ": "
                + (SystemClock.elapsedRealtime() - start) + " ms");
    }

    private boolean loadLid() {
        if (lid != 0) return true;
        // Only the pinned, trusted APK asset; imported detector files are never executed.
        long start = SystemClock.elapsedRealtime();
        lid = TinyAsr.nativeLidLoadAsset(getAssets());
        lidLanguages = lid == 0 ? null : TinyAsr.nativeLidLanguages(lid);
        if (lidLanguages != null && java.util.Arrays.asList(lidLanguages).contains("other")) {
            Log.i(TAG, "dictation detector load: " + (SystemClock.elapsedRealtime() - start) + " ms");
            return true;
        }
        if (lid != 0) TinyAsr.nativeLidFree(lid);
        lid = 0;
        lidLanguages = null;
        Log.w(TAG, "language detector unavailable; using requested language");
        return false;
    }

    private static void releaseModels() {
        if (models != 0) TinyAsr.nativeFree(models);
        if (lid != 0) TinyAsr.nativeLidFree(lid);
        models = 0;
        lid = 0;
        loadedFile = null;
        lidLanguages = null;
    }

    private final class Session {
        final Callback callback;
        final Context micContext;
        final SpeechOptions options;
        final ArrayBlockingQueue<float[]> audio = new ArrayBlockingQueue<>(64);
        volatile boolean stop, discard, audioError;
        volatile long speechAt;
        volatile boolean heardSpeech;
        volatile long speechStartSamples = -1;
        long capturedSamples;
        boolean began, ended;
        long session;
        long asrMs, lidMs;
        long samples;
        Text text = new Text();

        Session(Callback callback, Context context, SpeechOptions options) {
            this.callback = callback;
            this.micContext = context;
            this.options = options;
        }

        void run() {
            long watch = 0;
            MicCapture mic = new MicCapture();
            try {
                if (discard) return;
                watch = NativeWatch.begin("keyboard dictation");
                if (NativeWatch.safeMode()) { complete(SpeechRecognizer.ERROR_CLIENT, null); return; }
                TinyAsr.nativePinFast();
                List<ModelCatalog.Pack> packs = catalog();
                ModelCatalog.Match selected = ModelCatalog.select(packs, options.language);
                if (selected == null) {
                    complete(Build.VERSION.SDK_INT >= 31
                            ? SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE : SpeechRecognizer.ERROR_CLIENT, null);
                    return;
                }
                Map<String, ModelCatalog.Match> choices = new LinkedHashMap<>();
                List<String> candidates = options.detectionLanguages != null ? options.detectionLanguages
                        : options.switchLanguages;
                if (candidates == null) {
                    candidates = new ArrayList<>();
                    for (ModelCatalog.Pack pack : packs) candidates.addAll(pack.languages);
                }
                for (String tag : candidates) {
                    ModelCatalog.Match match = ModelCatalog.select(packs, tag);
                    if (match != null && !choices.containsKey(ModelCatalog.base(tag))) choices.put(ModelCatalog.base(tag), match);
                }
                if (choices.containsKey(ModelCatalog.base(options.language))) choices.put(ModelCatalog.base(options.language), selected);
                LanguageProbe probe = options.detect && !choices.isEmpty() ? new LanguageProbe() : null;
                if (discard) return;
                load(selected);
                if (discard) return;
                startSession(selected);
                speechAt = SystemClock.elapsedRealtime();
                if (!stop) {
                    mic.start(micContext, (pcm, length, level) -> {
                        if (discard || audioError) return;
                        if (level > 0.1f) {
                            speechAt = SystemClock.elapsedRealtime();
                            if (!heardSpeech) speechStartSamples = capturedSamples;
                            heardSpeech = true;
                        }
                        capturedSamples += length / 2;
                        if (!audio.offer(Engine.pcm16ToFloat(pcm, length))) {
                            audioError = true;
                            stop = true;
                        }
                    }, error -> { audioError = true; stop = true; });
                    if (!discard && active == this) {
                        callback.readyForSpeech(new Bundle());
                    }
                }
                long start = SystemClock.elapsedRealtime();
                // Collect audio during a cold detector load rather than delaying the mic.
                if (probe != null && !discard && (!stop || !audio.isEmpty())) {
                    if (loadLid()) {
                        choices.keySet().retainAll(java.util.Arrays.asList(lidLanguages));
                        if (choices.isEmpty()) probe = null;
                    } else {
                        probe = null;
                    }
                }
                if (discard || (stop && audio.isEmpty())) probe = null;
                String allowed = TextUtils.join(",", choices.keySet());
                boolean micStopped = false;
                while (!discard) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - start >= MAX_MS || now - speechAt >= SILENCE_MS) stop = true;
                    float[] chunk = stop ? audio.poll() : audio.poll(100, TimeUnit.MILLISECONDS);
                    // Stop can arrive during poll; join capture before checking the drained prefix.
                    if (stop && !micStopped) { mic.stop(); micStopped = true; }
                    if (discard) return;
                    if (heardSpeech && !began) { callback.beginningOfSpeech(); began = true; }
                    if (micStopped && began && !ended) { callback.endOfSpeech(); ended = true; }
                    if (audioError) { complete(SpeechRecognizer.ERROR_AUDIO, null); return; }
                    if (chunk == null && !micStopped) continue;
                    if (chunk != null) {
                        samples += chunk.length;
                        if (probe != null && !probe.add(chunk)) probe = null;
                        push(chunk);
                    }
                    if (discard) return;
                    boolean finalProbe = micStopped && audio.isEmpty();
                    int n = probe == null ? 0 : probe.window(finalProbe);
                    if (n > 0) {
                        if (discard) return;
                        long before = SystemClock.elapsedRealtime();
                        float[] probabilities = TinyAsr.nativeLidPredict(lid, probe.speech, n, allowed);
                        lidMs += SystemClock.elapsedRealtime() - before;
                        if (discard) return;
                        int best = probabilities == null ? -1 : LanguageProbe.best(probabilities, options.threshold(probe.threshold(finalProbe)));
                        ModelCatalog.Match detected = best < 0 ? null : choices.get(lidLanguages[best]);
                        if (detected != null) {
                            boolean permitted = options.switchLanguage
                                    && Math.max(0, samples - Math.max(0, speechStartSamples)) / 16 <= options.switchWindowMs;
                            if (permitted && options.switchLanguages != null) {
                                permitted = false;
                                for (String tag : options.switchLanguages) {
                                    ModelCatalog.Match allowedMatch = ModelCatalog.select(packs, tag);
                                    if (allowedMatch != null && allowedMatch.language.equalsIgnoreCase(detected.language)
                                            && allowedMatch.pack.file.equals(detected.pack.file)) permitted = true;
                                }
                            }
                            boolean switched = permitted && (!detected.language.equalsIgnoreCase(selected.language)
                                    || !detected.pack.file.equals(selected.pack.file));
                            int switchResult = SpeechRecognizer.LANGUAGE_SWITCH_RESULT_NOT_ATTEMPTED;
                            if (switched) {
                                TinyAsr.nativeSessionFree(session);
                                session = 0;
                                try {
                                    load(detected);
                                    if (discard) return;
                                    startSession(detected);
                                    selected = detected;
                                    switchResult = SpeechRecognizer.LANGUAGE_SWITCH_RESULT_SUCCEEDED;
                                } catch (IllegalStateException e) {
                                    if (discard) return;
                                    Log.w(TAG, "optional language switch failed; restoring requested language", e);
                                    ModelCatalog.Match fallback = ModelCatalog.select(catalog(), options.language);
                                    if (fallback == null) throw e;
                                    load(fallback);
                                    if (discard) return;
                                    startSession(fallback);
                                    selected = fallback;
                                    switchResult = SpeechRecognizer.LANGUAGE_SWITCH_RESULT_FAILED;
                                }
                                if (discard) return;
                                text = new Text();
                                replay(probe.replay());
                            }
                            reportLanguage(ModelCatalog.base(detected.language), switchResult);
                            probe = null; // One language per utterance; no speculative word-level switching.
                        } else if (finalProbe || probabilities == null || !probe.advance()) {
                            probe = null;
                        }
                    }
                    if (chunk == null && finalProbe) break;
                }
                mic.stop();
                if (discard) return;
                long before = SystemClock.elapsedRealtime();
                text.apply(TinyAsr.nativeSessionFinish(session));
                asrMs += SystemClock.elapsedRealtime() - before;
                String result = text.committed.toString().trim();
                complete(result.isEmpty() ? SpeechRecognizer.ERROR_NO_MATCH : 0, result);
                Log.i(TAG, "dictation lang=" + selected.language + " audio_ms=" + samples / 16
                        + " asr_ms=" + asrMs + " lid_ms=" + lidMs);
            } catch (Throwable t) {
                Log.e(TAG, "recognition failed", t);
                complete(t instanceof SecurityException
                        ? SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS : SpeechRecognizer.ERROR_CLIENT, null);
            } finally {
                try { mic.stop(); } catch (RuntimeException error) { Log.e(TAG, "capture cleanup failed", error); }
                try {
                    if (session != 0) TinyAsr.nativeSessionFree(session);
                    session = 0;
                } finally {
                    NativeWatch.end(watch);
                    if (pending.decrementAndGet() == 0) scheduleIdleRelease();
                }
            }
        }

        private void complete(int error, String result) {
            main.post(() -> {
                if (active != this || discard || destroyed) return;
                active = null;
                try {
                    if (error != 0) callback.error(error);
                    else callback.results(resultBundle(result));
                } catch (RemoteException e) {
                    Log.w(TAG, "dictation caller disconnected", e);
                }
            });
        }

        private void startSession(ModelCatalog.Match match) {
            session = TinyAsr.nativeSessionNew(models, match.language, match.language, 0);
            if (session == 0) throw new IllegalStateException("cannot create dictation session");
        }

        private void push(float[] pcm) throws Exception {
            if (discard) return;
            long before = SystemClock.elapsedRealtime();
            boolean changed = text.apply(TinyAsr.nativeSessionPush(session, pcm, pcm.length));
            asrMs += SystemClock.elapsedRealtime() - before;
            if (changed && options.partials && !discard && active == this) {
                callback.partialResults(resultBundle(text.value()));
            }
        }

        private void replay(float[] pcm) throws Exception {
            float[] chunk = new float[Engine.CHUNK_SAMPLES];
            for (int offset = 0; offset < pcm.length && !discard; offset += chunk.length) {
                int n = Math.min(chunk.length, pcm.length - offset);
                System.arraycopy(pcm, offset, chunk, 0, n);
                long before = SystemClock.elapsedRealtime();
                text.apply(TinyAsr.nativeSessionPush(session, chunk, n));
                asrMs += SystemClock.elapsedRealtime() - before;
            }
            if (options.partials && !discard && active == this) callback.partialResults(resultBundle(text.value()));
        }

        private void reportLanguage(String tag, int switchResult) {
            if (Build.VERSION.SDK_INT >= 34 && !discard && active == this) {
                Bundle b = new Bundle();
                b.putString(SpeechRecognizer.DETECTED_LANGUAGE, tag);
                b.putInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL,
                        SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT);
                b.putInt(SpeechRecognizer.LANGUAGE_SWITCH_RESULT, switchResult);
                callback.languageDetection(b);
            }
        }
    }

    private static Bundle resultBundle(String value) {
        Bundle b = new Bundle();
        ArrayList<String> words = new ArrayList<>();
        words.add(value);
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, words);
        return b;
    }

    private static final class Text implements Transcript.Sink {
        final StringBuilder committed = new StringBuilder();
        String partial = "";
        boolean changed;

        boolean apply(String json) throws Exception {
            changed = false;
            Transcript.dispatch(json, this);
            return changed;
        }

        public void commit(String value) {
            if (committed.length() > 0) committed.append(' ');
            committed.append(value);
            partial = "";
            changed = true;
        }
        public void partial(String value) {
            changed |= !partial.equals(value);
            partial = value;
        }
        String value() {
            return committed.length() == 0 ? partial : committed + (partial.isEmpty() ? "" : " " + partial);
        }
    }
}
