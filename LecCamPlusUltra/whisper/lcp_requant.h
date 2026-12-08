#pragma once
#ifdef __cplusplus
extern "C" {
#endif
/** Progress 0-100; return non-zero to cancel. */
typedef int (*lcp_progress_fn)(int percent, void *user);
/** Converts a whisper.cpp model to Q4_0. 0 = done, 1 = cancelled, negative = error (the output file is removed). */
int lcp_requant(const char *in_path, const char *out_path, lcp_progress_fn progress, void *user);
#ifdef __cplusplus
}
#endif
