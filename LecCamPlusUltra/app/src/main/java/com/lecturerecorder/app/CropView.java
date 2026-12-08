package com.lecturerecorder.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Shows a video frame; drag across it to choose the part to keep. The choice is in fractions of the picture. */
public class CropView extends View {
    private final Bitmap frame;
    private final RectF shown = new RectF();
    private RectF sel;               // fractions 0..1, or null for the whole picture
    private float x0, y0;
    private final Paint dim = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG), img = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Runnable onChange;

    public CropView(Context c, Bitmap frame, RectF start) {
        super(c);
        this.frame = frame;
        this.sel = start == null ? null : new RectF(start);
        dim.setColor(0x99000000);
        line.setColor(0xFF5AA9FF);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(3 * c.getResources().getDisplayMetrics().density);
    }

    public void setOnChange(Runnable r) { onChange = r; }

    /** The chosen part as fractions (x, y, right, bottom), or null if nothing usable was chosen. */
    public RectF selection() { return sel != null && sel.width() >= 0.05f && sel.height() >= 0.05f ? new RectF(sel) : null; }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = (int) (w * (float) frame.getHeight() / frame.getWidth());
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.6f);
        if (h > maxH) h = maxH;
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas c) {
        float s = Math.min(getWidth() / (float) frame.getWidth(), getHeight() / (float) frame.getHeight());
        float fw = frame.getWidth() * s, fh = frame.getHeight() * s, l = (getWidth() - fw) / 2f, t = (getHeight() - fh) / 2f;
        shown.set(l, t, l + fw, t + fh);
        c.drawBitmap(frame, null, shown, img);
        if (sel == null) return;
        float a = l + sel.left * fw, b = t + sel.top * fh, r = l + sel.right * fw, d = t + sel.bottom * fh;
        c.drawRect(l, t, l + fw, b, dim);
        c.drawRect(l, d, l + fw, t + fh, dim);
        c.drawRect(l, b, a, d, dim);
        c.drawRect(r, b, l + fw, d, dim);
        c.drawRect(a, b, r, d, line);
    }

    private float fx(float x) { return Math.max(0, Math.min(1, (x - shown.left) / Math.max(1, shown.width()))); }
    private float fy(float y) { return Math.max(0, Math.min(1, (y - shown.top) / Math.max(1, shown.height()))); }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = fx(e.getX()), y = fy(e.getY());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                x0 = x; y0 = y; sel = null; invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                sel = new RectF(Math.min(x0, x), Math.min(y0, y), Math.max(x0, x), Math.max(y0, y));
                invalidate();
                if (onChange != null) onChange.run();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
