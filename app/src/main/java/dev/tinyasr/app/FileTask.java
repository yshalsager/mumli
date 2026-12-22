package dev.tinyasr.app;

import android.app.Application;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.AndroidViewModel;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Retains accepted file work, not an Activity, across configuration changes. State/listener are main-thread only. */
public final class FileTask extends AndroidViewModel {
    enum Stage { COPYING, WAITING, LOADING, DECODING, RECOGNIZING, DONE }
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tinyasr-file-input"); t.setDaemon(true); return t;
    });
    Runnable changed;
    Transcriber.Cancellation job;
    File pending, source;
    Stage stage;
    int percent = -1;
    boolean finished, drainingLive;
    Transcriber.Result result;
    String meta, error, packName;
    String drainedText, drainedError;
    long liveResultVersion;

    public FileTask(Application application) { super(application); app = application.getApplicationContext(); }

    boolean busy() { return job != null && !finished; }
    boolean waiting() { return busy() && (stage == Stage.COPYING || stage == Stage.WAITING); }
    void emit() { if (changed != null) changed.run(); }

    private Transcriber.Cancellation begin() {
        if (busy()) throw new IllegalStateException("a file is already being processed");
        job = new Transcriber.Cancellation(); finished = false;
        pending = source = null; result = null; meta = error = null; percent = -1;
        drainedText = drainedError = null;
        return job;
    }

    void queue(File audio) {
        begin(); pending = source = audio; stage = Stage.WAITING; emit();
    }

    void copy(Uri uri, String name) {
        Transcriber.Cancellation token = begin(); stage = Stage.COPYING; emit();
        io.execute(() -> {
            try {
                File audio = copyToCache(uri, name, token);
                main.post(() -> {
                    if (job != token || token.cancelled) { audio.delete(); return; }
                    pending = source = audio; stage = Stage.WAITING; emit();
                });
            } catch (Throwable failure) {
                main.post(() -> complete(token, null, null, messageOf(failure)));
            }
        });
    }

    void start(File pack, String wanted) {
        if (!busy() || pending == null) throw new IllegalStateException("no pending file");
        if (drainingLive) return;
        final File audio = pending; pending = null;
        final Transcriber.Cancellation token = job;
        stage = Stage.LOADING; packName = pack.getName(); emit();
        final Prefs prefs = new Prefs(app);
        final Transcriber.Result[] completed = {null};
        final String[] metadata = {null};
        final int[] sent = {-1, -2};
        Engine.get().submit(pack.getAbsolutePath(), token, engine -> {
            if (audio.getParentFile().equals(new File(app.getFilesDir(), "recordings"))) WavRecorder.recover(audio);
            String languages = ModelCatalog.recognizeLangs(wanted, engine.langs());
            prefs.setChoice(pack, wanted);
            Transcriber.Result value = Transcriber.transcribe(engine.models(), audio, languages, token, (decoding, progress) -> {
                int phase = decoding ? 0 : 1;
                if (sent[0] == phase && sent[1] == progress) return;
                sent[0] = phase; sent[1] = progress;
                main.post(() -> {
                    if (job != token || token.cancelled) return;
                    stage = decoding ? Stage.DECODING : Stage.RECOGNIZING; percent = progress; emit();
                });
            });
            String shown = "auto".equals(wanted) && value.detectedLang != null ? value.detectedLang : wanted;
            String description = app.getString(R.string.meta_file, shown, value.decodeMs, value.runMs);
            token.check();
            completed[0] = value; metadata[0] = description;
            if (!value.text.trim().isEmpty()) {
                if (!prefs.saveResult(value.text, description)) throw new IOException("could not save transcript; audio was kept");
                // Recordings stay in Saved recordings so they can be saved as a file; temporary copies go.
                if (!audio.getParentFile().equals(new File(app.getFilesDir(), "recordings"))) audio.delete();
            }
            prefs.clearCrashState();
        }, failure -> {
            discardCache(audio);
            if (failure != null) ModelStore.log(app, "transcribe failed: " + failure);
            main.post(() -> complete(token, completed[0], metadata[0], failure));
        });
    }

    private void complete(Transcriber.Cancellation token, Transcriber.Result value, String description, String failure) {
        if (job != token || token.cancelled) return;
        result = value; meta = description; error = failure;
        drainedText = drainedError = null;
        finished = true; stage = Stage.DONE; if (failure == null) percent = 100;
        emit();
    }

    void reject(String failure) {
        discardCache(pending); pending = null;
        complete(job, null, null, failure);
    }

    void cancel() {
        if (!busy()) return;
        job.cancelled = true;
        discardCache(pending); pending = null;
        finished = true; stage = Stage.DONE; result = null; meta = error = null;
        emit();
    }

    void liveResult(String text, String failure) {
        if (finished) consume();
        drainedText = text; drainedError = failure; liveResultVersion++;
        emit();
    }

    void consume() {
        if (busy()) throw new IllegalStateException("file is still processing");
        job = null; finished = false; result = null; source = null; meta = error = null;
        drainedText = drainedError = null;
    }

    String status() {
        switch (stage) {
            case COPYING: return app.getString(R.string.copying_audio);
            case WAITING: return app.getString(drainingLive ? R.string.capture_stopping : R.string.waiting_for_models);
            case LOADING: return app.getString(R.string.loading_pack, packName);
            case DECODING: return app.getString(R.string.decoding_audio);
            case RECOGNIZING: return app.getString(percent < 0 ? R.string.preparing_recognition : R.string.transcribing);
            default: return "";
        }
    }

    private void discardCache(File file) {
        if (file != null && app.getCacheDir().equals(file.getParentFile())) file.delete();
    }

    private File copyToCache(Uri uri, String name, Transcriber.Cancellation token) throws IOException {
        token.check();
        File local = File.createTempFile(name, ".audio", app.getCacheDir());
        try {
            InputStream raw = app.getContentResolver().openInputStream(uri);
            if (raw == null) throw new IOException("cannot open " + uri);
            try (InputStream in = new java.io.FilterInputStream(raw) {
                @Override public int read(byte[] b, int offset, int length) throws IOException {
                    token.check(); return super.read(b, offset, length);
                }
            }) { ModelStore.copyBounded(in, local); }
        } catch (IOException | RuntimeException failure) { local.delete(); throw failure; }
        return local;
    }

    private static String messageOf(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isEmpty() ? failure.getClass().getSimpleName() : message;
    }

    @Override protected void onCleared() {
        changed = null; cancel(); io.shutdownNow();
    }
}
