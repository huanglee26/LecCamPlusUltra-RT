package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import androidx.media3.common.util.Size;
import androidx.media3.effect.BitmapOverlay;

import java.util.List;

/**
 * The picture of a song video: slideshow (or plain colour) with the lyrics drawn on top.
 * Covers the whole frame. Redrawn only when something on screen changes.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects and processors marked "unstable" are used on purpose
public class SongOverlay extends BitmapOverlay {
    private final Slideshow show;
    private final Subtitles subs;     // may be null
    private final long shiftMs;
    private final boolean shade;
    private int w, h;
    private final Bitmap[] buffers = new Bitmap[2];
    private int which = 0;
    private Bitmap last;
    private String lastKey = null;

    public SongOverlay(Context ctx, Slideshow.Opts opts, Subtitles subs, long shiftMs, long durMs, int w, int h) {
        this.show = new Slideshow(ctx, opts, durMs);
        this.subs = subs;
        this.shiftMs = shiftMs;
        this.shade = subs != null && !opts.pictures.isEmpty();
        this.w = Math.max(2, w);
        this.h = Math.max(2, h);
    }

    /** Called by Media3 with the real frame size before the first frame (newer versions). */
    public void configure(Size videoSize) {
        if (videoSize.getWidth() > 0 && videoSize.getHeight() > 0 && (videoSize.getWidth() != w || videoSize.getHeight() != h)) {
            w = videoSize.getWidth();
            h = videoSize.getHeight();
            buffers[0] = buffers[1] = null;
            lastKey = null;
        }
    }

    @Override
    public Bitmap getBitmap(long presentationTimeUs) {
        long t = presentationTimeUs / 1000;
        StringBuilder key = new StringBuilder().append(show.indexAt(t)).append('|');
        if (show.animating(t)) key.append('@').append(t / 40);
        if (subs != null) {
            long st = t - shiftMs;
            List<Subtitles.Event> active = subs.activeAt(st);
            boolean anim = false;
            for (Subtitles.Event e : active) {
                key.append(System.identityHashCode(e)).append(',');
                if (SubtitleRenderer.animating(e, st)) anim = true;
            }
            if (anim) key.append('#').append(st / 33);
        }
        String k = key.toString();
        if (k.equals(lastKey) && last != null) return last;

        which ^= 1;   // draw into the other buffer, so Media3 sees a new bitmap and uploads it
        Bitmap b = buffers[which];
        if (b == null || b.getWidth() != w || b.getHeight() != h) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            buffers[which] = b;
        }
        Canvas c = new Canvas(b);
        show.draw(c, w, h, t, shade);
        if (subs != null) SubtitleRenderer.draw(c, w, h, t - shiftMs, subs);
        lastKey = k;
        last = b;
        return b;
    }
}
