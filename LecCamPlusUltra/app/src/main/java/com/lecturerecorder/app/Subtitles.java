package com.lecturerecorder.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Subtitle file model + parser for SRT, WebVTT and ASS/SSA (including karaoke \k, \kf, \K, \ko).
 * Plain Java (no Android classes) so it can be tested anywhere. Drawing is in SubtitleRenderer.
 */
public class Subtitles {

    // ---------------- model ----------------
    public static class Style {
        public String name = "Default", font = "sans-serif";
        public float size = 20, outline = 2, shadow = 0;
        public int primary = 0xFFFFFFFF, secondary = 0xFFFFD000, outlineColor = 0xFF000000, back = 0x80000000;
        public boolean bold = false, italic = false;
        public int borderStyle = 1, align = 2, marginL = 10, marginR = 10, marginV = 10;
    }

    public static class Seg {
        public String text = "";
        public Integer primary, secondary, outlineColor;
        public Float size;
        public Boolean bold, italic;
        public long karaStart = -1, karaDur = 0;   // ms from the event start; -1 = not karaoke
        public boolean sweep = false;              // \kf / \K: colour fills gradually

        Seg copyAttrs() {
            Seg s = new Seg();
            s.primary = primary; s.secondary = secondary; s.outlineColor = outlineColor;
            s.size = size; s.bold = bold; s.italic = italic;
            s.karaStart = karaStart; s.karaDur = karaDur; s.sweep = sweep;
            return s;
        }
    }

    public static class Line { public final List<Seg> segs = new ArrayList<>(); }

    public static class Event {
        public long start, end;      // ms
        public int layer = 0;
        public Style style;          // null = SRT/VTT (use the app's SRT look)
        public int align = -1;       // numpad 1..9, -1 = style's
        public float posX = Float.NaN, posY = Float.NaN;
        public long fadeIn = 0, fadeOut = 0;
        public int marginL = -1, marginR = -1, marginV = -1;
        public boolean kara = false;
        public final List<Line> lines = new ArrayList<>();
    }

    public boolean ass = false, karaoke = false;
    public int playResX = 384, playResY = 288;
    public final List<Event> events = new ArrayList<>();

    // Look for SRT/VTT files (they have no styles of their own)
    public int srtSize = 1;            // 0 small, 1 medium, 2 large
    public boolean srtTop = false, srtBox = false;
    public int srtColor = 0xFFFFFFFF;   // text colour for .srt/.vtt subtitles
    public int posMode = 0;        // 0 as in the file, 1 always at the bottom, 2 always at the top
    public int stack = 1;              // overlapping lines: 0 as in file, 1 newer below, 2 newer above

    /** Events showing at time ms, lowest layer first. */
    public List<Event> activeAt(long ms) {
        List<Event> out = new ArrayList<>();
        for (Event e : events) if (e.start <= ms && ms < e.end) out.add(e);
        out.sort((a, b) -> Integer.compare(a.layer, b.layer));
        return out;
    }

    public long lastEnd() {
        long m = 0;
        for (Event e : events) m = Math.max(m, e.end);
        return m;
    }

    // ---------------- entry point ----------------
    public static Subtitles parse(String text, String fileName) throws Exception {
        if (text == null) throw new Exception("Empty file.");
        text = text.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.US);
        Subtitles s;
        if (lower.endsWith(".ass") || lower.endsWith(".ssa") || text.contains("[Events]") || text.contains("[Script Info]")) s = parseAss(text);
        else s = parseSrt(text);
        if (s.events.isEmpty()) throw new Exception("No subtitles were found in this file. Is it an .srt, .vtt or .ass file?");
        s.events.sort((a, b) -> Long.compare(a.start, b.start));
        return s;
    }

    // ---------------- SRT / VTT ----------------
    private static final Pattern TIME = Pattern.compile("((?:\\d+:)?\\d{1,2}:\\d{2}[,.]\\d{1,3})\\s*-->\\s*((?:\\d+:)?\\d{1,2}:\\d{2}[,.]\\d{1,3})");

    static long srtTime(String t) {
        String[] p = t.trim().replace(',', '.').split(":");
        double sec = Double.parseDouble(p[p.length - 1]);
        long min = Long.parseLong(p[p.length - 2]);
        long hr = p.length > 2 ? Long.parseLong(p[p.length - 3]) : 0;
        return Math.round(((hr * 60 + min) * 60 + sec) * 1000);
    }

    private static Subtitles parseSrt(String text) {
        Subtitles s = new Subtitles();
        for (String block : text.split("\n\\s*\n")) {
            String[] lines = block.split("\n");
            int tl = -1;
            for (int i = 0; i < lines.length; i++) if (lines[i].contains("-->")) { tl = i; break; }
            if (tl < 0) continue;   // header, NOTE or STYLE block
            Matcher m = TIME.matcher(lines[tl]);
            if (!m.find()) continue;
            Event e = new Event();
            e.start = srtTime(m.group(1));
            e.end = srtTime(m.group(2));
            if (e.end <= e.start) continue;
            StringBuilder body = new StringBuilder();
            for (int i = tl + 1; i < lines.length; i++) { if (body.length() > 0) body.append('\n'); body.append(lines[i]); }
            parseSrtText(body.toString(), e);
            if (!e.lines.isEmpty()) s.events.add(e);
        }
        return s;
    }

    private static final Pattern FONT_COLOR = Pattern.compile("color\\s*=\\s*[\"']?([#\\w]+)", Pattern.CASE_INSENSITIVE);

    /** SRT/VTT text with <i>, <b>, <u>, <font color>, and {\anN}. */
    static void parseSrtText(String t, Event e) {
        Line line = new Line();
        Seg cur = new Seg();
        List<Integer> colors = new ArrayList<>();
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            if (c == '<') {
                int j = t.indexOf('>', i);
                if (j < 0) { cur.text += t.substring(i); break; }
                String tag = t.substring(i + 1, j).trim().toLowerCase(Locale.US);
                Seg next = cur.copyAttrs();
                if (tag.equals("i")) next.italic = true;
                else if (tag.equals("/i")) next.italic = null;
                else if (tag.equals("b")) next.bold = true;
                else if (tag.equals("/b")) next.bold = null;
                else if (tag.startsWith("font")) {
                    Matcher m = FONT_COLOR.matcher(tag);
                    if (m.find()) { Integer col = htmlColor(m.group(1)); colors.add(col); next.primary = col; }
                } else if (tag.equals("/font")) {
                    if (!colors.isEmpty()) colors.remove(colors.size() - 1);
                    next.primary = colors.isEmpty() ? null : colors.get(colors.size() - 1);
                }   // other tags (<u>, <c.class>, <v name>, timestamps) are ignored
                if (!cur.text.isEmpty()) line.segs.add(cur);
                cur = next;
                i = j + 1;
            } else if (c == '{' && t.startsWith("{\\an", i)) {
                int j = t.indexOf('}', i);
                if (j < 0) { cur.text += t.substring(i); break; }
                try { e.align = Integer.parseInt(t.substring(i + 4, j).trim()); } catch (Exception ignored) {}
                i = j + 1;
            } else if (c == '\n') {
                if (!cur.text.isEmpty()) line.segs.add(cur);
                e.lines.add(line);
                line = new Line();
                cur = cur.copyAttrs();
                i++;
            } else {
                cur.text += c;
                i++;
            }
        }
        if (!cur.text.isEmpty()) line.segs.add(cur);
        e.lines.add(line);
        // drop trailing empty lines
        while (!e.lines.isEmpty() && e.lines.get(e.lines.size() - 1).segs.isEmpty()) e.lines.remove(e.lines.size() - 1);
    }

    static Integer htmlColor(String v) {
        v = v.trim().toLowerCase(Locale.US);
        try {
            if (v.startsWith("#")) {
                String h = v.substring(1);
                if (h.length() == 3) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
                return 0xFF000000 | Integer.parseInt(h.substring(0, 6), 16);
            }
        } catch (Exception ignored) { return null; }
        switch (v) {
            case "white": return 0xFFFFFFFF;
            case "black": return 0xFF000000;
            case "red": return 0xFFFF0000;
            case "green": return 0xFF00C000;
            case "lime": return 0xFF00FF00;
            case "blue": return 0xFF0000FF;
            case "yellow": return 0xFFFFFF00;
            case "cyan": case "aqua": return 0xFF00FFFF;
            case "magenta": case "fuchsia": return 0xFFFF00FF;
            case "orange": return 0xFFFFA500;
            default: return null;
        }
    }

    // ---------------- ASS / SSA ----------------
    static long assTime(String t) {
        String[] p = t.trim().split(":");
        long h = Long.parseLong(p[0].trim()), m = Long.parseLong(p[1].trim());
        double sec = Double.parseDouble(p[2].trim());
        return Math.round(((h * 60 + m) * 60 + sec) * 1000);
    }

    /** ASS colour &HAABBGGRR (alpha 00 = opaque) or SSA decimal → Android ARGB. */
    static Integer assColor(String v) {
        if (v == null) return null;
        v = v.trim().replace("&", "").toUpperCase(Locale.US);
        try {
            long n = v.startsWith("H") ? Long.parseLong(v.substring(1), 16) : Long.parseLong(v);
            int a = 255 - (int) ((n >> 24) & 0xFF);
            int b = (int) ((n >> 16) & 0xFF), g = (int) ((n >> 8) & 0xFF), r = (int) (n & 0xFF);
            return (a << 24) | (r << 16) | (g << 8) | b;
        } catch (Exception e) {
            return null;
        }
    }

    /** SSA (v4) alignment 1-3 bottom, 5-7 top, 9-11 middle → numpad. */
    static int legacyAlign(int a) {
        int h = a & 3;
        if (h == 0) h = 2;
        if ((a & 4) != 0) return 6 + h;   // top
        if ((a & 8) != 0) return 3 + h;   // middle
        return h;                         // bottom
    }

    private static Subtitles parseAss(String text) {
        Subtitles s = new Subtitles();
        s.ass = true;
        String section = "";
        boolean ssa = false;
        int resX = 0, resY = 0;
        List<String> styleFormat = null, eventFormat = null;
        Map<String, Style> styles = new HashMap<>();
        List<String[]> dialogues = new ArrayList<>();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith(";")) continue;
            if (line.startsWith("[") && line.endsWith("]")) { section = line.toLowerCase(Locale.US); continue; }
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String key = line.substring(0, colon).trim(), val = line.substring(colon + 1).trim();
            if (section.equals("[script info]")) {
                if (key.equalsIgnoreCase("PlayResX")) resX = parseIntSafe(val);
                else if (key.equalsIgnoreCase("PlayResY")) resY = parseIntSafe(val);
                else if (key.equalsIgnoreCase("ScriptType")) ssa = !val.contains("+");
            } else if (section.contains("styles")) {
                if (section.equals("[v4 styles]")) ssa = true;
                if (key.equalsIgnoreCase("Format")) styleFormat = fields(val, -1);
                else if (key.equalsIgnoreCase("Style") && styleFormat != null) {
                    List<String> v = fields(val, styleFormat.size());
                    Style st = new Style();
                    for (int i = 0; i < styleFormat.size() && i < v.size(); i++) applyStyleField(st, styleFormat.get(i).toLowerCase(Locale.US), v.get(i), ssa);
                    styles.put(st.name.replaceFirst("^\\*", ""), st);
                }
            } else if (section.equals("[events]")) {
                if (key.equalsIgnoreCase("Format")) eventFormat = fields(val, -1);
                else if (key.equalsIgnoreCase("Dialogue")) {
                    List<String> f = eventFormat != null ? eventFormat
                            : fields("Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text", -1);
                    List<String> v = fields(val, f.size());
                    String[] row = new String[f.size() * 2];
                    for (int i = 0; i < f.size(); i++) { row[2 * i] = f.get(i).toLowerCase(Locale.US); row[2 * i + 1] = i < v.size() ? v.get(i) : ""; }
                    dialogues.add(row);
                }
            }
        }
        if (resX <= 0 && resY <= 0) { resX = 384; resY = 288; }
        else if (resX <= 0) resX = resY * 4 / 3;
        else if (resY <= 0) resY = resX * 3 / 4;
        s.playResX = resX;
        s.playResY = resY;
        Style def = styles.containsKey("Default") ? styles.get("Default") : new Style();

        for (String[] row : dialogues) {
            Map<String, String> m = new HashMap<>();
            for (int i = 0; i + 1 < row.length; i += 2) m.put(row[i], row[i + 1]);
            Event e = new Event();
            try {
                e.start = assTime(m.get("start"));
                e.end = assTime(m.get("end"));
            } catch (Exception ex) { continue; }
            if (e.end <= e.start) continue;
            String layer = m.containsKey("layer") ? m.get("layer") : m.get("marked");
            e.layer = parseIntSafe(layer == null ? "0" : layer.replaceAll("\\D", ""));
            String stName = m.get("style") == null ? "Default" : m.get("style").replaceFirst("^\\*", "");
            e.style = styles.containsKey(stName) ? styles.get(stName) : def;
            int ml = parseIntSafe(m.get("marginl")), mr = parseIntSafe(m.get("marginr")), mv = parseIntSafe(m.get("marginv"));
            if (ml > 0) e.marginL = ml;
            if (mr > 0) e.marginR = mr;
            if (mv > 0) e.marginV = mv;
            parseAssText(m.get("text") == null ? "" : m.get("text"), e, ssa);
            if (e.kara) s.karaoke = true;
            boolean any = false;
            for (Line l : e.lines) if (!l.segs.isEmpty()) { any = true; break; }
            if (any) s.events.add(e);
        }
        return s;
    }

    private static void applyStyleField(Style st, String f, String v, boolean ssa) {
        switch (f) {
            case "name": st.name = v; break;
            case "fontname": st.font = v; break;
            case "fontsize": st.size = parseFloatSafe(v, 20); break;
            case "primarycolour": case "primarycolor": { Integer c = assColor(v); if (c != null) st.primary = c; break; }
            case "secondarycolour": case "secondarycolor": { Integer c = assColor(v); if (c != null) st.secondary = c; break; }
            case "outlinecolour": case "outlinecolor": case "tertiarycolour": { Integer c = assColor(v); if (c != null) st.outlineColor = c; break; }
            case "backcolour": case "backcolor": { Integer c = assColor(v); if (c != null) st.back = c; break; }
            case "bold": st.bold = v.trim().equals("-1") || v.trim().equals("1") || parseIntSafe(v) >= 700; break;
            case "italic": st.italic = v.trim().equals("-1") || v.trim().equals("1"); break;
            case "borderstyle": st.borderStyle = parseIntSafe(v); break;
            case "outline": st.outline = parseFloatSafe(v, 2); break;
            case "shadow": st.shadow = parseFloatSafe(v, 0); break;
            case "alignment": { int a = parseIntSafe(v); st.align = ssa ? legacyAlign(a) : (a >= 1 && a <= 9 ? a : 2); break; }
            case "marginl": st.marginL = parseIntSafe(v); break;
            case "marginr": st.marginR = parseIntSafe(v); break;
            case "marginv": st.marginV = parseIntSafe(v); break;
            default: break;
        }
    }

    private static final Pattern KARA = Pattern.compile("^(kf|ko|k|K)(\\d+(?:\\.\\d+)?)$");
    private static final Pattern NUM_TAG = Pattern.compile("^(an|a|fs|b|i|p|1c|2c|3c|c)(.*)$");

    /** Text with {\override} tags, \N line breaks, \h hard spaces, and karaoke timing. */
    static void parseAssText(String t, Event e, boolean ssa) {
        Line line = new Line();
        Seg cur = new Seg();
        long karaCum = 0;
        boolean drawing = false;
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            if (c == '{') {
                int j = t.indexOf('}', i);
                if (j < 0) { if (!drawing) cur.text += t.substring(i); break; }
                String block = t.substring(i + 1, j);
                for (String tag : block.split("\\\\")) {
                    tag = tag.trim();
                    if (tag.isEmpty()) continue;
                    Matcher km = KARA.matcher(tag);
                    if (km.matches()) {
                        if (!cur.text.isEmpty()) line.segs.add(cur);
                        Seg n = cur.copyAttrs();
                        n.text = "";
                        n.karaStart = karaCum;
                        n.karaDur = Math.round(Double.parseDouble(km.group(2)) * 10);
                        n.sweep = km.group(1).equals("kf") || km.group(1).equals("K");
                        karaCum += n.karaDur;
                        cur = n;
                        e.kara = true;
                        continue;
                    }
                    if (tag.startsWith("pos(")) {
                        float[] xy = nums(tag);
                        if (xy.length >= 2) { e.posX = xy[0]; e.posY = xy[1]; }
                        continue;
                    }
                    if (tag.startsWith("move(")) {   // approximate a move by its start point
                        float[] xy = nums(tag);
                        if (xy.length >= 2) { e.posX = xy[0]; e.posY = xy[1]; }
                        continue;
                    }
                    if (tag.startsWith("fad(")) {
                        float[] f = nums(tag);
                        if (f.length >= 2) { e.fadeIn = (long) f[0]; e.fadeOut = (long) f[1]; }
                        continue;
                    }
                    if (tag.equals("r")) {
                        if (!cur.text.isEmpty()) line.segs.add(cur);
                        Seg n = new Seg();
                        n.karaStart = cur.karaStart; n.karaDur = cur.karaDur; n.sweep = cur.sweep;
                        cur = n;
                        continue;
                    }
                    Matcher nm = NUM_TAG.matcher(tag);
                    if (!nm.matches()) continue;   // unsupported tag: ignore
                    String name = nm.group(1), arg = nm.group(2).trim();
                    boolean isColor = name.endsWith("c");
                    if (isColor ? !arg.matches("&?[Hh]?[0-9A-Fa-f]+&?") : (!arg.isEmpty() && !arg.matches("-?\\d*\\.?\\d+"))) continue;   // e.g. \\blur, \\bord, \\clip
                    if (name.equals("an")) { int a = parseIntSafe(arg); if (a >= 1 && a <= 9) e.align = a; continue; }
                    if (name.equals("a")) { int a = parseIntSafe(arg); if (a > 0) e.align = legacyAlign(a); continue; }
                    if (name.equals("p")) { drawing = parseIntSafe(arg) > 0; continue; }
                    // attribute changes start a new piece of text
                    Seg n = cur.copyAttrs();
                    boolean changed = true;
                    switch (name) {
                        case "fs": n.size = parseFloatSafe(arg, -1) > 0 ? parseFloatSafe(arg, 20) : null; break;
                        case "b": n.bold = !arg.isEmpty() && (arg.equals("1") || parseIntSafe(arg) >= 700); break;
                        case "i": n.italic = arg.equals("1"); break;
                        case "c": case "1c": n.primary = withAlpha(assColor(arg), cur.primary); break;
                        case "2c": n.secondary = withAlpha(assColor(arg), cur.secondary); break;
                        case "3c": n.outlineColor = withAlpha(assColor(arg), cur.outlineColor); break;
                        default: changed = false;
                    }
                    if (changed) {
                        if (!cur.text.isEmpty()) { line.segs.add(cur); }
                        n.text = "";
                        cur = n;
                    }
                }
                i = j + 1;
            } else if (c == '\\' && i + 1 < t.length() && (t.charAt(i + 1) == 'N' || t.charAt(i + 1) == 'n')) {
                if (!cur.text.isEmpty()) line.segs.add(cur);
                e.lines.add(line);
                line = new Line();
                Seg n = cur.copyAttrs();
                n.text = "";
                cur = n;
                i += 2;
            } else if (c == '\\' && i + 1 < t.length() && t.charAt(i + 1) == 'h') {
                if (!drawing) cur.text += '\u00A0';
                i += 2;
            } else {
                if (!drawing) cur.text += c;
                i++;
            }
        }
        if (!cur.text.isEmpty()) line.segs.add(cur);
        e.lines.add(line);
        while (!e.lines.isEmpty() && e.lines.get(e.lines.size() - 1).segs.isEmpty()) e.lines.remove(e.lines.size() - 1);
    }

    /** \c tags carry colour only (alpha 00); keep the previous alpha. */
    private static Integer withAlpha(Integer c, Integer prev) {
        if (c == null) return prev;
        int a = prev == null ? 0xFF : (prev >>> 24);
        return (a << 24) | (c & 0xFFFFFF);
    }

    // ---------------- helpers ----------------
    /** Split "a, b, c" into at most `limit` trimmed fields (the last keeps any extra commas). */
    static List<String> fields(String v, int limit) {
        List<String> out = new ArrayList<>();
        if (limit <= 0) { for (String p : v.split(",")) out.add(p.trim()); return out; }
        int start = 0;
        for (int k = 0; k < limit - 1; k++) {
            int c = v.indexOf(',', start);
            if (c < 0) break;
            out.add(v.substring(start, c).trim());
            start = c + 1;
        }
        out.add(limit == 1 ? v.trim() : v.substring(start).replaceFirst("^\\s+", ""));
        return out;
    }

    private static float[] nums(String tag) {
        int a = tag.indexOf('('), b = tag.lastIndexOf(')');
        String inner = tag.substring(a + 1, b > a ? b : tag.length());
        String[] p = inner.split(",");
        float[] out = new float[p.length];
        for (int i = 0; i < p.length; i++) out[i] = parseFloatSafe(p[i], 0);
        return out;
    }

    static int parseIntSafe(String s) {
        try { return s == null ? 0 : Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }

    static float parseFloatSafe(String s, float def) {
        try { return Float.parseFloat(s.trim()); } catch (Exception e) { return def; }
    }
}
