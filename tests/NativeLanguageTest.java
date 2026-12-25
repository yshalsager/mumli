package dev.tinyasr.app;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

/** Actual JNI/C-ABI smoke test and repeatable CPU timings; synthetic audio is not an accuracy test. */
public final class NativeLanguageTest {
    private static double millis(long start) { return (System.nanoTime() - start) / 1e6; }
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        long start = System.nanoTime();
        long lid = TinyAsr.nativeLidLoad(new File(root, "app/src/main/assets/models/tinylid.bin").toString());
        assert lid != 0;
        System.out.printf("LID cold load: %.2f ms%n", millis(start));
        String[] languages = TinyAsr.nativeLidLanguages(lid);
        assert Arrays.asList(languages).containsAll(Arrays.asList("ar", "en", "other"));
        int en = Arrays.asList(languages).indexOf("en");
        int ar = Arrays.asList(languages).indexOf("ar");
        int other = Arrays.asList(languages).indexOf("other");
        for (int seconds : new int[]{1, 2, 5}) {
            float[] pcm = new float[seconds * 16000];
            for (int i = 0; i < pcm.length; i++) pcm[i] = (float) (0.1 * Math.sin(i * 0.04));
            double[] times = new double[5];
            for (int run = 0; run < times.length; run++) {
                start = System.nanoTime();
                float[] probs = TinyAsr.nativeLidPredict(lid, pcm, pcm.length, "en,ar");
                times[run] = millis(start);
                assert probs != null && probs.length == languages.length;
                double sum = 0;
                for (int i = 0; i < probs.length; i++) {
                    assert Float.isFinite(probs[i]) && probs[i] >= 0;
                    if (i != en && i != ar && i != other) assert probs[i] == 0;
                    sum += probs[i];
                }
                assert Math.abs(sum - 1) < 0.0001;
            }
            Arrays.sort(times);
            System.out.printf("LID %d s: median %.2f ms, RTF %.4f%n", seconds, times[2], times[2] / (seconds * 1000));
            assert TinyAsr.nativeLidPredict(lid, pcm, pcm.length + 1, "en,ar") == null;
        }
        TinyAsr.nativeLidFree(lid);
        byte[] valid = Files.readAllBytes(new File(root, "app/src/main/assets/models/tinylid.bin").toPath());
        File invalid = new File(root, "build/native-language-test/invalid-lid.bin");
        for (int offset : new int[]{12, 20, 24, 28}) { // width, layers, classes, feed-forward width
            byte[] bad = valid.clone();
            ByteBuffer.wrap(bad).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, 0);
            Files.write(invalid.toPath(), bad);
            assert TinyAsr.nativeLidLoad(invalid.toString()) == 0 : "accepted zero model dimension";
        }
        Files.delete(invalid.toPath());
        String vad = new File(root, "app/src/full/assets/models/silero_vad.onnx").toString();
        assert TinyAsr.nativeValidateModel(vad, true);
        File invalidAsr = new File(root, "build/native-language-test/invalid-model.tzf");
        Files.write(invalidAsr.toPath(), new byte[]{'T','Z','F','7'});
        assert !TinyAsr.nativeValidateModel(invalidAsr.toString(), false);
        assert !TinyAsr.nativeValidateModel(invalidAsr.toString(), true);
        try {
            TinyAsr.nativeLoadPaths(invalidAsr.toString(), vad, 2);
            throw new AssertionError("native load error was hidden");
        } catch (IllegalStateException expected) { assert expected.getMessage() != null; }
        Files.delete(invalidAsr.toPath());
        for (String[] pack : new String[][]{{"build/native-language-test/ar.tzf", "ar-EG"}, {"app/src/full/assets/models/en-ru-uk.tzf", "en"}}) {
            assert TinyAsr.nativeValidateModel(new File(root, pack[0]).toString(), false);
            start = System.nanoTime();
            long model = TinyAsr.nativeLoadPaths(new File(root, pack[0]).toString(), vad, 2);
            assert model != 0;
            System.out.printf("ASR cold load %s: %.2f ms%n", pack[1], millis(start));
            for (int i = 0; i < 2; i++) {
                start = System.nanoTime();
                long session = TinyAsr.nativeSessionNew(model, pack[1], 0, 0);
                assert session != 0;
                assert pack[1].equalsIgnoreCase(TinyAsr.nativeSessionLang(session));
                System.out.printf("ASR warm session %s: %.2f ms%n", pack[1], millis(start));
                float[] pcm = new float[1600];
                for (int n = 0; n < 10; n++) TinyAsr.nativeSessionPush(session, pcm, pcm.length);
                assert TinyAsr.nativeSessionFinish(session) != null;
                TinyAsr.nativeSessionFree(session);
            }
            long file = TinyAsr.nativeFileNew(model, pack[1], 0, 0);
            assert file != 0;
            try {
                float[] second = new float[16000];
                for (int n = 0; n < 3; n++) { TinyAsr.nativeFilePush(file, second, second.length); while (TinyAsr.nativeFileNext(file) != null) { } }
                TinyAsr.nativeFilePush(file, second, second.length + 1); // out of bounds: ignored, not a crash
                TinyAsr.nativeFileFinish(file);
                while (TinyAsr.nativeFileNext(file) != null) { }
                assert TinyAsr.nativeFileProgress(file) >= 0 && TinyAsr.nativeFileProgress(file) <= 1;
                assert TinyAsr.nativeFileNext(file) == null;
            } finally { TinyAsr.nativeFileFree(file); }
            for (String bad : new String[]{"xx", ""}) {
                try { TinyAsr.nativeSessionNew(model, bad, 0, 0); throw new AssertionError("accepted language '" + bad + "'"); }
                catch (IllegalStateException expected) { assert expected.getMessage() != null && !expected.getMessage().isEmpty(); }
            }
            TinyAsr.nativeFree(model);
        }
        autoLanguage(root, vad);
        assert TinyAsr.nativeFileProgress(0) == -1;
        File[] corpus = new File(root, "build/tinyasr/models").listFiles((dir, name) -> name.endsWith(".tzf.gz"));
        assert corpus != null && corpus.length > 0;
        for (File gzip : corpus) {
            java.nio.file.Path staged = Files.createTempFile(new File(root, "build/native-language-test").toPath(), "corpus-", ".tzf");
            try {
                try (var in = new java.util.zip.GZIPInputStream(new java.io.FileInputStream(gzip))) {
                    Files.copy(in, staged, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                assert !ModelCatalog.read(staged.toFile()).languages.isEmpty();
                assert TinyAsr.nativeValidateModel(staged.toString(), false) : gzip.getName();
            } finally { Files.deleteIfExists(staged); }
        }
        System.out.println("Validated " + corpus.length + " actual upstream packs, including Chinese");
        System.out.println("Actual JNI detector/ASR load, restrict, bounds and warm-session checks passed");
    }

    /** Auto holds audio until the detector decides, then must give the same text as naming the language. */
    private static void autoLanguage(File root, String vad) throws Exception {
        long lid = TinyAsr.nativeLidLoad(new File(root, "app/src/main/assets/models/tinylid.bin").toString());
        assert lid != 0 && TinyAsr.nativeLidSetVad(lid, vad);
        long model = TinyAsr.nativeLoadPaths(new File(root, "build/native-language-test/ar.tzf").toString(), vad, 2);
        String auto = "ar-EG,ar-Gulf";
        // Silence: nothing to detect, so finishing falls back to the first language.
        float[] quiet = new float[3 * 16000];
        long silent = TinyAsr.nativeSessionNew(model, auto, lid, 0);
        TinyAsr.nativeSessionPush(silent, quiet, quiet.length);
        assert TinyAsr.nativeSessionLang(silent) == null : "decided without speech";
        TinyAsr.nativeSessionFinish(silent);
        assert "ar-EG".equals(TinyAsr.nativeSessionLang(silent));
        TinyAsr.nativeSessionFree(silent);
        // Speech: a 16 kHz mono PCM16 WAV; MUMLI_SPEECH_WAV can point at a longer one.
        String speechPath = System.getenv().getOrDefault("MUMLI_SPEECH_WAV", new File(root, "tests/fixtures/arabic.wav").toString());
        ByteBuffer wav = ByteBuffer.wrap(Files.readAllBytes(new File(speechPath).toPath())).order(ByteOrder.LITTLE_ENDIAN);
        wav.position(12);
        while (wav.getInt() != 0x61746164) { int size = wav.getInt(); wav.position(wav.position() + size + (size & 1)); } // to "data"
        float[] speech = new float[wav.getInt() / 2];
        for (int i = 0; i < speech.length; i++) speech[i] = wav.getShort() / 32768f;
        // Live recognition is not bit-repeatable run to run (a few words in 100 move), so allow 5%.
        String fixedLive = live(model, "ar-EG", 0, speech), autoLive = live(model, auto, lid, speech);
        int words = fixedLive.split(" ").length, moved = differ(fixedLive, autoLive);
        assert words >= 5 && moved <= Math.max(1, words / 20) : moved + " of " + words + " words differ:\n" + fixedLive + "\n" + autoLive;
        // Under 2 s: the language is settled at finish, and the held audio's words join finish's.
        float[] start = Arrays.copyOf(speech, 30000);
        String fixedStart = live(model, "ar-EG", 0, start), autoStart = live(model, auto, lid, start);
        assert !fixedStart.isEmpty() && differ(fixedStart, autoStart) <= 1 : fixedStart + "\n" + autoStart;
        String fixedFile = file(model, "ar-EG", 0, speech), autoFile = file(model, auto, lid, speech);
        assert !fixedFile.isEmpty() && fixedFile.equals(autoFile) : "Auto file differs:\n" + fixedFile + "\n" + autoFile;
        System.out.printf("Auto matched the named language on %.0f s of speech (live: %d of %d words moved; file: same)%n",
                speech.length / 16000.0, moved, words);
        TinyAsr.nativeFree(model);
        TinyAsr.nativeLidFree(lid);
    }

    private static String live(long model, String langs, long lid, float[] speech) {
        long s = TinyAsr.nativeSessionNew(model, langs, lid, 0);
        StringBuilder events = new StringBuilder();
        float[] chunk = new float[1600];
        for (int at = 0; at < speech.length; at += chunk.length) {
            int n = Math.min(chunk.length, speech.length - at);
            System.arraycopy(speech, at, chunk, 0, n);
            String json = TinyAsr.nativeSessionPush(s, chunk, n);
            if (json != null) events.append(json);
        }
        events.append(TinyAsr.nativeSessionFinish(s));
        assert "ar-EG".equals(TinyAsr.nativeSessionLang(s));
        TinyAsr.nativeSessionFree(s);
        return commits(events.toString());
    }

    private static String file(long model, String langs, long lid, float[] speech) {
        long f = TinyAsr.nativeFileNew(model, langs, lid, 0);
        StringBuilder text = new StringBuilder();
        float[] second = new float[16000];
        for (int at = 0; at < speech.length; at += second.length) {
            int n = Math.min(second.length, speech.length - at);
            System.arraycopy(speech, at, second, 0, n);
            TinyAsr.nativeFilePush(f, second, n);
            for (String piece; (piece = TinyAsr.nativeFileNext(f)) != null; ) text.append(piece);
        }
        TinyAsr.nativeFileFinish(f);
        for (String piece; (piece = TinyAsr.nativeFileNext(f)) != null; ) text.append(piece);
        assert "ar-EG".equals(TinyAsr.nativeFileLang(f));
        TinyAsr.nativeFileFree(f);
        return text.toString();
    }

    /** The committed words' text, in order (enough to compare two runs). */
    private static String commits(String events) {
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\"type\":\"commit\",\"words\":\\[(.*?)\\]\\}").matcher(events);
        while (m.find()) {
            java.util.regex.Matcher w = java.util.regex.Pattern.compile("\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(m.group(1));
            while (w.find()) out.append(w.group(1)).append(' ');
        }
        return out.toString().trim();
    }

    /** Word edit distance. */
    private static int differ(String a, String b) {
        String[] x = a.split(" "), y = b.split(" ");
        int[][] d = new int[x.length + 1][y.length + 1];
        for (int i = 0; i <= x.length; i++) for (int j = 0; j <= y.length; j++)
            d[i][j] = i == 0 ? j : j == 0 ? i : Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + (x[i - 1].equals(y[j - 1]) ? 0 : 1));
        return d[x.length][y.length];
    }
}
