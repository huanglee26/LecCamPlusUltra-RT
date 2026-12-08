package com.lecturerecorder.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Draws the subtitles that are showing at a given moment onto a canvas the size of the video frame. */
public final class SubtitleRenderer {
    private SubtitleRenderer() {}

    private static final Map<String, Typeface> FACES = new HashMap<>();

    private static Typeface face(String font, boolean bold, boolean italic) {
        int st = bold && italic ? Typeface.BOLD_ITALIC : bold ? Typeface.BOLD : italic ? Typeface.ITALIC : Typeface.NORMAL;
        String key = font + "/" + st;
        Typeface t = FACES.get(key);
        if (t == null) {
            t = Typeface.create(font == null || font.isEmpty() ? "sans-serif" : font, st);
            FACES.put(key, t);
        }
        return t;
    }

    /** One drawable piece of text with everything resolved. */
    private static class Run {
        String text;
        Subtitles.Seg seg;
        float size, width;
        int primary, secondary, outline;
        boolean bold, italic;
    }

    private static class RLine {
        final List<Run> runs = new ArrayList<>();
        float width, ascent, height;
    }

    /** True while a karaoke sweep or a fade is changing the picture (so it must be redrawn every frame). */
    public static boolean animating(Subtitles.Event e, long t) {
        long rel = t - e.start;
        if (e.fadeIn > 0 && rel < e.fadeIn) return true;
        if (e.fadeOut > 0 && e.end - t < e.fadeOut) return true;
        if (e.kara) {
            for (Subtitles.Line l : e.lines) for (Subtitles.Seg s : l.segs)
                if (s.karaStart >= 0 && rel >= s.karaStart - 50 && rel <= s.karaStart + s.karaDur + 50) return true;
        }
        return false;
    }

    /** subs.stack: 0 = exactly as in the file, 1 = overlapping lines in rows with the newer one below, 2 = newer one above. */
    public static void draw(Canvas c, int W, int H, long t, Subtitles subs) {
        java.util.List<Subtitles.Event> act = subs.activeAt(t);
        java.util.Map<Subtitles.Event, Float> dys = new java.util.HashMap<>();
        if (subs.stack != 0 && act.size() > 1) {
            java.util.Map<Subtitles.Event, float[]> lay = new java.util.HashMap<>();
            for (Subtitles.Event e : act) { float[] m = drawEvent(c, W, H, t, subs, e, true, 0); if (m != null) lay.put(e, m); }
            for (int v = 0; v < 3; v++) {
                java.util.List<Subtitles.Event> g = new java.util.ArrayList<>();
                for (Subtitles.Event e : act) { float[] m = lay.get(e); if (m != null && m[3] == 0 && (int) m[2] == v) g.add(e); }
                if (g.size() < 2) continue;
                boolean overlap = false;
                for (int i = 0; i < g.size() && !overlap; i++) for (int j = i + 1; j < g.size(); j++) {
                    float[] a = lay.get(g.get(i)), b = lay.get(g.get(j));
                    if (a[0] < b[0] + b[1] && b[0] < a[0] + a[1]) { overlap = true; break; }
                }
                if (!overlap) continue;   // already apart
                g.sort((x, y) -> x.start != y.start ? Long.compare(x.start, y.start) : Integer.compare(x.layer, y.layer));
                if (subs.stack == 2) java.util.Collections.reverse(g);   // top-to-bottom order
                float gap = Math.round(Math.min(W, H) * 0.012f), total = gap * (g.size() - 1), maxBottom = -1e9f, minTop = 1e9f, centers = 0;
                for (Subtitles.Event e : g) { float[] m = lay.get(e); total += m[1]; maxBottom = Math.max(maxBottom, m[0] + m[1]); minTop = Math.min(minTop, m[0]); centers += m[0] + m[1] / 2; }
                float top = v == 0 ? maxBottom - total : v == 2 ? minTop : centers / g.size() - total / 2;
                top = Math.max(0, Math.min(H - total, top));
                for (Subtitles.Event e : g) { float[] m = lay.get(e); dys.put(e, top - m[0]); top += m[1] + gap; }
            }
        }
        for (Subtitles.Event e : act) { Float d = dys.get(e); drawEvent(c, W, H, t, subs, e, false, d == null ? 0 : d); }
    }

    /** Draws one event; with measure=true only returns {top, height, verticalAlign, hasPos}. */
    private static float[] drawEvent(Canvas c, int W, int H, long t, Subtitles subs, Subtitles.Event e, boolean measure, float dy) {
        // ---- resolve the look ----
        Subtitles.Style st = e.style;
        float sx, sy;
        boolean srt = st == null;
        boolean box;
        float outlinePx, shadowPx;
        int align, mL, mR, mV;
        if (srt) {
            st = new Subtitles.Style();
            float frac = subs.srtSize == 0 ? 0.045f : subs.srtSize == 2 ? 0.068f : 0.055f;
            st.size = Math.max(14, H > W ? W * frac * 0.9f : H * frac);   // portrait videos: base on width
            st.bold = true;
            st.primary = subs.srtColor;
            sx = sy = 1;
            box = subs.srtBox;
            outlinePx = box ? 0 : Math.max(1.5f, st.size * 0.08f);
            shadowPx = 0;
            align = e.align > 0 ? e.align : (subs.srtTop ? 8 : 2);
            mL = mR = Math.round(W * 0.04f);
            mV = Math.round(H * 0.05f);
        } else {
            sx = W / (float) subs.playResX;
            sy = H / (float) subs.playResY;
            box = st.borderStyle == 3;
            outlinePx = st.outline * sy;
            shadowPx = st.shadow * sy;
            align = e.align > 0 ? e.align : st.align;
            mL = Math.round((e.marginL >= 0 ? e.marginL : st.marginL) * sx);
            mR = Math.round((e.marginR >= 0 ? e.marginR : st.marginR) * sx);
            mV = Math.round((e.marginV >= 0 ? e.marginV : st.marginV) * sy);
        }
        if (subs.posMode != 0) align = (align - 1) % 3 + 1 + (subs.posMode == 2 ? 6 : 0);   // force bottom / top row
        float scale = srt ? 1 : sy;
        long rel = t - e.start;
        float alpha = 1f;
        if (e.fadeIn > 0 && rel < e.fadeIn) alpha = Math.min(alpha, rel / (float) e.fadeIn);
        if (e.fadeOut > 0 && e.end - t < e.fadeOut) alpha = Math.min(alpha, (e.end - t) / (float) e.fadeOut);
        alpha = Math.max(0, Math.min(1, alpha));

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

        // ---- build lines of runs ----
        List<RLine> lines = new ArrayList<>();
        for (Subtitles.Line l : e.lines) {
            RLine rl = new RLine();
            for (Subtitles.Seg s : l.segs) {
                Run r = new Run();
                r.text = s.text;
                r.seg = s;
                r.size = (s.size != null ? s.size : st.size) * scale;
                r.bold = s.bold != null ? s.bold : st.bold;
                r.italic = s.italic != null ? s.italic : st.italic;
                r.primary = s.primary != null ? s.primary : st.primary;
                r.secondary = s.secondary != null ? s.secondary : st.secondary;
                r.outline = s.outlineColor != null ? s.outlineColor : st.outlineColor;
                rl.runs.add(r);
            }
            lines.add(rl);
        }
        float maxW = Math.max(50, W - mL - mR);

        // ---- wrap long lines (normal subtitles) or shrink them (karaoke keeps syllables together) ----
        List<RLine> laid = new ArrayList<>();
        for (RLine rl : lines) {
            measure(p, rl, st.font);
            if (rl.width <= maxW || rl.runs.isEmpty()) { laid.add(rl); continue; }
            if (e.kara) {
                float k = maxW / rl.width;
                for (Run r : rl.runs) r.size *= k;
                measure(p, rl, st.font);
                laid.add(rl);
                continue;
            }
            RLine curLine = new RLine();
            float curW = 0;
            for (Run r : rl.runs) {
                for (String word : splitKeepSpaces(r.text)) {
                    Run w = copy(r, word);
                    setFont(p, w, st.font);
                    w.width = p.measureText(word);
                    if (curW + w.width > maxW && !curLine.runs.isEmpty() && !word.trim().isEmpty()) {
                        trimTrailingSpace(p, curLine, st.font);
                        laid.add(curLine);
                        curLine = new RLine();
                        curW = 0;
                        if (word.startsWith(" ")) { word = word.substring(1); w = copy(r, word); setFont(p, w, st.font); w.width = p.measureText(word); }
                    }
                    curLine.runs.add(w);
                    curW += w.width;
                }
            }
            if (!curLine.runs.isEmpty()) laid.add(curLine);
            for (RLine x : laid) measure(p, x, st.font);
        }
        if (laid.isEmpty()) return null;
        float blockH = 0;
        for (RLine rl : laid) blockH += rl.height;

        // ---- place the block ----
        int h = (align - 1) % 3;      // 0 left, 1 centre, 2 right
        int v = (align - 1) / 3;      // 0 bottom, 1 middle, 2 top
        boolean hasPos = !Float.isNaN(e.posX) && !srt;
        float posY = e.posY;
        if (hasPos && subs.posMode != 0) {   // a fixed position in the file: mirror it into the chosen half
            float half = subs.playResY / 2f;
            if ((subs.posMode == 1 && posY < half) || (subs.posMode == 2 && posY > half)) posY = subs.playResY - posY;
        }
        float anchorX = hasPos ? e.posX * sx : 0, anchorY = hasPos ? posY * sy : 0;
        float top;
        if (hasPos) top = v == 0 ? anchorY - blockH : v == 1 ? anchorY - blockH / 2 : anchorY;
        else top = v == 0 ? H - mV - blockH : v == 1 ? (H - blockH) / 2 : mV;
        if (measure) return new float[]{top, blockH, v, hasPos ? 1 : 0};
        top += dy;

        // ---- draw ----
        float y = top;
        for (RLine rl : laid) {
            float x;
            if (hasPos) x = h == 0 ? anchorX : h == 1 ? anchorX - rl.width / 2 : anchorX - rl.width;
            else x = h == 0 ? mL : h == 1 ? mL + (maxW - rl.width) / 2 : W - mR - rl.width;
            float base = y + rl.ascent;

            if (box && rl.width > 0) {
                float pad = maxRunSize(rl) * 0.18f;
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
                int col = srt ? 0xA6000000 : st.outlineColor;
                bp.setColor(fade(col, alpha));
                c.drawRoundRect(new RectF(x - pad, y - pad * 0.4f, x + rl.width + pad, y + rl.height + pad * 0.4f), pad, pad, bp);
            }
            float cx = x;
            for (Run r : rl.runs) {
                setFont(p, r, st.font);
                if (shadowPx > 0) {
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(fade(st.back, alpha));
                    c.drawText(r.text, cx + shadowPx, base + shadowPx, p);
                }
                if (outlinePx > 0 && !box) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeJoin(Paint.Join.ROUND);
                    p.setStrokeWidth(outlinePx * 2);
                    p.setColor(fade(r.outline, alpha));
                    c.drawText(r.text, cx, base, p);
                }
                p.setStyle(Paint.Style.FILL);
                Subtitles.Seg s = r.seg;
                if (s.karaStart < 0) {
                    p.setColor(fade(r.primary, alpha));
                    c.drawText(r.text, cx, base, p);
                } else {
                    long k = rel - s.karaStart;   // time into this syllable
                    if (!s.sweep || s.karaDur <= 0) {
                        p.setColor(fade(k >= 0 ? r.primary : r.secondary, alpha));
                        c.drawText(r.text, cx, base, p);
                    } else if (k <= 0) {
                        p.setColor(fade(r.secondary, alpha));
                        c.drawText(r.text, cx, base, p);
                    } else if (k >= s.karaDur) {
                        p.setColor(fade(r.primary, alpha));
                        c.drawText(r.text, cx, base, p);
                    } else {
                        float split = cx + r.width * (k / (float) s.karaDur);
                        c.save();
                        c.clipRect(split, y - r.size, cx + r.width + r.size, y + rl.height + r.size);
                        p.setColor(fade(r.secondary, alpha));
                        c.drawText(r.text, cx, base, p);
                        c.restore();
                        c.save();
                        c.clipRect(cx - r.size, y - r.size, split, y + rl.height + r.size);
                        p.setColor(fade(r.primary, alpha));
                        c.drawText(r.text, cx, base, p);
                        c.restore();
                    }
                }
                cx += r.width;
            }
            y += rl.height;
        }
        return null;
    }

    // ---------------- helpers ----------------
    private static void setFont(Paint p, Run r, String font) {
        p.setTypeface(face(font, r.bold, r.italic));
        p.setTextSize(Math.max(4, r.size));
    }

    private static void measure(Paint p, RLine rl, String font) {
        rl.width = 0;
        float asc = 0, desc = 0;
        for (Run r : rl.runs) {
            setFont(p, r, font);
            r.width = p.measureText(r.text);
            rl.width += r.width;
            Paint.FontMetrics fm = p.getFontMetrics();
            asc = Math.max(asc, -fm.ascent);
            desc = Math.max(desc, fm.descent);
        }
        if (rl.runs.isEmpty()) { p.setTextSize(20); Paint.FontMetrics fm = p.getFontMetrics(); asc = -fm.ascent; desc = fm.descent; }
        rl.ascent = asc;
        rl.height = (asc + desc) * 1.05f;
    }

    private static void trimTrailingSpace(Paint p, RLine rl, String font) {
        if (rl.runs.isEmpty()) return;
        Run last = rl.runs.get(rl.runs.size() - 1);
        String trimmed = last.text.replaceAll("\\s+$", "");
        if (!trimmed.equals(last.text)) { last.text = trimmed; setFont(p, last, font); last.width = p.measureText(trimmed); }
    }

    private static float maxRunSize(RLine rl) {
        float m = 0;
        for (Run r : rl.runs) m = Math.max(m, r.size);
        return m;
    }

    private static Run copy(Run r, String text) {
        Run w = new Run();
        w.text = text; w.seg = r.seg; w.size = r.size; w.bold = r.bold; w.italic = r.italic;
        w.primary = r.primary; w.secondary = r.secondary; w.outline = r.outline;
        return w;
    }

    /** "the quick fox" → ["the", " quick", " fox"] */
    private static List<String> splitKeepSpaces(String s) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int j = i;
            while (j < s.length() && s.charAt(j) == ' ') j++;
            while (j < s.length() && s.charAt(j) != ' ') j++;
            out.add(s.substring(i, j));
            i = j;
        }
        return out;
    }

    private static int fade(int argb, float alpha) {
        int a = Math.round((argb >>> 24) * alpha);
        return (a << 24) | (argb & 0xFFFFFF);
    }
}
