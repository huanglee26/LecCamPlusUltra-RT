package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small pictures of videos, pictures and PDFs for the Queue and the Library, made in the background and kept in memory. */
final class Thumbs {
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final java.util.Set<String> MISSING = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private Thumbs() {}

    /** Shows the picture for {@code uri} in {@code iv} when it is ready; keeps {@code placeholder} if there is none. */
    static void load(Context ctx, Uri uri, String mime, ImageView iv, int placeholder) {
        if (uri == null) { iv.setTag(null); icon(iv, placeholder); return; }
        final String key = uri.toString();
        iv.setTag(key);
        Bitmap b = CACHE.get(key);
        if (b != null) { picture(iv, b); return; }
        icon(iv, placeholder);
        if (MISSING.contains(key)) return;
        final Context app = ctx.getApplicationContext();
        final String m = mime == null ? guess(app, uri) : mime;
        POOL.execute(() -> {
            Bitmap got = make(app, uri, m);
            if (got == null) { MISSING.add(key); return; }
            CACHE.put(key, got);
            UI.post(() -> { if (key.equals(iv.getTag())) picture(iv, got); });
        });
    }

    private static void picture(ImageView iv, Bitmap b) {
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageTintList(null);
        iv.setImageBitmap(b);
    }

    /** A small grey symbol in the middle of the box while there is no picture. */
    private static void icon(ImageView iv, int res) {
        iv.setScaleType(ImageView.ScaleType.CENTER);
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(iv.getContext().getColor(R.color.mute)));
        if (res == 0) iv.setImageDrawable(null); else iv.setImageResource(res);
    }

    private static String guess(Context c, Uri u) {
        try { String t = c.getContentResolver().getType(u); if (t != null) return t; } catch (Exception ignored) {}
        String p = u.toString().toLowerCase(Locale.ROOT);
        return p.endsWith(".pdf") ? "application/pdf" : p.endsWith(".jpg") || p.endsWith(".png") ? "image/*" : "video/*";
    }

    private static Bitmap make(Context c, Uri u, String mime) {
        try {
            if ("application/pdf".equals(mime)) return pdf(c, u);
            if (mime.startsWith("audio/") || mime.startsWith("text/")) return null;
            try {
                Bitmap b = c.getContentResolver().loadThumbnail(u, new Size(320, 180), null);
                if (b != null) return b;
            } catch (Exception ignored) {}
            if (mime.startsWith("video/")) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(c, u);
                    Bitmap f = r.getScaledFrameAtTime(2_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180);
                    if (f == null) f = r.getFrameAtTime(0);
                    return f;
                } finally { try { r.release(); } catch (Exception ignored) {} }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Bitmap pdf(Context c, Uri u) throws Exception {
        try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(u, "r");
             PdfRenderer r = new PdfRenderer(fd)) {
            if (r.getPageCount() == 0) return null;
            try (PdfRenderer.Page p = r.openPage(0)) {
                int w = 320, h = Math.max(1, w * p.getHeight() / Math.max(1, p.getWidth()));
                Bitmap b = Bitmap.createBitmap(w, Math.min(h, 480), Bitmap.Config.ARGB_8888);
                new Canvas(b).drawColor(Color.WHITE);
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return b;
            }
        }
    }

    /** {@code n} evenly spaced frames of a video, for the Cut timeline. Slow: call off the main thread. */
    static Bitmap[] strip(Context c, Uri u, long durMs, int n) {
        Bitmap[] out = new Bitmap[n];
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, u);
            for (int i = 0; i < n; i++) {
                long t = (long) ((i + 0.5) * durMs / n) * 1000;
                try { out[i] = r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 90); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        } finally { try { r.release(); } catch (Exception ignored) {} }
        return out;
    }
}
