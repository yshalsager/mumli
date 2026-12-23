// libopus encoder for recordings: 16 kHz mono PCM16LE in 20 ms frames.
#include <jni.h>
#include <stdint.h>
#include <opus.h>

#define FRAME 320

JNIEXPORT jlong JNICALL
Java_dev_tinyasr_app_Opus_nativeNew(JNIEnv *env, jclass cls, jint bitrate) {
    (void) env; (void) cls;
    int error;
    OpusEncoder *encoder = opus_encoder_create(16000, 1, OPUS_APPLICATION_AUDIO, &error);
    if (error != OPUS_OK) return 0;
    if (opus_encoder_ctl(encoder, OPUS_SET_BITRATE(bitrate)) != OPUS_OK
            || opus_encoder_ctl(encoder, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE)) != OPUS_OK) {
        opus_encoder_destroy(encoder);
        return 0;
    }
    return (jlong) (intptr_t) encoder;
}

JNIEXPORT jint JNICALL
Java_dev_tinyasr_app_Opus_nativeLookahead(JNIEnv *env, jclass cls, jlong handle) {
    (void) env; (void) cls;
    opus_int32 samples = 0;
    if (opus_encoder_ctl((OpusEncoder *) (intptr_t) handle, OPUS_GET_LOOKAHEAD(&samples)) != OPUS_OK) return -1;
    return samples;
}

/** Encodes one frame of pcm into out; returns the packet size or a negative error. */
JNIEXPORT jint JNICALL
Java_dev_tinyasr_app_Opus_nativeEncode(JNIEnv *env, jclass cls, jlong handle, jbyteArray pcm, jbyteArray out) {
    (void) cls;
    opus_int16 frame[FRAME]; // PCM16LE matches the little-endian ABIs we build for.
    unsigned char packet[1275];
    if (handle == 0) return OPUS_INVALID_STATE; // used after close: report, don't crash
    jsize size = (*env)->GetArrayLength(env, pcm), room = (*env)->GetArrayLength(env, out);
    if (size < FRAME * 2) return OPUS_BAD_ARG;
    (*env)->GetByteArrayRegion(env, pcm, 0, FRAME * 2, (jbyte *) frame);
    int n = opus_encode((OpusEncoder *) (intptr_t) handle, frame, FRAME, packet, (opus_int32) sizeof packet);
    if (n > room) return OPUS_BUFFER_TOO_SMALL;
    if (n > 0) (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *) packet);
    return n;
}

JNIEXPORT void JNICALL
Java_dev_tinyasr_app_Opus_nativeFree(JNIEnv *env, jclass cls, jlong handle) {
    (void) env; (void) cls;
    if (handle != 0) opus_encoder_destroy((OpusEncoder *) (intptr_t) handle);
}
