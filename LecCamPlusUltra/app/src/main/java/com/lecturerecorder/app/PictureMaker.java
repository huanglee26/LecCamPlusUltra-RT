package com.lecturerecorder.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Slide creator: each slide once (PDF or JPGs in a ZIP), or one contact sheet. Runs on a background thread. */
final class PictureMaker {
    private PictureMaker() {}

    /** Returns a short note such as "12 slides". */
    static String slides(MediaMetadataRetriever mmr, long durMs, boolean zip, float thr, File out,
                         BooleanSupplier cancelled, IntConsumer progress) throws Exception {
        List<byte[]> jpgs = new ArrayList<>();
        List<int[]> sizes = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        if (!collect(mmr, durMs, thr, jpgs, sizes, times, cancelled, progress)) return "";
        if (jpgs.isEmpty()) throw new Exception("No slides were found in this video.");
        if (zip) {
            try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
                z.setLevel(0);   // JPEGs don't shrink further
                for (int i = 0; i < jpgs.size(); i++) {
                    z.putNextEntry(new ZipEntry(String.format(Locale.US, "Slide %03d (%s).jpg", i + 1, nameTime(times.get(i)))));
                    z.write(jpgs.get(i));
                    z.closeEntry();
                }
            }
        } else writePdf(jpgs, sizes, out);
        return jpgs.size() + (jpgs.size() == 1 ? " slide" : " slides");
    }

    /** Each slide once, as JPEG bytes with its size and the time it was first seen steady. False if cancelled. */
    static boolean collect(MediaMetadataRetriever mmr, long durMs, float thr, List<byte[]> jpgs, List<int[]> sizes, List<Long> times,
                                   BooleanSupplier cancelled, IntConsumer progress) {
        byte[] lastSig = null, pendSig = null;
        Bitmap pend = null;
        long pendMs = 0;
        // a slide is kept once the picture has stayed the same for one more sample, so builds and fades aren't saved half-way
        for (long ms = 0; ms < durMs; ms += 2000) {
            if (cancelled.getAsBoolean()) return false;
            progress.accept((int) (ms * 95 / Math.max(1, durMs)));
            Bitmap b;
            try { b = mmr.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1920, 1920); }
            catch (Exception e) { b = null; }
            if (b == null) continue;
            byte[] g = sig(b);
            if (pend != null) {
                if (diff(g, pendSig) < thr * 0.4f) {
                    if (lastSig == null || diff(pendSig, lastSig) >= thr) { keep(pend, pendMs, jpgs, sizes, times); lastSig = pendSig; }
                    pend.recycle(); pend = null; b.recycle();
                } else { pend.recycle(); pend = b; pendSig = g; pendMs = ms; }
                continue;
            }
            if (lastSig == null || diff(g, lastSig) >= thr) { pend = b; pendSig = g; pendMs = ms; }
            else b.recycle();
        }
        if (pend != null) {
            if (lastSig == null || diff(pendSig, lastSig) >= thr) keep(pend, pendMs, jpgs, sizes, times);
            pend.recycle();
        }
        return true;
    }

    /** Lecture handout: letter-size PDF pages, each slide followed by what was said while it was on screen (real, searchable text). */
    static String handout(MediaMetadataRetriever mmr, long durMs, float thr, List<TranscriptActivity.Line> cues, String title, File out,
                          BooleanSupplier cancelled, IntConsumer progress) throws Exception {
        List<byte[]> jpgs = new ArrayList<>();
        List<int[]> sizes = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        if (!collect(mmr, durMs, thr, jpgs, sizes, times, cancelled, pc -> progress.accept(pc * 85 / 100))) return "";
        int n = jpgs.size();
        if (n == 0) throw new Exception("No slides were found in this video.");
        // a slide is detected once it has stayed still, up to about 2 s after it appeared
        long[] from = new long[n];
        for (int i = 1; i < n; i++) from[i] = Math.max(0, times.get(i) - 2000);
        // what was said under each slide, in short paragraphs (a new one at a pause, or after a few sentences), each with its time
        List<List<Object[]>> said = new ArrayList<>();   // per slide: {start ms, StringBuilder}
        for (int i = 0; i < n; i++) said.add(new ArrayList<>());
        long lastEnd = -1;
        for (TranscriptActivity.Line c : cues) {
            String t = tidy(c.text);
            if (t.isEmpty()) continue;
            int k = 0;
            while (k + 1 < n && c.start >= from[k + 1]) k++;
            List<Object[]> ps = said.get(k);
            Object[] cur = ps.isEmpty() ? null : ps.get(ps.size() - 1);
            int words = cur == null ? 0 : ((StringBuilder) cur[1]).toString().split("\\s+").length;
            String sofar = cur == null ? "" : ((StringBuilder) cur[1]).toString();
            boolean ended = sofar.matches("(?s).*[.?!]\"?$");
            boolean fresh = cur == null || c.start - lastEnd >= 1500 || (words >= 55 && ended) || words >= 90;
            if (fresh || ended) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);   // a sentence starts with a capital, also after an "um" was left out
            if (fresh) {
                cur = new Object[]{c.start, new StringBuilder(t)};
                ps.add(cur);
            } else ((StringBuilder) cur[1]).append(' ').append(t);
            lastEnd = c.end;
        }
        final int PW = 612, PH = 792, M = 48;   // letter size, in points
        final float iw = PW - 2 * M;
        android.graphics.pdf.PdfDocument doc = new android.graphics.pdf.PdfDocument();
        Paint head = new Paint(Paint.ANTI_ALIAS_FLAG), red = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(), img = new Paint(Paint.FILTER_BITMAP_FLAG);
        head.setTextSize(8.5f);
        head.setColor(0xFF8A8D92);
        red.setTextSize(9.5f);
        red.setColor(0xFFD7322B);
        red.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(0.7f);
        edge.setColor(0xFFD0D0CC);
        android.text.TextPaint body = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG), quiet = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG), stamp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        stamp.setTextSize(8.5f);
        stamp.setColor(0xFFD7322B);
        final float GUT = 34;   // the time of each paragraph sits in this margin, the text beside it
        body.setTextSize(11f);
        body.setColor(0xFF17181A);
        quiet.setTextSize(11f);
        quiet.setColor(0xFF8A8D92);
        Object[] st = {null, null, 0f, 0};   // page, canvas, y, page number
        java.util.function.Consumer<Boolean> newPage = x -> {
            if (st[0] != null) doc.finishPage((android.graphics.pdf.PdfDocument.Page) st[0]);
            int no = (Integer) st[3] + 1;
            android.graphics.pdf.PdfDocument.Page pg = doc.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(PW, PH, no).create());
            Canvas c = pg.getCanvas();
            c.drawText(title, M, M / 2f + 3, head);
            head.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Page " + no, PW - M, M / 2f + 3, head);
            head.setTextAlign(Paint.Align.LEFT);
            st[0] = pg; st[1] = c; st[2] = (float) M; st[3] = no;
        };
        try {
            newPage.accept(true);
            for (int i = 0; i < n; i++) {
                if (cancelled.getAsBoolean()) return "";
                progress.accept(85 + i * 14 / n);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = sizes.get(i)[0] > 2200 ? 2 : 1;   // about 1100 px across is plenty for a page
                Bitmap bm = BitmapFactory.decodeByteArray(jpgs.get(i), 0, jpgs.get(i).length, o);
                float ih = Math.min(iw * sizes.get(i)[1] / sizes.get(i)[0], PH * 0.45f), dw = ih * sizes.get(i)[0] / sizes.get(i)[1];
                if ((Float) st[2] + 16 + ih > PH - M && (Float) st[2] > M) newPage.accept(true);
                Canvas c = (Canvas) st[1];
                float y = (Float) st[2];
                c.drawText("Slide " + (i + 1) + "  ·  " + clock(times.get(i)), M, y + 9, red);
                y += 16;
                android.graphics.RectF r = new android.graphics.RectF(M + (iw - dw) / 2, y, M + (iw + dw) / 2, y + ih);
                if (bm != null) { c.drawBitmap(bm, null, r, img); bm.recycle(); }
                c.drawRect(r, edge);
                y += ih + 10;
                List<Object[]> paras = said.get(i);
                if (paras.isEmpty()) paras = java.util.Collections.singletonList(new Object[]{-1L, new StringBuilder("(Nothing was said while this slide was shown.)")});
                for (Object[] para : paras) {
                    String text = para[1].toString();
                    long at = (Long) para[0];
                    android.text.TextPaint tp = at >= 0 ? body : quiet;
                    android.text.StaticLayout sl = android.text.StaticLayout.Builder.obtain(text, 0, text.length(), tp, (int) (iw - GUT)).setLineSpacing(0f, 1.32f).build();
                    for (int L = 0; L < sl.getLineCount(); L++) {
                        float lh = sl.getLineBottom(L) - sl.getLineTop(L);
                        if (y + lh > PH - M) {
                            st[2] = y;
                            newPage.accept(true);
                            c = (Canvas) st[1];
                            y = (Float) st[2];
                            c.drawText("Slide " + (i + 1) + ", continued", M, y + 9, head);
                            y += 16;
                        }
                        float base = y + sl.getLineBaseline(L) - sl.getLineTop(L);
                        if (L == 0 && at >= 0) c.drawText(clock(at), M, base, stamp);
                        c.drawText(text, sl.getLineStart(L), sl.getLineEnd(L), M + GUT, base, tp);
                        y += lh;
                    }
                    y += 7;   // space between paragraphs
                }
                st[2] = y + 14;
            }
            doc.finishPage((android.graphics.pdf.PdfDocument.Page) st[0]);
            try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) { doc.writeTo(os); }
        } finally {
            doc.close();
        }
        int pages = (Integer) st[3];
        return n + (n == 1 ? " slide, " : " slides, ") + pages + (pages == 1 ? " page" : " pages");
    }

    /** One line of speech, cleaned for reading: no line breaks, no "uh"/"um" sounds, single spaces. */
    static String tidy(String t) {
        t = t.replaceAll("\\s*\n\\s*", " ");
        t = t.replaceAll("(?i)(^|[\\s,])(uh+|um+|uhm+|erm+|hmm+)(?=[\\s,.?!]|$)[,]?", "$1");
        t = t.replaceAll("\\s{2,}", " ").replaceAll("\\s+([,.?!])", "$1");
        return t.replaceAll(",+([.?!])", "$1").replaceAll("([.?!])[.,]+", "$1").replaceAll(",{2,}", ",").replaceAll("^[,.]\\s*", "").trim();
    }

    private static void keep(Bitmap b, long ms, List<byte[]> jpgs, List<int[]> sizes, List<Long> times) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 90, bo);
        jpgs.add(bo.toByteArray());
        sizes.add(new int[]{b.getWidth(), b.getHeight()});
        times.add(ms);
    }

    /** A grid of frames taken evenly through the video, each with its time. Returns a short note. */
    static String contactSheet(MediaMetadataRetriever mmr, long durMs, int n, String title, File out,
                               BooleanSupplier cancelled, IntConsumer progress) throws Exception {
        int N = n * n, SW = n <= 4 ? 1920 : 2400, cw = SW / n, ch = 0, head = Math.round(SW * 0.04f), got = 0;
        Bitmap sheet = null;
        Canvas c = null;
        Paint img = new Paint(Paint.FILTER_BITMAP_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), box = new Paint();
        txt.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        box.setColor(0xA6000000);
        for (int i = 0; i < N; i++) {
            if (cancelled.getAsBoolean()) return "";
            progress.accept(i * 95 / N);
            long ms = (long) ((i + 0.5) * durMs / N);
            Bitmap b;
            try { b = mmr.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, cw, cw * 2); }
            catch (Exception e) { b = null; }
            if (b == null) continue;
            if (sheet == null) {
                ch = Math.round(cw * (float) b.getHeight() / b.getWidth());
                sheet = Bitmap.createBitmap(cw * n, head + ch * n, Bitmap.Config.ARGB_8888);
                c = new Canvas(sheet);
                c.drawColor(0xFF101418);
                txt.setTextSize(head * 0.42f);
                txt.setColor(0xFFFFFFFF);
                txt.setTextAlign(Paint.Align.LEFT);
                c.drawText(title, head * 0.4f, head * 0.66f, txt);
                txt.setColor(0xFFAAB4C0);
                txt.setTextAlign(Paint.Align.RIGHT);
                c.drawText(clock(durMs) + "  ·  " + N + " frames", sheet.getWidth() - head * 0.4f, head * 0.66f, txt);
            }
            int x = (i % n) * cw, y = head + (i / n) * ch, pad = Math.max(2, Math.round(cw * 0.012f));
            c.drawBitmap(b, null, new Rect(x + pad, y + pad, x + cw - pad, y + ch - pad), img);
            b.recycle();
            float fs = Math.max(12, cw * 0.055f);
            txt.setTextSize(fs);
            txt.setColor(0xFFFFFFFF);
            txt.setTextAlign(Paint.Align.RIGHT);
            String lab = clock(ms);
            float tw = txt.measureText(lab);
            c.drawRect(x + cw - pad - tw - fs * 0.7f, y + ch - pad - fs * 1.5f, x + cw - pad, y + ch - pad, box);
            c.drawText(lab, x + cw - pad - fs * 0.35f, y + ch - pad - fs * 0.4f, txt);
            got++;
        }
        if (sheet == null) throw new Exception("No pictures could be read from this video.");
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(out))) {
            sheet.compress(Bitmap.CompressFormat.JPEG, 88, o);
        }
        sheet.recycle();
        return got + " frames";
    }

    // ---- small helpers ----
    private static byte[] sig(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, 64, 36, true);
        int[] px = new int[64 * 36];
        s.getPixels(px, 0, 64, 0, 0, 64, 36);
        if (s != b) s.recycle();
        byte[] g = new byte[px.length];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            g[i] = (byte) ((((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10);
        }
        return g;
    }

    private static float diff(byte[] a, byte[] b) {
        int k = 0;
        for (int i = 0; i < a.length; i++) if (Math.abs((a[i] & 255) - (b[i] & 255)) > 24) k++;
        return k / (float) a.length;
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                         : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static String nameTime(long ms) {
        long s = ms / 1000;
        return (s >= 3600 ? (s / 3600) + "h" : "") + String.format(Locale.US, "%02dm%02ds", (s / 60) % 60, s % 60);
    }

    /** A simple PDF with one JPEG per page. */
    static void writePdf(List<byte[]> jpgs, List<int[]> sizes, File out) throws IOException {
        int n = jpgs.size(), N = 2 + n * 3;
        long[] offs = new long[N + 1];
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(out))) {
            long[] pos = {0};
            Out w = new Out(o, pos);
            w.s("%PDF-1.4\n");
            w.b(new byte[]{37, (byte) 226, (byte) 227, (byte) 207, (byte) 211, 10});
            offs[1] = pos[0]; w.s("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
            StringBuilder kids = new StringBuilder();
            for (int i = 0; i < n; i++) kids.append(i == 0 ? "" : " ").append(3 + i * 3).append(" 0 R");
            offs[2] = pos[0]; w.s("2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + n + " >>\nendobj\n");
            for (int i = 0; i < n; i++) {
                int pw = 842, ph = Math.round(842f * sizes.get(i)[1] / sizes.get(i)[0]), pg = 3 + i * 3, ct = pg + 1, im = pg + 2;
                String cs = "q " + pw + " 0 0 " + ph + " 0 0 cm /Im" + i + " Do Q";
                offs[pg] = pos[0];
                w.s(pg + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + pw + " " + ph + "] /Resources << /XObject << /Im" + i + " " + im
                        + " 0 R >> >> /Contents " + ct + " 0 R >>\nendobj\n");
                offs[ct] = pos[0];
                w.s(ct + " 0 obj\n<< /Length " + cs.length() + " >>\nstream\n" + cs + "\nendstream\nendobj\n");
                byte[] d = jpgs.get(i);
                offs[im] = pos[0];
                w.s(im + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + sizes.get(i)[0] + " /Height " + sizes.get(i)[1]
                        + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + d.length + " >>\nstream\n");
                w.b(d);
                w.s("\nendstream\nendobj\n");
            }
            long xref = pos[0];
            StringBuilder x = new StringBuilder("xref\n0 " + (N + 1) + "\n0000000000 65535 f \n");
            for (int k = 1; k <= N; k++) x.append(String.format(Locale.US, "%010d 00000 n \n", offs[k]));
            x.append("trailer\n<< /Size ").append(N + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
            w.s(x.toString());
        }
    }

    private static final class Out {
        final OutputStream o; final long[] pos;
        Out(OutputStream o, long[] pos) { this.o = o; this.pos = pos; }
        void s(String t) throws IOException { b(t.getBytes(StandardCharsets.ISO_8859_1)); }
        void b(byte[] d) throws IOException { o.write(d); pos[0] += d.length; }
    }
}
