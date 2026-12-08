package com.lecturerecorder.app;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Check for likely mistakes (v1.8): words in a transcript that sound like a known term (words to expect, saved
 * corrections, the subject's built-in terms); the AI then checks each one in its sentence. The same steps are in
 * the PC app (app.html, "chk"): keep them alike.
 */
final class TranscriptCheck {
    private TranscriptCheck() {}

    static final class Term { final String t, k, s; Term(String t, String k, String s) { this.t = t; this.k = k; this.s = s; } }

    /** One likely mistake: line i, from character at, len characters long. ok: the AI said yes (or it's a saved correction). */
    static final class Item {
        final int i; int at; final int len; final String heard, to; final boolean saved; final double score;
        Boolean ok; String state;
        Item(int i, int at, int len, String heard, String to, boolean saved, double score) {
            this.i = i; this.at = at; this.len = len; this.heard = heard; this.to = to; this.saved = saved; this.score = score;
        }
    }

    private static final Pattern MARKS = Pattern.compile("\\p{M}+"), NOT_KEY = Pattern.compile("[^a-z0-9]");
    private static final Pattern WORDS = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'’.-]*[\\p{L}\\p{N}]|[\\p{L}\\p{N}]");

    static String key(String s) {
        return NOT_KEY.matcher(MARKS.matcher(Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)).replaceAll("")).replaceAll("");
    }

    /** How a word sounds, roughly: the first letter, then its consonants (c/k/q, s/z, f/ph/v, b/p, d/t, g/k alike), each once. */
    static String sound(String k) {
        if (k.isEmpty()) return "";
        String r = k.replace("ph", "f").replaceAll("c(?=[eiy])", "s").replaceAll("[cqg]", "k").replace("z", "s").replace("x", "ks")
                .replace("v", "f").replace("b", "p").replace("d", "t");
        return r.charAt(0) + r.substring(1).replaceAll("[aeiouyhw]", "").replaceAll("(.)\\1+", "$1");
    }

    static int lev(String a, String b) {
        if (a.equals(b)) return 0;
        int m = a.length(), n = b.length();
        if (m == 0 || n == 0) return Math.max(m, n);
        int[] prev = new int[n + 1], cur = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= m; i++) {
            cur[0] = i;
            for (int j = 1; j <= n; j++) cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[n];
    }

    /** The terms to look for: words to expect, saved corrections, then the subject's built-in terms. */
    static List<Term> terms(String subject, String typed, List<String> saved) {
        List<String> all = new ArrayList<>();
        if (typed != null) for (String w : typed.split("[,;\\n]+")) all.add(w);
        all.addAll(saved);
        all.addAll(Transcripts.subjectWords(subject));
        Map<String, Term> seen = new LinkedHashMap<>();
        for (String t : all) {
            String w = t.trim(), k = key(w);
            if (k.length() >= 4 && !seen.containsKey(k)) seen.put(k, new Term(w, k, sound(k)));
        }
        return new ArrayList<>(seen.values());
    }

    private static char first(String k) { char c = k.charAt(0); return c == 'c' || c == 'q' ? 'k' : c == 'z' ? 's' : c; }

    private static boolean overlaps(List<int[]> used, int a, int b) { for (int[] u : used) if (a < u[1] && b > u[0]) return true; return false; }

    /** Likely mistakes in the lines, at most max, the most likely first; returned in line order. fixes: {from, to, "1" if whole words}. */
    static List<Item> find(List<TranscriptActivity.Line> lines, List<Term> terms, List<String[]> fixes, int max) {
        List<Item> out = new ArrayList<>();
        Set<String> known = new HashSet<>();
        for (Term t : terms) known.add(t.k);
        for (int i = 0; i < lines.size(); i++) {
            String text = lines.get(i).text;
            List<int[]> used = new ArrayList<>();
            for (String[] f : fixes) {   // saved corrections this transcript was made before
                String q = Pattern.quote(f[0].trim());
                if (f[0].trim().isEmpty()) continue;
                Matcher m = Pattern.compile("1".equals(f[2]) ? "(?<![\\p{L}\\p{N}])" + q + "(?![\\p{L}\\p{N}])" : q, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
                while (m.find()) {
                    if (!m.group().equals(f[1]) && !overlaps(used, m.start(), m.end())) {
                        used.add(new int[]{m.start(), m.end()});
                        out.add(new Item(i, m.start(), m.end() - m.start(), m.group(), f[1], true, -1));
                    }
                }
            }
            List<int[]> ws = new ArrayList<>();
            Matcher wm = WORDS.matcher(text);
            while (wm.find()) ws.add(new int[]{wm.start(), wm.end()});
            List<Item> cand = new ArrayList<>();
            for (int a = 0; a < ws.size(); a++) {
                for (int n = 1; n <= 4 && a + n <= ws.size(); n++) {
                    int s = ws.get(a)[0], e = ws.get(a + n - 1)[1];
                    String span = text.substring(s, e), k = key(span);
                    if (known.contains(k)) {   // a known term: right, unless split or joined differently ("sevo flurane")
                        Term t = null;
                        for (Term x : terms) if (x.k.equals(k)) { t = x; break; }
                        boolean same = t.t.toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", " ").equals(span.toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", " "));
                        if (same || (n == 1 && !t.t.contains(" "))) used.add(new int[]{s, e});
                        else cand.add(new Item(i, s, e - s, span, t.t, false, -0.5));
                        continue;
                    }
                    if (k.length() < 5 || (n == 1 && Transcripts.COMMON.contains(span.toLowerCase(Locale.ROOT)))) continue;
                    String ks = sound(k);
                    Term best = null;
                    double bs = 9;
                    for (Term t : terms) {
                        if (Math.abs(t.k.length() - k.length()) > Math.max(2, t.k.length() * 0.4) || (first(t.k) != first(k) && t.s.charAt(0) != ks.charAt(0))) continue;
                        double d1 = lev(k, t.k) / (double) Math.max(k.length(), t.k.length());
                        double d2 = lev(ks, t.s) / (double) Math.max(1, Math.max(ks.length(), t.s.length()));
                        if (d1 <= 0.25 || (d2 <= 0.25 && d1 <= 0.5)) { double sc = (d1 + d2) / 2; if (sc < bs) { bs = sc; best = t; } }
                    }
                    if (best != null) cand.add(new Item(i, s, e - s, span, best.t, false, bs));
                }
            }
            cand.sort(Comparator.comparingDouble(x -> x.score));
            for (Item x : cand) if (!overlaps(used, x.at, x.at + x.len)) { used.add(new int[]{x.at, x.at + x.len}); out.add(x); }
        }
        out.sort(Comparator.comparingDouble(x -> x.score));
        List<Item> top = new ArrayList<>(out.subList(0, Math.min(max, out.size())));
        top.sort((x, y) -> x.i != y.i ? Integer.compare(x.i, y.i) : Integer.compare(x.at, y.at));
        return top;
    }

    static final String SYSTEM = "You check lecture transcripts made by speech recognition, which sometimes writes a word that sounds like the one the speaker said. "
            + "For each numbered item you get a sentence, the words that were heard (between « and »), and a suggested term. "
            + "Answer yes if the speaker most likely said the suggested term there. Answer no if the heard words make sense as they are, or if you are not sure. "
            + "Reply with one line per item, like:\n1: yes\n2: no\nWrite nothing else.";

    /** The question for a few items, each with the end of the line before it for context. */
    static String prompt(List<Item> items, List<TranscriptActivity.Line> lines) {
        StringBuilder sb = new StringBuilder();
        for (int n = 0; n < items.size(); n++) {
            Item x = items.get(n);
            String c = lines.get(x.i).text, prev = "";
            if (x.i > 0) {
                String[] p = lines.get(x.i - 1).text.trim().split("\\s+");
                StringBuilder pb = new StringBuilder();
                for (int k = Math.max(0, p.length - 12); k < p.length; k++) pb.append(p[k]).append(' ');
                prev = pb.toString();
            }
            String sent = (prev + c.substring(0, x.at) + "«" + x.heard + "»" + c.substring(x.at + x.len)).replaceAll("\\s+", " ").trim();
            if (n > 0) sb.append("\n\n");
            sb.append(n + 1).append(". Sentence: \"").append(sent).append("\"\n   Heard: \"").append(x.heard).append("\"\n   Suggested: \"").append(x.to).append('"');
        }
        return sb.toString();
    }

    private static final Pattern ANSWER = Pattern.compile("(?:^|\\n)\\s*\\**\\s*(\\d+)\\s*\\**\\s*[:.)\\-]\\s*\\**\\s*(yes|no|oo|hindi)\\b", Pattern.CASE_INSENSITIVE);

    /** The answers: TRUE (yes), FALSE (no) or null (none given) for each of n items. */
    static Boolean[] parse(String out, int n) {
        Boolean[] r = new Boolean[n];
        Matcher m = ANSWER.matcher(out == null ? "" : out);
        while (m.find()) {
            int k = Integer.parseInt(m.group(1)) - 1;
            if (k >= 0 && k < n && r[k] == null) r[k] = m.group(2).equalsIgnoreCase("yes") || m.group(2).equalsIgnoreCase("oo");
        }
        return r;
    }
}
