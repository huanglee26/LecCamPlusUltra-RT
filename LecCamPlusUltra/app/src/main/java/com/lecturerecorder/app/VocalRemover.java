package com.lecturerecorder.app;

/**
 * Frequency-domain vocal remover (plain Java, no Android classes).
 * In ~2000 frequency bands, the part of the sound that is identical in left and right (the lead voice)
 * is estimated and subtracted. Bass below ~150 Hz is kept and the result stays stereo.
 * push() stereo samples, then read the processed samples from out(); flush() at the end.
 * Output is aligned with input (no delay); total output length equals total input length.
 */
public final class VocalRemover {
    private final int N, H, P, pow;
    private final boolean denoise;          // noise reduction instead of vocal reduction
    private double[] nps, noise, gs;
    private double up;
    private int lo;
    private final double[] win, band, cos, sin, re, im, sl, sr, sc;
    private final int[] rev;
    private float[] inL, inR;
    private int fill;
    private final double[] accL, accR;
    private long outPos, total;
    private boolean first = true;
    // output collected by the last push/flush
    private float[] outL = new float[0], outR = new float[0];
    private int outN;

    public VocalRemover(int rate, boolean strong) { this(rate, strong, false); }

    /** Noise reduction: steady background noise (fans, hum, hiss) is learnt per band and turned down. */
    public static VocalRemover noiseReducer(int rate) { return new VocalRemover(rate, false, true); }

    private VocalRemover(int rate, boolean strong, boolean denoise) {
        this.denoise = denoise;
        N = rate > 60000 ? 4096 : 2048; H = N / 4; P = N - H; pow = strong ? 1 : 2;
        if (denoise) { nps = new double[N / 2 + 1]; noise = new double[N / 2 + 1]; gs = new double[N / 2 + 1]; java.util.Arrays.fill(gs, 1); up = Math.pow(10, 0.3 / ((double) rate / H)); lo = Math.max(1, (int) Math.round(60.0 * N / rate)); }
        win = new double[N]; for (int i = 0; i < N; i++) win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N);
        double lo = strong ? 100 : 150, hi = 14000; band = new double[N / 2 + 1];
        for (int k = 0; k <= N / 2; k++) { double f = (double) k * rate / N; band[k] = clamp((f - lo * 0.5) / (lo * 0.5)) * clamp((hi * 1.2 - f) / (hi * 0.2)); }
        rev = new int[N]; int bits = Integer.numberOfTrailingZeros(N);
        for (int i = 0; i < N; i++) { int r = 0; for (int b = 0; b < bits; b++) r |= ((i >> b) & 1) << (bits - 1 - b); rev[i] = r; }
        cos = new double[N / 2]; sin = new double[N / 2];
        for (int i = 0; i < N / 2; i++) { cos[i] = Math.cos(2 * Math.PI * i / N); sin[i] = -Math.sin(2 * Math.PI * i / N); }
        re = new double[N]; im = new double[N]; sl = new double[N / 2 + 1]; sr = new double[N / 2 + 1]; sc = new double[N / 2 + 1];
        accL = new double[N]; accR = new double[N];
        reset();
    }

    private static double clamp(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

    public void reset() {
        inL = new float[N * 4]; inR = new float[N * 4]; fill = P;
        java.util.Arrays.fill(accL, 0); java.util.Arrays.fill(accR, 0);
        outPos = -P; total = 0; first = true; outN = 0;
    }

    private void fft(boolean inv) {
        for (int i = 0; i < N; i++) { int j = rev[i]; if (j > i) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
        for (int size = 2; size <= N; size <<= 1) {
            int half = size >> 1, step = N / size;
            for (int s = 0; s < N; s += size) for (int k = 0; k < half; k++) {
                double c = cos[k * step], sn = inv ? -sin[k * step] : sin[k * step]; int a = s + k, b = a + half;
                double tr = re[b] * c - im[b] * sn, ti = re[b] * sn + im[b] * c;
                re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti;
            }
        }
    }

    private void frame() {
        final double a = 0.65;
        for (int i = 0; i < N; i++) { re[i] = inL[i] * win[i]; im[i] = inR[i] * win[i]; }
        fft(false);
        for (int k = 0; k <= N / 2; k++) {
            int nk = (N - k) % N;
            double zr = re[k], zi = im[k], nr = re[nk], ni = im[nk];
            double Ar = (zr + nr) / 2, Ai = (zi - ni) / 2, Br = (zi + ni) / 2, Bi = (nr - zr) / 2;
            if (denoise) {
                double p = (Ar * Ar + Ai * Ai + Br * Br + Bi * Bi) / 2;
                if (first) { nps[k] = p; noise[k] = p; } else { nps[k] = 0.75 * nps[k] + 0.25 * p; noise[k] = Math.min(nps[k], noise[k] * up); }
                double g = 1 - 2.2 * noise[k] / (nps[k] + 1e-20);
                g = g < 0.12 ? 0.12 : Math.sqrt(g);
                if (k < lo) g = Math.min(g, 0.3);   // rumble below ~60 Hz
                g = g > gs[k] ? g : 0.65 * gs[k] + 0.35 * g; gs[k] = g;
                double ar = Ar * g, ai = Ai * g, br = Br * g, bi = Bi * g;
                re[k] = ar - bi; im[k] = ai + br;
                if (k != 0 && k < N / 2) { re[nk] = ar + bi; im[nk] = -ai + br; }
                continue;
            }
            double pl = Ar * Ar + Ai * Ai, pr = Br * Br + Bi * Bi, cr = Ar * Br + Ai * Bi;
            if (first) { sl[k] = pl; sr[k] = pr; sc[k] = cr; }
            else { sl[k] = a * sl[k] + (1 - a) * pl; sr[k] = a * sr[k] + (1 - a) * pr; sc[k] = a * sc[k] + (1 - a) * cr; }
            double g = clamp(sc[k] / ((sl[k] + sr[k] + 2 * sc[k]) / 4 + 1e-20));
            if (pow == 2) g *= g;
            g *= band[k];
            double Mr = (Ar + Br) / 2 * g, Mi = (Ai + Bi) / 2 * g, ar = Ar - Mr, ai = Ai - Mi, br = Br - Mr, bi = Bi - Mi;
            re[k] = ar - bi; im[k] = ai + br;
            if (k != 0 && k < N / 2) { re[nk] = ar + bi; im[nk] = -ai + br; }
        }
        first = false;
        fft(true);
        double s = 1.0 / (N * 1.5);
        for (int i = 0; i < N; i++) { accL[i] += re[i] * win[i] * s; accR[i] += im[i] * win[i] * s; }
    }

    private void ensureIn(int need) {
        if (need <= inL.length) return;
        int c = inL.length; while (c < need) c *= 2;
        inL = java.util.Arrays.copyOf(inL, c); inR = java.util.Arrays.copyOf(inR, c);
    }

    private void ensureOut(int need) {
        if (need <= outL.length) return;
        int c = Math.max(need, outL.length * 2);
        outL = java.util.Arrays.copyOf(outL, c); outR = java.util.Arrays.copyOf(outR, c);
    }

    private void drain(boolean fin) {
        while (fill >= N) {
            frame();
            int from = (int) Math.max(0, -outPos), to = (int) Math.min(H, total - outPos);
            if (to > from) {
                ensureOut(outN + to - from);
                for (int i = from; i < to; i++) { outL[outN] = (float) accL[i]; outR[outN] = (float) accR[i]; outN++; }
            }
            outPos += H;
            System.arraycopy(accL, H, accL, 0, N - H); System.arraycopy(accR, H, accR, 0, N - H);
            java.util.Arrays.fill(accL, N - H, N, 0); java.util.Arrays.fill(accR, N - H, N, 0);
            System.arraycopy(inL, H, inL, 0, fill - H); System.arraycopy(inR, H, inR, 0, fill - H); fill -= H;
            if (fin && outPos >= total) break;
        }
    }

    /** Add n stereo samples. Afterwards, outCount() processed samples are available in outLeft()/outRight(). */
    public void push(float[] l, float[] r, int n) {
        outN = 0;
        ensureIn(fill + n);
        System.arraycopy(l, 0, inL, fill, n); System.arraycopy(r, 0, inR, fill, n);
        fill += n; total += n;
        drain(false);
    }

    /** No more input: produce the remaining samples. */
    public void flush() {
        outN = 0;
        while (outPos < total) {
            ensureIn(fill + N);
            java.util.Arrays.fill(inL, fill, fill + N, 0); java.util.Arrays.fill(inR, fill, fill + N, 0);
            fill += N;
            drain(true);
        }
    }

    public int outCount() { return outN; }
    public float[] outLeft() { return outL; }
    public float[] outRight() { return outR; }
}
