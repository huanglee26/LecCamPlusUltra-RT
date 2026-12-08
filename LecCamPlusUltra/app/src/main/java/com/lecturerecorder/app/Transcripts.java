package com.lecturerecorder.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Better transcripts (same rules as the PC app): words to expect, saved corrections, and no invented lines.
 */
final class Transcripts {
    private Transcripts() {}

    // ---------------- words to expect ----------------
    /** Words that say nothing about a lecture's subject (4+ letters; shorter words are skipped anyway). */
    static final Set<String> COMMON = new HashSet<>(Arrays.asList("able about above according across actually after again against akin alin almost along already also although always amin among another answer anyone anything apply area areas around atin away back baka bakit based basic bawat because become been before begin being below best better between both bring build called came cannot case cases cause certain change changes chapter check class clear close come common compare complete conclusion consider could course create current dahil dapat data days define describe detail details determine different discuss dito diyan does doing done doon down during each early either else enough even every example examples explain fact factors fall false find first following form forms found from full further ganito ganoon ganyan gaya general give given good great group have having help here high higher hindi however human ibang idea identify ikaw ilan important include includes including increase information instead into introduction inyo itself iyan iyon just kailan kailangan kami kanila kanya kapag kasi katulad kayo keep kind know kung lahat lamang lang large last later learn least lecture lectures less level like line list little long look maaari made main make makes making many mayroon mean means meron might module more most much muna must naman name namin nang natin near need never next ngunit nila ninyo note number objective objectives often only open order other others over overview paano page pang para part parts people perform pero person place point points possible present problem process provide puwede pwede question questions quite rather read real really reason recall related remember result results review right saan same sana says second section seen session several should show shown side sila simple since sino siya slide slides small some something sometimes source start state states step steps still subalit such summary sure system table take taken talaga tayo tell term terms test than that their them then there therefore these they thing things think this those though three through thus time times today together topic topics total true tungkol type types under understand unit until upang upon used useful uses using usually value various very wala want week well were what when where whether which while whole will with within without word words work would write year years your yours student students effect effects learner learners discussion lesson lessons upper lower left".split(" ")));
    private static final Pattern WORD = Pattern.compile("\\p{L}[\\p{L}\\p{M}'’-]*\\p{L}|\\p{L}");

    // ---------------- built-in medical words (MedicalWords.java, made by tools/medical_words.py) ----------------
    private static List<String> medPhrases;
    private static Set<String> medWords;
    private static Map<String, String> medSpelling;

    private static synchronized void loadMed() {
        if (medWords != null) return;
        medPhrases = new ArrayList<>(); medWords = new HashSet<>(); medSpelling = new HashMap<>();
        for (String[] s : MedicalWords.SUBJECTS)
            for (String w : s[2].split("\\|")) {
                String low = w.toLowerCase(Locale.ROOT);
                medSpelling.put(low, w);
                if (low.contains(" ") && !medPhrases.contains(low)) medPhrases.add(low);
                for (String part : low.split(" ")) if (part.length() >= 5) medWords.add(part);
            }
    }

    /** The subject's built-in terms ("" or an unknown id: none). */
    static List<String> subjectWords(String id) {
        if (id != null) for (String[] s : MedicalWords.SUBJECTS) if (s[0].equals(id)) return Arrays.asList(s[2].split("\\|"));
        return new ArrayList<>();
    }

    /** The subject's name, or null. */
    static String subjectName(String id) {
        if (id != null) for (String[] s : MedicalWords.SUBJECTS) if (s[0].equals(id)) return s[1];
        return null;
    }

    /** The distinctive words of some text (e.g. read off the slides): medical terms, names and acronyms, most frequent first. */
    static List<String> pickTerms(String text, int max) {
        loadMed();
        Map<String, int[]> count = new HashMap<>();   // {times, capitalised, medical bonus}
        Map<String, String> best = new HashMap<>();
        String flat = " " + (text == null ? "" : text).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " ";
        for (String ph : medPhrases) {   // whole medical terms on the slides, e.g. "brachial plexus"
            int n = 0;
            for (int i = flat.indexOf(ph); i >= 0; i = flat.indexOf(ph, i + 1))
                if (!Character.isLetterOrDigit(flat.charAt(i - 1)) && !Character.isLetterOrDigit(flat.charAt(i + ph.length()))) n++;
            if (n > 0) { count.put(ph, new int[]{n, 0, 3}); best.put(ph, medSpelling.get(ph)); }
        }
        Matcher m = WORD.matcher(text == null ? "" : text);
        while (m.find()) {
            String t = m.group().replaceAll("[’']s$", ""), low = t.toLowerCase(Locale.ROOT);
            boolean acr = t.matches("[A-Z]{2,6}");
            if (t.matches("[IVXLC]+")) continue;   // Roman numerals: "Medicine III"
            if (!acr && (t.length() < 4 || COMMON.contains(low))) continue;
            if (acr && COMMON.contains(low)) continue;
            int[] c = count.get(low);
            if (c == null) { c = new int[]{0, 0, medWords.contains(low) ? 2 : 0}; count.put(low, c); best.put(low, t); }
            c[0]++;
            boolean cap = Character.isUpperCase(t.charAt(0));
            if (cap) c[1]++;
            String b = best.get(low);
            if (t.length() > b.length() || (cap && !Character.isUpperCase(b.charAt(0)))) best.put(low, t);
        }
        List<String> phrases = new ArrayList<>();
        for (String k : count.keySet()) if (k.contains(" ")) phrases.add(k);
        count.keySet().removeIf(k -> { if (k.contains(" ")) return false; for (String p : phrases) if (Arrays.asList(p.split(" ")).contains(k)) return true; return false; });
        List<String> keys = new ArrayList<>(count.keySet());
        keys.sort((a, b) -> {
            int sa = score(count.get(a), best.get(a)), sb = score(count.get(b), best.get(b));
            return sa != sb ? sb - sa : best.get(a).compareToIgnoreCase(best.get(b));
        });
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(max, keys.size()); i++) out.add(best.get(keys.get(i)));
        return out;
    }

    private static int score(int[] c, String w) { return c[0] + (c[1] > 0 ? 1 : 0) + (w.length() >= 8 ? 1 : 0) + c[2]; }

    /**
     * Words to give the speech recognition, most important first: typed (commas between), read off the slides (up to 25),
     * corrected before (the 15 newest), then the subject's built-in terms. Whisper's prompt keeps as many as fit. At most 90.
     */
    static List<String> expectWords(Context ctx, String typed, List<String> extra, String subject) {
        List<String> all = new ArrayList<>();
        if (typed != null) for (String w : typed.split("[,;\\n]+")) all.add(w);
        if (extra != null) all.addAll(extra.subList(0, Math.min(25, extra.size())));
        List<String[]> fx = fixes(ctx);
        for (int i = fx.size() - 1, n = 0; i >= 0 && n < 15; i--) if (fx.get(i)[1].length() >= 3) { all.add(fx.get(i)[1]); n++; }
        all.addAll(subjectWords(subject));
        LinkedHashMap<String, String> seen = new LinkedHashMap<>();
        for (String w : all) { String t = w.trim(); if (!t.isEmpty() && !seen.containsKey(t.toLowerCase(Locale.ROOT))) seen.put(t.toLowerCase(Locale.ROOT), t); }
        List<String> out = new ArrayList<>(seen.values());
        return out.size() > 90 ? new ArrayList<>(out.subList(0, 90)) : out;
    }

    /** Whisper's prompt: "Glossary: a, b, c." (about 380 characters at most; the end of the previous part is added after it). */
    static String glossary(List<String> words) {
        if (words == null || words.isEmpty()) return null;
        StringBuilder sb = new StringBuilder("Glossary: ");
        for (String w : words) { if (sb.length() + w.length() > 380) break; sb.append(w).append(", "); }
        return sb.length() > 10 ? sb.substring(0, sb.length() - 2) + "." : null;
    }

    // ---------------- saved corrections ----------------
    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    /** {from, to, "1" if whole words} */
    static List<String[]> fixes(Context ctx) {
        List<String[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(ctx).getString("fixes", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new String[]{o.getString("from"), o.getString("to"), o.optBoolean("whole", true) ? "1" : "0"});
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void save(Context ctx, List<String[]> l) {
        JSONArray a = new JSONArray();
        try {
            for (int i = Math.max(0, l.size() - 300); i < l.size(); i++)
                a.put(new JSONObject().put("from", l.get(i)[0]).put("to", l.get(i)[1]).put("whole", "1".equals(l.get(i)[2])));
        } catch (Exception ignored) {}
        prefs(ctx).edit().putString("fixes", a.toString()).apply();
    }

    static void addFix(Context ctx, String from, String to, boolean whole) {
        from = from.trim();
        if (from.isEmpty() || from.equals(to)) return;
        List<String[]> l = fixes(ctx);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i)[0].equalsIgnoreCase(from)) l.remove(i);
        l.add(new String[]{from, to, whole ? "1" : "0"});
        save(ctx, l);
    }

    static void removeFix(Context ctx, int i) {
        List<String[]> l = fixes(ctx);
        if (i >= 0 && i < l.size()) { l.remove(i); save(ctx, l); }
    }

    /** A saved correction applied to a line, keeping a capital at the start of a sentence. */
    static String applyFixes(List<String[]> fx, String t) {
        for (String[] f : fx) {
            String e = Pattern.quote(f[0]);
            Pattern p = Pattern.compile("1".equals(f[2]) ? "(?<![\\p{L}\\p{N}])" + e + "(?![\\p{L}\\p{N}])" : e, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            Matcher m = p.matcher(t);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String g = m.group(), r = f[1];
                if (!r.isEmpty() && !g.isEmpty() && Character.isUpperCase(g.charAt(0)) && Character.isLowerCase(r.charAt(0))) r = Character.toUpperCase(r.charAt(0)) + r.substring(1);
                m.appendReplacement(sb, Matcher.quoteReplacement(r));
            }
            m.appendTail(sb);
            t = sb.toString();
        }
        return t;
    }

    // ---------------- no invented lines ----------------
    /** Lines Whisper sometimes invents in silence. */
    private static final Set<String> PHANTOM = new HashSet<>(Arrays.asList("you", "thank you for watching", "thanks for watching",
            "thank you for watching this video", "please subscribe", "subscribe to my channel", "like and subscribe", "don't forget to subscribe",
            "dont forget to subscribe", "see you in the next video", "see you next time", "salamat sa panonood", "maraming salamat sa panonood",
            "subtitles by the amara org community", "transcribed by", "subtitles by"));
    private static final Pattern LOOP = Pattern.compile("(\\b.{3,60}?[.!?,]?)(?:\\s+\\1){3,}");

    private static String norm(String t) { return t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}' ]+", " ").replaceAll("\\s+", " ").trim(); }

    /** Leaves out invented lines and repeats, and applies the saved corrections. */
    static List<SpeechTranscriber.Seg> clean(Context ctx, List<SpeechTranscriber.Seg> segs) {
        List<String[]> fx = fixes(ctx);
        List<SpeechTranscriber.Seg> out = new ArrayList<>();
        for (SpeechTranscriber.Seg g : segs) {
            String text = LOOP.matcher(g.text).replaceAll("$1").trim(), n = norm(text);
            if (n.isEmpty() || PHANTOM.contains(n)) continue;
            text = applyFixes(fx, text);
            n = norm(text);
            SpeechTranscriber.Seg prev = out.isEmpty() ? null : out.get(out.size() - 1);
            if (prev != null && norm(prev.text).equals(n) && g.s - prev.e < 30000) { prev.e = Math.max(prev.e, g.e); continue; }
            out.add(new SpeechTranscriber.Seg(g.s, g.e, text));
        }
        return out;
    }

    // ---------------- unfinished transcripts (carry on after the phone or app stopped) ----------------
    /** What an unfinished run heard: its lines, how far it got (ms), and the words it expected. */
    static final class Part {
        String key, name;
        long upto, at;
        final List<SpeechTranscriber.Seg> segs = new ArrayList<>();
        final List<String> words = new ArrayList<>();
    }

    /** The same file (address and size) with the same language and model. */
    static String partKey(String uri, long size, String lang) { return uri + "|" + size + "|" + lang; }

    private static java.io.File partDir(Context ctx) { return new java.io.File(ctx.getFilesDir(), "transcript-parts"); }

    private static java.io.File partFile(Context ctx, String key) {
        return new java.io.File(partDir(ctx), java.util.UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".json");
    }

    private static Part readPart(java.io.File f) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            JSONObject o = new JSONObject(new String(b, java.nio.charset.StandardCharsets.UTF_8));
            Part p = new Part();
            p.key = o.getString("key"); p.name = o.optString("name", ""); p.upto = o.getLong("upto"); p.at = o.getLong("at");
            JSONArray a = o.getJSONArray("segs");
            for (int i = 0; i < a.length(); i++) { JSONArray g = a.getJSONArray(i); p.segs.add(new SpeechTranscriber.Seg(g.getLong(0), g.getLong(1), g.getString(2))); }
            JSONArray w = o.optJSONArray("words");
            if (w != null) for (int i = 0; i < w.length(); i++) p.words.add(w.getString(i));
            return p;
        } catch (Exception e) { return null; }
    }

    /** The unfinished run of this file, or null (none, or older than 30 days). */
    static Part loadPart(Context ctx, String key) {
        java.io.File f = partFile(ctx, key);
        if (!f.exists()) return null;
        Part p = readPart(f);
        if (p == null || !key.equals(p.key) || System.currentTimeMillis() - p.at > 30L * 86400000L) { f.delete(); return null; }
        return p;
    }

    /** Saves what was heard so far (written to a new file first, so a sudden stop can't leave half a file). Keeps the 5 newest. */
    static synchronized void savePart(Context ctx, String key, String name, List<SpeechTranscriber.Seg> segs, long upto, List<String> words) {
        if (segs.isEmpty()) return;
        try {
            JSONArray a = new JSONArray();
            for (SpeechTranscriber.Seg g : segs) a.put(new JSONArray().put(g.s).put(g.e).put(g.text));
            JSONArray w = new JSONArray();
            if (words != null) for (String x : words) w.put(x);
            JSONObject o = new JSONObject().put("key", key).put("name", name == null ? "" : name).put("upto", upto)
                    .put("at", System.currentTimeMillis()).put("segs", a).put("words", w);
            java.io.File dir = partDir(ctx);
            dir.mkdirs();
            java.io.File f = partFile(ctx, key), tmp = new java.io.File(dir, f.getName() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
            List<Part> all = parts(ctx);
            for (int i = 5; i < all.size(); i++) partFile(ctx, all.get(i).key).delete();
        } catch (Exception ignored) {}
    }

    static void dropPart(Context ctx, String key) { partFile(ctx, key).delete(); }

    /** Every unfinished run, newest first. */
    static List<Part> parts(Context ctx) {
        List<Part> out = new ArrayList<>();
        java.io.File[] fs = partDir(ctx).listFiles();
        if (fs != null) for (java.io.File f : fs) {
            if (!f.getName().endsWith(".json")) continue;
            Part p = readPart(f);
            if (p == null || System.currentTimeMillis() - p.at > 30L * 86400000L) f.delete(); else out.add(p);
        }
        out.sort((x, y) -> Long.compare(y.at, x.at));
        return out;
    }

    static void clearParts(Context ctx) {
        java.io.File[] fs = partDir(ctx).listFiles();
        if (fs != null) for (java.io.File f : fs) f.delete();
    }
}
