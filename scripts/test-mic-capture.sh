#!/usr/bin/env bash
# Check caller-context wiring and the pre-Android-12 fallback without a device.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/android/util"
printf '%s\n' 'package android.util; public class Log { public static int e(String t,String m,Throwable e){throw new AssertionError(m,e);} }' > "$tmp/android/util/Log.java"
mkdir -p "$tmp/android/annotation" "$tmp/android/content" "$tmp/android/media" "$tmp/android/os" "$tmp/dev/tinyasr/app"
printf '%s\n' 'package android.annotation; public @interface SuppressLint { String[] value(); }' > "$tmp/android/annotation/SuppressLint.java"
printf '%s\n' 'package android.content; public class Context {}' > "$tmp/android/content/Context.java"
printf '%s\n' 'package android.os; public class Build { public static class VERSION { public static int SDK_INT; } }' > "$tmp/android/os/Build.java"
printf '%s\n' 'package android.os; public class Process { public static final int THREAD_PRIORITY_URGENT_AUDIO = -19; public static void setThreadPriority(int p) {} }' > "$tmp/android/os/Process.java"
printf '%s\n' 'package android.media; public class MediaRecorder { public static class AudioSource { public static final int VOICE_RECOGNITION = 6; } }' > "$tmp/android/media/MediaRecorder.java"
printf '%s\n' 'package dev.tinyasr.app; public class Engine { public static final int CHUNK_SAMPLES = 1600; }' > "$tmp/dev/tinyasr/app/Engine.java"
cat > "$tmp/android/media/AudioFormat.java" <<'JAVA'
package android.media;
public class AudioFormat {
    public static final int CHANNEL_IN_MONO = 16, ENCODING_PCM_16BIT = 2;
    int rate, channel, encoding;
    public static class Builder {
        final AudioFormat f = new AudioFormat();
        public Builder setSampleRate(int n) { f.rate = n; return this; }
        public Builder setChannelMask(int n) { f.channel = n; return this; }
        public Builder setEncoding(int n) { f.encoding = n; return this; }
        public AudioFormat build() { return f; }
    }
}
JAVA
printf '%s\n' 'package android.media; public class AudioManager {public static class AudioRecordingCallback {public void onRecordingConfigChanged(java.util.List<AudioRecordingConfiguration> configs){}}}' > "$tmp/android/media/AudioManager.java"
printf '%s\n' 'package android.media; public class AudioRecordingConfiguration {public boolean isClientSilenced(){return true;}}' > "$tmp/android/media/AudioRecordingConfiguration.java"
cat > "$tmp/android/media/AudioRecord.java" <<'JAVA'
package android.media;
import android.content.Context;
import android.os.Build;
public class AudioRecord {
    public static final int STATE_INITIALIZED = 1, RECORDSTATE_RECORDING = 3;
    public static int failureMode, reads;
    public static java.util.concurrent.CountDownLatch readEntered, readRelease;
    public static AudioRecord last;
    public Context context;
    public boolean started, released;
    public AudioManager.AudioRecordingCallback monitor;
    public void registerAudioRecordingCallback(java.util.concurrent.Executor e,AudioManager.AudioRecordingCallback c){monitor=c;}
    public void unregisterAudioRecordingCallback(AudioManager.AudioRecordingCallback c){monitor=null;}
    public static int getMinBufferSize(int r, int c, int e) { return 4096; }
    public int getState() { return STATE_INITIALIZED; }
    public void startRecording() {
        if (failureMode == 1) throw new SecurityException("mic denied");
        started = failureMode != 2;
    }
    public int getRecordingState() { return started ? RECORDSTATE_RECORDING : 1; }
    public int read(byte[] b, int off, int len) {
        try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        reads++;
        if (readEntered != null && reads == 2) {
            readEntered.countDown();
            try { readRelease.await(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException error) { throw new RuntimeException(error); }
        }
        return failureMode == 3 ? -6 : failureMode == 4 ? 0 : len;
    }
    public void stop() { started = false; }
    public void release() { released = true; }
    public static class Builder {
        final AudioRecord r = new AudioRecord();
        public Builder setPrivacySensitive(boolean b){assert b; return this;}
        public Builder setAudioSource(int n) { assert n == 6; return this; }
        public Builder setAudioFormat(AudioFormat f) {
            assert f.rate == 16000 && f.channel == 16 && f.encoding == 2;
            return this;
        }
        public Builder setBufferSizeInBytes(int n) { assert n >= 64000; return this; }
        public Builder setContext(Context c) {
            assert Build.VERSION.SDK_INT >= 31;
            r.context = c;
            return this;
        }
        public AudioRecord build() { last = r; return r; }
    }
}
JAVA
printf '%s\n' 'package dev.tinyasr.app; class Transcriber {static final int MAX_SAMPLES=28800000;}' > "$tmp/dev/tinyasr/app/Transcriber.java"
cat > "$tmp/dev/tinyasr/app/MicCaptureTest.java" <<'JAVA'
package dev.tinyasr.app;
import android.content.Context;
import android.media.AudioRecord;
import android.os.Build;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
public class MicCaptureTest {
    public static void main(String[] args) throws Exception {
        Context caller = new Context();
        for (int api : new int[]{23, 30, 31, 34}) {
            Build.VERSION.SDK_INT = api;
            for (boolean attributed : new boolean[]{false, true}) {
                MicCapture mic = new MicCapture();
                CountDownLatch captured = new CountDownLatch(1);
                MicCapture.Sink sink = (pcm, length, level) -> {
                    if (length == 3200 && level == 0) captured.countDown();
                };
                if (attributed) mic.start(caller, sink); else mic.start(sink);
                assert mic.isRunning();
                assert captured.await(5, TimeUnit.SECONDS);
                assert AudioRecord.last.context == (attributed && api >= 31 ? caller : null);
                mic.stop();
                assert !mic.isRunning() && AudioRecord.last.released && !AudioRecord.last.started;
            }
        }
        for (int failure : new int[]{1, 2}) {
            AudioRecord.failureMode = failure;
            MicCapture mic = new MicCapture();
            try {
                mic.start(caller, (pcm, length, level) -> {});
                throw new AssertionError("failed microphone was accepted");
            } catch (RuntimeException e) {
                assert failure == 1 ? e instanceof SecurityException : e instanceof IllegalStateException;
                assert !mic.isRunning() && AudioRecord.last.released;
            }
            mic.stop();
        }
        AudioRecord.failureMode = 3; AudioRecord.reads = 0;
        MicCapture broken = new MicCapture();
        CountDownLatch failed = new CountDownLatch(1);
        broken.start(caller, (pcm,n,l) -> {throw new AssertionError("failed read delivered");}, e -> failed.countDown());
        assert failed.await(5, TimeUnit.SECONDS);
        broken.stop();
        assert !broken.isRunning() && AudioRecord.last.released;
        assert AudioRecord.reads == 1 : "runtime error retried";
        AudioRecord.failureMode = 0; AudioRecord.reads = 0;
        Build.VERSION.SDK_INT=34;
        MicCapture blocked = new MicCapture(); CountDownLatch silenced = new CountDownLatch(1);
        blocked.start(caller,(p,n,l)->{},e->silenced.countDown());
        AudioRecord.last.monitor.onRecordingConfigChanged(java.util.Collections.singletonList(new android.media.AudioRecordingConfiguration()));
        assert silenced.await(5,TimeUnit.SECONDS) : "policy silence was hidden";
        blocked.stop(); assert AudioRecord.last.released;
        AudioRecord.reads=0;
        AudioRecord.readEntered = new CountDownLatch(1); AudioRecord.readRelease = new CountDownLatch(1);
        OpusRecorder writer = new OpusRecorder();
        java.io.File file = java.io.File.createTempFile("record-error-", ".ogg");
        try {
            CountDownLatch writeFailed = new CountDownLatch(1);
            writer.start(file, 24000, e -> writeFailed.countDown());
            assert AudioRecord.readEntered.await(5, TimeUnit.SECONDS);
            var field = OpusRecorder.class.getDeclaredField("writer"); field.setAccessible(true);
            Object ogg = field.get(writer);
            var out = ogg.getClass().getDeclaredField("out"); out.setAccessible(true);
            ((java.io.FileOutputStream) out.get(ogg)).close();
            AudioRecord.readRelease.countDown(); // the next full page write fails
            assert writeFailed.await(5, TimeUnit.SECONDS);
            try { writer.stop(); throw new AssertionError("writer error hidden"); }
            catch (java.io.IOException expected) { }
            assert !writer.isRecording() && file.length() > 0 : "partial recording was removed";
        } finally { AudioRecord.readRelease.countDown(); file.delete(); }
        AudioRecord.reads = 0; AudioRecord.readEntered = null;
        OpusRecorder tapped = new OpusRecorder();
        java.io.File captioned = java.io.File.createTempFile("record-tap-", ".ogg");
        java.util.concurrent.atomic.AtomicInteger heard = new java.util.concurrent.atomic.AtomicInteger();
        tapped.tap = (pcm, length, level) -> { if (heard.incrementAndGet() == 3) throw new IllegalStateException("captions failed"); };
        tapped.start(captioned, 24000, e -> {throw new AssertionError(e);});
        for (int i = 0; i < 500 && tapped.tap != null; i++) Thread.sleep(10);
        assert heard.get() == 3 && tapped.tap == null && tapped.isRecording() : "a failing caption tap stopped the recording";
        assert tapped.stop() != null && captioned.length() > 0;
        captioned.delete();
        OpusRecorder idle = new OpusRecorder();
        AudioRecord.failureMode = 4; // the microphone delivers no audio before Stop
        java.io.File empty = java.io.File.createTempFile("record-empty-", ".ogg");
        idle.start(empty, 24000, e -> {throw new AssertionError(e);});
        assert idle.stop() == null && !empty.exists() : "an empty recording was kept";
        assert idle.stop() == null : "Stop without a recording returned the previous file";
        AudioRecord.failureMode = 0;
        AudioRecord.reads = 0;
        AudioRecord.readEntered = new CountDownLatch(1); AudioRecord.readRelease = new CountDownLatch(1);
        MicCapture delayed = new MicCapture(); CountDownLatch late = new CountDownLatch(1);
        delayed.start(caller, (pcm, length, level) -> { if (!delayed.isRunning()) late.countDown(); }, e -> {throw new AssertionError(e);});
        assert AudioRecord.readEntered.await(5, TimeUnit.SECONDS);
        try { delayed.stop(); throw new AssertionError("held microphone read was not reported"); }
        catch (IllegalStateException expected) { assert expected.getMessage().contains("did not stop"); }
        finally { AudioRecord.readRelease.countDown(); }
        assert late.await(5, TimeUnit.SECONDS) : "late-read fixture did not exercise the capture generation boundary";
        delayed.stop(); assert AudioRecord.last.released;
        System.out.println("MicCapture attribution, startup/runtime failure, release, Stop and delayed-read boundary checks passed");
    }
}
JAVA
javac -d "$tmp/classes" "$tmp/android/util/"*.java "$tmp/android/annotation/"*.java "$tmp/android/content/"*.java \
    "$tmp/android/media/"*.java "$tmp/android/os/"*.java "$tmp/dev/tinyasr/app/"*.java \
    "$root/app/src/main/java/dev/tinyasr/app/MicCapture.java" "$root/app/src/main/java/dev/tinyasr/app/OpusRecorder.java" \
    "$root/app/src/main/java/dev/tinyasr/app/OggOpusWriter.java" "$root/app/src/main/java/dev/tinyasr/app/Opus.java"
"$root/scripts/build-host-opus.sh" "$tmp/native"
java -ea -Djava.library.path="$tmp/native" -cp "$tmp/classes" dev.tinyasr.app.MicCaptureTest
