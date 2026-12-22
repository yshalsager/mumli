package dev.tinyasr.app;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;
import org.json.JSONArray;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Decodes 16 kHz mono audio and streams it through the engine's full-context file pass. */
public final class Transcriber {
    private static final int RATE = 16000;
    /** Whole-file decode() limit (also the recorder's limit); transcribe() streams any length instead. */
    static final int MAX_SAMPLES = 30 * 60 * RATE;
    /** transcribe() pushes decoded audio to the engine in chunks of this many samples. */
    static final int CHUNK = RATE;

    /** Receives each decoded chunk; the array is reused afterwards. */
    interface Sink { void accept(float[] pcm, int n) throws Exception; }

    public static final class Cancellation {
        public volatile boolean cancelled;
        void check() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("transcription cancelled");
            }
        }
    }

    public static final class Result {
        public final String text, detectedLang;
        public final long decodeMs, runMs;
        Result(String text, String detectedLang, long decodeMs, long runMs) {
            this.text = text; this.detectedLang = detectedLang;
            this.decodeMs = decodeMs; this.runMs = runMs;
        }
    }

    public interface Progress { void update(boolean decoding, int percent); }

    private Transcriber() {}

    private static void report(Progress progress, boolean decoding, int percent) {
        if (progress != null) progress.update(decoding, percent);
    }

    public static Result transcribe(long models, File audio, String lang, Cancellation cancel, Progress progress) throws Exception {
        cancel.check();
        long t0 = System.currentTimeMillis();
        TinyAsr.nativePinFast();
        long fh = TinyAsr.nativeFileNew(models, lang, 0);
        if (fh == 0) throw new IOException("the engine rejected language '" + lang + "'");
        StringBuilder text = new StringBuilder();
        long[] samples = {0}, runMs = {0};
        int[] last = {-1};
        // The tail after finish counts only the engine's share, which can trail the decoder's 99%: never step back.
        Progress shown = (decoding, percent) -> { if (percent >= last[0]) { last[0] = percent; report(progress, decoding, percent); } };
        try {
            // Decoding and recognition interleave, so the decoder's share of the file is the overall progress.
            decode(audio, cancel, (decoding, percent) -> shown.update(false, Math.min(99, percent)), (pcm, n) -> {
                long start = System.currentTimeMillis();
                samples[0] += n;
                TinyAsr.nativeFilePush(fh, pcm, n);
                drain(fh, text, cancel, null);
                runMs[0] += System.currentTimeMillis() - start;
            });
            if (samples[0] == 0) throw new IOException("could not decode " + audio.getName());
            long start = System.currentTimeMillis();
            TinyAsr.nativeFileFinish(fh);
            drain(fh, text, cancel, shown);
            runMs[0] += System.currentTimeMillis() - start;
            report(progress, false, 100);
            return new Result(text.toString(), TinyAsr.nativeFileLang(fh), System.currentTimeMillis() - t0 - runMs[0], runMs[0]);
        } finally {
            TinyAsr.nativeFileFree(fh);
        }
    }

    /** Appends every piece the engine has ready; with progress, also reports its share of the pushed audio. */
    private static void drain(long fh, StringBuilder text, Cancellation cancel, Progress progress) throws Exception {
        while (true) {
            cancel.check();
            String chunk = TinyAsr.nativeFileNext(fh);
            cancel.check();
            if (chunk == null) return;
            appendChunk(text, chunk);
            if (progress == null) continue;
            float fraction = TinyAsr.nativeFileProgress(fh);
            if (!Float.isNaN(fraction) && !Float.isInfinite(fraction) && fraction >= 0) report(progress, false, Math.min(99, (int) (fraction * 100)));
        }
    }

    static void appendChunk(StringBuilder text, String json) {
        try {
            Transcript.append(text, new JSONArray(json));
        } catch (Exception e) {
            Log.w("tinyasr", "unparsable native chunk", e);
        }
    }

    public static float[] decode(File audio) throws Exception {
        return decode(audio, new Cancellation());
    }

    static float[] decode(File audio, Cancellation cancel) throws Exception {
        return decode(audio, cancel, null);
    }

    static float[] decode(File audio, Cancellation cancel, Progress progress) throws Exception {
        return decode(audio, cancel, progress, null);
    }

    /** With a sink, audio of any length streams through it in chunks and an empty array is returned. */
    static float[] decode(File audio, Cancellation cancel, Progress progress, Sink sink) throws Exception {
        cancel.check();
        report(progress, true, -1);
        try (RandomAccessFile in = new RandomAccessFile(audio, "r")) {
            if (in.length() >= 12 && in.readInt() == 0x52494646) return readWav(audio, in, cancel, progress, sink);
        }
        return decodeWithPlatform(audio, cancel, progress, sink);
    }

    private static long uint32(RandomAccessFile in) throws IOException {
        return Integer.reverseBytes(in.readInt()) & 0xffffffffL;
    }

    private static float[] readWav(File audio, RandomAccessFile in, Cancellation cancel, Progress progress, Sink sink) throws Exception {
        in.seek(8);
        if (in.readInt() != 0x57415645) throw new IOException("not a WAVE file");
        int rate = 0, channels = 0, encoding = 0;
        while (in.getFilePointer() < in.length()) {
            cancel.check();
            long left = in.length() - in.getFilePointer();
            if (left < 8) throw new IOException("truncated WAV chunk");
            int id = in.readInt();
            long bytes = uint32(in);
            long start = in.getFilePointer();
            if (id == 0x64617461 && bytes == 0xffffffffL) bytes = in.length() - start;
            if (bytes > in.length() - start) throw new IOException("truncated WAV chunk");
            if (id == 0x666d7420) {
                if (bytes < 16) throw new IOException("short WAV format");
                int format = Short.reverseBytes(in.readShort()) & 0xffff;
                channels = Short.reverseBytes(in.readShort()) & 0xffff;
                rate = (int) uint32(in);
                in.skipBytes(6);
                int bits = Short.reverseBytes(in.readShort()) & 0xffff;
                if (format != 1 && format != 3) return decodeWithPlatform(audio, cancel, progress, sink);
                encoding = format == 3 && bits == 32 ? 4 : format == 1 && bits == 16 ? 2
                        : format == 1 && bits == 8 ? 3 : format == 1 && bits == 32 ? 22 : 0;
                if (encoding == 0) return decodeWithPlatform(audio, cancel, progress, sink);
            } else if (id == 0x64617461) {
                if (rate == 0 || channels == 0) throw new IOException("WAV data precedes format");
                PcmDecoder decoder = new PcmDecoder(rate, channels, encoding);
                decoder.sink = sink;
                if (bytes % decoder.frameBytes != 0) throw new IOException("partial WAV frame");
                decoder.checkFrames(bytes / decoder.frameBytes);
                byte[] block = new byte[16384];
                long total = bytes;
                while (bytes > 0) {
                    cancel.check();
                    int n = (int) Math.min(bytes, block.length);
                    in.readFully(block, 0, n);
                    decoder.write(ByteBuffer.wrap(block, 0, n));
                    bytes -= n;
                    report(progress, true, (int) ((total - bytes) * 100 / total));
                }
                report(progress, true, 100);
                return decoder.finish();
            }
            long next = start + bytes;
            if ((bytes & 1) != 0 && next < in.length()) next++;
            in.seek(next);
        }
        throw new IOException("WAV has no audio data");
    }

    private static float[] decodeWithPlatform(File audio, Cancellation cancel, Progress progress, Sink sink) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(audio.getAbsolutePath());
            MediaFormat input = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    extractor.selectTrack(i); input = f; break;
                }
            }
            if (input == null) throw new IOException("no audio track");
            long duration = input.containsKey(MediaFormat.KEY_DURATION) ? input.getLong(MediaFormat.KEY_DURATION) : 0;
            int decodedPercent = 0;
            MediaCodec codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
            try {
                codec.configure(input, null, null, 0);
                codec.start();
                PcmDecoder decoder = null;
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean inputDone = false;
                long lastProgress = System.nanoTime();
                while (true) {
                    cancel.check();
                    if (System.nanoTime() - lastProgress > 30_000_000_000L) throw new IOException("audio decoder stalled");
                    if (!inputDone) {
                        int index = codec.dequeueInputBuffer(10000);
                        if (index >= 0) {
                            ByteBuffer buffer = codec.getInputBuffer(index);
                            if (buffer == null) throw new IOException("missing codec input buffer");
                            int size = extractor.readSampleData(buffer, 0);
                            codec.queueInputBuffer(index, 0, Math.max(0, size),
                                    size < 0 ? 0 : extractor.getSampleTime(),
                                    size < 0 ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                            inputDone = size < 0;
                            if (!inputDone) extractor.advance();
                            lastProgress = System.nanoTime();
                        }
                    }
                    int index = codec.dequeueOutputBuffer(info, 10000);
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (decoder != null) throw new IOException("audio format changed mid-stream");
                        decoder = pcmDecoder(codec.getOutputFormat(), sink);
                    } else if (index >= 0) {
                        try {
                            if (decoder == null) decoder = pcmDecoder(codec.getOutputFormat(), sink);
                            ByteBuffer out = codec.getOutputBuffer(index);
                            if (info.size > 0) {
                                if (out == null) throw new IOException("missing codec output buffer");
                                out.position(info.offset); out.limit(info.offset + info.size);
                                decoder.write(out);
                                if (duration > 0) {
                                    decodedPercent = Math.max(decodedPercent, (int) Math.min(99, Math.max(0, info.presentationTimeUs * 100.0 / duration)));
                                    report(progress, true, decodedPercent);
                                }
                            }
                        } finally {
                            codec.releaseOutputBuffer(index, false);
                        }
                        lastProgress = System.nanoTime();
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            report(progress, true, 100);
                            return decoder.finish();
                        }
                    }
                }
            } finally {
                try { codec.stop(); } catch (IllegalStateException ignored) { }
                codec.release();
            }
        } finally {
            extractor.release();
        }
    }

    private static PcmDecoder pcmDecoder(MediaFormat format, Sink sink) throws IOException {
        PcmDecoder decoder = new PcmDecoder(format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                format.containsKey("pcm-encoding") ? format.getInteger("pcm-encoding") : 2);
        decoder.sink = sink;
        return decoder;
    }

    /** Downmixes/resamples incrementally; only the bounded 16 kHz result grows (with a sink: one chunk). */
    static final class PcmDecoder {
        final int rate, channels, encoding, frameBytes;
        Sink sink; // null: keep the whole (≤30 min) result; else emit chunks of CHUNK samples
        private final byte[] pending;
        private int pendingBytes, length;
        private long frames, emitted;
        private float previous;
        private float[] output = new float[16384];

        PcmDecoder(int rate, int channels, int encoding) throws IOException {
            if (rate < 1000 || rate > 384000 || channels < 1 || channels > 32
                    || (encoding != 2 && encoding != 3 && encoding != 4 && encoding != 22)) {
                throw new IOException("unsupported PCM format");
            }
            this.rate = rate; this.channels = channels; this.encoding = encoding;
            frameBytes = channels * (encoding == 3 ? 1 : encoding == 2 ? 2 : 4);
            pending = new byte[frameBytes];
        }

        void checkFrames(long count) throws IOException {
            if (sink == null && count * RATE > (long) MAX_SAMPLES * rate) {
                throw new IOException("audio is longer than 30 minutes — split it first");
            }
        }

        void write(ByteBuffer buffer) throws Exception {
            buffer.order(ByteOrder.LITTLE_ENDIAN);
            checkFrames(frames + (pendingBytes + (long) buffer.remaining()) / frameBytes);
            if (pendingBytes > 0) {
                int n = Math.min(buffer.remaining(), frameBytes - pendingBytes);
                buffer.get(pending, pendingBytes, n); pendingBytes += n;
                if (pendingBytes == frameBytes) {
                    frame(ByteBuffer.wrap(pending).order(ByteOrder.LITTLE_ENDIAN)); pendingBytes = 0;
                }
            }
            while (buffer.remaining() >= frameBytes) frame(buffer);
            if (buffer.hasRemaining()) {
                pendingBytes = buffer.remaining(); buffer.get(pending, 0, pendingBytes);
            }
        }

        private void frame(ByteBuffer buffer) throws Exception {
            float sample = 0;
            for (int c = 0; c < channels; c++) {
                float value = encoding == 2 ? buffer.getShort() / 32768f
                        : encoding == 3 ? ((buffer.get() & 255) - 128) / 128f
                        : encoding == 4 ? buffer.getFloat() : buffer.getInt() / 2147483648f;
                if (Float.isNaN(value) || Float.isInfinite(value)) throw new IOException("non-finite audio sample");
                sample += value / channels;
            }
            while ((emitted + length) * rate <= frames * RATE) {
                double fraction = (double) (emitted + length) * rate / RATE - (frames - 1);
                add(frames == 0 ? sample : (float) (previous + (sample - previous) * fraction));
            }
            previous = sample; frames++;
        }

        private void add(float sample) throws Exception {
            if (sink != null && length == CHUNK) emit(length);
            if (sink == null && length == MAX_SAMPLES) throw new IOException("audio is longer than 30 minutes — split it first");
            if (length == output.length) output = Arrays.copyOf(output, Math.min(MAX_SAMPLES, output.length * 2));
            output[length++] = sample;
        }

        private void emit(int n) throws Exception {
            sink.accept(output, n);
            length = 0; emitted += n;
        }

        float[] finish() throws Exception {
            if (pendingBytes != 0) throw new IOException("partial PCM frame");
            long target = frames * RATE / rate;
            while (emitted + length < target) add(previous);
            if (sink == null) return Arrays.copyOf(output, (int) target);
            if (length > 0) emit(length);
            return new float[0];
        }
    }
}
