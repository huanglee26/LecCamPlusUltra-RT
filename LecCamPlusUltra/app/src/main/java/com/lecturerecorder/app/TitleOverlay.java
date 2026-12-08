package com.lecturerecorder.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;

import androidx.media3.common.util.Size;
import androidx.media3.effect.BitmapOverlay;

import java.util.ArrayList;
import java.util.List;

/**
 * Title card for the start of a Cut result: the title (and an optional second line) over a dark screen,
 * or over the lower part of the video, for the first few seconds; it fades out during the last 0.6 s.
 * Times are counted from the first frame this overlay sees, so clipping offsets don't matter.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects and processors marked "unstable" are used on purpose
public class TitleOverlay extends BitmapOverlay {
    private final String text, sub;
    private final long durUs;
    private final boolean over;
    private int w, h;
    private long firstUs = Long.MIN_VALUE;
    private Bitmap card, empty, faded;
    private int lastAlpha = -1;

    public TitleOverlay(String text, String sub, int seconds, boolean over, int w, int h) {
        this.text = text == null ? "" : text.trim();
        this.sub = sub == null ? "" : sub.trim();
        this.durUs = seconds * 1_000_000L;
        this.over = over;
        this.w = Math.max(2, w);
        this.h = Math.max(2, h);
    }

    public void configure(Size videoSize) {
        if (videoSize.getWidth() > 0 && videoSize.getHeight() > 0 && (videoSize.getWidth() != w || videoSize.getHeight() != h)) {
            w = videoSize.getWidth();
            h = videoSize.getHeight();
            card = empty = faded = null;
        }
    }

    @Override
    public Bitmap getBitmap(long presentationTimeUs) {
        if (firstUs == Long.MIN_VALUE) firstUs = presentationTimeUs;
        long t = presentationTimeUs - firstUs;
        if (t >= durUs) {
            if (empty == null) empty = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            return empty;
        }
        if (card == null) card = draw(w, h, text, sub, over);
        int alpha = (int) Math.max(0, Math.min(255, (durUs - t) * 255 / 600_000));
        if (alpha >= 255) return card;
        alpha = alpha / 16 * 16;   // a few fade steps are enough
        if (faded == null || alpha != lastAlpha) {
            // a new bitmap each step, so Media3 sees the change and uploads it
            faded = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Paint p = new Paint();
            p.setAlpha(alpha);
            new Canvas(faded).drawBitmap(card, 0, 0, p);
            lastAlpha = alpha;
        }
        return faded;
    }

    /** Draws the title card (also used for the preview). */
    static Bitmap draw(int w, int h, String text, String sub, boolean over) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float u = Math.min(w, h * 16f / 9f), big = u * 0.055f, small = u * 0.03f;
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Color.WHITE);
        tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tp.setTextSize(big);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setShadowLayer(u * 0.006f, 0, 0, 0x80000000);
        Paint sp = new Paint(tp);
        sp.setTypeface(Typeface.DEFAULT);
        sp.setTextSize(small);
        sp.setColor(0xFFCFD8E6);
        List<String> l1 = wrap(tp, text, w * 0.84f), l2 = wrap(sp, sub, w * 0.84f);
        float hText = l1.size() * big * 1.22f + (l2.isEmpty() ? 0 : small * 0.6f + l2.size() * small * 1.3f);
        float y;
        if (over) {
            float top = h * 0.94f - hText - u * 0.05f, g0 = top - u * 0.08f;
            Paint bg = new Paint();
            bg.setShader(new LinearGradient(0, g0, 0, h, new int[]{0x00000000, 0xA6000000, 0xCC000000}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, g0, w, h, bg);
            y = top + u * 0.025f;
        } else {
            Paint bg = new Paint();
            bg.setShader(new LinearGradient(0, 0, w, h, 0xFF14233D, 0xFF2B1C3F, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, bg);
            Paint bar = new Paint();
            bar.setColor(0xFF5AA9FF);
            y = (h - hText) / 2f;
            c.drawRect(w / 2f - u * 0.05f, y - u * 0.045f, w / 2f + u * 0.05f, y - u * 0.045f + Math.max(3, u * 0.006f), bar);
        }
        for (String l : l1) { c.drawText(l, w / 2f, y - tp.ascent(), tp); y += big * 1.22f; }
        if (!l2.isEmpty()) {
            y += small * 0.6f;
            for (String l : l2) { c.drawText(l, w / 2f, y - sp.ascent(), sp); y += small * 1.3f; }
        }
        return b;
    }

    private static List<String> wrap(Paint p, String s, float maxW) {
        List<String> out = new ArrayList<>();
        if (s == null || s.trim().isEmpty()) return out;
        String line = "";
        for (String word : s.trim().split("\\s+")) {
            String t = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && p.measureText(t) > maxW) { out.add(line); line = word; } else line = t;
        }
        if (!line.isEmpty()) out.add(line);
        return out.size() > 4 ? out.subList(0, 4) : out;
    }
}
