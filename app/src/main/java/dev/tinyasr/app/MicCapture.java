package dev.tinyasr.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Process;

/**
 * A live capture: the microphone is read on a plain thread and every 100 ms
 * chunk is handed to {@link Sink#onChunk} together with its level. The engine
 * call itself happens on the engine thread, so this class never blocks on it
 * for long: the sink may drop chunks if the recognizer falls behind.
 */
public final class MicCapture {

    private static final int RATE = 16000;

    public interface Sink {
        /** pcm is {@code length} bytes of 16 kHz mono PCM16LE; level is 0..1. */
        void onChunk(byte[] pcm, int length, float level);
    }

    public interface Failure { void onError(RuntimeException error); }

    private volatile AudioRecord record;
    private Thread thread;
    private volatile boolean running;

    /** Throws when the microphone is unavailable or access is denied. */
    public void start(final Sink sink) {
        start(null, sink);
    }

    /** The speech service supplies a context attributed to its calling app. */
    @SuppressLint("MissingPermission")
    public void start(Context context, final Sink sink) {
        start(context, sink, error -> android.util.Log.e("tinyasr", "microphone failed", error));
    }

    @SuppressLint("MissingPermission")
    public void start(Context context, final Sink sink, Failure failure) {
        if (thread != null && thread.isAlive()) throw new IllegalStateException("microphone is still active");
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            min = 16384;
        }
        AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(Math.max(min, RATE * 2 * 2)); // 2 s of room
        if (Build.VERSION.SDK_INT >= 31 && context != null) {
            builder.setContext(context);
        }
        if (Build.VERSION.SDK_INT >= 30) builder.setPrivacySensitive(true);
        record = builder.build();
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            record = null;
            throw new IllegalStateException("microphone unavailable");
        }
        final AudioRecord source = record;
        final java.util.concurrent.atomic.AtomicBoolean silenced = new java.util.concurrent.atomic.AtomicBoolean();
        final android.media.AudioManager.AudioRecordingCallback monitor = Build.VERSION.SDK_INT >= 29
                ? new android.media.AudioManager.AudioRecordingCallback() {
                    @Override public void onRecordingConfigChanged(java.util.List<android.media.AudioRecordingConfiguration> configs) {
                        for (android.media.AudioRecordingConfiguration config : configs) {
                            if (config.isClientSilenced()) {
                                silenced.set(true);
                                try { source.stop(); } catch (IllegalStateException ignored) { }
                            }
                        }
                    }
                } : null;
        try {
            if (Build.VERSION.SDK_INT >= 29) source.registerAudioRecordingCallback(Runnable::run, monitor);
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("microphone did not start");
            }
        } catch (RuntimeException e) {
            if (Build.VERSION.SDK_INT >= 29) source.unregisterAudioRecordingCallback(monitor);
            record.release();
            record = null;
            throw e;
        }
        running = true;
        thread = new Thread(() -> {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
                byte[] buf = new byte[Engine.CHUNK_SAMPLES * 2];
                while (running) {
                    int n = source.read(buf, 0, buf.length);
                    if (silenced.get() && running) throw new IllegalStateException("microphone silenced by Android or another app");
                    if (n < 0) {
                        if (running) throw new IllegalStateException("microphone read failed: " + n);
                        break;
                    }
                    if (n == 0) { java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L); continue; }
                    sink.onChunk(buf, n, level(buf, n));
                }
            } catch (RuntimeException error) {
                if (running) failure.onError(error);
            } finally {
                running = false;
                try {
                    if (Build.VERSION.SDK_INT >= 29) source.unregisterAudioRecordingCallback(monitor);
                } finally { source.release(); }
                if (record == source) record = null;
            }
        }, "tinyasr-mic");
        thread.start();
    }

    public boolean isRunning() {
        return running;
    }

    public void stop() {
        running = false;
        AudioRecord source = record;
        if (source != null) {
            try { source.stop(); } catch (IllegalStateException ignored) { }
        }
        Thread capture = thread;
        if (capture != null && capture != Thread.currentThread()) {
            try { capture.join(2000); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            if (capture.isAlive()) throw new IllegalStateException("microphone did not stop");
            thread = null;
        }
    }

    private static float level(byte[] pcm16, int length) {
        double sum = 0;
        int samples = length / 2;
        for (int i = 0; i < samples; i++) {
            int lo = pcm16[2 * i] & 0xff;
            int hi = pcm16[2 * i + 1];
            int v = (hi << 8) | lo;
            double x = v / 32768.0;
            sum += x * x;
        }
        if (samples == 0) {
            return 0;
        }
        double rms = Math.sqrt(sum / samples);
        double db = 20 * Math.log10(rms + 1e-7);
        return (float) Math.max(0, Math.min(1, (db + 50) / 40));
    }
}
