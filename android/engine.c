#include <jni.h>
#include <string.h>
#include "tinyasr.h"

#define JNI(type,name) JNIEXPORT type JNICALL Java_ir_tinyasr_farsi_MainActivity_##name
static void fail(JNIEnv *env, const char *why) {
    (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"), why);
}

JNI(jlong,load)(JNIEnv *env, jclass cls, jstring asr, jstring vad, jstring para) {
    const char *a = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *v = (*env)->GetStringUTFChars(env, vad, NULL);
    const char *p = (*env)->GetStringUTFChars(env, para, NULL);
    char err[512] = {0};
    tinyasr_models *model = tinyasr_load_file(a, v, err, sizeof err);
    if (model && !tinyasr_set_para_file(model, p, err, sizeof err)) {
        tinyasr_free(model);
        model = NULL;
    }
    (*env)->ReleaseStringUTFChars(env, asr, a);
    (*env)->ReleaseStringUTFChars(env, vad, v);
    (*env)->ReleaseStringUTFChars(env, para, p);
    if (!model) fail(env, err);
    return (jlong)(intptr_t)model;
}

JNI(jlong,begin)(JNIEnv *env, jclass cls, jlong model) {
    char err[512] = {0};
    tinyasr_session *s = tinyasr_session_new((void*)(intptr_t)model, "fa", NULL, 4, 0, err, sizeof err);
    if (!s) fail(env, err);
    return (jlong)(intptr_t)s;
}

// Copy UTF-8 bytes before the session reuses its output buffer.
JNI(jbyteArray,step)(JNIEnv *env, jclass cls, jlong id, jshortArray pcm, jint n) {
    tinyasr_session *s = (void*)(intptr_t)id;
    const char *json;
    if (pcm) {
        jshort samples[640];
        float f[640];
        if (n < 1 || n > 640 || n > (*env)->GetArrayLength(env, pcm)) {
            fail(env, "Invalid frame length");
            return NULL;
        }
        (*env)->GetShortArrayRegion(env, pcm, 0, n, samples);
        for (int i=0; i<n; ++i) f[i] = samples[i] / 32768.0f;
        json = tinyasr_session_push(s, f, n);
    } else {
        json = tinyasr_session_finish(s);
    }
    if (!json || !strcmp(json, "[]")) return NULL;
    jsize bytes = (jsize)strlen(json);
    jbyteArray output = (*env)->NewByteArray(env, bytes);
    if (output) (*env)->SetByteArrayRegion(env, output, 0, bytes, (const jbyte*)json);
    return output;
}
JNI(void,end)(JNIEnv *env, jclass cls, jlong id) {
    tinyasr_session_free((void*)(intptr_t)id);
}
JNI(void,unload)(JNIEnv *env, jclass cls, jlong model) {
    tinyasr_free((void*)(intptr_t)model);
}

