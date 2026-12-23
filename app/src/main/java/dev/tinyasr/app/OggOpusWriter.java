package dev.tinyasr.app;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Encodes 16 kHz mono PCM16LE to an Ogg Opus file (RFC 7845). Each page holds
 * about a second and goes straight to the file, so a killed recording still
 * plays and transcribes up to its last full page.
 */
final class OggOpusWriter implements Closeable {
    private static final int PACKET_SAMPLES = 960; // one 20 ms frame at Opus's 48 kHz granule rate
    private static final int PAGE_PACKETS = 50;
    private static final int[] CRC = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int r = i << 24;
            for (int j = 0; j < 8; j++) r = (r & 0x80000000) != 0 ? (r << 1) ^ 0x04c11db7 : r << 1;
            CRC[i] = r;
        }
    }

    private final Opus encoder;
    private final FileOutputStream out;
    private final int serial = new java.util.Random().nextInt();
    private final int preSkip; // encoder delay in 48 kHz samples
    private final byte[] frame = new byte[Opus.FRAME_BYTES];
    private final byte[] packet = new byte[1275];
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private final ByteArrayOutputStream lacing = new ByteArrayOutputStream();
    private int filled, sequence, packets;
    private long samples, granule;

    OggOpusWriter(File file, int bitrate) throws IOException {
        encoder = new Opus(bitrate);
        FileOutputStream opened = null;
        try {
            preSkip = encoder.lookahead() * 3;
            out = opened = new FileOutputStream(file);
            ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
            head.put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 1)
                    .putShort((short) preSkip).putInt(16000).putShort((short) 0).put((byte) 0);
            page(head.array(), new byte[]{19}, 0x02, 0);
            byte[] vendor = "Mumli".getBytes(StandardCharsets.US_ASCII);
            ByteBuffer tags = ByteBuffer.allocate(8 + 4 + vendor.length + 4).order(ByteOrder.LITTLE_ENDIAN);
            tags.put("OpusTags".getBytes(StandardCharsets.US_ASCII)).putInt(vendor.length).put(vendor).putInt(0);
            page(tags.array(), new byte[]{(byte) tags.capacity()}, 0, 0);
        } catch (IOException | RuntimeException error) {
            if (opened != null) try { opened.close(); } catch (IOException close) { error.addSuppressed(close); }
            encoder.close();
            throw error;
        }
    }

    /** Audio written so far, in 16 kHz samples. */
    long samples() { return samples; }

    void write(byte[] pcm, int length) throws IOException {
        for (int at = 0; at < length; ) {
            int n = Math.min(frame.length - filled, length - at);
            System.arraycopy(pcm, at, frame, filled, n);
            filled += n; at += n;
            if (filled == frame.length) { encodeFrame(); filled = 0; }
        }
        samples += length / 2;
    }

    /** Encodes the tail and the encoder delay, then ends the stream so players drop the padding; close() still follows. */
    void finish() throws IOException {
        long end = preSkip + samples * 3;
        if (filled > 0 || granule < end) {
            Arrays.fill(frame, filled, frame.length, (byte) 0);
            encodeFrame();
            Arrays.fill(frame, (byte) 0);
            while (granule < end) encodeFrame();
        }
        flush(0x04, Math.min(granule, end));
        out.getFD().sync();
    }

    @Override public void close() throws IOException {
        try { out.close(); } finally { encoder.close(); }
    }

    private void encodeFrame() throws IOException {
        int length = encoder.encode(frame, packet);
        // A full page is written only once another packet exists, so finish() always has one for its end-of-stream page.
        if (packets == PAGE_PACKETS || lacing.size() + length / 255 + 1 > 255) flush(0, granule);
        body.write(packet, 0, length);
        for (int left = length; ; left -= 255) {
            lacing.write(Math.min(left, 255));
            if (left < 255) break;
        }
        packets++;
        granule += PACKET_SAMPLES;
    }

    private void flush(int flags, long position) throws IOException {
        page(body.toByteArray(), lacing.toByteArray(), flags, position);
        body.reset(); lacing.reset(); packets = 0;
    }

    private void page(byte[] data, byte[] segments, int flags, long position) throws IOException {
        ByteBuffer page = ByteBuffer.allocate(27 + segments.length + data.length).order(ByteOrder.LITTLE_ENDIAN);
        page.put("OggS".getBytes(StandardCharsets.US_ASCII)).put((byte) 0).put((byte) flags).putLong(position)
                .putInt(serial).putInt(sequence++).putInt(0).put((byte) segments.length).put(segments).put(data);
        byte[] bytes = page.array();
        int crc = 0;
        for (byte b : bytes) crc = (crc << 8) ^ CRC[((crc >>> 24) ^ b) & 0xff];
        page.putInt(22, crc);
        out.write(bytes);
    }
}
