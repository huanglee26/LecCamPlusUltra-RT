package com.lecturerecorder.app;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Karaoke from a lyrics text and timed subtitles of the same song (same method as the PC app).
 * The lyrics give the right words and lines; the subtitles (e.g. a transcript, which may mishear words) give the times.
 * Words are matched in order, allowing misheard, missing and extra words; unmatched words are spread between matched ones.
 * The result goes to {@link MidiSynth#lyricsToAss}: a "/" before a word starts a new line.
 */
final class Karaoke {
    private Karaoke() {}

    static final class Result { final List<MidiSynth.Lyric> events = new ArrayList<>(); int matched, total; }

    private static final class W { int line; boolean first; String text, n; double t = Double.NaN; }

    private static String norm(String w) {
        String s = Normalizer.normalize(w, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static int lev(String a, String b) {
        if (a.equals(b)) return 0;
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int p = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int q = d[j];
                d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1), p + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                p = q;
            }
        }
        return d[b.length()];
    }

    /** Close spellings match (cost 0..0.8); different words don't (9). */
    private static double sub(String a, String b) {
        if (a.equals(b)) return 0;
        double s = 1 - (double) lev(a, b) / Math.max(a.length(), b.length());
        return s >= 0.5 ? 1.6 * (1 - s) : 9;
    }

    /** @param starts,ends cue times in seconds; texts the words heard in each cue */
    static Result timing(String lyricsText, List<Double> starts, List<Double> ends, List<String> texts) throws Exception {
        Result r = new Result();
        String lt = !lyricsText.isEmpty() && lyricsText.charAt(0) == 0xFEFF ? lyricsText.substring(1) : lyricsText;   // byte-order mark
        List<W> all = new ArrayList<>();
        int li = 0;
        for (String raw : lt.split("\\r?\\n")) {
            String ln = raw.replaceAll("\\[\\d+:\\d+(?:[.:]\\d+)?\\]", "").trim();   // .lrc time tags like [01:02.50]
            if (ln.isEmpty() || ln.matches("^[\\[(].*[\\])]$")) continue;   // section labels like [Chorus] or (x2)
            int wi = 0;
            for (String w : ln.split("\\s+")) {
                if (w.isEmpty()) continue;
                W x = new W();
                x.line = li; x.first = wi++ == 0; x.text = w; x.n = norm(w);
                all.add(x);
            }
            li++;
        }
        // heard words with a time each, spread over their subtitle by length
        List<Double> ht = new ArrayList<>();
        List<String> hn = new ArrayList<>();
        for (int c = 0; c < texts.size(); c++) {
            String[] ws = texts.get(c).trim().split("\\s+");
            int tot = 0;
            for (String w : ws) tot += w.length() + 1;
            if (tot == 0) tot = 1;
            int acc = 0;
            for (String w : ws) {
                if (w.isEmpty()) continue;
                ht.add(starts.get(c) + (ends.get(c) - starts.get(c)) * acc / tot);
                hn.add(norm(w));
                acc += w.length() + 1;
            }
        }
        List<W> lw = new ArrayList<>();
        for (W w : all) if (!w.n.isEmpty()) lw.add(w);
        int n = lw.size(), m = hn.size();
        r.total = n;
        if (n == 0) return r;
        if ((long) n * m > 8_000_000L) throw new Exception("the lyrics or the subtitles are too long. Use one song at a time");
        if (m > 0) {
            int cols = m + 1;
            float[] D = new float[(n + 1) * cols];
            byte[] B = new byte[(n + 1) * cols];   // 1 match, 2 lyric word not heard, 3 heard word not in the lyrics
            for (int i = 1; i <= n; i++) { D[i * cols] = i; B[i * cols] = 2; }
            for (int j = 1; j <= m; j++) { D[j] = j * 0.6f; B[j] = 3; }   // extra heard words cost less (music, echoes)
            for (int i = 1; i <= n; i++) {
                for (int j = 1; j <= m; j++) {
                    float a = (float) (D[(i - 1) * cols + j - 1] + sub(lw.get(i - 1).n, hn.get(j - 1)));
                    float b = D[(i - 1) * cols + j] + 1, c = D[i * cols + j - 1] + 0.6f;
                    if (a <= b && a <= c) { D[i * cols + j] = a; B[i * cols + j] = 1; }
                    else if (b <= c) { D[i * cols + j] = b; B[i * cols + j] = 2; }
                    else { D[i * cols + j] = c; B[i * cols + j] = 3; }
                }
            }
            int i = n, j = m;
            while (i > 0 || j > 0) {
                byte k = B[i * cols + j];
                if (k == 1) { if (sub(lw.get(i - 1).n, hn.get(j - 1)) < 9) lw.get(i - 1).t = ht.get(j - 1); i--; j--; }
                else if (k == 2) i--;
                else j--;
            }
        }
        List<Integer> idx = new ArrayList<>();
        for (int k = 0; k < n; k++) if (!Double.isNaN(lw.get(k).t)) idx.add(k);
        r.matched = idx.size();
        double span0 = m > 0 ? ht.get(0) : 0, span1 = m > 0 ? ht.get(m - 1) + 1 : n * 0.5;
        if (idx.isEmpty()) {
            for (int k = 0; k < n; k++) lw.get(k).t = span0 + (span1 - span0) * k / n;
        } else {
            for (int k = idx.get(0) - 1; k >= 0; k--) lw.get(k).t = Math.max(0, lw.get(k + 1).t - 0.4);
            for (int k = idx.get(idx.size() - 1) + 1; k < n; k++) lw.get(k).t = lw.get(k - 1).t + 0.4;
            for (int a = 0; a + 1 < idx.size(); a++) {
                int p = idx.get(a), q = idx.get(a + 1);
                if (q - p < 2) continue;
                double tot = 0, acc = 0;
                for (int k = p; k < q; k++) tot += lw.get(k).text.length() + 1;
                for (int k = p + 1; k < q; k++) {
                    acc += lw.get(k - 1).text.length() + 1;
                    lw.get(k).t = lw.get(p).t + (lw.get(q).t - lw.get(p).t) * acc / tot;
                }
            }
        }
        for (int k = 1; k < n; k++) if (lw.get(k).t < lw.get(k - 1).t + 0.05) lw.get(k).t = lw.get(k - 1).t + 0.05;   // always forwards
        double last = lw.get(0).t;
        for (W w : all) {   // words without letters (e.g. "-") take the time of the word before
            if (!w.n.isEmpty()) last = w.t;
            r.events.add(new MidiSynth.Lyric(last, (w.first ? "/" : "") + w.text + " ", 0));
        }
        return r;
    }
}
