package dev.tinyasr.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** A durable WAV writer; MicCapture owns all microphone acquisition and cleanup. */
public final class WavRecorder {
    private final MicCapture mic = new MicCapture();
    private RandomAccessFile writer;
    private File file;
    private long dataBytes;
    private volatile IOException failure;

    public boolean isRecording() { return writer != null; }

    public void start(File out, MicCapture.Failure onError) throws IOException {
        if (writer != null) throw new IOException("previous recording has not been closed");
        file = out;
        dataBytes = 0;
        failure = null;
        writer = new RandomAccessFile(out, "rw");
        try {
            writer.setLength(0);
            writer.write(header(-1)); // A killed process leaves a readable unknown-length WAV.
            mic.start(null, (pcm, length, level) -> {
                try {
                    if (dataBytes + length > (long) Transcriber.MAX_SAMPLES * 2) {
                        throw new IOException("recording reached the 30-minute limit; audio was saved");
                    }
                    writer.write(pcm, 0, length);
                    dataBytes += length;
                } catch (IOException error) {
                    failure = error;
                    throw new IllegalStateException(error.getMessage(), error);
                }
            }, error -> {
                if (failure == null) failure = new IOException(error.getMessage(), error);
                onError.onError(error);
            });
        } catch (IOException | RuntimeException error) {
            try { writer.close(); } catch (IOException close) { error.addSuppressed(close); }
            writer = null;
            throw error;
        }
    }

    /** Keeps the partial file and reports any capture, write or finalization failure. */
    public File stop() throws IOException {
        if (writer == null) return file;
        mic.stop();
        try { writer.close(); } catch (IOException error) { failure = error; }
        writer = null;
        try { recover(file); }
        catch (IOException error) {
            failure = error;
        }
        if (failure != null) throw failure;
        return file;
    }

    /** Repairs only this recorder's fixed PCM header, never arbitrary imported WAVs. */
    static void recover(File file) throws IOException {
        long stamp = file.lastModified();
        try (RandomAccessFile patch = new RandomAccessFile(file, "rw")) {
            if (patch.length() < 44) throw new IOException("recording header is incomplete");
            byte[] actual = new byte[44], expected = header(0);
            patch.readFully(actual);
            for (int i = 0; i < 40; i++) {
                if (i >= 4 && i < 8) continue;
                if (actual[i] != expected[i]) throw new IOException("not a recorder-owned PCM WAV");
            }
            long saved = (patch.length() - 44) & ~1L;
            if (saved > 0x7ffff000L) throw new IOException("recording is too large for WAV recovery");
            patch.seek(0);
            patch.write(header(saved));
            patch.getFD().sync();
        }
        file.setLastModified(stamp);
    }

    static byte[] header(long bytes) {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R','I','F','F'}).putInt(bytes < 0 ? -1 : (int) bytes + 36);
        b.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16);
        b.putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000);
        b.putShort((short) 2).putShort((short) 16);
        b.put(new byte[]{'d','a','t','a'}).putInt((int) bytes);
        return b.array();
    }
}
