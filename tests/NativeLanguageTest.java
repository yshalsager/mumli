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
                long session = TinyAsr.nativeSessionNew(model, pack[1], pack[1], 0);
                assert session != 0;
                assert pack[1].equalsIgnoreCase(TinyAsr.nativeSessionLang(session));
                System.out.printf("ASR warm session %s: %.2f ms%n", pack[1], millis(start));
                float[] pcm = new float[1600];
                for (int n = 0; n < 10; n++) TinyAsr.nativeSessionPush(session, pcm, pcm.length);
                assert TinyAsr.nativeSessionFinish(session) != null;
                TinyAsr.nativeSessionFree(session);
            }
            long file = TinyAsr.nativeFileNew(model, pack[1], 0);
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
            TinyAsr.nativeFree(model);
        }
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
}
