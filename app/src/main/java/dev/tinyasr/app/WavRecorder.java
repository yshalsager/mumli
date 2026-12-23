package dev.tinyasr.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Repairs WAV recordings made before recordings became Ogg Opus. */
public final class WavRecorder {
    private WavRecorder() {}

    /** Repairs only this recorder's fixed PCM header, never arbitrary imported WAVs. */
    static void recover(File file) throws IOException {
        if (!file.getName().endsWith(".wav")) return; // Ogg pages need no repair.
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
            if (java.util.Arrays.equals(actual, header(saved))) return; // already repaired: no rewrite or flush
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
