package dev.tinyasr.app;

import android.content.res.AssetManager;

/**
 * JNI bindings of the tinyasr C API.
 *
 * The native library is built from the engine's own source
 * (https://github.com/dkaraush/tinyasr, GPL-3.0-or-later) into
 * libtinyasr_jni.so. Unlike Telegram's libtmessages.so it has no JNI_OnLoad
 * that looks up Telegram classes, so it links into any app.
 *
 * Every call for one models object must come from the same thread while a
 * session or file of it is running.
 */
public final class TinyAsr {

    static {
        System.loadLibrary("tinyasr_jni");
    }

    private TinyAsr() {
    }

    /** Loads ASR + VAD; throws IllegalStateException with the native reason on failure. */
    public static native long nativeLoadPaths(String modelPath, String vadPath, int threads);

    public static native boolean nativeValidateModel(String path, boolean vad);

    public static native void nativeFree(long models);

    public static native int nativeLangCount(long models);

    public static native String nativeLang(long models, int index);

    /** Pins the calling thread to the big cores; returns their count (0: unknown). */
    public static native int nativePinFast();

    // --- optional spoken language ID ---

    public static native long nativeLidLoadAsset(AssetManager assets);
    public static native long nativeLidLoad(String path);
    public static native void nativeLidFree(long model);
    public static native String[] nativeLidLanguages(long model);
    public static native float[] nativeLidPredict(long model, float[] pcm, int n, String allowed);

    // --- streaming ---

    public static native long nativeSessionNew(long models, String langs, String startLang, int beam);

    /** Events as a UTF-8 JSON array. */
    public static native String nativeSessionPush(long session, float[] pcm, int n);

    public static native String nativeSessionFinish(long session);

    public static native String nativeSessionLang(long session);

    public static native void nativeSessionFree(long session);

    // --- whole file ---

    public static native long nativeFileNew(long models, float[] pcm, int n, String langs, int beam);

    /** Next piece of final words as a JSON array, or null at the end. */
    public static native String nativeFileNext(long file);

    public static native String nativeFileLang(long file);

    /** Audio recognized so far, 0..1; query only on the file's native owner thread. */
    public static native float nativeFileProgress(long file);

    public static native void nativeFileFree(long file);

    /** Convenience for a single language. */
    public static long load(String modelPath, String vadPath) {
        return nativeLoadPaths(modelPath, vadPath, 0);
    }

}
