package dev.tinyasr.app;

import java.io.File;
import java.io.IOException;

/** Records the microphone to Ogg Opus; MicCapture owns all microphone acquisition and cleanup. */
public final class OpusRecorder {
    /** Small, Standard and High, in bits per second. */
    static final int[] BITRATES = {16000, 24000, 32000};

    private final MicCapture mic = new MicCapture();
    private volatile OggOpusWriter writer; // read by the UI thread
    private File file;
    private volatile IOException failure;
    /** Also receives the audio, for live captions; it must not block and its failures never stop the recording. */
    volatile MicCapture.Sink tap;

    public boolean isRecording() { return writer != null; }

    public void start(File out, int bitrate, MicCapture.Failure onError) throws IOException {
        if (writer != null) throw new IOException("previous recording has not been closed");
        file = out;
        failure = null;
        writer = new OggOpusWriter(out, bitrate);
        try {
            mic.start(null, (pcm, length, level) -> {
                // No length cap: files stream into the engine, and a full disk fails this write and keeps the audio.
                try {
                    writer.write(pcm, length);
                } catch (IOException error) {
                    failure = error;
                    throw new IllegalStateException(error.getMessage(), error);
                }
                MicCapture.Sink captions = tap;
                if (captions != null) {
                    try { captions.onChunk(pcm, length, level); }
                    catch (RuntimeException ignored) { tap = null; } // captions are optional; the audio is already saved
                }
            }, error -> {
                if (failure == null) failure = new IOException(error.getMessage(), error);
                onError.onError(error);
            });
        } catch (RuntimeException error) {
            try { writer.close(); } catch (IOException close) { error.addSuppressed(close); }
            writer = null;
            throw error;
        }
    }

    /**
     * Ends the file and reports any capture, encode or write failure; the partial
     * file is kept. Returns null, and removes the file, when nothing was captured.
     */
    public File stop() throws IOException {
        if (writer == null) return null; // Stop before Start ran: nothing was recorded.
        mic.stop();
        long samples = writer.samples();
        try { writer.finish(); }
        catch (IOException error) { if (failure == null) failure = error; }
        finally {
            try { writer.close(); } catch (IOException error) { if (failure == null) failure = error; }
            writer = null;
        }
        if (failure != null) throw failure;
        if (samples == 0) { file.delete(); return null; }
        return file;
    }
}
