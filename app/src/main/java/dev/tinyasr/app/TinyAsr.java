package dev.tinyasr.app;

import android.content.res.AssetManager;

/**
 * JNI bindings of the tinyasr C API.
 *
 * The native library is built from the engine's own source
 * (https://github.com/dkaraush/tinyasr, GPL-3.0-or-later) into
 * libtinyasr_jni.so. It has no JNI_OnLoad
 * that looks up app classes, so it links into any app.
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
    /** Lets detection hear only speech, using silero_vad.onnx; call right after loading. */
    public static native boolean nativeLidSetVad(long model, String vadPath);

    // --- streaming ---

    /**
     * langs: one code, or several ("en,ru,uk") to let the detector lid (0: none, the first is used) pick one from
     * the first seconds of speech; until then pushes return no events. Throws IllegalStateException with the
     * engine's reason when it rejects the language.
     */
    public static native long nativeSessionNew(long models, String langs, long lid, int beam);

    /** Events as a UTF-8 JSON array. */
    public static native String nativeSessionPush(long session, float[] pcm, int n);

    public static native String nativeSessionFinish(long session);

    public static native String nativeSessionLang(long session);

    public static native void nativeSessionFree(long session);

    // --- recorded file: push audio in chunks, drain nativeFileNext, then finish and drain again ---

    /** langs, lid and errors as for nativeSessionNew; with several, the first minute decides the language. */
    public static native long nativeFileNew(long models, String langs, long lid, int beam);

    /** Adds the first n samples of pcm (16 kHz mono); the engine keeps only a bounded window. */
    public static native void nativeFilePush(long file, float[] pcm, int n);

    /** No more audio: the remaining pieces become available from nativeFileNext. */
    public static native void nativeFileFinish(long file);

    /** Next piece of final words as a JSON array, or null when more audio is needed (or, after finish, at the end). */
    public static native String nativeFileNext(long file);

    public static native String nativeFileLang(long file);

    /** Share of the audio pushed so far that is recognized, 0..1; query only on the file's native owner thread. */
    public static native float nativeFileProgress(long file);

    public static native void nativeFileFree(long file);

    /** Convenience for a single language. */
    public static long load(String modelPath, String vadPath) {
        return nativeLoadPaths(modelPath, vadPath, 0);
    }

}
