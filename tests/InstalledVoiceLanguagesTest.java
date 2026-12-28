package dev.tinyasr.app;

import java.io.File;
import java.util.List;

public final class InstalledVoiceLanguagesTest {
    private static ModelCatalog.Pack pack(String... codes) {
        return new ModelCatalog.Pack(
                new File("test.tzf"), List.of(codes), 0, 0);
    }

    public static void main(String[] args) {
        var german = List.of(pack("fr", "de"));
        assert ModelCatalog.installedLanguages(german)
                .equals(List.of("de", "fr"));
        assert ModelCatalog.autoLanguage(german, "de-AT").equals("de");
        assert ModelCatalog.autoLanguage(german, "fr-FR").equals("fr");
        assert ModelCatalog.autoLanguage(german, "en-US").equals("de");

        var mixed = List.of(pack("fr", "de"), pack("DE", "en", "ar"));
        assert ModelCatalog.installedLanguages(mixed)
                .equals(List.of("ar", "de", "en", "fr"));
        assert ModelCatalog.autoLanguage(mixed, "ja").equals("en");

        assert ModelCatalog.installedLanguages(List.of()).isEmpty();
        assert ModelCatalog.autoLanguage(List.of(), "de") == null;

        System.out.println("Dynamic language routing: OK");
    }
}
