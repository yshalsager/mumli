package dev.tinyasr.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads only bounded TZF metadata, never tensor weights or filename guesses. */
public final class ModelCatalog {
    private static final int MAX_HEADER = 64 * 1024;
    private static final String[] LEGACY = {"en", "ru", "uk", "es", "it", "pt", "uz", "fa", "km"};

    public static final class Pack {
        final File file;
        final List<String> languages;
        final long size, stamp;

        Pack(File file, List<String> languages, long size, long stamp) {
            this.file = file;
            this.languages = languages;
            this.size = size;
            this.stamp = stamp;
        }
    }

    public static final class Match {
        final Pack pack;
        final String language;

        Match(Pack pack, String language) {
            this.pack = pack;
            this.language = language;
        }
    }

    private ModelCatalog() {}

    public static Pack read(File file) throws IOException {
        long size = file.length(), stamp = file.lastModified();
        byte[] bytes = new byte[(int) Math.min(size, MAX_HEADER)];
        try (FileInputStream in = new FileInputStream(file)) {
            int offset = 0;
            while (offset < bytes.length) {
                int n = in.read(bytes, offset, bytes.length - offset);
                if (n < 0) throw new IOException("truncated TZF header");
                offset += n;
            }
        }
        try {
            ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            if (b.get() != 'T' || b.get() != 'Z' || b.get() != 'F') {
                throw new IOException("not a TZF model");
            }
            int version = b.get() - '0';
            if (version < 1 || version > 7) throw new IOException("unsupported TZF generation");
            Map<String, Integer> settings = new HashMap<>();
            int count = count(b);
            for (int i = 0; i < count; i++) settings.put(string(b), b.getInt());
            Map<String, String> text = new HashMap<>();
            if (version >= 3) {
                count = count(b);
                for (int i = 0; i < count; i++) text.put(string(b), string(b));
            }
            Integer languageCount = settings.get("n_langs");
            int n = languageCount == null ? 0 : languageCount;
            if (n < 1 || n > 256) throw new IOException("invalid language count");
            List<String> languages = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String code;
                if (!text.isEmpty()) {
                    code = text.get("lang." + i);
                } else if (settings.containsKey("lang.0")) {
                    Integer stored = settings.get("lang." + i);
                    int index = stored == null ? -1 : stored;
                    if (index < 0 || index >= LEGACY.length) throw new IOException("invalid legacy language");
                    code = LEGACY[index];
                } else if (n == 3 || n == 4) {
                    code = n == 3 ? LEGACY[i] : new String[]{"en", "es", "it", "pt"}[i];
                } else {
                    throw new IOException("unknown legacy language set");
                }
                if (code == null || code.length() > 64 || !code.matches("[A-Za-z]{2,3}([_-][\\p{L}\\p{N}]{1,16})*")) {
                    throw new IOException("invalid model language");
                }
                languages.add(code);
            }
            if (file.length() != size || file.lastModified() != stamp) {
                throw new IOException("model changed while reading metadata");
            }
            return new Pack(file, languages, size, stamp);
        } catch (BufferUnderflowException | IndexOutOfBoundsException e) {
            throw new IOException("truncated or oversized TZF header", e);
        }
    }

    private static int count(ByteBuffer b) throws IOException {
        int n = b.getInt();
        if (n < 0 || n > 1024) throw new IOException("invalid TZF setting count");
        return n;
    }

    private static String string(ByteBuffer b) throws IOException {
        int size = b.getShort() & 0xffff;
        if (size > b.remaining()) throw new IOException("invalid TZF string");
        byte[] bytes = new byte[size];
        b.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static String base(String tag) {
        return normalize(tag).split("-", 2)[0];
    }

    private static String normalize(String tag) {
        return tag.replace('_', '-').toLowerCase(Locale.ROOT);
    }

    /** Resolve a UI choice against the languages actually loaded by the native model. */
    static String recognizeLangs(String wanted, String[] codes) {
        if ("auto".equals(wanted)) {
            StringBuilder all = new StringBuilder();
            if (codes != null) for (String code : codes) {
                if (code == null || code.isEmpty()) continue;
                if (all.length() > 0) all.append(',');
                all.append(code);
            }
            return all.length() == 0 ? "auto" : all.toString();
        }
        if (codes != null) for (String code : codes) if (wanted.equalsIgnoreCase(code)) return code;
        throw new IllegalStateException("selected language is no longer in this model; select it again");
    }

    static List<String> installedLanguages(List<Pack> packs) {
        Map<String, String> codes = new java.util.TreeMap<>();
        for (Pack pack : packs) {
            for (String code : pack.languages) {
                String key = normalize(code);
                if (!codes.containsKey(key)) codes.put(key, code);
            }
        }
        return new ArrayList<>(codes.values());
    }

    static String autoLanguage(List<Pack> packs, String preferred) {
        for (String tag : new String[]{preferred, "en", "ar"}) {
            Match match = select(packs, tag);
            if (match != null) return match.language;
        }
        List<String> codes = installedLanguages(packs);
        return codes.isEmpty() ? null : codes.get(0);
    }

    /** Exact tag across all packs wins before a base-language fallback. */
    public static Match select(List<Pack> packs, String requested) {
        if (requested == null || requested.length() > 64) return null;
        String tag = normalize(requested);
        String candidate = tag;
        while (true) {
            for (Pack pack : packs) {
                for (String code : pack.languages) {
                    if (normalize(code).equals(candidate)) return new Match(pack, code);
                }
            }
            int dash = candidate.lastIndexOf('-');
            if (dash < 0) break;
            candidate = candidate.substring(0, dash);
        }
        String base = base(tag);
        if (!tag.equals(base)) return null; // Never replace an explicit script with a sibling.
        for (Pack pack : packs) {
            for (String code : pack.languages) {
                if (base(code).equals(base)) return new Match(pack, code);
            }
        }
        return null;
    }
}
