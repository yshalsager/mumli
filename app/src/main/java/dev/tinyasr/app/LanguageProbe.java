package dev.tinyasr.app;

import java.util.Arrays;

/** Bounded utterance-start detection, using upstream's noise-floor speech filter. */
final class LanguageProbe {
    private static final int RATE = 16000;
    private static final int MAX_RAW = 30 * RATE;
    private static final int[] SECONDS = {1, 2, 5};
    private static final float[] CONFIDENCE = {0.85f, 0.75f, 0.60f};
    private float[] raw = new float[RATE];
    final float[] speech = new float[5 * RATE];
    private final float[] energyDb = new float[MAX_RAW / 480];
    private int measuredFrames;
    private int size;
    private int stage;
    private int nextCheck = RATE;

    boolean add(float[] pcm) {
        if (pcm.length > MAX_RAW - size) return false;
        if (size + pcm.length > raw.length) {
            raw = Arrays.copyOf(raw, Math.min(MAX_RAW, Math.max(raw.length * 2, size + pcm.length)));
        }
        System.arraycopy(pcm, 0, raw, size, pcm.length);
        size += pcm.length;
        return true;
    }

    /** Returns the next window's sample count, or zero until enough speech exists. */
    int window(boolean finishing) {
        if (stage == SECONDS.length || size < (finishing ? RATE / 2 : RATE)
                || (!finishing && size < nextCheck)) return 0;
        nextCheck = size + RATE / 5;
        int target = finishing ? speech.length : SECONDS[stage] * RATE;
        int frames = size / 480; // 30 ms, as in upstream's demo
        for (int f = measuredFrames; f < frames; f++) {
            double sum = 0;
            for (int i = f * 480; i < (f + 1) * 480; i++) sum += raw[i] * raw[i];
            energyDb[f] = (float) (10 * Math.log10(sum / 480 + 1e-12));
        }
        measuredFrames = frames;
        float[] sorted = Arrays.copyOf(energyDb, frames);
        Arrays.sort(sorted);
        float threshold = Math.max(sorted[frames / 10] + 12, -55);
        boolean[] keep = new boolean[frames];
        for (int f = 0; f < frames; f++) {
            if (energyDb[f] > threshold) {
                for (int g = Math.max(0, f - 7); g <= Math.min(frames - 1, f + 7); g++) keep[g] = true;
            }
        }
        int written = 0;
        for (int f = 0; f < frames && written < target; f++) {
            if (keep[f]) {
                int n = Math.min(480, target - written);
                System.arraycopy(raw, f * 480, speech, written, n);
                written += n;
            }
        }
        return finishing ? (written >= RATE / 2 ? written : 0) : (written == target ? target : 0);
    }

    float threshold(boolean finishing) { return finishing ? 0.60f : CONFIDENCE[stage]; }

    boolean advance() {
        stage++;
        return stage < SECONDS.length;
    }

    float[] replay() { return Arrays.copyOf(raw, size); }

    /** Includes `other` in the competition; uncertainty must not force a language. */
    static int best(float[] probabilities, float threshold) {
        int best = -1;
        for (int i = 0; i < probabilities.length; i++) {
            if (Float.isFinite(probabilities[i]) && probabilities[i] >= threshold
                    && (best < 0 || probabilities[i] > probabilities[best])) best = i;
        }
        return best;
    }
}
