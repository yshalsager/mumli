package dev.tinyasr.app;

import java.io.IOException;

/** The bundled libopus encoder for recordings: 16 kHz mono PCM16LE in 20 ms frames. */
final class Opus implements AutoCloseable {
    static final int FRAME_BYTES = 640;

    static { System.loadLibrary("tinyasr_jni"); }

    private long handle;

    Opus(int bitrate) throws IOException {
        handle = nativeNew(bitrate);
        if (handle == 0) throw new IOException("cannot start the Opus encoder");
    }

    /** Encoder delay in 16 kHz samples. */
    int lookahead() throws IOException {
        int samples = nativeLookahead(handle);
        if (samples < 0) throw new IOException("cannot read the Opus encoder delay");
        return samples;
    }

    /** Encodes one FRAME_BYTES frame; returns the packet length written to out. */
    int encode(byte[] frame, byte[] out) throws IOException {
        int n = nativeEncode(handle, frame, out);
        if (n < 0) throw new IOException("Opus encoding failed (" + n + ")");
        return n;
    }

    @Override public void close() {
        nativeFree(handle);
        handle = 0;
    }

    private static native long nativeNew(int bitrate);
    private static native int nativeLookahead(long handle);
    private static native int nativeEncode(long handle, byte[] frame, byte[] out);
    private static native void nativeFree(long handle);
}
