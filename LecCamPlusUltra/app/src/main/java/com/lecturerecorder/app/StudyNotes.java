package com.lecturerecorder.app;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Study notes from a transcript, by the AI on the phone (AiEngine): the prompts, reading the AI's answers, and the files.
 * The same as the PC's (windows/app.html, "Study notes"), so both give the same kind of notes.
 */
final class StudyNotes {
    private StudyNotes() {}

    /** The notes: summary, key points, key terms {term, meaning} and flashcards {question, answer}. */
    static final class Notes {
        String summary = "";
        final List<String> points = new ArrayList<>();
        final List<String[]> terms = new ArrayList<>();
        final List<String[]> cards = new ArrayList<>();
    }

    /** What the notes are made from: "transcript", "notes" (a student's typed notes) or "slides" (text read off slide pictures, PDFs or a video). */
    static String from(String src) { return "notes".equals(src) ? "the notes" : "slides".equals(src) ? "the slides" : "the transcript"; }

    static String system(String lang) { return system(lang, "transcript"); }

    static String system(String lang, String src) {
        String start = "notes".equals(src)
                ? "You make study notes for students from a student's own lecture notes. Use only what is in the notes. "
                + "Never add facts, numbers, doses, names or examples that are not in the notes. If a part is unclear, leave it out. "
                : "slides".equals(src)
                ? "You make study notes for students from the text on a lecture's slides. Use only what is on the slides. "
                + "Never add facts, numbers, doses, names or examples that are not on the slides. If a part is unclear, leave it out. "
                + "The text was read from pictures by text recognition, so some words may be broken or misread, and page numbers, logos and footers may be mixed in: leave those out. "
                : "You make study notes for students from a lecture transcript. Use only what the lecturer says in the transcript. "
                + "Never add facts, numbers, doses, names or examples that are not in the transcript. If a part is unclear, leave it out. "
                + "The transcript was made by speech recognition, so a few words may be wrong: leave out words that make no sense there. ";
        return start
                + ("fil".equals(lang) ? "Write in Filipino (Tagalog), keeping medical and technical terms in English."
                                      : "Write in clear, simple English, even if the lecture is in Filipino or Taglish.");
    }

    static String partPrompt(String part, int i, int n, String title) { return partPrompt(part, i, n, title, "transcript"); }

    static String partPrompt(String part, int i, int n, String title, String src) {
        String f = from(src);
        return "This is part " + i + " of " + n + " of " + f + " of the lecture “" + title + "”:\n\n\"\"\"\n" + part + "\n\"\"\"\n\n"
                + "Write study notes for this part, in exactly this format and nothing else:\n\nKEY POINTS\n- one main point per line (5 to 10 lines)\n\n"
                + ("transcript".equals(src) || src == null
                    ? "TERMS\n- term: what the lecturer said it means (only terms the lecturer explains; write \"- none\" if there are none)\n\n"
                    : "TERMS\n- term: what " + f + " say it means (only terms " + f + " explain; write \"- none\" if there are none)\n\n")
                + "FLASHCARDS\nQ: a question a student should be able to answer\nA: its answer, from " + f + "\n(5 to 10 flashcards)";
    }

    static String summaryPrompt(List<String> points, String title) {
        StringBuilder sb = new StringBuilder("These are the key points of the lecture “" + title + "”, in order:\n\n");
        for (String p : points) sb.append("- ").append(p).append('\n');
        return sb.append("\nWrite a summary of the lecture in one to three short paragraphs (at most 200 words), using only these points. Write only the summary.").toString();
    }

    private static final Pattern TIME = Pattern.compile("^\\[\\d{1,2}:\\d{2}(:\\d{2})?\\]\\s*");

    /** The words of a transcript: subtitles (.srt, .vtt) or the app's transcript (.txt, with [00:01:02] times). */
    static String source(String text, String name) {
        StringBuilder sb = new StringBuilder();
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".srt") || n.endsWith(".vtt")) {
            for (TranscriptActivity.Line c : TranscriptActivity.parse(text)) sb.append(c.text.replaceAll("\\s*\\n\\s*", " ").trim()).append(' ');
        } else {
            for (String l : text.replace(String.valueOf((char) 0xFEFF), "").split("\\r?\\n")) {
                if (l.startsWith("Transcript of ") || l.startsWith("Made offline ")) continue;
                sb.append(TIME.matcher(l).replaceFirst("")).append(' ');
            }
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    static int words(String s) { s = s.trim(); return s.isEmpty() ? 0 : s.split("\\s+").length; }

    private static final Pattern SENTENCE = Pattern.compile("[^.!?]+[.!?]+[\"')\\]]*\\s*|[^.!?]+$");

    /** Parts of about `max` words, cut between sentences (or anywhere, when there is no punctuation). */
    static List<String> chunks(String text, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int n = 0;
        Matcher m = SENTENCE.matcher(text);
        while (m.find()) {
            String s = m.group().trim();
            int w = words(s);
            if (w == 0) continue;
            if (n + w > max && n > 0) { out.add(cur.toString()); cur.setLength(0); n = 0; }
            if (w > max) {
                String[] ws = s.split("\\s+");
                for (int i = 0; i < ws.length; i += max) out.add(String.join(" ", java.util.Arrays.copyOfRange(ws, i, Math.min(ws.length, i + max))));
                continue;
            }
            if (n > 0) cur.append(' ');
            cur.append(s);
            n += w;
        }
        if (n > 0) out.add(cur.toString());
        return out;
    }

    private static final Pattern BULLET = Pattern.compile("^(?:[-*•]|\\d+[.)])\\s*");
    private static final Pattern TERM = Pattern.compile("^(.{1,80}?)\\s*(?::|\\s[–—-])\\s+(.+)$");
    private static final Pattern Q = Pattern.compile("^Q\\s*[:.)]\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern A = Pattern.compile("^A\\s*[:.)]\\s*(.+)$", Pattern.CASE_INSENSITIVE);

    /** Reads the AI's notes for one part. Tolerates bold, numbers and bullets. */
    static Notes parse(String t) {
        Notes out = new Notes();
        char sec = 0;
        String q = null;
        for (String line : t.split("\\n")) {
            String raw = line.trim();
            if (raw.isEmpty()) continue;
            String h = raw.replaceAll("[#*_:]", "").trim().toUpperCase(Locale.ROOT);
            if (h.matches("KEY POINTS?")) { sec = 'p'; continue; }
            if (h.matches("(KEY )?TERMS?")) { sec = 't'; continue; }
            if (h.matches("FLASH ?CARDS?")) { sec = 'c'; q = null; continue; }
            String l = BULLET.matcher(raw.replace("**", "")).replaceFirst("").trim();
            if (l.isEmpty() || l.matches("(?i)\\(?none\\)?\\.?") || l.matches("\\(.*\\)")) continue;   // "none", and copied hints such as "(5 to 10 flashcards)"
            if (sec == 'p') out.points.add(l);
            else if (sec == 't') { Matcher m = TERM.matcher(l); if (m.matches()) out.terms.add(new String[]{m.group(1).trim(), m.group(2).trim()}); }
            else if (sec == 'c') {
                Matcher mq = Q.matcher(l), ma = A.matcher(l);
                if (mq.matches()) q = mq.group(1).trim();
                else if (ma.matches() && q != null) { out.cards.add(new String[]{q, ma.group(1).trim()}); q = null; }
            }
        }
        return out;
    }

    private static String key(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim(); }

    /** The parts' notes as one: each point, term and question once (at most 80 flashcards). */
    static Notes merge(List<Notes> parts) {
        Notes n = new Notes();
        Set<String> sp = new HashSet<>(), st = new HashSet<>(), sq = new HashSet<>();
        for (Notes p : parts) {
            for (String x : p.points) { String k = key(x); if (!k.isEmpty() && sp.add(k)) n.points.add(x); }
            for (String[] t : p.terms) { String k = key(t[0]); if (!k.isEmpty() && st.add(k)) n.terms.add(t); }
            for (String[] c : p.cards) { String k = key(c[0]); if (!k.isEmpty() && n.cards.size() < 80 && sq.add(k)) n.cards.add(c); }
        }
        return n;
    }

    /** Without a heading such as "Summary:", "**Summary:**" or "**Summary**:". */
    static String cleanSummary(String s) { return s.replaceFirst("(?i)^\\s*(?:\\*\\*)?summary(?:\\*\\*)?\\s*:?\\s*(?:\\*\\*)?\\s*", "").trim(); }

    /** The notes file. */
    static String doc(Notes n, String title, String src, String model) { return doc(n, title, src, model, "transcript"); }

    static String doc(Notes n, String title, String src, String model, String kind) {
        List<String> L = new ArrayList<>();
        L.add("Study notes: " + title);
        L.add("Made on this phone by an AI (" + model + ") from “" + src + "”, " + DateFormat.getDateInstance(DateFormat.LONG).format(new Date()) + ".");
        L.add("");
        L.add("CHECK BEFORE YOU STUDY FROM THESE NOTES");
        L.add("The AI can leave things out, mix things up or get facts wrong, especially numbers, doses, values and names. "
                + ("slides".equals(kind) ? "It only uses the text read off the slides: a word that was misread there may show up here."
                   : "notes".equals(kind) ? "It only uses your notes." : "It only uses the transcript: if the transcript misheard a word, these notes may repeat it.")
                + " Compare them with the lecture, the slides and your references.");
        L.add("");
        L.add("SUMMARY");
        L.add(n.summary.isEmpty() ? "(none)" : n.summary);
        L.add("");
        L.add("KEY POINTS");
        if (n.points.isEmpty()) L.add("(none)");
        for (String p : n.points) L.add("- " + p);
        L.add("");
        L.add("KEY TERMS");
        if (n.terms.isEmpty()) L.add("(none the lecturer explained)");
        for (String[] t : n.terms) L.add("- " + t[0] + ": " + t[1]);
        L.add("");
        L.add("FLASHCARDS");
        if (n.cards.isEmpty()) L.add("(none)");
        for (int i = 0; i < n.cards.size(); i++) { L.add((i + 1) + ". Q: " + n.cards.get(i)[0]); L.add("   A: " + n.cards.get(i)[1]); }
        return String.join("\r\n", L) + "\r\n";
    }

    /** The flashcards for Anki (File › Import): one card per line, question and answer separated by a tab. */
    static String anki(List<String[]> cards) {
        StringBuilder sb = new StringBuilder("#separator:Tab\r\n#html:false\r\n#columns:Front\tBack\r\n#tags:lecture-cam\r\n");
        for (String[] c : cards) sb.append(c[0].replaceAll("[\\t\\r\\n]+", " ")).append('\t').append(c[1].replaceAll("[\\t\\r\\n]+", " ")).append("\r\n");
        return sb.toString();
    }

    static String title(String name) {
        return Compressor.baseName(name).replaceAll("(?i)\\s*\\((subtitles|transcript)\\)$", "");
    }
}
