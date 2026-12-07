package dev.tinyasr.app;

import android.app.Application;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A durable interruption marker. All reads/writes run off the UI thread. */
public final class NativeWatch extends Application {
    static final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tinyasr-metadata"); t.setDaemon(true); return t;
    });
    private static volatile CountDownLatch ready = new CountDownLatch(0);
    private static volatile Prefs prefs;
    private static volatile RuntimeException startupFailure;
    private static final Map<Long, String> active = new LinkedHashMap<>();
    private static long next;

    @Override public void onCreate() {
        super.onCreate();
        ready = new CountDownLatch(1);
        io.execute(() -> {
            try {
                prefs = new Prefs(this);
                String previous = prefs.takeInflight();
                if (previous != null) {
                    prefs.setSafeMode(prefs.bumpCrash(previous) >= 2);
                    ModelStore.log(this, "previous process interrupted during: " + previous);
                }
            } catch (RuntimeException error) { startupFailure = error; }
            finally { ready.countDown(); }
        });
    }

    static void awaitReady() {
        try { ready.await(); }
        catch (InterruptedException error) {
            Thread.currentThread().interrupt(); throw new IllegalStateException("startup interrupted", error);
        }
        if (startupFailure != null) throw startupFailure;
    }

    static boolean safeMode() { awaitReady(); return prefs != null && prefs.safeMode(); }

    static long begin(String operation) {
        awaitReady();
        synchronized (NativeWatch.class) {
            long id = ++next;
            active.put(id, operation);
            if (prefs != null && active.size() == 1) prefs.markInflight(operation);
            return id;
        }
    }

    static synchronized void end(long id) {
        if (active.remove(id) == null || prefs == null) return;
        if (active.isEmpty()) prefs.clearInflight();
        else prefs.markInflight(active.values().iterator().next());
    }
}
