package dev.tinyasr.app;

import android.app.Application;
import android.os.Handler;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public class FileTaskTest {
    static void await(BooleanSupplier done) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            Runnable work = Handler.queue.poll(10, TimeUnit.MILLISECONDS);
            if (work != null) work.run();
        }
        assert done.getAsBoolean() : "file task timed out";
    }
    static File audio(Application app, boolean cached) throws Exception {
        File file = File.createTempFile("file-task-", ".wav", cached ? app.getCacheDir() : new File(app.getFilesDir(), "recordings"));
        Files.writeString(file.toPath(), "audio"); return file;
    }
    static Transcriber.Gates start(FileTask task, Application app, File source) {
        Transcriber.Gates gates = new Transcriber.Gates(); Transcriber.gates = gates;
        task.queue(source); task.start(new File(app.getFilesDir(), "en.tzf"), "en"); return gates;
    }
    static void finish(Transcriber.Gates gates) { gates.advance.countDown(); gates.finish.countDown(); }

    public static void main(String[] args) throws Exception {
        Application app = new Application(); FileTask task = new FileTask(app);
        Thread main = Thread.currentThread(); AtomicInteger oldView = new AtomicInteger(), replacement = new AtomicInteger();
        task.changed = () -> { assert Thread.currentThread() == main; oldView.incrementAndGet(); };
        File original = audio(app, false);
        Transcriber.Gates held = start(task, app, original);
        await(() -> task.percent == 41);
        assert task.stage == FileTask.Stage.RECOGNIZING && task.busy() && original.exists();
        String spokenStatus = task.status();
        Transcriber.Cancellation sameJob = task.job; int calls = Transcriber.calls;
        task.changed = null; int detached = oldView.get(); // Configuration change detaches only the view.
        held.advance.countDown(); await(() -> task.percent == 63);
        assert oldView.get() == detached && !sameJob.cancelled;
        task.changed = () -> { assert Thread.currentThread() == main; replacement.incrementAndGet(); };
        task.changed.run();
        assert task.job == sameJob && task.percent == 63 && Transcriber.calls == calls;
        assert task.status().equals(spokenStatus) : "percentage changes repeated the spoken status";
        assert !task.status().contains("63");
        held.finish.countDown(); await(() -> task.finished);
        assert !task.busy() && task.percent == 100 && task.error == null;
        assert "new transcript".equals(task.result.text) && "new transcript".equals(Prefs.text);
        assert original.exists() : "a transcribed recording must stay in Saved recordings";
        assert replacement.get() > 1 : "reattached view missed completion";
        task.consume(); assert task.job == null && !task.finished && task.result == null;

        Prefs.text = "older saved transcript";
        task.changed = null; task.liveResult("", null);
        long liveVersion = task.liveResultVersion;
        for (int recreation = 0; recreation < 2; recreation++) {
            task.changed = () -> { assert task.drainedText.isEmpty() && task.liveResultVersion == liveVersion; };
            task.emit(); task.changed = null;
            assert "older saved transcript".equals(Prefs.text);
        }
        task.liveResult("", "second silent result");
        assert task.liveResultVersion == liveVersion + 1 && task.drainedError.equals("second silent result");
        task.consume(); assert task.drainedText == null;
        Transcriber.output = "";
        File empty = audio(app, false); task.changed = null;
        finish(start(task, app, empty)); await(() -> task.finished);
        assert task.result.text.isEmpty() && "older saved transcript".equals(Prefs.text);
        assert empty.exists() : "empty recognition deleted its source";
        Transcriber.output = "new transcript"; task.consume(); empty.delete();
        File delayed = audio(app, false); task.drainingLive = true;
        int beforeDrain = Transcriber.calls;
        Transcriber.Gates drain = start(task, app, delayed);
        assert task.pending == delayed && task.stage == FileTask.Stage.WAITING && task.busy();
        assert Transcriber.calls == beforeDrain && !task.job.cancelled;
        Transcriber.Cancellation waitingJob = task.job;
        task.changed = () -> { if (!task.drainingLive && task.pending != null) task.start(new File(app.getFilesDir(), "en.tzf"), "en"); };
        task.drainingLive = false; task.emit(); finish(drain); await(() -> task.finished);
        assert task.job == waitingJob && Transcriber.calls == beforeDrain + 1 && delayed.exists(); // recordings are kept
        task.changed = null; task.consume();

        File shared = audio(app, true);
        finish(start(task, app, shared)); await(() -> task.finished);
        assert task.error == null && !shared.exists() : "a transcribed temporary copy must be deleted";
        task.consume();

        Prefs.saveOk = false;
        File unsaved = audio(app, false);
        finish(start(task, app, unsaved)); await(() -> task.finished);
        assert task.error.contains("could not save") && task.result != null && unsaved.exists();
        Prefs.saveOk = true;

        File cancelled = audio(app, false);
        Transcriber.Gates old = start(task, app, cancelled); await(() -> task.percent == 41);
        Transcriber.Cancellation oldJob = task.job;
        task.cancel(); assert oldJob.cancelled && cancelled.exists();
        File newer = audio(app, false);
        Transcriber.Gates next = start(task, app, newer); Transcriber.Cancellation newJob = task.job;
        finish(old); await(() -> task.percent == 41);
        assert task.job == newJob && !newJob.cancelled && task.result == null && !task.finished;
        finish(next); await(() -> task.finished);
        assert task.error == null && cancelled.exists() && newer.exists();

        class HeldInput extends ByteArrayInputStream {
            final CountDownLatch reading = new CountDownLatch(1), release = new CountDownLatch(1);
            HeldInput() { super(new byte[]{1,2,3,4}); }
            @Override public int read(byte[] b, int offset, int length) {
                reading.countDown();
                try { if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("copy timed out"); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); return -1; }
                return super.read(b, offset, length);
            }
        }
        HeldInput input = new HeldInput(); app.getContentResolver().input = input;
        task.copy(new android.net.Uri(), "shared"); assert task.waiting();
        assert input.reading.await(10, TimeUnit.SECONDS);
        Transcriber.Cancellation copyJob = task.job; task.changed = null;
        input.release.countDown(); await(() -> task.pending != null);
        assert task.job == copyJob && task.stage == FileTask.Stage.WAITING && !copyJob.cancelled;
        File copied = task.pending; assert copied.length() == 4;
        task.reject("no model"); assert task.finished && !copied.exists();
        app.getContentResolver().input = null;
        task.copy(new android.net.Uri(), "missing"); await(() -> task.finished);
        assert task.error.contains("cannot open") && task.result == null;

        File privatePending = audio(app, false); task.queue(privatePending);
        task.onCleared(); assert task.job.cancelled && privatePending.exists() && task.changed == null;
        FileTask cached = new FileTask(app); File cachedPending = audio(app, true);
        cached.queue(cachedPending); cached.onCleared(); assert !cachedPending.exists();
        unsaved.delete(); cancelled.delete(); privatePending.delete();
        System.out.println("Retained file progress/copy, view reattachment, single native run, cancellation, stale completion and durable-source checks passed");
    }
}
