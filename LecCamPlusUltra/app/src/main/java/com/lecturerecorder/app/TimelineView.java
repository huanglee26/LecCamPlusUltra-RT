package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The whole video at a glance: pictures along the top, the sound as a waveform below, removed parts shaded red,
 * split points as lines, bookmarks as amber flags, and the playhead. Tap or drag to move.
 */
public class TimelineView extends View {

    public interface OnSeek { void onSeek(long ms, boolean done); }

    private long duration = 1, position = 0, pendingStart = -1;
    private List<long[]> cuts = new ArrayList<>(), fast = new ArrayList<>();   // fast: quiet parts sped up (v1.9)
    private List<Long> splits = new ArrayList<>();
    private List<Long> chapters = new ArrayList<>();
    private final Paint chap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private OnSeek listener;

    private final Paint fastPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint kept = new Paint(Paint.ANTI_ALIAS_FLAG), removed = new Paint(Paint.ANTI_ALIAS_FLAG),
            line = new Paint(Paint.ANTI_ALIAS_FLAG), head = new Paint(Paint.ANTI_ALIAS_FLAG), pending = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Rect src = new Rect();
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), wave = new Paint(Paint.ANTI_ALIAS_FLAG), shade = new Paint(), pic = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap[] strip;
    private final android.graphics.Path clip = new android.graphics.Path();
    private float[] peaks;
    private final float dp;

    public TimelineView(Context c, AttributeSet a) {
        super(c, a);
        dp = getResources().getDisplayMetrics().density;
        kept.setColor(c.getColor(R.color.kept));
        removed.setColor(c.getColor(R.color.removed));
        fastPaint.setColor(0x592F80ED);
        line.setColor(c.getColor(R.color.ink));
        line.setStrokeWidth(2 * dp);
        head.setColor(c.getColor(R.color.ink));
        head.setStrokeWidth(3 * dp);
        pending.setColor(c.getColor(R.color.removed));
        pending.setAlpha(110);
        chap.setColor(0xFFE8A317);
        chap.setStrokeWidth(2 * dp);
        bg.setColor(c.getColor(R.color.chip));
        wave.setColor(c.getColor(R.color.mute));
        shade.setColor(c.getColor(R.color.removed));
        shade.setAlpha(150);
        setContentDescription("Video timeline. Tap or drag to move through the video.");
    }

    /** Pictures along the video (null while they load). */
    public void setStrip(Bitmap[] pictures) { strip = pictures; invalidate(); }

    /** Loudness per slice, 0..1 (null while it loads or when there is no sound). */
    public void setPeaks(float[] p) { peaks = p; invalidate(); }

    /** Bookmarks/chapters, drawn as small amber flags. */
    public void setChapters(List<Long> times) { chapters = times == null ? new ArrayList<Long>() : times; invalidate(); }

    public void set(long durationMs, List<long[]> cutRanges, List<Long> splitPoints, long positionMs, long pendingStartMs) {
        duration = Math.max(1, durationMs);
        cuts = cutRanges;
        splits = splitPoints;
        position = positionMs;
        pendingStart = pendingStartMs;
        invalidate();
    }

    /** Quiet parts that are sped up, drawn in blue. */
    public void setFast(List<long[]> ranges) { fast = ranges == null ? new ArrayList<long[]>() : ranges; invalidate(); }

    public void setOnSeek(OnSeek l) { listener = l; }

    private float x(long ms) { return getPaddingLeft() + (getWidth() - getPaddingLeft() - getPaddingRight()) * (float) ms / duration; }

    @Override
    protected void onDraw(Canvas c) {
        float rad = 6 * dp, L = x(0), R = x(duration), H = getHeight();
        if (strip == null && peaks == null) {
            float top = 4 * dp, bottom = H - 4 * dp;
            r.set(L, top, R, bottom);
            c.drawRoundRect(r, rad, rad, kept);
            for (long[] f : fast) c.drawRect(x(f[0]), top, Math.max(x(f[1]), x(f[0]) + 2 * dp), bottom, fastPaint);
            for (long[] cut : cuts) {
                r.set(x(cut[0]), top, Math.max(x(cut[1]), x(cut[0]) + 2 * dp), bottom);
                c.drawRect(r, removed);
            }
            if (pendingStart >= 0) {
                long a = Math.min(pendingStart, position), b = Math.max(pendingStart, position);
                r.set(x(a), top, Math.max(x(b), x(a) + 2 * dp), bottom);
                c.drawRect(r, pending);
            }
        } else {
            float split = H * 0.6f;
            c.save();
            clip.reset();   // reused: no new objects while drawing
            r.set(L, 0, R, H);
            clip.addRoundRect(r, rad, rad, android.graphics.Path.Direction.CW);
            c.clipPath(clip);
            c.drawRect(r, bg);
            if (strip != null && strip.length > 0) {
                float w = (R - L) / strip.length;
                for (int i = 0; i < strip.length; i++) {
                    Bitmap b = strip[i];
                    if (b == null) continue;
                    r.set(L + i * w, 0, L + (i + 1) * w, split);
                    float want = r.width() / Math.max(1f, r.height());   // crop the picture to fill the cell
                    int bw = b.getWidth(), bh = b.getHeight();
                    if ((float) bw / bh > want) { int cw = Math.round(bh * want); src.set((bw - cw) / 2, 0, (bw + cw) / 2, bh); }
                    else { int ch = Math.round(bw / want); src.set(0, (bh - ch) / 2, bw, (bh + ch) / 2); }
                    c.drawBitmap(b, src, r, pic);
                }
            }
            if (peaks != null && peaks.length > 0) {
                float mid = (split + H) / 2f, amp = (H - split) / 2f - dp, step = (R - L) / peaks.length;
                wave.setStrokeWidth(Math.max(1f, step * 0.7f));
                for (int i = 0; i < peaks.length; i++) {
                    float x = L + (i + 0.5f) * step, h = Math.max(dp * 0.5f, peaks[i] * amp);
                    c.drawLine(x, mid - h, x, mid + h, wave);
                }
            }
            for (long[] f : fast) c.drawRect(x(f[0]), 0, Math.max(x(f[1]), x(f[0]) + 2 * dp), H, fastPaint);
            for (long[] cut : cuts) c.drawRect(x(cut[0]), 0, Math.max(x(cut[1]), x(cut[0]) + 2 * dp), H, shade);
            if (pendingStart >= 0) {
                long a = Math.min(pendingStart, position), b = Math.max(pendingStart, position);
                c.drawRect(x(a), 0, Math.max(x(b), x(a) + 2 * dp), H, pending);
            }
            c.restore();
        }
        for (Long s : splits) c.drawLine(x(s), 0, x(s), getHeight(), line);
        for (Long t : chapters) {
            float cx = x(t);
            c.drawLine(cx, 0, cx, getHeight() / 2f, chap);
            c.drawCircle(cx, 3 * dp, 3 * dp, chap);
        }
        float hx = x(position);
        c.drawLine(hx, 0, hx, getHeight(), head);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (listener == null) return false;
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        long ms = (long) (Math.max(0, Math.min(1, (e.getX() - getPaddingLeft()) / w)) * duration);
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) { listener.onSeek(ms, false); return true; }
        if (act == MotionEvent.ACTION_UP) { listener.onSeek(ms, true); performClick(); return true; }
        return true;
    }

    @Override
    public boolean performClick() { return super.performClick(); }
}
