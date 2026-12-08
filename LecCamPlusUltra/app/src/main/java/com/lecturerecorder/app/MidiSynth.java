package com.lecturerecorder.app;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * MIDI → sound, the same way as the PC app: a small built-in synthesizer (General MIDI instrument families,
 * drums, stereo) renders the notes to a WAV file. Karaoke lyrics (.kar / lyric events) become an .ass file.
 */
final class MidiSynth {
    private MidiSynth() {}

    static final class Note { double t, dur, gain, pan, bend; int ch, prog, key, vel; }
    static final class Lyric { double t; String text; int tr; Lyric(double t, String s, int tr) { this.t = t; this.text = s; this.tr = tr; } }
    static final class Song { List<Note> notes = new ArrayList<>(); List<Lyric> lyrics = new ArrayList<>(); double duration; }

    // ---------------- parsing ----------------
    private static final class Ev { long tick; int o, ch, key, vel, n, v; String k, s; int tr; }

    static Song parse(byte[] b) throws Exception {
        int[] p = {0};
        if (b.length < 14 || b[0] != 'M' || b[1] != 'T' || b[2] != 'h' || b[3] != 'd') throw new Exception("This is not a MIDI file.");
        p[0] = 4;
        long hl = u32(b, p);
        int ntr = u16(b, 10), div = u16(b, 12);
        p[0] = (int) (8 + hl);
        if ((div & 0x8000) != 0) throw new Exception("This MIDI file uses SMPTE timing, which is not supported.");
        Charset cs;
        try { cs = Charset.forName("windows-1252"); } catch (Exception e) { cs = Charset.forName("ISO-8859-1"); }
        List<Ev> ev = new ArrayList<>();
        int order = 0;
        for (int tr = 0; tr < ntr && p[0] + 8 <= b.length; tr++) {
            if (!(b[p[0]] == 'M' && b[p[0] + 1] == 'T' && b[p[0] + 2] == 'r' && b[p[0] + 3] == 'k')) {
                p[0] += 8 + (int) u32at(b, p[0] + 4); tr--; continue;
            }
            p[0] += 4;
            long len = u32(b, p);
            int end = (int) Math.min(b.length, p[0] + len);
            long tick = 0;
            int run = 0;
            while (p[0] < end) {
                tick += vlq(b, p);
                int st = b[p[0]] & 255;
                if (st < 0x80) st = run; else { p[0]++; if (st < 0xF0) run = st; }
                if (st == 0xFF) {
                    int type = b[p[0]++] & 255;
                    int l = (int) vlq(b, p);
                    int d0 = p[0];
                    p[0] += l;
                    if (type == 0x51 && l >= 3) { Ev e = ev(tick, order++, "tempo"); e.v = ((b[d0] & 255) << 16) | ((b[d0 + 1] & 255) << 8) | (b[d0 + 2] & 255); ev.add(e); }
                    else if (type == 0x05 || type == 0x01) { Ev e = ev(tick, order++, type == 0x05 ? "lyric" : "text"); e.s = new String(b, d0, Math.min(l, b.length - d0), cs); e.tr = tr; ev.add(e); }
                    else if (type == 0x2F) break;
                } else if (st == 0xF0 || st == 0xF7) {
                    p[0] += (int) vlq(b, p);
                } else {
                    int t = st >> 4, ch = st & 15, d1 = b[p[0]++] & 255, d2 = (t == 0xC || t == 0xD) ? 0 : b[p[0]++] & 255;
                    Ev e = null;
                    if (t == 0x9 && d2 > 0) { e = ev(tick, order++, "on"); e.key = d1; e.vel = d2; }
                    else if (t == 0x8 || (t == 0x9)) { e = ev(tick, order++, "off"); e.key = d1; }
                    else if (t == 0xC) { e = ev(tick, order++, "prog"); e.v = d1; }
                    else if (t == 0xB) { e = ev(tick, order++, "cc"); e.n = d1; e.v = d2; }
                    else if (t == 0xE) { e = ev(tick, order++, "bend"); e.v = ((d2 << 7) | d1) - 8192; }
                    if (e != null) { e.ch = ch; ev.add(e); }
                }
            }
            p[0] = end;
        }
        ev.sort((x, y) -> x.tick != y.tick ? Long.compare(x.tick, y.tick)
                : ("off".equals(x.k) != "off".equals(y.k) ? ("off".equals(x.k) ? -1 : 1) : Integer.compare(x.o, y.o)));
        // ticks → seconds with the tempo map
        double tempo = 500000, sec = 0;
        long lastTick = 0;
        int[] prog = new int[16], vol = new int[16], expr = new int[16], pan = new int[16], bend = new int[16];
        boolean[] sus = new boolean[16];
        List<Map<Integer, List<Note>>> held = new ArrayList<>();
        List<List<Integer>> pedal = new ArrayList<>();
        for (int c = 0; c < 16; c++) { vol[c] = 100; expr[c] = 127; pan[c] = 64; held.add(new HashMap<>()); pedal.add(new ArrayList<>()); }
        Song song = new Song();
        List<Lyric> lyrics = new ArrayList<>(), texts = new ArrayList<>();
        for (Ev e : ev) {
            sec += (e.tick - lastTick) * tempo / 1e6 / div;
            lastTick = e.tick;
            switch (e.k) {
                case "tempo": tempo = e.v > 0 ? e.v : 500000; continue;
                case "lyric": lyrics.add(new Lyric(sec, e.s, e.tr)); continue;
                case "text": texts.add(new Lyric(sec, e.s, e.tr)); continue;
            }
            int c = e.ch;
            switch (e.k) {
                case "prog": prog[c] = e.v; break;
                case "cc":
                    if (e.n == 7) vol[c] = e.v; else if (e.n == 11) expr[c] = e.v; else if (e.n == 10) pan[c] = e.v;
                    else if (e.n == 64) { boolean on = e.v >= 64; if (sus[c] && !on) { for (int k : pedal.get(c)) close(held.get(c), k, sec); pedal.get(c).clear(); } sus[c] = on; }
                    else if (e.n == 121) { vol[c] = 100; expr[c] = 127; pan[c] = 64; }
                    break;
                case "bend": bend[c] = e.v; break;
                case "on": {
                    Note n = new Note();
                    n.t = sec; n.ch = c; n.prog = prog[c]; n.key = e.key; n.vel = e.vel;
                    n.gain = (vol[c] / 127.0) * (expr[c] / 127.0); n.pan = (pan[c] - 64) / 64.0; n.bend = bend[c] / 8192.0 * 2;
                    held.get(c).computeIfAbsent(e.key, k -> new ArrayList<>()).add(n);
                    song.notes.add(n);
                    break;
                }
                case "off": if (sus[c]) pedal.get(c).add(e.key); else close(held.get(c), e.key, sec); break;
            }
        }
        for (Map<Integer, List<Note>> h : held) for (List<Note> a : h.values()) for (Note n : a) n.dur = Math.max(0.1, Math.min(4, sec - n.t));
        double dur = 0;
        for (Note n : song.notes) dur = Math.max(dur, n.t + n.dur);
        song.duration = dur;
        // .kar files keep lyrics as text events in their own track; plain lyrics use meta 0x05
        song.lyrics = lyrics;
        if (lyrics.isEmpty()) {
            Map<Integer, List<Lyric>> byTr = new HashMap<>();
            for (Lyric x : texts) if (!x.text.startsWith("@")) byTr.computeIfAbsent(x.tr, k -> new ArrayList<>()).add(x);
            List<Lyric> best = null;
            for (List<Lyric> l : byTr.values()) if (best == null || l.size() > best.size()) best = l;
            if (best != null && best.size() > 8) song.lyrics = best;
        }
        return song;
    }

    private static Ev ev(long tick, int o, String k) { Ev e = new Ev(); e.tick = tick; e.o = o; e.k = k; return e; }
    private static void close(Map<Integer, List<Note>> h, int key, double t) {
        List<Note> a = h.get(key);
        if (a == null || a.isEmpty()) return;
        Note n = a.remove(0);
        n.dur = Math.max(0.03, t - n.t);
        if (a.isEmpty()) h.remove(key);
    }
    private static long u32(byte[] b, int[] p) { long v = u32at(b, p[0]); p[0] += 4; return v; }
    private static long u32at(byte[] b, int i) { return ((long) (b[i] & 255) << 24) | ((b[i + 1] & 255) << 16) | ((b[i + 2] & 255) << 8) | (b[i + 3] & 255); }
    private static int u16(byte[] b, int i) { return ((b[i] & 255) << 8) | (b[i + 1] & 255); }
    private static long vlq(byte[] b, int[] p) { long v = 0; int c; do { c = b[p[0]++] & 255; v = v * 128 + (c & 127); } while ((c & 128) != 0 && p[0] < b.length); return v; }

    // ---------------- sound ----------------
    // [wave, attack, decay, sustainLevel, release, filterCutoffMul (0 = none), detune cents, level] per General MIDI family
    private static final Object[][] VOICES = {
            {"piano", .002, 1.6, 0.0, .25, 14, 0, .9}, {"bell", .001, 1.2, 0.0, .6, 0, 0, .6}, {"square", .01, .1, .85, .08, 10, 4, .45}, {"sawtooth", .002, 1.0, 0.0, .2, 8, 0, .6},
            {"triangle", .004, .6, .5, .1, 6, 0, 1.0}, {"sawtooth", .12, .3, .85, .35, 6, 6, .42}, {"sawtooth", .15, .3, .85, .4, 5, 8, .4}, {"sawtooth", .03, .2, .8, .15, 10, 0, .45},
            {"square", .03, .2, .8, .12, 7, 0, .4}, {"sine", .04, .2, .85, .15, 0, 3, .7}, {"sawtooth", .005, .2, .8, .12, 12, 4, .42}, {"sawtooth", .3, .4, .85, .6, 5, 10, .38},
            {"sawtooth", .05, .5, .6, .4, 8, 6, .4}, {"piano", .002, 1.2, 0.0, .3, 12, 0, .8}, {"bell", .001, 1.5, 0.0, .6, 0, 0, .6}, {"sine", .01, .3, .6, .2, 0, 0, .5}};
    private static final int TABLE = 2048;
    private static final double[] PIANO = {0, 1, .5, .32, .22, .12, .08, .05, .03}, BELL = {0, 1, 0, .4, 0, .25, 0, 0, .15};

    /** A single-cycle wave for a family, with harmonics up to maxH (fewer for high notes, so they don't alias). */
    private static float[] table(String wave, double fmul, int maxH) {
        float[] t = new float[TABLE];
        double[] amp = new double[maxH + 1];
        for (int h = 1; h <= maxH; h++) {
            double a;
            switch (wave) {
                case "piano": a = h < PIANO.length ? PIANO[h] : 0; break;
                case "bell": a = h < BELL.length ? BELL[h] : 0; break;
                case "square": a = h % 2 == 1 ? 1.0 / h : 0; break;
                case "sawtooth": a = 1.0 / h; break;
                case "triangle": a = h % 2 == 1 ? ((h / 2) % 2 == 0 ? 1 : -1) / (double) (h * h) : 0; break;
                default: a = h == 1 ? 1 : 0;
            }
            if (fmul > 0) a /= Math.sqrt(1 + Math.pow(h / fmul, 4));   // the PC's low-pass filter, roughly
            amp[h] = a;
        }
        double peak = 0;
        for (int i = 0; i < TABLE; i++) {
            double x = 0, ph = 2 * Math.PI * i / TABLE;
            for (int h = 1; h <= maxH; h++) if (amp[h] != 0) x += amp[h] * Math.sin(h * ph);
            t[i] = (float) x;
            peak = Math.max(peak, Math.abs(x));
        }
        double norm = "piano".equals(wave) || "bell".equals(wave) || "sine".equals(wave) ? 1 : (peak > 0 ? 1 / peak : 1);
        for (int i = 0; i < TABLE; i++) t[i] *= norm;
        return t;
    }

    /** Renders the song to a 16-bit stereo WAV file. */
    static void renderWav(Song m, File out, IntConsumer progress, BooleanSupplier cancelled) throws Exception {
        final int rate = 44100;
        double dur = Math.min(m.duration + 2, 20 * 60);
        if (dur <= 0.5) throw new Exception("This MIDI file has no notes.");
        final long total = (long) Math.ceil(dur * rate);
        // tables per family and pitch range
        float[][][] tables = new float[16][3][];
        for (int f = 0; f < 16; f++) {
            String w = (String) VOICES[f][0];
            double fm = ((Number) VOICES[f][5]).doubleValue();
            tables[f][0] = table(w, fm, 32);
            tables[f][1] = table(w, fm, 10);
            tables[f][2] = table(w, fm, 4);
        }
        Map<Integer, float[]> drums = new HashMap<>();
        List<Note> notes = new ArrayList<>();
        for (Note n : m.notes) if (n.t < dur) notes.add(n);
        notes.sort((a, b) -> Double.compare(a.t, b.t));
        final int B = rate;   // one-second blocks
        float[] L = new float[B], R = new float[B];
        List<Note> active = new ArrayList<>();
        int next = 0;
        try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) {
            raf.setLength(0);
            raf.write(new byte[44]);
            OutputStream os = new BufferedOutputStream(new FileOutputStream(raf.getFD()), 1 << 16);
            byte[] pcm = new byte[B * 4];
            for (long b0 = 0; b0 < total; b0 += B) {
                if (cancelled.getAsBoolean()) return;
                int n = (int) Math.min(B, total - b0);
                java.util.Arrays.fill(L, 0);
                java.util.Arrays.fill(R, 0);
                double t0 = b0 / (double) rate, t1 = (b0 + n) / (double) rate;
                while (next < notes.size() && notes.get(next).t < t1) active.add(notes.get(next++));
                for (int i = active.size() - 1; i >= 0; i--) {
                    Note nt = active.get(i);
                    double stop = nt.ch == 9 ? nt.t + 1.6 : nt.t + nt.dur + ((Number) VOICES[nt.prog >> 3][4]).doubleValue() + 0.05;
                    if (stop <= t0) { active.remove(i); continue; }
                    double vel = Math.pow(nt.vel / 127.0, 1.6) * nt.gain;
                    double pp = Math.max(-1, Math.min(1, Math.round(nt.pan * 8) / 8.0)) * 0.7, x = (pp + 1) / 2;
                    float gl = (float) Math.cos(x * Math.PI / 2), gr = (float) Math.sin(x * Math.PI / 2);
                    int s0 = (int) Math.max(0, Math.ceil(nt.t * rate) - b0), s1 = (int) Math.min(n, Math.ceil(stop * rate) - b0);
                    if (nt.ch == 9) {
                        float[] d = drums.computeIfAbsent(drumKind(nt.key), k -> drum(k, rate));
                        long start = Math.round(nt.t * rate);
                        float v = (float) (vel * 0.55);
                        for (int s = s0; s < s1; s++) {
                            long k = b0 + s - start;
                            if (k < 0 || k >= d.length) continue;
                            float y = d[(int) k] * v;
                            L[s] += y * gl; R[s] += y * gr;
                        }
                        continue;
                    }
                    Object[] vc = VOICES[nt.prog >> 3];
                    double a = ((Number) vc[1]).doubleValue(), dcy = ((Number) vc[2]).doubleValue(), sl = ((Number) vc[3]).doubleValue(),
                            rel = ((Number) vc[4]).doubleValue(), det = ((Number) vc[6]).doubleValue(), lvl = ((Number) vc[7]).doubleValue();
                    double f = 440 * Math.pow(2, (nt.key - 69 + nt.bend) / 12.0), f2 = f * Math.pow(2, det / 1200);
                    float[] tb = tables[nt.prog >> 3][f < 500 ? 0 : f < 2000 ? 1 : 2];
                    double peak = vel * lvl * 0.28, sus = peak * Math.max(sl, 0.0001), end = nt.t + nt.dur;
                    double tauD = Math.max(0.01, dcy / 3), tauR = Math.max(0.01, rel / 3);
                    double atEnd = envBeforeRelease(end - nt.t, a, peak, sus, tauD);
                    for (int s = s0; s < s1; s++) {
                        double t = (b0 + s) / (double) rate, tt = t - nt.t;
                        double env = t < end ? envBeforeRelease(tt, a, peak, sus, tauD) : atEnd * Math.exp(-(t - end) / tauR);
                        double ph = f * tt;
                        float y = tb[(int) ((ph - Math.floor(ph)) * TABLE) & (TABLE - 1)];
                        if (det != 0) { double ph2 = f2 * tt; y += tb[(int) ((ph2 - Math.floor(ph2)) * TABLE) & (TABLE - 1)]; }
                        y *= (float) env;
                        L[s] += y * gl; R[s] += y * gr;
                    }
                }
                for (int s = 0; s < n; s++) {   // master: level and a gentle limiter (the PC uses a compressor)
                    int l = clip(Math.tanh(L[s] * 0.8 * 1.3) / 1.3), r = clip(Math.tanh(R[s] * 0.8 * 1.3) / 1.3);
                    pcm[s * 4] = (byte) l; pcm[s * 4 + 1] = (byte) (l >> 8); pcm[s * 4 + 2] = (byte) r; pcm[s * 4 + 3] = (byte) (r >> 8);
                }
                os.write(pcm, 0, n * 4);
                progress.accept((int) (b0 * 90 / total));
            }
            os.flush();
            long data = total * 4;
            raf.seek(0);
            raf.write(wavHeader(rate, 2, data));
        }
    }

    private static double envBeforeRelease(double tt, double a, double peak, double sus, double tauD) {
        if (tt < a) return peak * Math.max(0, tt) / a;
        return sus + (peak - sus) * Math.exp(-(tt - a) / tauD);
    }

    private static int clip(double v) { return (int) Math.round(Math.max(-1, Math.min(1, v)) * 32767); }

    private static byte[] wavHeader(int rate, int ch, long data) {
        java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes()).putInt((int) (36 + data)).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) ch)
         .putInt(rate).putInt(rate * ch * 2).putShort((short) (ch * 2)).putShort((short) 16).put("data".getBytes()).putInt((int) data);
        return h.array();
    }

    // ---------------- drums ----------------
    private static int drumKind(int key) {
        if (key == 35 || key == 36) return 1;
        if (key == 38 || key == 40 || key == 37 || key == 39) return 2;
        if (key == 42 || key == 44) return 3;
        if (key == 46) return 4;
        if (key == 49 || key == 57 || key == 52 || key == 55) return 5;
        if (key == 51 || key == 59 || key == 53) return 6;
        if (key >= 41 && key <= 50) return 100 + key;   // toms, by pitch
        return 7;
    }

    /** One drum hit at full strength, made once and reused. */
    private static float[] drum(int kind, int rate) {
        double len, gain;
        Random rnd = new Random(kind * 7919L);
        switch (kind) { case 1: len = .35; gain = 1.6; break; case 2: len = .22; gain = .9; break; case 3: len = .06; gain = .5; break; case 4: len = .35; gain = .45; break;
            case 5: len = 1.4; gain = .4; break; case 6: len = .8; gain = .4; break; case 7: len = .15; gain = .5; break; default: len = .4; gain = 1.1; }
        int n = (int) (len * rate);
        float[] out = new float[n];
        // noise part
        double[] bq = null;
        switch (kind) { case 2: bq = biquad("hp", 1200, .7, rate); break; case 3: bq = biquad("hp", 7000, .7, rate); break; case 4: bq = biquad("hp", 6500, .7, rate); break;
            case 5: bq = biquad("hp", 5000, .7, rate); break; case 6: bq = biquad("bp", 8000, 2, rate); break; case 7: bq = biquad("bp", 3000, 1.5, rate); break; }
        double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) rate, s = 0;
            if (bq != null) {
                double x = rnd.nextDouble() * 2 - 1, y = bq[0] * x + bq[1] * x1 + bq[2] * x2 - bq[3] * y1 - bq[4] * y2;
                x2 = x1; x1 = x; y2 = y1; y1 = y; s += y;
            }
            if (kind == 1) s += Math.sin(2 * Math.PI * sweepPhase(150, 45, len, t));
            else if (kind == 2 && t < .1) s += Math.sin(2 * Math.PI * sweepPhase(220, 160, .1, t));
            else if (kind >= 100) { double f = 90 + (kind - 100 - 41) * 18; s += Math.sin(2 * Math.PI * sweepPhase(f * 1.4, f, len, t)); }
            double env = t < .005 ? 1 : Math.exp(-(t - .005) / (len / 4));
            out[i] = (float) (s * gain * env);
        }
        return out;
    }

    /** Phase (in cycles) of a sine whose frequency slides exponentially from f0 to f1 over 80% of len. */
    private static double sweepPhase(double f0, double f1, double len, double t) {
        double T = len * 0.8, k = Math.log(f1 / f0) / T;
        if (t <= T) return f0 * (Math.exp(k * t) - 1) / k;
        return f0 * (Math.exp(k * T) - 1) / k + f1 * (t - T);
    }

    /** RBJ biquad coefficients {b0,b1,b2,a1,a2} (normalised). */
    private static double[] biquad(String type, double f, double q, int rate) {
        double w = 2 * Math.PI * f / rate, cs = Math.cos(w), al = Math.sin(w) / (2 * q), b0, b1, b2;
        if ("hp".equals(type)) { b0 = (1 + cs) / 2; b1 = -(1 + cs); b2 = (1 + cs) / 2; }
        else { b0 = al; b1 = 0; b2 = -al; }
        double a0 = 1 + al, a1 = -2 * cs, a2 = 1 - al;
        return new double[]{b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
    }

    // ---------------- karaoke lyrics ----------------
    /** .kar / MIDI lyrics → ASS karaoke subtitles ("/" or "\" start a new line); null if there are none. */
    static String lyricsToAss(List<Lyric> lyrics, String title) {
        if (lyrics == null || lyrics.size() < 4) return null;
        List<List<Lyric>> lines = new ArrayList<>();
        List<Lyric> cur = new ArrayList<>();
        for (Lyric l : lyrics) {
            String t = l.text.replace("\r\n", "\n").replace('\r', '\n');
            boolean brk = t.startsWith("/") || t.startsWith("\\") || t.startsWith("\n");
            boolean endNl = t.endsWith("\n");
            t = t.replaceAll("^[/\\\\\n]+", "").replaceAll("\n+$", "");
            if (brk && !cur.isEmpty()) { lines.add(cur); cur = new ArrayList<>(); }
            if (!t.isEmpty()) cur.add(new Lyric(l.t, t.replaceAll("[{}]", ""), 0));
            if (endNl && !cur.isEmpty()) { lines.add(cur); cur = new ArrayList<>(); }
        }
        if (!cur.isEmpty()) lines.add(cur);
        StringBuilder out = new StringBuilder("[Script Info]\nTitle: " + (title == null || title.isEmpty() ? "Karaoke" : title)
                + "\nScriptType: v4.00+\nPlayResX: 1280\nPlayResY: 720\n\n[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
                + "Style: Kara,Segoe UI,58,&H0000D8FF,&H00FFFFFF,&H00000000,&H64000000,-1,0,0,0,100,100,0,0,1,4,1,2,40,40,70,1\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
        for (int i = 0; i < lines.size(); i++) {
            List<Lyric> ln = lines.get(i);
            double first = ln.get(0).t, last = ln.get(ln.size() - 1).t;
            double lead = Math.min(0.8, first), start = first - lead;
            double next = i + 2 < lines.size() ? lines.get(i + 2).get(0).t - lead : last + 3, end = Math.min(next - 0.05, last + 3);
            StringBuilder txt = new StringBuilder("{\\k" + Math.round(lead * 100) + "}");
            for (int j = 0; j < ln.size(); j++) {
                Lyric s = ln.get(j);
                double d = ((j + 1 < ln.size() ? ln.get(j + 1).t : Math.min(end, s.t + 1)) - s.t) * 100;
                txt.append("{\\kf").append(Math.max(1, Math.round(d))).append("}").append(s.text);
            }
            out.append("Dialogue: 0,").append(ts(start)).append(',').append(ts(Math.max(end, start + 1))).append(",Kara,,0,0,")
               .append(i % 2 == 1 ? 70 : 150).append(",,").append(txt).append('\n');
        }
        return out.toString();
    }

    private static String ts(double s) {
        s = Math.max(0, s);
        int h = (int) (s / 3600), m = (int) (s / 60) % 60;
        return String.format(Locale.US, "%d:%02d:%05.2f", h, m, s % 60);
    }

    static void writeText(File f, String s) throws IOException {
        try (OutputStream o = new FileOutputStream(f)) { o.write(s.getBytes("UTF-8")); }
    }
}
