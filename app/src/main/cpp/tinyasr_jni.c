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

static void throw_state(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass exception = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (exception != NULL) (*env)->ThrowNew(env, exception, message);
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
    if (m == NULL) throw_state(env, err);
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

JNIEXPORT jboolean JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeLidSetVad(JNIEnv *env, jclass clazz, jlong model, jstring vadPath) {
    (void)clazz;
    if (model == 0) return JNI_FALSE;
    char *p = dup_utf(env, vadPath);
    size_t n = 0;
    uint8_t *bytes = read_file(p, &n);
    free(p);
    int rc = bytes == NULL ? -1 : tinylid_set_vad((TinylidModel *)(intptr_t)model, bytes, n);
    free(bytes);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}

/* ---- recognitions --------------------------------------------------------
 * tinyasr recognizes in exactly one language. Given several ("en,ru,uk", Auto), a recognition holds its audio
 * until tinylid hears which one is spoken, then starts the recognizer in it and hands over the held audio first.
 * Without a detector, or without speech by the limit, it takes the first.
 */

#define RATE 16000
#define LIVE_FIRST (2 * RATE)  /* live: first try once this much is held, */
#define LIVE_EVERY RATE        /* then again after each further second, */
#define LIVE_SURE (5 * RATE)   /* before this, only a confident answer counts (replaying more lags Live), */
#define LIVE_LIMIT (30 * RATE) /* up to what tinylid hears at most */
#define FILE_HELD (60 * RATE)  /* files: "a minute from the start is enough" (tinylid.h) */

typedef struct {
    const tinyasr_models *m;
    const TinylidModel *lid;
    uint32_t beam;
    int file;
    void *r;          /* tinyasr_session or tinyasr_file; NULL until the language is known */
    char *candidates; /* while held */
    float *held;
    size_t n, cap, next_try;
    char *events; /* a session's events for the held audio, joined; valid until the next call */
    size_t events_len;
} recognition;

/* Appends one JSON event array's items to x->events (itself an array). */
static void events_add(recognition *x, const char *json) {
    size_t n = json == NULL ? 0 : strlen(json);
    if (n <= 2) return;
    char *grown = realloc(x->events, x->events_len + n + 1);
    if (grown == NULL) return;
    x->events = grown;
    if (x->events_len == 0) memcpy(x->events, json, n + 1);
    else {
        x->events[x->events_len - 1] = ',';             /* "[a" + ",b]" */
        memcpy(x->events + x->events_len, json + 1, n);
        n -= 1;
    }
    x->events_len += n;
}

static void *recognizer_new(recognition *x, const char *lang, char *err, size_t err_len) {
    return x->file ? (void *)tinyasr_file_new(x->m, lang, x->beam, err, err_len)
                   : (void *)tinyasr_session_new(x->m, lang, NULL, x->beam, 0, err, err_len);
}

static jlong recognition_new(JNIEnv *env, jlong m, jstring langs, jlong lid, jint beam, int file) {
    if (m == 0) return 0;
    char *l = dup_utf(env, langs);
    if (l == NULL) { throw_state(env, "no language"); return 0; }
    recognition *x = calloc(1, sizeof *x);
    if (x == NULL) { free(l); throw_state(env, "out of memory"); return 0; }
    x->m = (const tinyasr_models *)(intptr_t)m;
    x->lid = (const TinylidModel *)(intptr_t)lid;
    x->beam = (uint32_t)beam;
    x->file = file;
    char *comma = strchr(l, ',');
    if (comma == NULL || x->lid == NULL) {
        if (comma != NULL) *comma = '\0';
        char err[256] = "";
        x->r = recognizer_new(x, l, err, sizeof err);
        free(l);
        if (x->r == NULL) { free(x); throw_state(env, err); return 0; }
    } else {
        x->candidates = l;
        x->next_try = file ? FILE_HELD : LIVE_FIRST;
    }
    return (jlong)(intptr_t)x;
}

/* Starts the recognizer once the language is known (or must be guessed: last), handing it the held audio.
 * A session's events for that audio are returned; NULL if there is none or nothing started. */
static const char *recognition_settle(recognition *x, int last) {
    if (x->r != NULL || x->candidates == NULL) return NULL;
    char lang[32] = "";
    float p = 0;
    int heard = x->n > 0 && tinylid_detect(x->lid, x->held, x->n, x->candidates, lang, sizeof lang, &p) == 1;
    if (heard && !last && !x->file && x->n < LIVE_SURE && p < 0.8f) heard = 0;
    if (!heard) {
        if (!last && x->n < (x->file ? FILE_HELD : LIVE_LIMIT)) {
            x->next_try = x->n + LIVE_EVERY;
            return NULL;
        }
        char *comma = strchr(x->candidates, ',');
        if (comma != NULL) *comma = '\0';
        snprintf(lang, sizeof lang, "%s", x->candidates);
    }
    char err[256] = "";
    x->r = recognizer_new(x, lang, err, sizeof err);
    if (x->r == NULL) __android_log_print(ANDROID_LOG_ERROR, "tinyasr", "recognizer for %s: %s", lang, err);
    free(x->candidates);
    x->candidates = NULL;
    if (x->r != NULL && x->n > 0) {
        if (x->file) tinyasr_file_push(x->r, x->held, x->n);
        /* In the 100 ms chunks live audio comes in: streaming output depends on them. */
        else for (size_t at = 0; at < x->n; at += RATE / 10)
            events_add(x, tinyasr_session_push(x->r, x->held + at, x->n - at < RATE / 10 ? x->n - at : RATE / 10));
    }
    free(x->held);
    x->held = NULL;
    x->n = x->cap = 0;
    return x->events;
}

/* Feeds audio; a session's events are returned (NULL: none). */
static const char *recognition_push(recognition *x, const float *pcm, size_t n) {
    free(x->events);
    x->events = NULL;
    x->events_len = 0;
    if (x->r != NULL) return x->file ? (tinyasr_file_push(x->r, pcm, n), NULL) : tinyasr_session_push(x->r, pcm, n);
    if (x->candidates == NULL) return NULL; /* the recognizer failed to start */
    if (x->n + n > x->cap) {
        size_t cap = x->cap == 0 ? 4 * RATE : x->cap;
        while (cap < x->n + n) cap *= 2;
        float *grown = realloc(x->held, cap * sizeof *grown);
        if (grown == NULL) return recognition_settle(x, 1); /* drops this chunk rather than all */
        x->held = grown;
        x->cap = cap;
    }
    memcpy(x->held + x->n, pcm, n * sizeof *pcm);
    x->n += n;
    return x->n >= x->next_try ? recognition_settle(x, 0) : NULL;
}

static void recognition_free(recognition *x) {
    if (x == NULL) return;
    if (x->file) tinyasr_file_free(x->r); else tinyasr_session_free(x->r);
    free(x->candidates);
    free(x->held);
    free(x->events);
    free(x);
}

/* ---- streaming ---------------------------------------------------------- */

JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionNew(JNIEnv *env, jclass clazz, jlong m, jstring langs, jlong lid, jint beam) {
    (void)clazz;
    return recognition_new(env, m, langs, lid, beam, 0);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionPush(JNIEnv *env, jclass clazz, jlong s,
                                               jfloatArray pcm, jint n) {
    (void)clazz;
    if (s == 0 || pcm == NULL || n <= 0 || n > (*env)->GetArrayLength(env, pcm)) return NULL;
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (p == NULL) return NULL;
    const char *r = recognition_push((recognition *)(intptr_t)s, p, (size_t)n);
    jstring out = r == NULL ? NULL : (*env)->NewStringUTF(env, r);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    return out;
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionFinish(JNIEnv *env, jclass clazz, jlong s) {
    (void)clazz;
    recognition *x = (recognition *)(intptr_t)s;
    if (x == NULL) return NULL;
    free(x->events);
    x->events = NULL;
    x->events_len = 0;
    recognition_settle(x, 1);
    if (x->r != NULL) events_add(x, tinyasr_session_finish(x->r));
    return x->events == NULL ? (x->r == NULL ? NULL : (*env)->NewStringUTF(env, "[]")) : (*env)->NewStringUTF(env, x->events);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionLang(JNIEnv *env, jclass clazz, jlong s) {
    (void)clazz;
    recognition *x = (recognition *)(intptr_t)s;
    if (x == NULL || x->r == NULL) return NULL;
    const char *r = tinyasr_session_lang(x->r);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeSessionFree(JNIEnv *env, jclass clazz, jlong s) {
    (void)env; (void)clazz;
    recognition_free((recognition *)(intptr_t)s);
}

/* ---- recorded file (streamed in, full-context pass) -------------------- */

JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileNew(JNIEnv *env, jclass clazz, jlong m, jstring langs, jlong lid, jint beam) {
    (void)clazz;
    return recognition_new(env, m, langs, lid, beam, 1);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFilePush(JNIEnv *env, jclass clazz, jlong f, jfloatArray pcm, jint n) {
    (void)clazz;
    if (f == 0 || pcm == NULL || n <= 0 || n > (*env)->GetArrayLength(env, pcm)) return;
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (p == NULL) return;
    recognition_push((recognition *)(intptr_t)f, p, (size_t)n); /* copies what it keeps */
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileFinish(JNIEnv *env, jclass clazz, jlong f) {
    (void)env; (void)clazz;
    recognition *x = (recognition *)(intptr_t)f;
    if (x == NULL) return;
    recognition_settle(x, 1);
    tinyasr_file_finish(x->r);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileNext(JNIEnv *env, jclass clazz, jlong f) {
    (void)clazz;
    recognition *x = (recognition *)(intptr_t)f;
    if (x == NULL || x->r == NULL) return NULL;
    const char *r = tinyasr_file_next(x->r);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT jstring JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileLang(JNIEnv *env, jclass clazz, jlong f) {
    (void)clazz;
    recognition *x = (recognition *)(intptr_t)f;
    if (x == NULL || x->r == NULL) return NULL;
    const char *r = tinyasr_file_lang(x->r);
    return r == NULL ? NULL : (*env)->NewStringUTF(env, r);
}

JNIEXPORT jfloat JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileProgress(JNIEnv *env, jclass clazz, jlong f) {
    (void)env; (void)clazz;
    recognition *x = (recognition *)(intptr_t)f;
    if (x == NULL) return -1;
    return x->r == NULL ? 0 : (jfloat)tinyasr_file_progress(x->r);
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_TinyAsr_nativeFileFree(JNIEnv *env, jclass clazz, jlong f) {
    (void)env; (void)clazz;
    recognition_free((recognition *)(intptr_t)f);
}
