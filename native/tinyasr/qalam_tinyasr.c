// JNI shim between the app (TinyAsr.kt) and the tinyasr engine (Apache-2.0, https://github.com/dkaraush/tinyasr),
// which runs the TinyASR language packs and Shenava Rizeh v1.5. Built into libqalam_tinyasr.so by build.sh. Strings out are UTF-8 JSON (modified
// UTF-8 is not needed: JSON from tinyasr is escaped, and NewStringUTF only needs no NUL or 4-byte forms; non-BMP
// characters do not occur in Persian text).
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"

static void fail(JNIEnv *env, const char *reason) {
    (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"), reason);
}

static uint8_t *slurp(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    uint8_t *b = n > 0 ? malloc((size_t)n) : NULL;
    if (b && fread(b, 1, (size_t)n, f) != (size_t)n) { free(b); b = NULL; }
    fclose(f);
    *len = b ? (size_t)n : 0;
    return b;
}

// Returns the models handle, or 0 (the reason is thrown as IllegalStateException).
JNIEXPORT jlong JNICALL Java_app_getmirza_qalam_TinyAsr_load(JNIEnv *env, jclass c, jstring model, jstring vad, jint threads) {
    const char *mp = (*env)->GetStringUTFChars(env, model, NULL);
    const char *vp = (*env)->GetStringUTFChars(env, vad, NULL);
    size_t ml = 0, vl = 0;
    uint8_t *mb = slurp(mp, &ml), *vb = slurp(vp, &vl);
    char err[256] = "model file not readable";
    tinyasr_models *m = (mb && vb) ? tinyasr_load(mb, ml, vb, vl, err, sizeof err) : NULL;
    free(mb); free(vb);
    (*env)->ReleaseStringUTFChars(env, model, mp);
    (*env)->ReleaseStringUTFChars(env, vad, vp);
    if (!m) {
        fail(env, err);
        return 0;
    }
    if (threads > 1) tinyasr_set_threads(m, (uint32_t)threads);
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL Java_app_getmirza_qalam_TinyAsr_free(JNIEnv *env, jclass c, jlong m) {
    tinyasr_free((tinyasr_models *)(intptr_t)m);
}

// lang: the one language spoken, a code the model has (else the reason is thrown as IllegalStateException).
// Beam 1 (greedy) keeps live re-decodes light on a phone.
JNIEXPORT jlong JNICALL Java_app_getmirza_qalam_TinyAsr_sessionNew(JNIEnv *env, jclass c, jlong m, jstring lang, jint beam) {
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    char err[256] = "no session";
    tinyasr_session *s = tinyasr_session_new((const tinyasr_models *)(intptr_t)m, l, NULL, (uint32_t)beam, 1, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (!s) fail(env, err);
    return (jlong)(intptr_t)s;
}

static jstring out(JNIEnv *env, const char *s) { return (*env)->NewStringUTF(env, s ? s : "[]"); }

JNIEXPORT jstring JNICALL Java_app_getmirza_qalam_TinyAsr_push(JNIEnv *env, jclass c, jlong s, jfloatArray pcm) {
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    const char *r = tinyasr_session_push((tinyasr_session *)(intptr_t)s, p, (size_t)n);
    jstring j = out(env, r);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    return j;
}

JNIEXPORT jstring JNICALL Java_app_getmirza_qalam_TinyAsr_finish(JNIEnv *env, jclass c, jlong s) {
    return out(env, tinyasr_session_finish((tinyasr_session *)(intptr_t)s));
}

JNIEXPORT void JNICALL Java_app_getmirza_qalam_TinyAsr_sessionFree(JNIEnv *env, jclass c, jlong s) {
    tinyasr_session_free((tinyasr_session *)(intptr_t)s);
}
