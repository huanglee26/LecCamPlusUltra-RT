// One-time conversion of a downloaded Whisper model to the Q4_0 format, which phones and PCs run much faster
// (ggml repacks Q4_0 for the processor's fastest instructions). Used for the "Most accurate" pack.
// Phone: called through JNI (lcp_whisper.c). PC: the small lcp-requant.exe tool (LCP_REQUANT_MAIN).

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include "ggml.h"
#include "lcp_requant.h"

static int rd(FILE *f, void *p, size_t n) { return fread(p, 1, n, f) == n; }
static int wr(FILE *f, const void *p, size_t n) { return fwrite(p, 1, n, f) == n; }

/** Returns 0 when done, 1 when cancelled, a negative number on error. */
int lcp_requant(const char *in_path, const char *out_path, lcp_progress_fn progress, void *user) {
    FILE *in = fopen(in_path, "rb"), *out = NULL;
    if (!in) return -1;
    fseek(in, 0, SEEK_END);
    long long total = ftell(in);
    fseek(in, 0, SEEK_SET);
    out = fopen(out_path, "wb");
    int rc = -2;
    void *src = NULL; float *f32 = NULL; void *dst = NULL;
    size_t cap_src = 0, cap_f32 = 0, cap_dst = 0;
    if (!out) goto done;

    uint32_t magic; int32_t hp[11];
    if (!rd(in, &magic, 4) || magic != 0x67676d6c || !rd(in, hp, sizeof hp)) { rc = -3; goto done; }
    const int32_t ftype = hp[10] % GGML_QNT_VERSION_FACTOR;
    const enum ggml_type wtype = ggml_ftype_to_ggml_type((enum ggml_ftype) ftype);   // the type of the model's big matrices
    hp[10] = GGML_FTYPE_MOSTLY_Q4_0 + GGML_QNT_VERSION * GGML_QNT_VERSION_FACTOR;
    if (!wr(out, &magic, 4) || !wr(out, hp, sizeof hp)) goto done;

    // mel filters and vocabulary: copied as they are
    int32_t nm, nf;
    if (!rd(in, &nm, 4) || !rd(in, &nf, 4) || !wr(out, &nm, 4) || !wr(out, &nf, 4)) goto done;
    {
        size_t n = (size_t) nm * nf * 4;
        char *b = (char *) malloc(n);
        if (!b || !rd(in, b, n) || !wr(out, b, n)) { free(b); goto done; }
        free(b);
    }
    int32_t nv;
    if (!rd(in, &nv, 4) || !wr(out, &nv, 4)) goto done;
    for (int i = 0; i < nv; i++) {
        int32_t l; char w[1024];
        if (!rd(in, &l, 4) || l < 0 || l > (int32_t) sizeof w || !rd(in, w, (size_t) l) || !wr(out, &l, 4) || !wr(out, w, (size_t) l)) goto done;
    }

    int last = -1;
    for (;;) {
        int32_t hdr[3];
        size_t got = fread(hdr, 1, sizeof hdr, in);
        if (got == 0) break;
        if (got != sizeof hdr) goto done;
        int32_t nd = hdr[0], nl = hdr[1], tt = hdr[2], ne[4] = {1, 1, 1, 1};
        char name[256];
        if (nd < 1 || nd > 4 || nl <= 0 || nl >= (int32_t) sizeof name || !rd(in, ne, 4 * (size_t) nd) || !rd(in, name, (size_t) nl)) goto done;
        const int64_t rows = (int64_t) ne[1] * ne[2] * ne[3];
        const size_t src_size = ggml_row_size((enum ggml_type) tt, ne[0]) * rows;
        if (src_size > cap_src) { void *p = realloc(src, src_size); if (!p) goto done; src = p; cap_src = src_size; }
        if (!rd(in, src, src_size)) goto done;

        int convert = tt == (int32_t) wtype && tt != GGML_TYPE_Q4_0 && ne[0] % 32 == 0;
        if (!convert) {
            if (!wr(out, hdr, sizeof hdr) || !wr(out, ne, 4 * (size_t) nd) || !wr(out, name, (size_t) nl) || !wr(out, src, src_size)) goto done;
        } else {
            const int64_t n = (int64_t) ne[0] * rows;
            if ((size_t) n > cap_f32) { float *p = (float *) realloc(f32, (size_t) n * sizeof(float)); if (!p) goto done; f32 = p; cap_f32 = (size_t) n; }
            const struct ggml_type_traits *tr = ggml_get_type_traits((enum ggml_type) tt);
            if (tt == GGML_TYPE_F32) memcpy(f32, src, (size_t) n * 4);
            else if (tr->to_float) tr->to_float(src, f32, n);
            else goto done;
            const size_t dst_size = ggml_row_size(GGML_TYPE_Q4_0, ne[0]) * rows;
            if (dst_size > cap_dst) { void *p = realloc(dst, dst_size); if (!p) goto done; dst = p; cap_dst = dst_size; }
            ggml_quantize_chunk(GGML_TYPE_Q4_0, f32, dst, 0, rows, ne[0], NULL);
            int32_t h2[3] = {nd, nl, GGML_TYPE_Q4_0};
            if (!wr(out, h2, sizeof h2) || !wr(out, ne, 4 * (size_t) nd) || !wr(out, name, (size_t) nl) || !wr(out, dst, dst_size)) goto done;
        }
        if (progress) {
            int pc = total > 0 ? (int) (ftell(in) * 100 / total) : 0;
            if (pc != last) { last = pc; if (progress(pc, user)) { rc = 1; goto done; } }
        }
    }
    rc = 0;
done:
    free(src); free(f32); free(dst);
    if (in) fclose(in);
    if (out && fclose(out) != 0 && rc == 0) rc = -4;
    if (rc != 0) remove(out_path);
    return rc;
}

#ifdef LCP_REQUANT_MAIN
static int print_progress(int pc, void *user) { (void) user; printf("progress = %d%%\n", pc); fflush(stdout); return 0; }

int main(int argc, char **argv) {
    if (argc != 3) { fprintf(stderr, "usage: lcp-requant model.bin out-q4_0.bin\n"); return 2; }
    int rc = lcp_requant(argv[1], argv[2], print_progress, NULL);
    if (rc != 0) fprintf(stderr, "failed: %d\n", rc);
    return rc == 0 ? 0 : 1;
}
#endif
