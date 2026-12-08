package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.util.Size;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Background for a song that has no picture: a colour, or a slideshow of pictures with a
 * crossfade or slide between them and an optional slow zoom (Ken Burns effect).
 * Same look as the PC app. One instance must only be used from one thread.
 */
public final class Slideshow {
    public static final int TRANS_FADE = 0, TRANS_SLIDE = 1, TRANS_NONE = 2;

    /** What the user chose. */
    public static class Opts {
        public int color = 0xFF111214;
        public final List<Uri> pictures = new ArrayList<>();
        public int perSec = 0;          // 0 = spread the pictures evenly over the song
        public int trans = TRANS_FADE;
        public boolean zoom = true;
        public int height = 720;        // output video height (16:9)
    }

    private final Context ctx;
    private volatile Opts o;
    private final long durMs;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private int cacheW, cacheH;
    // keep only a few decoded pictures in memory, so long slideshows don't run out of memory
    private final LinkedHashMap<Integer, Bitmap> cache = new LinkedHashMap<Integer, Bitmap>(4, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Bitmap> e) { return size() > 3; }
    };
    private final java.util.Set<Integer> broken = new java.util.HashSet<>();

    public Slideshow(Context ctx, Opts o, long durMs) {
        this.ctx = ctx.getApplicationContext();
        this.o = o;
        this.durMs = durMs;
    }

    /** Same pictures in the same order (the decoded copies can be kept). */
    public boolean samePictures(Opts other) { return other != null && o.pictures.equals(other.pictures); }

    /** New timing/transition/zoom settings for the same pictures. */
    public void setOpts(Opts other) { if (samePictures(other)) o = other; }

    private long perMs() {
        int n = Math.max(1, o.pictures.size());
        return o.perSec > 0 ? o.perSec * 1000L : Math.max(3000, (durMs > 0 ? durMs : 60000) / n);
    }

    private long transMs() {
        return o.trans == TRANS_NONE || o.pictures.size() < 2 ? 0 : Math.min(1000, perMs() * 3 / 10);
    }

    public int indexAt(long t) { return (int) Math.max(0, t / perMs()); }

    /** True while the picture changes from frame to frame (zooming or in a transition). */
    public boolean animating(long t) {
        if (o.pictures.isEmpty()) return false;
        if (o.zoom) return true;
        long local = t - indexAt(t) * perMs();
        return indexAt(t) > 0 && local < transMs();
    }

    public void draw(Canvas c, int W, int H, long t, boolean shadeForLyrics) {
        c.drawColor(o.color);
        int n = o.pictures.size();
        if (n == 0) return;
        long per = perMs(), tr = transMs();
        int i = indexAt(t);
        long local = t - i * per;
        float p = Math.min(1f, local / (float) per);
        if (tr > 0 && i > 0 && local < tr) {
            float a = local / (float) tr;
            if (o.trans == TRANS_SLIDE) { drawOne(c, W, H, i - 1, 1, 1, -a * W); drawOne(c, W, H, i, p, 1, (1 - a) * W); }
            else { drawOne(c, W, H, i - 1, 1, 1, 0); drawOne(c, W, H, i, p, a, 0); }
        } else {
            drawOne(c, W, H, i, p, 1, 0);
        }
        if (shadeForLyrics) {   // darken the bottom a little so lyrics stay readable on bright photos
            Paint g = new Paint();
            g.setShader(new LinearGradient(0, H * 0.55f, 0, H, 0x00000000, 0x8C000000, Shader.TileMode.CLAMP));
            c.drawRect(0, H * 0.55f, W, H, g);
        }
    }

    private void drawOne(Canvas c, int W, int H, int idx, float p, float alpha, float dx) {
        Bitmap b = picture(idx % o.pictures.size(), W, H);
        if (b == null) return;
        float z = o.zoom ? 1 + 0.1f * p : 1;
        float sc = Math.max(W / (float) b.getWidth(), H / (float) b.getHeight()) * z;
        float w = b.getWidth() * sc, h = b.getHeight() * sc;
        float pan = o.zoom ? ((idx % 2 == 1) ? -1 : 1) * W * 0.02f * p : 0;
        float l = (W - w) / 2 + dx + pan, top = (H - h) / 2;
        dst.set(l, top, l + w, top + h);
        paint.setAlpha(Math.round(Math.max(0, Math.min(1, alpha)) * 255));
        c.drawBitmap(b, null, dst, paint);
    }

    /** Decode a picture (turned the right way up), scaled down to about the frame size. */
    private Bitmap picture(int idx, int W, int H) {
        if (W != cacheW || H != cacheH) { cache.clear(); cacheW = W; cacheH = H; }
        Bitmap b = cache.get(idx);
        if (b != null || broken.contains(idx)) return b;
        final float head = o.zoom ? 1.15f : 1f;   // a bit of extra detail for the zoom
        try {
            b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.getContentResolver(), o.pictures.get(idx)), (decoder, info, src) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                Size s = info.getSize();
                float k = Math.max(W / (float) s.getWidth(), H / (float) s.getHeight()) * head;
                if (k < 1) decoder.setTargetSize(Math.max(1, Math.round(s.getWidth() * k)), Math.max(1, Math.round(s.getHeight() * k)));
            });
        } catch (Throwable e) {
            broken.add(idx);
            return null;
        }
        cache.put(idx, b);
        return b;
    }
}
