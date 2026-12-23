package dev.tinyasr.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Checks recordings are valid Ogg Opus, keep their exact length and survive being cut off mid-page. */
public final class OggOpusTest {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("ogg-opus-").toFile();
        int samples = 16000 * 3 + 1234; // not a whole number of frames
        byte[] pcm = speechLike(samples);
        File file = new File(dir, "tone.ogg");
        try (OggOpusWriter writer = new OggOpusWriter(file, 24000)) {
            for (int at = 0; at < pcm.length; at += 3200) writer.write(java.util.Arrays.copyOfRange(pcm, at, Math.min(pcm.length, at + 3200)), Math.min(3200, pcm.length - at));
            assert writer.samples() == samples;
            writer.finish();
        }
        List<byte[]> packets = new ArrayList<>();
        int preSkip = verify(Files.readAllBytes(file.toPath()), samples, packets);
        assert new String(packets.get(1), 0, 8, "US-ASCII").equals("OpusTags");
        assert (packets.size() - 2) * 960L >= preSkip + samples * 3L : "encoder delay was not flushed";
        long size = file.length();
        assert size < 3.4 * 24000 / 8 * 1.15 : "file is larger than the bitrate allows: " + size;

        // Pages never exceed 255 segments, even when packets are large.
        File loud = new File(dir, "loud.ogg");
        byte[] noise = new byte[16000 * 2 * 4];
        new java.util.Random(1).nextBytes(noise);
        try (OggOpusWriter big = new OggOpusWriter(loud, 32000)) {
            big.write(noise, noise.length);
            big.finish();
        }
        verify(Files.readAllBytes(loud.toPath()), 16000 * 4, new ArrayList<>());

        if (ffmpeg()) {
            byte[] decoded = decode(file);
            assert decoded.length / 2 == samples : "decoded " + decoded.length / 2 + " samples, wrote " + samples;
            double in = rms(pcm), out = rms(decoded);
            assert Math.abs(out - in) < in * 0.2 : "level changed from " + in + " to " + out;
            // A recording killed mid-page still decodes up to its last whole page.
            File cut = new File(dir, "cut.ogg");
            byte[] bytes = Files.readAllBytes(file.toPath());
            Files.write(cut.toPath(), java.util.Arrays.copyOf(bytes, bytes.length * 3 / 4));
            assert decode(cut).length / 2 >= 16000 : "a cut-off recording lost its audio";
            System.out.println("Ogg Opus pages, length, decoding and cut-off recovery checks passed");
        } else {
            System.out.println("Ogg Opus page checks passed; ffmpeg not found, decoding checks skipped");
        }
        for (File f : dir.listFiles()) f.delete();
        dir.delete();
    }

    /** Validates every page and returns the pre-skip; collects the packets. */
    static int verify(byte[] data, long samples, List<byte[]> packets) {
        ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int sequence = 0, serial = 0, preSkip = -1;
        long lastGranule = 0;
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        while (in.hasRemaining()) {
            int start = in.position();
            assert in.getInt() == 0x5367674f : "missing OggS at " + start;
            assert in.get() == 0;
            int flags = in.get();
            long granule = in.getLong();
            int pageSerial = in.getInt();
            assert in.getInt() == sequence : "page out of order";
            int crc = in.getInt();
            int count = in.get() & 0xff;
            int bodyBytes = 0;
            byte[] lacing = new byte[count];
            in.get(lacing);
            for (byte b : lacing) bodyBytes += b & 0xff;
            byte[] page = java.util.Arrays.copyOfRange(data, start, start + 27 + count + bodyBytes);
            page[22] = page[23] = page[24] = page[25] = 0;
            assert crc(page) == crc : "bad CRC on page " + sequence;
            if (sequence == 0) serial = pageSerial;
            assert pageSerial == serial;
            assert ((flags & 2) != 0) == (sequence == 0) : "beginning-of-stream flag misplaced";
            boolean last = start + 27 + count + bodyBytes == data.length;
            assert ((flags & 4) != 0) == last : "end-of-stream flag misplaced";
            assert (flags & 1) == 0 : "packets never continue across pages";
            assert granule >= lastGranule;
            lastGranule = granule;
            for (byte b : lacing) {
                packet.write(data, in.position(), b & 0xff);
                in.position(in.position() + (b & 0xff));
                if ((b & 0xff) < 255) { packets.add(packet.toByteArray()); packet.reset(); }
            }
            if (sequence == 0) {
                ByteBuffer head = ByteBuffer.wrap(packets.get(0)).order(ByteOrder.LITTLE_ENDIAN);
                assert new String(packets.get(0), 0, 8, java.nio.charset.StandardCharsets.US_ASCII).equals("OpusHead");
                assert head.get(8) == 1 && head.get(9) == 1 && head.getInt(12) == 16000;
                preSkip = head.getShort(10) & 0xffff;
            }
            sequence++;
        }
        assert lastGranule == preSkip + samples * 3 : "final granule " + lastGranule + " does not end the audio exactly";
        return preSkip;
    }

    static int crc(byte[] bytes) {
        int crc = 0;
        for (byte b : bytes) {
            crc ^= (b & 0xff) << 24;
            for (int i = 0; i < 8; i++) crc = (crc & 0x80000000) != 0 ? (crc << 1) ^ 0x04c11db7 : crc << 1;
        }
        return crc;
    }

    static byte[] speechLike(int samples) {
        ByteBuffer out = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            double t = i / 16000.0, envelope = 0.5 + 0.5 * Math.sin(2 * Math.PI * 3 * t);
            double v = Math.sin(2 * Math.PI * 180 * t) + 0.5 * Math.sin(2 * Math.PI * 720 * t) + 0.3 * Math.sin(2 * Math.PI * 2400 * t);
            out.putShort((short) (v * envelope * 6000));
        }
        return out.array();
    }

    static double rms(byte[] pcm) {
        ByteBuffer in = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        double sum = 0; int n = pcm.length / 2;
        for (int i = 0; i < n; i++) { double v = in.getShort(); sum += v * v; }
        return Math.sqrt(sum / n);
    }

    static boolean ffmpeg() {
        try { return new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start().waitFor() == 0; }
        catch (Exception missing) { return false; }
    }

    static byte[] decode(File file) throws Exception {
        Process p = new ProcessBuilder("ffmpeg", "-v", "quiet", "-i", file.getPath(), "-f", "s16le", "-ac", "1", "-ar", "16000", "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] out = p.getInputStream().readAllBytes();
        p.waitFor();
        return out;
    }
}
