/*
 * JNI bridge between dev.tinyasr.app.TinyAsr and the tinyasr C API
 * (https://github.com/dkaraush/tinyasr, GPL-3.0-or-later).
 *
 * This library has no JNI_OnLoad and no dependency on app Java classes, so it
 * loads in any app.
 *
 * All calls for one models object must come from the same thread while a
 * session or file of it is running; the Java side serialises them.
 */
#define _GNU_SOURCE
#include <android/log.h>
#ifdef __ANDROID__
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#endif
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "tinyasr.h"
#include "tinylid.h"

/* Pins the calling thread to the big cores; returns their count (0: unknown). */
static int pin_to_big_cores(void) {
#ifdef __linux__
    int cap[CPU_SETSIZE];
    int n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++)
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
#else
    return 0;
#endif
}

/* Reads a whole file; NULL on failure. *len gets the number of bytes read. */
static uint8_t *read_file(const char *path, size_t *len) {
    *len = 0;
    if (path == NULL) return NULL;
    FILE *f = fopen(path, "rb");
    if (f == NULL) return NULL;
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return NULL; }
    long n = ftell(f);
    if (n <= 0 || n > 256L * 1024 * 1024) { fclose(f); return NULL; }
    if (fseek(f, 0, SEEK_SET) != 0) { fclose(f); return NULL; }
    uint8_t *b = (uint8_t *)malloc((size_t)n);
    if (b == NULL) { fclose(f); return NULL; }
    size_t got = fread(b, 1, (size_t)n, f);
    fclose(f);
    if (got != (size_t)n) { free(b); return NULL; }
    *len = got;
    return b;
}

static char *dup_utf(JNIEnv *env, jstring s) {
    if (s == NULL) return NULL;
    const char *c = (*env)->GetStringUTFChars(env, s, NULL);
    if (c == NULL) return NULL;
    char *d = strdup(c);
    (*env)->ReleaseStringUTFChars(env, s, c);
    return d;
}

extern int32_t tinyasr_validate(const uint8_t *data, size_t len, int32_t vad);

JNIEXPORT jboolean JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeValidateModel(JNIEnv *env, jclass clazz, jstring path, jboolean vad) {
    (void)clazz;
    char *name = dup_utf(env, path);
    size_t len = 0;
    uint8_t *data = read_file(name, &len);
    free(name);
    int valid = data != NULL && tinyasr_validate(data, len, vad != JNI_FALSE);
    free(data);
    return valid ? JNI_TRUE : JNI_FALSE;
}

/* Loads a .tzf pack and silero_vad.onnx; 0 on failure. */
JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLoadPaths(JNIEnv *env, jclass clazz,
                                             jstring modelPath, jstring vadPath,
                                             jint threads) {
    (void)clazz;
    char *mp = dup_utf(env, modelPath);
    char *vp = dup_utf(env, vadPath);
    size_t mn = 0, vn = 0;
    uint8_t *mb = read_file(mp, &mn);
    uint8_t *vb = read_file(vp, &vn);
    free(mp);
    free(vp);
    tinyasr_models *m = NULL;
    char err[256] = "cannot read model or VAD file";
    if (mb != NULL && vb != NULL) {
        m = tinyasr_load(mb, mn, vb, vn, err, sizeof err);
        if (m == NULL) {
            /* The caller shows this in its log. */
            __android_log_print(ANDROID_LOG_ERROR, "tinyasr", "tinyasr_load: %s", err);
        }
    } else {
        __android_log_print(ANDROID_LOG_ERROR, "tinyasr", "cannot read model or VAD file");
    }
    free(mb);
    free(vb);
    if (m == NULL && !(*env)->ExceptionCheck(env)) {
        jclass exception = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (exception != NULL) (*env)->ThrowNew(env, exception, err);
    }
    if (m != NULL) {
        int big = pin_to_big_cores();
        int t = threads;
        if (t <= 0) t = big > 0 ? big : 2;
        if (t > 4) t = 4;
        tinyasr_set_threads(m, (uint32_t)t);
    }
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFree(JNIEnv *env, jclass clazz, jlong m) {
    (void)env; (void)clazz;
    tinyasr_free((tinyasr_models *)(intptr_t)m);
}

JNIEXPORT jint JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLangCount(JNIEnv *env, jclass clazz, jlong m) {
    (void)env; (void)clazz;
    return (jint)tinyasr_lang_count((const tinyasr_models *)(intptr_t)m);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLang(JNIEnv *env, jclass clazz, jlong m, jint i) {
    (void)clazz;
    const char *c = tinyasr_lang((const tinyasr_models *)(intptr_t)m, (uint32_t)i);
    return c == NULL ? NULL : (*env)->NewStringUTF(env, c);
}

JNIEXPORT jint JNICALL
Java_dev_tinyasr_app_TinyAsr_nativePinFast(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    return pin_to_big_cores();
}

/* ---- spoken language ID ------------------------------------------------- */

#ifdef __ANDROID__
JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLidLoadAsset(JNIEnv *env, jclass clazz, jobject assets) {
    (void)clazz;
    if (assets == NULL) return 0;
    AAssetManager *manager = AAssetManager_fromJava(env, assets);
    if (manager == NULL) return 0;
    AAsset *asset = AAssetManager_open(manager, "models/tinylid.bin", AASSET_MODE_BUFFER);
    if (asset == NULL) return 0;
    const uint8_t *bytes = AAsset_getBuffer(asset);
    off_t n = AAsset_getLength(asset);
    TinylidModel *model = bytes == NULL || n <= 0 ? NULL : tinylid_load(bytes, (size_t)n);
    AAsset_close(asset);
    return (jlong)(intptr_t)model;
}
#endif

JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLidLoad(JNIEnv *env, jclass clazz, jstring path) {
    (void)clazz;
    char *p = dup_utf(env, path);
    size_t n = 0;
    uint8_t *bytes = read_file(p, &n);
    free(p);
    TinylidModel *m = bytes == NULL ? NULL : tinylid_load(bytes, n);
    free(bytes);
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLidFree(JNIEnv *env, jclass clazz, jlong model) {
    (void)env; (void)clazz;
    tinylid_free((TinylidModel *)(intptr_t)model);
}

JNIEXPORT jobjectArray JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLidLanguages(JNIEnv *env, jclass clazz, jlong model) {
    (void)clazz;
    const TinylidModel *m = (const TinylidModel *)(intptr_t)model;
    uint32_t n = tinylid_num_languages(m);
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    if (string_class == NULL) return NULL;
    jobjectArray out = (*env)->NewObjectArray(env, (jsize)n, string_class, NULL);
    if (out == NULL) return NULL;
    for (uint32_t i = 0; i < n; i++) {
        jstring s = (*env)->NewStringUTF(env, tinylid_language(m, i));
        if (s == NULL) return NULL;
        (*env)->SetObjectArrayElement(env, out, (jsize)i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return out;
}

JNIEXPORT jfloatArray JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLidPredict(JNIEnv *env, jclass clazz, jlong model,
                                             jfloatArray pcm, jint n, jstring allowed) {
    (void)clazz;
    const TinylidModel *m = (const TinylidModel *)(intptr_t)model;
    if (m == NULL || pcm == NULL || n <= 0 || n > (*env)->GetArrayLength(env, pcm)) return NULL;
    uint32_t count = tinylid_num_languages(m);
    float *probs = calloc(count, sizeof(float));
    if (probs == NULL) return NULL;
    float *audio = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (audio == NULL) { free(probs); return NULL; }
    int rc = tinylid_predict(m, audio, (size_t)n, 16000, 0, probs);
    (*env)->ReleaseFloatArrayElements(env, pcm, audio, JNI_ABORT);
    char *langs = dup_utf(env, allowed);
    if ((*env)->ExceptionCheck(env)) { free(probs); free(langs); return NULL; }
    if (rc == 0) rc = tinylid_restrict(m, probs, langs, probs);
    free(langs);
    jfloatArray out = NULL;
    if (rc == 0) {
        out = (*env)->NewFloatArray(env, (jsize)count);
        if (out != NULL) (*env)->SetFloatArrayRegion(env, out, 0, (jsize)count, probs);
    }
    free(probs);
    return out;
}

/* ---- streaming ---------------------------------------------------------- */

JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionNew(JNIEnv *env, jclass clazz, jlong m,
                                              jstring langs, jstring startLang, jint beam) {
    (void)clazz;
    char *l = dup_utf(env, langs);
    char *s = dup_utf(env, startLang);
    tinyasr_session *session = tinyasr_session_new((const tinyasr_models *)(intptr_t)m,
                                                   l, s, NULL, (uint32_t)beam, 0);
    free(l);
    free(s);
    return (jlong)(intptr_t)session;
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionPush(JNIEnv *env, jclass clazz, jlong s,
                                               jfloatArray pcm, jint n) {
    (void)clazz;
    if (s == 0 || pcm == NULL || n <= 0) return NULL;
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (p == NULL) return NULL;
    const char *r = tinyasr_session_push((tinyasr_session *)(intptr_t)s, p, (size_t)n);
    jstring out = r == NULL ? NULL : (*env)->NewStringUTF(env, r);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    return out;
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionFinish(JNIEnv *env, jclass clazz, jlong s) {
    (void)clazz;
    if (s == 0) return NULL;
    const char *r = tinyasr_session_finish((tinyasr_session *)(intptr_t)s);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionLang(JNIEnv *env, jclass clazz, jlong s) {
    (void)clazz;
    if (s == 0) return NULL;
    const char *r = tinyasr_session_lang((const tinyasr_session *)(intptr_t)s);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionFree(JNIEnv *env, jclass clazz, jlong s) {
    (void)env; (void)clazz;
    tinyasr_session_free((tinyasr_session *)(intptr_t)s);
}

/* ---- recorded file (streamed in, full-context pass) -------------------- */

JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileNew(JNIEnv *env, jclass clazz, jlong m, jstring langs, jint beam) {
    (void)clazz;
    if (m == 0) return 0;
    char *l = dup_utf(env, langs);
    tinyasr_file *f = tinyasr_file_new((const tinyasr_models *)(intptr_t)m, l, (uint32_t)beam);
    free(l);
    return (jlong)(intptr_t)f;
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFilePush(JNIEnv *env, jclass clazz, jlong f, jfloatArray pcm, jint n) {
    (void)clazz;
    if (f == 0 || pcm == NULL || n <= 0 || n > (*env)->GetArrayLength(env, pcm)) return;
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (p == NULL) return;
    tinyasr_file_push((tinyasr_file *)(intptr_t)f, p, (size_t)n); /* copies what it keeps */
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileFinish(JNIEnv *env, jclass clazz, jlong f) {
    (void)env; (void)clazz;
    tinyasr_file_finish((tinyasr_file *)(intptr_t)f);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileNext(JNIEnv *env, jclass clazz, jlong f) {
    (void)clazz;
    if (f == 0) return NULL;
    const char *r = tinyasr_file_next((tinyasr_file *)(intptr_t)f);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileLang(JNIEnv *env, jclass clazz, jlong f) {
    (void)clazz;
    if (f == 0) return NULL;
    const char *r = tinyasr_file_lang((const tinyasr_file *)(intptr_t)f);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT jfloat JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileProgress(JNIEnv *env, jclass clazz, jlong f) {
    (void)env; (void)clazz;
    return (jfloat)tinyasr_file_progress((const tinyasr_file *)(intptr_t)f);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileFree(JNIEnv *env, jclass clazz, jlong f) {
    (void)env; (void)clazz;
    tinyasr_file_free((tinyasr_file *)(intptr_t)f);
}
