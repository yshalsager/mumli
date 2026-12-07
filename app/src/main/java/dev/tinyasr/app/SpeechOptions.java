package dev.tinyasr.app;

import android.content.Intent;
import android.speech.RecognizerIntent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Bounded, caller-authorized utterance detection/switch options. */
@android.annotation.SuppressLint("InlinedApi") // String/int protocol constants also serve our IME on API 23–33.
final class SpeechOptions {
    final String language, mode;
    final boolean detect, switchLanguage, partials;
    final List<String> detectionLanguages, switchLanguages;
    final int switchWindowMs;

    SpeechOptions(Intent intent) {
        String requested = intent == null ? null : intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE);
        language = requested == null || requested.isEmpty() ? Locale.getDefault().toLanguageTag() : requested;
        if (language.length() > 64) throw new IllegalArgumentException("language tag too long");
        mode = intent == null ? null : intent.getStringExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH);
        if (mode != null && !mode.equals(RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                && !mode.equals(RecognizerIntent.LANGUAGE_SWITCH_HIGH_PRECISION)
                && !mode.equals(RecognizerIntent.LANGUAGE_SWITCH_QUICK_RESPONSE)) {
            throw new IllegalArgumentException("unsupported language switch mode");
        }
        detect = mode != null || intent != null && intent.getBooleanExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, false);
        switchWindowMs = intent == null ? Integer.MAX_VALUE : Math.max(0,
                intent.getIntExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_INITIAL_ACTIVE_DURATION_TIME_MILLIS, Integer.MAX_VALUE));
        switchLanguage = mode != null && switchWindowMs > 0 && intent.getIntExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_MAX_SWITCHES, 1) > 0;
        partials = intent != null && intent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        detectionLanguages = list(intent, RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES);
        switchLanguages = list(intent, RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES);
    }

    private static List<String> list(Intent intent, String key) {
        ArrayList<?> values = intent == null ? null : intent.getStringArrayListExtra(key);
        if (values == null) return null;
        List<String> tags = new ArrayList<>();
        for (int i = 0; i < Math.min(32, values.size()); i++) {
            Object value = values.get(i);
            if (value instanceof String && !((String) value).isEmpty() && ((String) value).length() <= 64) tags.add((String) value);
        }
        return tags;
    }

    float threshold(float balanced) {
        if (RecognizerIntent.LANGUAGE_SWITCH_HIGH_PRECISION.equals(mode)) return 0.90f;
        if (RecognizerIntent.LANGUAGE_SWITCH_QUICK_RESPONSE.equals(mode)) return 0.60f;
        return balanced;
    }
}
