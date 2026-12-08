package com.lecturerecorder.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;

import androidx.media3.common.util.Size;
import androidx.media3.effect.BitmapOverlay;

import java.util.List;

/**
 * Burns subtitles into the video during export. Returns a transparent bitmap the size of the frame;
 * it is only redrawn when the text on screen changes (or while karaoke/fades animate).
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects and processors marked "unstable" are used on purpose
public class SubtitleOverlay extends BitmapOverlay {
    private final Subtitles subs;
    private final long shiftMs;
    private int w, h;
    private final Bitmap[] buffers = new Bitmap[2];
    private int which = 0;
    private Bitmap empty, last;
    private String lastKey = null;

    /** @param fallbackW,fallbackH frame size to use if the effect pipeline doesn't tell us */
    public SubtitleOverlay(Subtitles subs, long shiftMs, int fallbackW, int fallbackH) {
        this.subs = subs;
        this.shiftMs = shiftMs;
        this.w = Math.max(2, fallbackW);
        this.h = Math.max(2, fallbackH);
    }

    /** Called by Media3 with the real frame size before the first frame (newer versions). */
    public void configure(Size videoSize) {
        if (videoSize.getWidth() > 0 && videoSize.getHeight() > 0 && (videoSize.getWidth() != w || videoSize.getHeight() != h)) {
            w = videoSize.getWidth();
            h = videoSize.getHeight();
            buffers[0] = buffers[1] = null;
            empty = null;
            lastKey = null;
        }
    }

    @Override
    public Bitmap getBitmap(long presentationTimeUs) {
        long t = presentationTimeUs / 1000 - shiftMs;
        List<Subtitles.Event> active = subs.activeAt(t);
        if (active.isEmpty()) {
            if (empty == null) empty = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            lastKey = "";
            last = empty;
            return empty;
        }
        StringBuilder key = new StringBuilder();
        boolean anim = false;
        for (Subtitles.Event e : active) {
            key.append(System.identityHashCode(e)).append(',');
            if (SubtitleRenderer.animating(e, t)) anim = true;
        }
        if (anim) key.append('@').append(t / 33);   // redraw about 30 times a second while animating
        String k = key.toString();
        if (k.equals(lastKey) && last != null) return last;

        // draw into the other buffer, so Media3 sees a new bitmap and uploads it
        which ^= 1;
        Bitmap b = buffers[which];
        if (b == null || b.getWidth() != w || b.getHeight() != h) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            buffers[which] = b;
        }
        b.eraseColor(0);
        SubtitleRenderer.draw(new Canvas(b), w, h, t, subs);
        lastKey = k;
        last = b;
        return b;
    }
}
