// Study notes (offline AI) for Lecture Cam Plus Ultra: runs a Gemma 4 model with llama.cpp, on this device only.
// One file, two uses:
//   PC:    lcp-ai.exe (LCP_AI_MAIN), started by the Windows app (windows/Ai.cs); it talks over stdin/stdout.
//   Phone: liblcpai.so (JNI), used by AiEngine.java in the "LCPUltra + Whisper model" APK.
// Built in CI: .github/workflows/build-windows-whisper.yml and build-apk.yml (see ai/CMakeLists.txt).

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <stdint.h>
#include "llama.h"
#include "ggml-backend.h"

typedef struct {
    struct llama_model *model;
    struct llama_context *ctx;
    const struct llama_vocab *vocab;
    int n_ctx;
} lcp_ai;

typedef int (*lcp_piece_fn)(const char *piece, int len, void *user);   // returns nonzero to stop
typedef int (*lcp_prog_fn)(int percent, void *user);                   // returns nonzero to stop

static void quiet_log(enum ggml_log_level level, const char *text, void *user) {
    (void) user;
    if (level >= GGML_LOG_LEVEL_WARN) fputs(text, stderr);
}

/** The first graphics card the model can use, or "" (processor only). */
static void gpu_name(char *out, size_t len) {
    out[0] = 0;
    for (size_t i = 0; i < ggml_backend_dev_count(); i++) {
        ggml_backend_dev_t d = ggml_backend_dev_get(i);
        enum ggml_backend_dev_type t = ggml_backend_dev_type(d);
        if (t == GGML_BACKEND_DEVICE_TYPE_GPU || t == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            const char *n = ggml_backend_dev_description(d);
            snprintf(out, len, "%s", n ? n : "graphics card");
            return;
        }
    }
}

/** Loads the model. gpu: put it on the graphics card when there is one. info gets the graphics card's name, or "". */
static lcp_ai *lcp_ai_open(const char *path, int threads, int n_ctx, int gpu, char *info, size_t info_len) {
    llama_log_set(quiet_log, NULL);
    llama_backend_init();
    struct llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = gpu ? -1 : 0;   // -1: every layer on the graphics card
    struct llama_model *model = llama_model_load_from_file(path, mp);
    if (!model) return NULL;
    struct llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t) n_ctx;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    cp.no_perf = true;
    struct llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { llama_model_free(model); return NULL; }
    lcp_ai *a = (lcp_ai *) calloc(1, sizeof(lcp_ai));
    if (!a) { llama_free(ctx); llama_model_free(model); return NULL; }
    a->model = model;
    a->ctx = ctx;
    a->vocab = llama_model_get_vocab(model);
    a->n_ctx = (int) llama_n_ctx(ctx);
    if (info && info_len) {
        info[0] = 0;
        if (gpu) gpu_name(info, info_len);
    }
    return a;
}

static void lcp_ai_close(lcp_ai *a) {
    if (!a) return;
    llama_free(a->ctx);
    llama_model_free(a->model);
    free(a);
}

/** Text from outside goes into the prompt as plain text: Gemma's control marks ("<|", "|>") are taken out. */
static char *plain_copy(const char *s) {
    size_t n = strlen(s);
    char *o = (char *) malloc(n + 1);
    if (!o) return NULL;
    size_t k = 0;
    for (size_t i = 0; i < n; i++) {
        if (s[i] == '<' && s[i + 1] == '|') { o[k++] = '<'; i++; continue; }
        if (s[i] == '|' && s[i + 1] == '>') { o[k++] = '>'; i++; continue; }
        o[k++] = s[i];
    }
    o[k] = 0;
    return o;
}

/**
 * One answer. Gemma 4's chat format: <|turn>system ...<turn|> <|turn>user ...<turn|> <|turn>model (thinking left off).
 * Returns the number of tokens written, or: -1 the text is too long for the model's memory, -2 the model failed,
 * -3 stopped (cancelled), -4 out of memory.
 */
static int lcp_ai_generate(lcp_ai *a, const char *system, const char *user, int max_tokens,
                           lcp_piece_fn on_piece, lcp_prog_fn on_prog, void *ud) {
    char *s = plain_copy(system ? system : ""), *u = plain_copy(user ? user : "");
    if (!s || !u) { free(s); free(u); return -4; }
    const char *fmt = "<|turn>system\n%s<turn|>\n<|turn>user\n%s<turn|>\n<|turn>model\n";
    size_t plen = strlen(fmt) + strlen(s) + strlen(u) + 1;
    char *prompt = (char *) malloc(plen);
    if (!prompt) { free(s); free(u); return -4; }
    snprintf(prompt, plen, fmt, s, u);
    free(s);
    free(u);

    int cap = (int) plen + 16;
    llama_token *tok = (llama_token *) malloc(sizeof(llama_token) * (size_t) cap);
    if (!tok) { free(prompt); return -4; }
    int n = llama_tokenize(a->vocab, prompt, (int32_t) strlen(prompt), tok, cap, true, true);
    free(prompt);
    if (n < 0) { free(tok); return -2; }
    if (n + max_tokens + 8 > a->n_ctx) { free(tok); return -1; }

    llama_memory_clear(llama_get_memory(a->ctx), true);   // each answer starts fresh
    int batch = (int) llama_n_batch(a->ctx);
    for (int i = 0; i < n; i += batch) {
        int m = n - i < batch ? n - i : batch;
        if (llama_decode(a->ctx, llama_batch_get_one(tok + i, m)) != 0) { free(tok); return -2; }
        if (on_prog && on_prog((i + m) * 100 / n, ud)) { free(tok); return -3; }
    }
    free(tok);

    // steady, factual wording: a low temperature, and no word looping
    struct llama_sampler *sm = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sm, llama_sampler_init_penalties(llama_vocab_n_tokens(a->vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(sm, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sm, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sm, llama_sampler_init_temp(0.3f));
    llama_sampler_chain_add(sm, llama_sampler_init_dist(42));

    int made = 0, rc = 0, thought = 0;
    char piece[256];
    while (made < max_tokens) {
        llama_token t = llama_sampler_sample(sm, a->ctx, -1);
        if (llama_vocab_is_eog(a->vocab, t)) break;
        made++;
        int len = llama_token_to_piece(a->vocab, t, piece, (int32_t) sizeof piece - 1, 0, true);
        if (len < 0) len = 0;
        piece[len] = 0;
        if (llama_vocab_is_control(a->vocab, t)) {
            // a thinking channel ("<|channel>...<channel|>") is left out; any other mark is not text
            if (strstr(piece, "<|channel>")) thought = 1;
            else if (strstr(piece, "<channel|>")) thought = 0;
            else if (strstr(piece, "<turn|>")) break;
        } else if (!thought && len > 0 && on_piece && on_piece(piece, len, ud)) { rc = -3; break; }
        llama_token one = t;
        if (llama_decode(a->ctx, llama_batch_get_one(&one, 1)) != 0) { rc = -2; break; }
    }
    llama_sampler_free(sm);
    return rc < 0 ? rc : made;
}

#ifdef LCP_AI_MAIN
// ---------------- PC: lcp-ai.exe ----------------
// lcp-ai.exe -m MODEL [-t THREADS] [-c CONTEXT] [-ng]
// Out: "R gpu:NAME" or "R cpu" when the model is loaded (or "E msg" and exit 2).
// In, one request per line: "G MAXTOKENS BASE64(system) BASE64(user)"; "Q" quits.
// Out per request: "P PERCENT" while reading the text, "T BASE64(piece)" as it writes, then "D TOKENS" or "E CODE".
#ifdef _WIN32
#include <io.h>
#include <fcntl.h>
#endif

static const char B64[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

static void b64_out(const char *s, int n) {
    char buf[4];
    for (int i = 0; i < n; i += 3) {
        unsigned v = (unsigned char) s[i] << 16;
        if (i + 1 < n) v |= (unsigned char) s[i + 1] << 8;
        if (i + 2 < n) v |= (unsigned char) s[i + 2];
        buf[0] = B64[(v >> 18) & 63];
        buf[1] = B64[(v >> 12) & 63];
        buf[2] = i + 1 < n ? B64[(v >> 6) & 63] : '=';
        buf[3] = i + 2 < n ? B64[v & 63] : '=';
        fwrite(buf, 1, 4, stdout);
    }
}

static int b64_val(char c) {
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '+') return 62;
    if (c == '/') return 63;
    return -1;
}

/** Decodes base64 in place; returns the text (zero-ended). */
static char *b64_in(char *s) {
    size_t k = 0;
    unsigned v = 0;
    int bits = 0;
    for (size_t i = 0; s[i]; i++) {
        int d = b64_val(s[i]);
        if (d < 0) continue;
        v = (v << 6) | (unsigned) d;
        bits += 6;
        if (bits >= 8) { bits -= 8; s[k++] = (char) ((v >> bits) & 255); }
    }
    s[k] = 0;
    return s;
}

static int out_piece(const char *p, int len, void *ud) {
    (void) ud;
    fputs("T ", stdout);
    b64_out(p, len);
    fputc('\n', stdout);
    fflush(stdout);
    return 0;
}

static int out_prog(int pc, void *ud) {
    (void) ud;
    printf("P %d\n", pc);
    fflush(stdout);
    return 0;
}

/** One line of any length from stdin (NULL at the end). */
static char *read_line(void) {
    size_t cap = 1 << 16, n = 0;
    char *b = (char *) malloc(cap);
    if (!b) return NULL;
    int c;
    while ((c = getchar()) != EOF && c != '\n') {
        if (n + 1 >= cap) {
            char *nb = (char *) realloc(b, cap *= 2);
            if (!nb) { free(b); return NULL; }
            b = nb;
        }
        b[n++] = (char) c;
    }
    if (c == EOF && n == 0) { free(b); return NULL; }
    if (n && b[n - 1] == '\r') n--;
    b[n] = 0;
    if (n >= 3 && (unsigned char) b[0] == 0xEF && (unsigned char) b[1] == 0xBB && (unsigned char) b[2] == 0xBF) memmove(b, b + 3, n - 2);   // a byte-order mark
    return b;
}

int main(int argc, char **argv) {
#ifdef _WIN32
    _setmode(_fileno(stdin), _O_BINARY);
    _setmode(_fileno(stdout), _O_BINARY);
#endif
    const char *model = NULL;
    int threads = 4, n_ctx = 8192, gpu = 1;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "-m") && i + 1 < argc) model = argv[++i];
        else if (!strcmp(argv[i], "-t") && i + 1 < argc) threads = atoi(argv[++i]);
        else if (!strcmp(argv[i], "-c") && i + 1 < argc) n_ctx = atoi(argv[++i]);
        else if (!strcmp(argv[i], "-ng")) gpu = 0;
    }
    if (!model) { puts("E no model given"); return 2; }
    if (threads < 1) threads = 1;
    ggml_backend_load_all();   // the processor's fastest code, and the graphics card part when GGML_BACKEND_PATH names it
    char info[256];
    lcp_ai *a = lcp_ai_open(model, threads, n_ctx, gpu, info, sizeof info);
    if (!a) { puts("E the model couldn't be loaded (not enough memory, or a damaged file)"); fflush(stdout); return 2; }
    if (info[0]) printf("R gpu:%s\n", info); else puts("R cpu");
    fflush(stdout);
    char *line;
    while ((line = read_line()) != NULL) {
        if (line[0] == 'Q') { free(line); break; }
        if (line[0] == 'G' && line[1] == ' ') {
            char *p = line + 2, *sys = strchr(p, ' '), *usr = sys ? strchr(sys + 1, ' ') : NULL;
            if (!sys || !usr) { puts("E 0"); fflush(stdout); free(line); continue; }
            *sys++ = 0;
            *usr++ = 0;
            int max_tokens = atoi(p);
            int r = lcp_ai_generate(a, b64_in(sys), b64_in(usr), max_tokens > 0 ? max_tokens : 512, out_piece, out_prog, NULL);
            if (r >= 0) printf("D %d\n", r); else printf("E %d\n", r);
            fflush(stdout);
        }
        free(line);
    }
    lcp_ai_close(a);
    llama_backend_free();
    return 0;
}
#endif

#ifdef __ANDROID__
// ---------------- Phone: JNI for AiEngine.java ----------------
#include <jni.h>

typedef struct {
    JNIEnv *env;
    jobject cb;
    jmethodID progress, cancelled;
    char *text;
    size_t len, cap;
    int oom;
} jcall;

static int j_piece(const char *p, int n, void *ud) {
    jcall *k = (jcall *) ud;
    if (k->len + (size_t) n + 1 > k->cap) {
        size_t nc = k->cap * 2 + (size_t) n + 1;
        char *t = (char *) realloc(k->text, nc);
        if (!t) { k->oom = 1; return 1; }
        k->text = t;
        k->cap = nc;
    }
    memcpy(k->text + k->len, p, (size_t) n);
    k->len += (size_t) n;
    k->text[k->len] = 0;
    return (*k->env)->CallBooleanMethod(k->env, k->cb, k->cancelled) ? 1 : 0;
}

static int j_prog(int pc, void *ud) {
    jcall *k = (jcall *) ud;
    (*k->env)->CallVoidMethod(k->env, k->cb, k->progress, pc);
    return (*k->env)->CallBooleanMethod(k->env, k->cb, k->cancelled) ? 1 : 0;
}

/** Loads the model (processor only on phones). Returns a handle, or 0. */
JNIEXPORT jlong JNICALL Java_com_lecturerecorder_app_AiEngine_nOpen(JNIEnv *env, jclass cls, jstring path, jint threads, jint nctx) {
    (void) cls;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    lcp_ai *a = lcp_ai_open(p, threads, nctx, 0, NULL, 0);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong) (intptr_t) a;
}

/**
 * One answer as UTF-8 bytes, or null. code[0] gets the result: tokens written, or -1 too long, -2 failed, -3 stopped, -4 out of memory.
 * cb: progress(int) while reading the text, cancelled() checked often.
 */
JNIEXPORT jbyteArray JNICALL Java_com_lecturerecorder_app_AiEngine_nGenerate(JNIEnv *env, jclass cls, jlong h, jbyteArray system, jbyteArray user,
                                                                            jint maxTokens, jobject cb, jintArray code) {
    (void) cls;
    lcp_ai *a = (lcp_ai *) (intptr_t) h;
    jint rcv = -2;
    if (!a) { (*env)->SetIntArrayRegion(env, code, 0, 1, &rcv); return NULL; }
    jsize sl = (*env)->GetArrayLength(env, system), ul = (*env)->GetArrayLength(env, user);
    char *s = (char *) malloc((size_t) sl + 1), *u = (char *) malloc((size_t) ul + 1);
    jcall k = { env, cb, NULL, NULL, (char *) malloc(4096), 0, 4096, 0 };
    if (!s || !u || !k.text) {
        free(s); free(u); free(k.text);
        rcv = -4; (*env)->SetIntArrayRegion(env, code, 0, 1, &rcv); return NULL;
    }
    (*env)->GetByteArrayRegion(env, system, 0, sl, (jbyte *) s); s[sl] = 0;
    (*env)->GetByteArrayRegion(env, user, 0, ul, (jbyte *) u); u[ul] = 0;
    k.text[0] = 0;
    jclass cc = (*env)->GetObjectClass(env, cb);
    k.progress = (*env)->GetMethodID(env, cc, "progress", "(I)V");
    k.cancelled = (*env)->GetMethodID(env, cc, "cancelled", "()Z");
    int r = lcp_ai_generate(a, s, u, maxTokens, j_piece, j_prog, &k);
    free(s);
    free(u);
    if (k.oom) r = -4;
    rcv = r;
    (*env)->SetIntArrayRegion(env, code, 0, 1, &rcv);
    jbyteArray out = NULL;
    if (r >= 0) {
        out = (*env)->NewByteArray(env, (jsize) k.len);
        if (out) (*env)->SetByteArrayRegion(env, out, 0, (jsize) k.len, (const jbyte *) k.text);
    }
    free(k.text);
    return out;
}

JNIEXPORT void JNICALL Java_com_lecturerecorder_app_AiEngine_nFree(JNIEnv *env, jclass cls, jlong h) {
    (void) env; (void) cls;
    lcp_ai_close((lcp_ai *) (intptr_t) h);
}
#endif
