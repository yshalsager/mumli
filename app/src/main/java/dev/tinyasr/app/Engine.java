package dev.tinyasr.app;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serialises every engine call onto one thread.
 *
 * The tinyasr C API is explicitly not thread-safe per object: all calls for a
 * models object, its sessions and its files must come from the same thread.
 * The recognizer thread is that thread for the whole app; callers submit work
 * and get results back through callbacks.
 */
public final class Engine {

    public static final int CHUNK_SAMPLES = 1600; // 100 ms at 16 kHz

    private static Engine instance;

    public static synchronized Engine get() {
        if (instance == null) {
            instance = new Engine();
        }
        return instance;
    }

    /** Work that runs on the engine thread. Implementations must not block on the UI. */
    public interface Job {
        void run(Engine engine) throws Exception;
    }

    /** Loaded state is valid only inside a Job on the owner thread. */
    public long models() { return models; }
    public String[] langs() { return langs; }

    /** The language detector for Auto (0 if unavailable), loaded on first use. Engine thread only. */
    long lid(android.content.Context context) {
        if (lid != 0 || lidFailed) return lid;
        long h = TinyAsr.nativeLidLoadAsset(context.getAssets());
        if (h != 0 && !TinyAsr.nativeLidSetVad(h, ModelStore.vadFile().getAbsolutePath())) {
            android.util.Log.w("tinyasr", "detector VAD unavailable; detecting on raw audio");
        }
        if (h == 0) { lidFailed = true; android.util.Log.w("tinyasr", "language detector unavailable; Auto uses the first language"); }
        return lid = h;
    }
    private long lid;
    private boolean lidFailed;

    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tinyasr-engine"); t.setDaemon(true); return t;
    });
    private long loadedSize, loadedStamp, vadSize, vadStamp;
    private final java.util.concurrent.atomic.AtomicLong activityOwner = new java.util.concurrent.atomic.AtomicLong();
    private boolean liveBorrowed;

    long attachActivity() { return activityOwner.incrementAndGet(); }
    void retainLive() { liveBorrowed = true; }
    void releaseLive() { liveBorrowed = false; }

    private volatile long models;
    private volatile String loadedPath;
    private volatile String[] langs;

    private Engine() {}

    /**
     * Ensures {@code packPath} is the resident pack (null reuses the loaded pack),
     * then runs {@code job} on the engine thread. The callback is invoked there.
     */
    public void submit(final String packPath, final Job job, final Callback callback) {
        submit(packPath, null, job, callback);
    }

    public void submit(final String packPath, final Transcriber.Cancellation cancel,
                       final Job job, final Callback callback) {
        post(() -> {
            String error = null;
            long watch = 0;
            try {
                if (cancel != null) cancel.check();
                if (packPath != null) {
                    if (liveBorrowed) throw new IllegalStateException("previous Live session is still finishing; retry");
                    if (NativeWatch.safeMode()) throw new IllegalStateException("models paused after interrupted recognition");
                    watch = NativeWatch.begin("recognition " + new File(packPath).getName());
                }
                ensure(packPath);
                if (cancel != null) cancel.check();
                if (models == 0) {
                    throw new IllegalStateException("engine could not load " + new File(packPath).getName());
                }
                job.run(this);
            } catch (Throwable t) {
                error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            } finally {
                if (watch != 0) NativeWatch.end(watch);
            }
            if (callback != null) {
                callback.done(error);
            }
        });
    }

    /** Drops the resident pack (a no-op if none is loaded). Runs on the engine thread. */
    public void unload(final Runnable after) { unload(0, after); }

    void unloadForActivity(long owner) { unload(owner, null); }

    private void unload(long owner, final Runnable after) {
        post(() -> {
            if (models != 0 && !liveBorrowed && (owner == 0 || activityOwner.get() == owner)) {
                TinyAsr.nativeFree(models);
                models = 0;
                loadedPath = null;
                langs = null;
                if (lid != 0) { TinyAsr.nativeLidFree(lid); lid = 0; }
            }
            if (after != null) {
                after.run();
            }
        });
    }

    public interface Callback {
        /** {@code error} is null on success. */
        void done(String error);
    }

    private void ensure(String packPath) {
        if (packPath == null) {
            if (models == 0) {
                throw new IllegalStateException("no model loaded");
            }
            return;
        }
        File file = new File(packPath), vad = ModelStore.vadFile();
        long size = file.length(), stamp = file.lastModified();
        long vs = vad.length(), vt = vad.lastModified();
        if (models != 0 && packPath.equals(loadedPath) && size == loadedSize
                && stamp == loadedStamp && vs == vadSize && vt == vadStamp) return;
        if (models != 0) {
            TinyAsr.nativeFree(models);
            models = 0;
            loadedPath = null;
            langs = null;
        }
        long h = TinyAsr.load(packPath, vad.getAbsolutePath());
        if (h == 0) return;
        if (file.length() != size || file.lastModified() != stamp
                || vad.length() != vs || vad.lastModified() != vt) {
            TinyAsr.nativeFree(h);
            throw new IllegalStateException("model changed while loading; retry");
        }
        int n = TinyAsr.nativeLangCount(h);
        String[] codes = new String[n];
        for (int i = 0; i < n; i++) codes[i] = TinyAsr.nativeLang(h, i);
        models = h;
        loadedPath = packPath;
        langs = codes;
        loadedSize = size; loadedStamp = stamp; vadSize = vs; vadStamp = vt;
    }

    /** PCM16LE -> float [-1,1], as the engine expects. */
    public static float[] pcm16ToFloat(byte[] pcm16, int length) {
        int samples = length / 2;
        float[] out = new float[samples];
        ByteBuffer b = ByteBuffer.wrap(pcm16, 0, length).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            out[i] = b.getShort() / 32768f;
        }
        return out;
    }

    private void post(Runnable work) {
        // submit also contains logging failures: neither may replace the native owner thread.
        thread.submit(() -> {
            try { work.run(); }
            catch (Throwable error) { android.util.Log.e("tinyasr", "engine job failed", error); }
        });
    }
}
