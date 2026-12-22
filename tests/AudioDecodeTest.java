package dev.tinyasr.app;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.Arrays;

public final class AudioDecodeTest {
    static void same(float[] a, float[] b) {
        assert a.length == b.length : a.length + " != " + b.length;
        for (int i = 0; i < a.length; i++) assert Math.abs(a[i] - b[i]) < 0.00001 : "sample " + i;
    }
    static byte[] stereo(int rate, int encoding) {
        ByteBuffer b = ByteBuffer.allocate(rate * 2 * (encoding == 4 ? 4 : 2)).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < rate; i++) {
            float v = (float) Math.sin(i * 0.04) / 4;
            if (encoding == 4) b.putFloat(v).putFloat(-v);
            else { short s = (short) (v * 32768); b.putShort(s).putShort((short) -s); }
        }
        return b.array();
    }
    static File wav(File dir, int rate, int channels, int bits, int format, byte[] pcm) throws Exception {
        File file = File.createTempFile("audio-", ".wav", dir);
        byte[] header = WavRecorder.header(pcm.length);
        ByteBuffer b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(20, (short) format).putShort(22, (short) channels).putInt(24, rate)
                .putInt(28, rate * channels * bits / 8).putShort(32, (short) (channels * bits / 8))
                .putShort(34, (short) bits);
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(header); out.write(pcm); }
        return file;
    }
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        for (int rate : new int[]{8000, 16000, 44100, 48000}) {
            for (int encoding : new int[]{2, 4}) {
                byte[] input = stereo(rate, encoding);
                Transcriber.PcmDecoder whole = new Transcriber.PcmDecoder(rate, 2, encoding);
                whole.write(ByteBuffer.wrap(input));
                same(whole.finish(), new float[16000]);
                Transcriber.PcmDecoder split = new Transcriber.PcmDecoder(rate, 2, encoding);
                for (int offset = 0; offset < input.length; offset += 997) {
                    split.write(ByteBuffer.wrap(input, offset, Math.min(997, input.length - offset)));
                }
                same(whole.finish(), split.finish());
                same(whole.finish(), Transcriber.decode(wav(dir, rate, 2, encoding == 4 ? 32 : 16,
                        encoding == 4 ? 3 : 1, input)));
            }
        }
        File progressWav = wav(dir, 48000, 2, 16, 1, stereo(48000, 2));
        java.util.List<Integer> percentages = new java.util.ArrayList<>();
        Transcriber.decode(progressWav, new Transcriber.Cancellation(), (decoding, percent) -> {
            assert decoding; percentages.add(percent);
        });
        assert percentages.get(0) == -1 && percentages.get(percentages.size() - 1) == 100;
        assert percentages.stream().anyMatch(p -> p > 0 && p < 100) : "WAV progress never advanced";
        for (int i = 1; i < percentages.size(); i++) assert percentages.get(i) >= percentages.get(i - 1);
        Transcriber.Cancellation duringDecode = new Transcriber.Cancellation();
        try {
            Transcriber.decode(progressWav, duringDecode, (decoding, percent) -> { if (percent > 0) duringDecode.cancelled = true; });
            throw new AssertionError("in-flight decode ignored cancellation");
        } catch (InterruptedIOException expected) { }
        // A non-zero ramp verifies interpolation and continuity across buffer boundaries.
        for (int rate : new int[]{8000, 16000, 44100, 48000}) {
            byte[] pcm = new byte[rate * 2];
            ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < rate; i++) b.putShort((short) (i % 20000));
            Transcriber.PcmDecoder d = new Transcriber.PcmDecoder(rate, 1, 2);
            for (int i = 0; i < pcm.length; i += 17) d.write(ByteBuffer.wrap(pcm, i, Math.min(17, pcm.length - i)));
            float[] result = d.finish();
            assert result.length == 16000;
            for (int i = 0; i < result.length; i++) {
                double pos = i * (double) rate / 16000;
                int a = (int) pos, c = Math.min(a + 1, rate - 1);
                float expected = (float) (((a % 20000) * (1 - (pos - a)) + (c % 20000) * (pos - a)) / 32768);
                assert Math.abs(result[i] - expected) < 0.00001 : "interpolation";
            }
        }
        File interrupted = new File(dir, "interrupted.wav");
        try (FileOutputStream out = new FileOutputStream(interrupted)) {
            out.write(WavRecorder.header(-1)); out.write(new byte[3200]);
        }
        assert Transcriber.decode(interrupted).length == 1600 : "unknown-length capture is unreadable";
        WavRecorder.recover(interrupted);
        assert Transcriber.decode(interrupted).length == 1600;
        try (RandomAccessFile saved = new RandomAccessFile(interrupted,"r")) {
            saved.seek(40); assert Integer.reverseBytes(saved.readInt()) == 3200;
        }
        // Upgrade recovery also handles recordings created with the former zero-length header.
        try (RandomAccessFile saved = new RandomAccessFile(interrupted,"rw")) {
            saved.seek(40); saved.writeInt(0);
        }
        WavRecorder.recover(interrupted);
        assert Transcriber.decode(interrupted).length == 1600;
        File longWav = wav(dir, 48000, 2, 16, 1, new byte[0]);
        try (RandomAccessFile f = new RandomAccessFile(longWav, "rw")) {
            long bytes = 1801L * 48000 * 4;
            f.setLength(44 + bytes); // sparse: validates the limit without allocating decoded audio
            f.seek(40); f.writeInt(Integer.reverseBytes((int) bytes));
        }
        try { Transcriber.decode(longWav); throw new AssertionError("duration limit missing"); }
        catch (IOException expected) { assert expected.getMessage().contains("30 minutes"); }
        // transcribe() path: the same >30 min file streams through in whole chunks with nothing lost.
        long[] streamed = {0, 0};
        Transcriber.decode(longWav, new Transcriber.Cancellation(), null, (pcm, n) -> {
            assert n == Transcriber.CHUNK || streamed[1] == 0 : "short chunk before the end";
            if (n != Transcriber.CHUNK) streamed[1] = 1;
            streamed[0] += n;
        });
        assert streamed[0] == 1801L * 16000 : streamed[0];
        File truncated = wav(dir, 16000, 1, 16, 1, new byte[8]);
        try (RandomAccessFile f = new RandomAccessFile(truncated, "rw")) { f.setLength(45); }
        try { Transcriber.decode(truncated); throw new AssertionError("truncated WAV accepted"); }
        catch (IOException expected) { }
        Transcriber.Cancellation cancel = new Transcriber.Cancellation(); cancel.cancelled = true;
        try { Transcriber.decode(truncated, cancel); throw new AssertionError("cancel ignored"); }
        catch (InterruptedIOException expected) { }
        System.out.println("Streaming PCM/stereo/float/resampling, WAV bounds, early duration, chunked streaming and cancellation passed");
    }
}
