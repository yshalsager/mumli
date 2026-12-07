package dev.tinyasr.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class LanguageRoutingTest {
    private static void integer(ByteArrayOutputStream out, int n) {
        byte[] bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array();
        out.write(bytes, 0, bytes.length);
    }
    private static void string(ByteArrayOutputStream out, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.write(bytes.length & 255);
        out.write(bytes.length >>> 8);
        out.write(bytes, 0, bytes.length);
    }
    private static byte[] header(int version, String... languages) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte b : ("TZF" + version).getBytes(StandardCharsets.US_ASCII)) out.write(b);
        integer(out, version < 3 ? 1 + languages.length : 1);
        string(out, "n_langs"); integer(out, languages.length);
        if (version < 3) {
            List<String> old = Arrays.asList("en", "ru", "uk", "es", "it", "pt", "uz", "fa", "km");
            for (int i = 0; i < languages.length; i++) {
                string(out, "lang." + i); integer(out, old.indexOf(languages[i]));
            }
        } else {
            boolean chinese = languages.length > 0 && languages[0].startsWith("zh");
            integer(out, languages.length + (chinese ? 1 : 0));
            for (int i = 0; i < languages.length; i++) {
                string(out, "lang." + i); string(out, languages[i]);
            }
            if (chinese) { string(out, "lang.0.own"); string(out, "汉".repeat(2000)); }
        }
        return out.toByteArray();
    }
    private static File write(File directory, String name, byte[] bytes) throws IOException {
        File file = new File(directory, name);
        Files.write(file.toPath(), bytes);
        return file;
    }
    private static void rejected(File directory, byte[] bytes) throws IOException {
        try {
            ModelCatalog.read(write(directory, "bad.tzf", bytes));
            throw new AssertionError("malformed header accepted");
        } catch (IOException expected) { /* validation must happen before any native load */ }
    }
    public static void main(String[] args) throws Exception {
        assert "en,ar".equals(ModelCatalog.recognizeLangs("auto", new String[]{null, "", "en", "ar"}));
        assert "auto".equals(ModelCatalog.recognizeLangs("auto", null));
        assert "ar".equals(ModelCatalog.recognizeLangs("AR", new String[]{"en", "ar"}));
        try { ModelCatalog.recognizeLangs("de", new String[]{"en"}); throw new AssertionError("stale language accepted"); }
        catch (IllegalStateException expected) { }
        File dir = new File(args[0]);
        ModelCatalog.Pack ar = ModelCatalog.read(write(dir, "ar.tzf", header(7, "ar", "ar-EG", "ar-Gulf")));
        ModelCatalog.Pack en = ModelCatalog.read(write(dir, "totally-renamed.tzf", header(3, "en", "fa")));
        List<ModelCatalog.Pack> packs = Arrays.asList(ar, en);
        assert ModelCatalog.select(packs, "en-US").pack == en;
        assert ModelCatalog.select(packs, "ar-EG").language.equals("ar-EG");
        assert ModelCatalog.select(packs, "AR_eg").language.equals("ar-EG");
        assert ModelCatalog.select(packs, "ar-SA").language.equals("ar");
        assert ModelCatalog.select(packs, "de-DE") == null;
        assert ModelCatalog.select(packs, null) == null;
        assert ModelCatalog.select(packs, "en" + "-Latn".repeat(1000)) == null;
        assert ModelCatalog.select(Collections.emptyList(), "en") == null;
        ModelCatalog.Pack regional = ModelCatalog.read(write(dir, "z.tzf", header(7, "en-US")));
        assert ModelCatalog.select(Arrays.asList(en, regional), "en-US").pack == regional;
        ModelCatalog.Pack traditional = ModelCatalog.read(write(dir, "zh.tzf", header(7, "zh-Hant")));
        assert ModelCatalog.select(Collections.singletonList(traditional), "zh-Hans") == null;
        assert ModelCatalog.select(Collections.singletonList(traditional), "zh-Hant-TW").language.equals("zh-Hant");
        ModelCatalog.Pack uz = ModelCatalog.read(write(dir, "uz.tzf", header(3, "uz-Latn", "uz-Cyrl")));
        assert ModelCatalog.select(Collections.singletonList(uz), "uz-Cyrl-UZ").language.equals("uz-Cyrl");
        ModelCatalog.Pack egypt = ModelCatalog.read(write(dir, "egypt.tzf", header(7, "ar-EG")));
        assert ModelCatalog.select(Collections.singletonList(egypt), "ar-MA") == null;
        assert ModelCatalog.select(Collections.singletonList(egypt), "ar").language.equals("ar-EG");
        for (int version = 1; version <= 7; version++) {
            File file = write(dir, "v" + version + ".tzf", header(version, "en", "fa"));
            assert ModelCatalog.read(file).languages.equals(Arrays.asList("en", "fa"));
        }
        // Pre-lang.K TZF2 packs use the upstream three/four-language defaults.
        for (int count : new int[]{3, 4}) {
            ByteArrayOutputStream old = new ByteArrayOutputStream();
            old.write(new byte[]{'T', 'Z', 'F', '2'});
            integer(old, 1); string(old, "n_langs"); integer(old, count);
            ModelCatalog.Pack legacy = ModelCatalog.read(write(dir, "legacy.tzf", old.toByteArray()));
            assert legacy.languages.equals(count == 3 ? Arrays.asList("en", "ru", "uk") : Arrays.asList("en", "es", "it", "pt"));
        }
        File replacement = write(dir, "replaced.tzf", header(7, "ar"));
        assert ModelCatalog.read(replacement).languages.equals(Collections.singletonList("ar"));
        Files.write(replacement.toPath(), header(7, "en"));
        assert ModelCatalog.read(replacement).languages.equals(Collections.singletonList("en"));
        rejected(dir, new byte[0]);
        byte[] valid = header(7, "ar");
        for (int length = 0; length < valid.length; length++) rejected(dir, Arrays.copyOf(valid, length));
        rejected(dir, header(8, "en"));
        rejected(dir, header(7));
        rejected(dir, header(7, "../en"));
        rejected(dir, header(7, "en" + "-Latn".repeat(1000)));
        byte[] oversized = valid.clone();
        ByteBuffer.wrap(oversized).order(ByteOrder.LITTLE_ENDIAN).putInt(4, Integer.MAX_VALUE);
        rejected(dir, oversized);

        LanguageProbe probe = new LanguageProbe();
        assert probe.add(new float[16000]);
        assert probe.window(false) == 0; // silence is not a detection window
        float[] speech = new float[32000];
        for (int i = 0; i < speech.length; i++) {
            speech[i] = i % 16000 < 1600 ? 0 : (float) (0.2 * Math.sin(i * 0.1));
        }
        assert probe.add(speech);
        assert probe.window(false) == 16000;
        assert probe.threshold(false) == 0.85f;
        assert probe.advance();
        assert probe.add(speech);
        assert probe.window(false) == 32000;
        assert probe.threshold(false) == 0.75f;
        assert probe.replay().length == 80000;
        assert !probe.add(new float[480001]);
        LanguageProbe tail = new LanguageProbe();
        float[] shortSpeech = new float[17600];
        for (int i = 3200; i < shortSpeech.length; i++) shortSpeech[i] = (float) (0.2 * Math.sin(i * 0.1));
        assert tail.add(Arrays.copyOf(shortSpeech, 16000));
        assert tail.window(false) == 0;
        assert tail.add(Arrays.copyOfRange(shortSpeech, 16000, 17600));
        assert tail.window(false) == 0;
        int finalSamples = tail.window(true);
        assert finalSamples >= 16000 && finalSamples <= shortSpeech.length : "Stop must bypass probe polling delay";
        assert tail.threshold(true) == 0.60f;
        assert LanguageProbe.best(new float[]{Float.NaN, 0.9f, 0.1f}, 0.85f) == 1;
        assert LanguageProbe.best(new float[]{0.5f, 0.5f}, 0.6f) == -1;
        assert LanguageProbe.best(new float[]{0.1f, 0.1f, 0.8f}, 0.6f) == 2; // other must not be discarded
        if (args.length > 1) {
            File root = new File(args[1]);
            File[] gzipped = new File(root, "build/tinyasr/models").listFiles((folder, name) -> name.endsWith(".tzf.gz"));
            assert gzipped != null && gzipped.length > 0;
            for (File gzip : gzipped) {
                byte[] prefix;
                try (var in = new java.util.zip.GZIPInputStream(new java.io.FileInputStream(gzip))) {
                    prefix = in.readNBytes(65536);
                }
                ModelCatalog.Pack real = ModelCatalog.read(write(dir, gzip.getName() + ".header", prefix));
                assert !real.languages.isEmpty();
                if (gzip.getName().equals("ar.tzf.gz")) assert real.languages.contains("ar-EG");
                if (gzip.getName().equals("zh.tzf.gz")) assert real.languages.equals(Arrays.asList("zh-Hans", "zh-Hant"));
            }
            ModelCatalog.Pack realEn = ModelCatalog.read(new File(root, "app/src/full/assets/models/en-ru-uk.tzf"));
            assert realEn.languages.equals(Arrays.asList("en", "ru", "uk"));
        }
        System.out.println("TZF1-7 metadata, routing, validation and bounded language probe checks passed");
    }
}
