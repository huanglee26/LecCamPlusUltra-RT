// Whisper (whisper.cpp) for LecCamPlusUltra: offline transcripts in Filipino, Taglish and many more languages.
// Built only for the "LCPUltra + Whisper model" APK (see whisper/CMakeLists.txt and .github/workflows/build-apk.yml).
// Java side: WhisperEngine.java.

#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdbool.h>
#ifdef __ANDROID__
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "LcpWhisper", __VA_ARGS__)
#else
#define LOGW(...) fprintf(stderr, __VA_ARGS__)
#endif
#include "whisper.h"
#include "ggml-backend.h"
#include "lcp_requant.h"

static int backends_loaded = 0;

static void load_backends(JNIEnv *env, jstring libDir) {
    if (backends_loaded) return;
    backends_loaded = 1;
    if (libDir != NULL) {
        const char *d = (*env)->GetStringUTFChars(env, libDir, NULL);
        ggml_backend_load_all_from_path(d);   // picks the fastest CPU code this phone supports
        (*env)->ReleaseStringUTFChars(env, libDir, d);
    }
    if (ggml_backend_reg_count() == 0) ggml_backend_load_all();
}

#ifdef __ANDROID__
// ---- reading the model straight from the APK ----
static size_t asset_read(void *ctx, void *output, size_t read_size) { return (size_t) AAsset_read((AAsset *) ctx, output, read_size); }
static bool asset_eof(void *ctx) { return AAsset_getRemainingLength64((AAsset *) ctx) <= 0; }
static void asset_close(void *ctx) { AAsset_close((AAsset *) ctx); }

JNIEXPORT jlong JNICALL Java_com_lecturerecorder_app_WhisperEngine_nInitAsset(JNIEnv *env, jclass cls, jobject assetManager, jstring assetPath, jstring libDir) {
    load_backends(env, libDir);
    AAssetManager *am = AAssetManager_fromJava(env, assetManager);
    const char *p = (*env)->GetStringUTFChars(env, assetPath, NULL);
    AAsset *a = AAssetManager_open(am, p, AASSET_MODE_STREAMING);
    (*env)->ReleaseStringUTFChars(env, assetPath, p);
    if (a == NULL) return 0;
    whisper_model_loader loader = { .context = a, .read = asset_read, .eof = asset_eof, .close = asset_close };
    struct whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    return (jlong) (intptr_t) whisper_init_with_params(&loader, cp);
}
#endif

/** For tests on a computer: the model from a file. */
JNIEXPORT jlong JNICALL Java_com_lecturerecorder_app_WhisperEngine_nInitFile(JNIEnv *env, jclass cls, jstring path, jstring libDir) {
    load_backends(env, libDir);
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    struct whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    struct whisper_context *c = whisper_init_from_file_with_params(p, cp);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong) (intptr_t) c;
}

JNIEXPORT void JNICALL Java_com_lecturerecorder_app_WhisperEngine_nFree(JNIEnv *env, jclass cls, jlong ctx) {
    if (ctx) whisper_free((struct whisper_context *) (intptr_t) ctx);
}

// ---- progress and Cancel, through the Java callback ----
typedef struct { JNIEnv *env; jobject cb; jmethodID progress, cancelled; } Call;

static void on_progress(struct whisper_context *c, struct whisper_state *s, int pc, void *user) {
    Call *k = (Call *) user;
    (*k->env)->CallVoidMethod(k->env, k->cb, k->progress, (jint) pc);
}

static bool on_abort(void *user) {
    Call *k = (Call *) user;
    return (*k->env)->CallBooleanMethod(k->env, k->cb, k->cancelled) == JNI_TRUE;
}

static bool on_encoder_begin(struct whisper_context *c, struct whisper_state *s, void *user) { return !on_abort(user); }

/**
 * Transcribes 16 kHz mono sound. Returns UTF-8 lines "startMs\tendMs\ttext\n", or null if it failed or was cancelled.
 * prompt: the words to expect ("Glossary: ...", kept for the whole part) and the end of the previous part's text,
 * so a long recording reads as one (may be null).
 */
JNIEXPORT jbyteArray JNICALL Java_com_lecturerecorder_app_WhisperEngine_nRun(JNIEnv *env, jclass cls, jlong ctx, jfloatArray pcm, jstring lang, jstring prompt, jint threads, jobject cb) {
    struct whisper_context *c = (struct whisper_context *) (intptr_t) ctx;
    if (!c) return NULL;
    jclass cbc = (*env)->GetObjectClass(env, cb);
    Call k = { env, cb, (*env)->GetMethodID(env, cbc, "progress", "(I)V"), (*env)->GetMethodID(env, cbc, "cancelled", "()Z") };

    struct whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    const char *pr = prompt ? (*env)->GetStringUTFChars(env, prompt, NULL) : NULL;
    p.language = l;
    p.detect_language = false;
    p.translate = false;
    p.n_threads = threads;
    p.print_progress = false; p.print_realtime = false; p.print_special = false; p.print_timestamps = false;
    p.suppress_nst = true;          // no "(music)" or "[BLANK_AUDIO]" labels
    p.initial_prompt = pr;
    p.carry_initial_prompt = pr && strncmp(pr, "Glossary: ", 10) == 0;   // words to expect: keep them for every 30-second window
    p.progress_callback = on_progress; p.progress_callback_user_data = &k;
    p.abort_callback = on_abort; p.abort_callback_user_data = &k;
    p.encoder_begin_callback = on_encoder_begin; p.encoder_begin_callback_user_data = &k;

    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    int rc = whisper_full(c, p, samples, n);
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (pr) (*env)->ReleaseStringUTFChars(env, prompt, pr);
    if (rc != 0) { LOGW("whisper_full failed: %d", rc); return NULL; }

    int segs = whisper_full_n_segments(c);
    size_t cap = 4096, len = 0;
    char *out = (char *) malloc(cap);
    if (!out) return NULL;
    for (int i = 0; i < segs; i++) {
        const char *t = whisper_full_get_segment_text(c, i);
        long long t0 = whisper_full_get_segment_t0(c, i) * 10, t1 = whisper_full_get_segment_t1(c, i) * 10;   // centiseconds → ms
        size_t need = strlen(t) + 64;
        if (len + need > cap) { while (len + need > cap) cap *= 2; char *o2 = (char *) realloc(out, cap); if (!o2) { free(out); return NULL; } out = o2; }
        len += (size_t) snprintf(out + len, cap - len, "%lld\t%lld\t", t0, t1);
        for (const char *q = t; *q; q++) out[len++] = (*q == '\n' || *q == '\r' || *q == '\t') ? ' ' : *q;
        out[len++] = '\n';
    }
    jbyteArray r = (*env)->NewByteArray(env, (jsize) len);
    if (r) (*env)->SetByteArrayRegion(env, r, 0, (jsize) len, (const jbyte *) out);
    free(out);
    return r;
}

// ---- one-time conversion of a downloaded pack to the faster Q4_0 format ----
static int requant_progress(int pc, void *user) {
    Call *k = (Call *) user;
    (*k->env)->CallVoidMethod(k->env, k->cb, k->progress, (jint) pc);
    return (*k->env)->CallBooleanMethod(k->env, k->cb, k->cancelled) == JNI_TRUE;
}

/** 0 = done, 1 = cancelled, negative = failed. */
JNIEXPORT jint JNICALL Java_com_lecturerecorder_app_WhisperEngine_nRequant(JNIEnv *env, jclass cls, jstring in, jstring out, jobject cb) {
    jclass cbc = (*env)->GetObjectClass(env, cb);
    Call k = { env, cb, (*env)->GetMethodID(env, cbc, "progress", "(I)V"), (*env)->GetMethodID(env, cbc, "cancelled", "()Z") };
    const char *a = (*env)->GetStringUTFChars(env, in, NULL), *b = (*env)->GetStringUTFChars(env, out, NULL);
    int rc = lcp_requant(a, b, requant_progress, &k);
    (*env)->ReleaseStringUTFChars(env, in, a);
    (*env)->ReleaseStringUTFChars(env, out, b);
    return rc;
}
