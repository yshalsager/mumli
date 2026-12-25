#!/usr/bin/env bash
# Exercise the real Java queue/model lifecycle without Android or native libraries.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/android/util" "$tmp/android/content/res" "$tmp/dev/tinyasr/app"
printf '%s\n' 'package android.content.res; public class AssetManager {}' > "$tmp/android/content/res/AssetManager.java"
printf '%s\n' 'package android.content; public class Context { public android.content.res.AssetManager getAssets() { return null; } }' > "$tmp/android/content/Context.java"
cat > "$tmp/android/util/Log.java" <<'JAVA'
package android.util;
public class Log {
    public static int errors;
    public static Throwable last;
    public static boolean failNext;
    public static int w(String tag, String message) { return 0; }
    public static int e(String tag, String message, Throwable error) {
        errors++; last = error;
        if (failNext) { failNext = false; throw new AssertionError("logger failed"); }
        return 0;
    }
}
JAVA
cat > "$tmp/dev/tinyasr/app/TinyAsr.java" <<'JAVA'
package dev.tinyasr.app;
final class TinyAsr {
    static int loads, frees;
    static Thread owner;
    static void thread() {
        if (owner == null) owner = Thread.currentThread();
        assert owner == Thread.currentThread() : "native owner thread replaced";
    }
    static long load(String path, String vad) {
        thread();
        if (path == null) throw new AssertionError("null model path");
        loads++;
        return 42;
    }
    static void nativeFree(long handle) { thread(); frees++; }
    static int nativeLangCount(long handle) { thread(); return 1; }
    static String nativeLang(long handle, int index) { thread(); return "ar"; }
    static long nativeLidLoadAsset(android.content.res.AssetManager assets) { thread(); return 0; }
    static boolean nativeLidSetVad(long lid, String vad) { thread(); return false; }
    static void nativeLidFree(long lid) { thread(); }
}
JAVA
cat > "$tmp/dev/tinyasr/app/ModelStore.java" <<'JAVA'
package dev.tinyasr.app;
final class ModelStore {
    static java.io.File vadFile() { return new java.io.File("silero_vad.onnx"); }
}
JAVA
printf '%s\n' 'package dev.tinyasr.app; class Transcriber { static class Cancellation { volatile boolean cancelled; void check() throws Exception { if(cancelled) throw new Exception("cancelled"); } } }' > "$tmp/dev/tinyasr/app/Transcriber.java"
printf '%s\n' 'package dev.tinyasr.app; class NativeWatch {static boolean safeMode(){return false;}static long begin(String s){return 1;}static void end(long n){}}' > "$tmp/dev/tinyasr/app/NativeWatch.java"
cat > "$tmp/dev/tinyasr/app/EngineTest.java" <<'JAVA'
package dev.tinyasr.app;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class EngineTest {
    static void await(CountDownLatch latch) throws Exception {
        if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("engine timed out");
    }
    static String submit(String path, Engine.Job job) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> error = new AtomicReference<>();
        Engine.get().submit(path, job, e -> { error.set(e); done.countDown(); });
        await(done);
        return error.get();
    }
    static void success(String path) throws Exception {
        String error = submit(path, h -> {
            TinyAsr.thread();
            if (h.models() != 42 || !"ar".equals(h.langs()[0]))
                throw new AssertionError("wrong loaded model");
        });
        if (error != null) throw new AssertionError(error);
    }
    public static void main(String[] args) throws Exception {
        assert "no model loaded".equals(submit(null, h -> { throw new AssertionError("unexpected job"); }));
        success("ar.tzf");
        // Live chunks and finish reuse the loaded model without a path.
        for (int i = 0; i < 12; i++) success(null);
        success("ar.tzf");
        assert TinyAsr.loads == 1 && TinyAsr.frees == 0;
        assert "job failed".equals(submit(null, h -> { throw new Exception("job failed"); }));
        success(null);
        assert android.util.Log.errors == 0 : "unexpected owner-thread failure";
        AssertionError failedCallback = new AssertionError("callback failed");
        Engine.get().submit(null, h -> {}, e -> { throw failedCallback; });
        success(null);
        assert android.util.Log.errors == 1 && android.util.Log.last == failedCallback;
        CountDownLatch unloaded = new CountDownLatch(1);
        Engine.get().unload(unloaded::countDown);
        await(unloaded);
        assert TinyAsr.frees == 1;
        assert "no model loaded".equals(submit(null, h -> { throw new AssertionError("unexpected job"); }));
        success("ar.tzf");
        success(null);
        assert TinyAsr.loads == 2;
        String replaced = java.nio.file.Files.createTempFile("cache-", ".tzf").toString();
        try {
            java.nio.file.Files.write(java.nio.file.Path.of(replaced), new byte[]{1,2,3});
            success(replaced);
            int loads = TinyAsr.loads;
            success(replaced);
            assert TinyAsr.loads == loads : "unchanged file reloaded";
            java.nio.file.Files.write(java.nio.file.Path.of(replaced), new byte[]{1,2,3,4});
            success(replaced);
            assert TinyAsr.loads == loads + 1 : "replacement not reloaded";
        } finally { java.nio.file.Files.delete(java.nio.file.Path.of(replaced)); }
        Transcriber.Cancellation cancel = new Transcriber.Cancellation(); cancel.cancelled = true;
        int before = TinyAsr.loads;
        CountDownLatch cancelled = new CountDownLatch(1);
        Engine.get().submit("never-loaded.tzf", cancel, h -> { throw new AssertionError("cancelled work ran"); }, e -> {
            assert "cancelled".equals(e); cancelled.countDown();
        });
        await(cancelled);
        assert TinyAsr.loads == before;
        long oldOwner=Engine.get().attachActivity(), currentOwner=Engine.get().attachActivity();
        int frees=TinyAsr.frees;
        assert submit(null,h->Engine.get().retainLive())==null;
        assert submit("replacement.tzf",h->{throw new AssertionError("borrowed model replaced");}).contains("still finishing");
        Engine.get().unloadForActivity(currentOwner);
        assert submit(null,h->{assert TinyAsr.frees==frees;})==null : "live model was unloaded";
        assert submit(null,h->Engine.get().releaseLive())==null;
        Engine.get().unloadForActivity(oldOwner);
        assert submit(null,h->{assert TinyAsr.frees==frees;})==null : "old owner unloaded new cache";
        Engine.get().unloadForActivity(currentOwner);
        assert "no model loaded".equals(submit(null,h->{}));
        assert TinyAsr.frees==frees+1;
        AssertionError failedUnload = new AssertionError("unload callback failed");
        Engine.get().unload(() -> { throw failedUnload; });
        success("ar.tzf");
        assert android.util.Log.errors == 2 && android.util.Log.last == failedUnload;
        android.util.Log.failNext = true;
        Engine.get().submit(null, h -> {}, e -> { throw failedCallback; });
        success(null);
        assert android.util.Log.errors == 3 && !android.util.Log.failNext;
        assert android.util.Log.last == failedCallback;
        System.out.println("Engine lifecycle, callback-error isolation/native owner affinity, Live borrowing and replacement-Activity ownership checks passed");
    }
}
JAVA
javac -d "$tmp/classes" "$tmp/android/util/Log.java" "$tmp/android/content/Context.java" "$tmp/android/content/res/AssetManager.java" "$tmp/dev/tinyasr/app/"*.java \
    "$root/app/src/main/java/dev/tinyasr/app/Engine.java"
java -ea -cp "$tmp/classes" dev.tinyasr.app.EngineTest
