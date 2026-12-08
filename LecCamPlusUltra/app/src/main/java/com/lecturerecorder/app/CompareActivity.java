package com.lecturerecorder.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Side-by-side comparison of an original video and its compressed version. */
public class CompareActivity extends Activity {

    private Uri uriA, uriB;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaMetadataRetriever ra, rb;

    private TextView title, summary, labelA, labelB, timeText;
    private ImageView imgA, imgB;
    private VideoView vidA, vidB;
    private SeekBar seek;
    private Button modeFrames, modePlay, action;

    private long durMs = 0, timeMs = 0;
    private int dwA, dhA, dwB, dhB, rotA, rotB;
    private volatile int seq = 0;

    // zoom: 1 = off. Crop of the full frame currently shown, in 0..1 units.
    private int zoom = 1;
    private float cropX = 0, cropY = 0, cropW = 1, cropH = 1, focusX = 0.5f, focusY = 0.5f;

    // playback
    private boolean playMode = false, playing = false, videosReady = false;
    private MediaPlayer mpA, mpB;
    private int prepared = 0;

    private final Runnable debouncedLoad = this::loadFrames;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_compare);
        uriA = getIntent().getParcelableExtra("a");
        uriB = getIntent().getParcelableExtra("b");
        String nameB = getIntent().getStringExtra("nameB");

        title = findViewById(R.id.cmpTitle);
        summary = findViewById(R.id.cmpSummary);
        labelA = findViewById(R.id.labelA);
        labelB = findViewById(R.id.labelB);
        timeText = findViewById(R.id.time);
        imgA = findViewById(R.id.imgA);
        imgB = findViewById(R.id.imgB);
        vidA = findViewById(R.id.vidA);
        vidB = findViewById(R.id.vidB);
        seek = findViewById(R.id.seek);
        modeFrames = findViewById(R.id.modeFrames);
        modePlay = findViewById(R.id.modePlay);
        action = findViewById(R.id.action);
        title.setText(nameB != null ? nameB : "Compare");

        if (uriA == null || uriB == null) { summary.setText("Nothing to compare."); return; }

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                timeMs = p;
                showTime();
                if (!playMode) { ui.removeCallbacks(debouncedLoad); ui.postDelayed(debouncedLoad, 150); }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                if (playMode) seekVideos(timeMs);
                else { ui.removeCallbacks(debouncedLoad); loadFrames(); }
            }
        });
        findViewById(R.id.back10).setOnClickListener(v -> jump(-10_000));
        findViewById(R.id.fwd10).setOnClickListener(v -> jump(10_000));
        action.setOnClickListener(v -> {
            if (playMode) togglePlay();
            else { zoom = zoom == 1 ? 2 : zoom == 2 ? 4 : 1; updateCrop(); loadFrames(); }
            updateButtons();
        });
        modeFrames.setOnClickListener(v -> setMode(false));
        modePlay.setOnClickListener(v -> setMode(true));
        View.OnTouchListener tap = (v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_UP && !playMode) { onPictureTap((ImageView) v, e.getX(), e.getY()); v.performClick(); }
            return true;
        };
        imgA.setOnTouchListener(tap);
        imgB.setOnTouchListener(tap);

        summary.setText("Loading…");
        exec.submit(this::openSources);
        updateButtons();
    }

    // ---------------- sources ----------------
    private void openSources() {
        try {
            ra = new MediaMetadataRetriever();
            ra.setDataSource(this, uriA);
            rb = new MediaMetadataRetriever();
            rb.setDataSource(this, uriB);
            int[] ma = dims(ra), mb = dims(rb);
            dwA = ma[0]; dhA = ma[1]; rotA = ma[2];
            dwB = mb[0]; dhB = mb[1]; rotB = mb[2];
            durMs = Math.max(1, parse(ra.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
            timeMs = Math.min(durMs / 10, 60_000);
            final long sa = Compressor.sizeOf(this, uriA), sb = Compressor.sizeOf(this, uriB);
            ui.post(() -> {
                long pct = sa > 0 ? Math.round((1 - (double) sb / sa) * 100) : 0;
                summary.setText(Compressor.mb(sa) + " → " + Compressor.mb(sb)
                        + (pct >= 0 ? "  (" + pct + "% smaller)" : "  (" + (-pct) + "% larger)"));
                labelA.setText("Original · " + dwA + "×" + dhA);
                labelB.setText("Compressed · " + dwB + "×" + dhB);
                seek.setMax((int) Math.min(Integer.MAX_VALUE, durMs));
                seek.setProgress((int) timeMs);
                showTime();
                loadFrames();
            });
        } catch (Exception e) {
            final String msg = e.getMessage();
            ui.post(() -> summary.setText("Couldn't open the videos: " + msg + ". The original may have moved, or access to it ended. Re-add it to compare."));
        }
    }

    private static int[] dims(MediaMetadataRetriever r) {
        int w = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
        int h = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
        int rot = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
        return rot % 180 != 0 ? new int[]{h, w, rot} : new int[]{w, h, rot};   // as displayed
    }

    // ---------------- still frames ----------------
    private void loadFrames() {
        if (ra == null || rb == null) return;
        final int s = ++seq;
        final long t = timeMs;
        final int z = zoom;
        final float cx = cropX, cy = cropY, cw = cropW, ch = cropH;
        exec.submit(() -> {
            if (s != seq) return;
            Bitmap fa = frame(ra, t, dwA, dhA, rotA, z, cx, cy, cw, ch);
            if (s != seq) return;
            Bitmap fb = frame(rb, t, dwB, dhB, rotB, z, cx, cy, cw, ch);
            ui.post(() -> {
                if (s != seq || playMode) return;
                imgA.setImageBitmap(fa);
                imgB.setImageBitmap(fb);
            });
        });
    }

    private static Bitmap frame(MediaMetadataRetriever r, long tMs, int dw, int dh, int rot, int zoom,
                                float cx, float cy, float cw, float ch) {
        try {
            Bitmap bmp;
            if (zoom == 1) {
                int box = Math.min(1280, Math.max(dw, dh));
                bmp = r.getScaledFrameAtTime(tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, box, box);
            } else {
                bmp = r.getFrameAtTime(tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
            }
            if (bmp == null) return null;
            // Make sure the picture is upright (some phones return frames unrotated).
            if (rot != 0 && (bmp.getWidth() > bmp.getHeight()) != (dw > dh)) {
                Matrix m = new Matrix();
                m.postRotate(rot);
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            }
            if (zoom > 1) {
                int W = bmp.getWidth(), H = bmp.getHeight();
                int x = Math.round(cx * W), y = Math.round(cy * H);
                int w = Math.max(1, Math.min(W - x, Math.round(cw * W)));
                int h = Math.max(1, Math.min(H - y, Math.round(ch * H)));
                bmp = Bitmap.createBitmap(bmp, x, y, w, h);
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    /** Tap on a picture: zoom in around that point (same spot on both sides). */
    private void onPictureTap(ImageView v, float x, float y) {
        if (v.getDrawable() == null) return;
        Matrix inv = new Matrix();
        if (!v.getImageMatrix().invert(inv)) return;
        float[] pt = {x, y};
        inv.mapPoints(pt);
        float u = clamp(pt[0] / v.getDrawable().getIntrinsicWidth()), w = clamp(pt[1] / v.getDrawable().getIntrinsicHeight());
        focusX = cropX + u * cropW;
        focusY = cropY + w * cropH;
        if (zoom == 1) zoom = 2;
        updateCrop();
        updateButtons();
        loadFrames();
    }

    private void updateCrop() {
        if (zoom == 1) { cropX = 0; cropY = 0; cropW = 1; cropH = 1; return; }
        cropW = 1f / zoom;
        cropH = 1f / zoom;
        cropX = Math.max(0, Math.min(1 - cropW, focusX - cropW / 2));
        cropY = Math.max(0, Math.min(1 - cropH, focusY - cropH / 2));
    }

    private static float clamp(float f) { return Math.max(0, Math.min(1, f)); }

    // ---------------- playback ----------------
    private void setMode(boolean play) {
        if (play == playMode) return;
        playMode = play;
        imgA.setVisibility(play ? View.GONE : View.VISIBLE);
        imgB.setVisibility(play ? View.GONE : View.VISIBLE);
        vidA.setVisibility(play ? View.VISIBLE : View.GONE);
        vidB.setVisibility(play ? View.VISIBLE : View.GONE);
        if (play) {
            if (!videosReady) prepareVideos(); else seekVideos(timeMs);
        } else {
            pausePlayback();
            loadFrames();
        }
        updateButtons();
    }

    private void prepareVideos() {
        prepared = 0;
        vidA.setOnPreparedListener(mp -> { mpA = mp; onOnePrepared(); });
        vidB.setOnPreparedListener(mp -> { mpB = mp; mp.setVolume(0f, 0f); onOnePrepared(); });   // sound from the original only
        vidA.setOnCompletionListener(mp -> { playing = false; updateButtons(); });
        vidA.setVideoURI(uriA);
        vidB.setVideoURI(uriB);
    }

    private void onOnePrepared() {
        if (++prepared < 2) return;
        videosReady = true;
        seekVideos(timeMs);
        syncLoop();
    }

    private void seekVideos(long ms) {
        if (!videosReady) return;
        try { mpA.seekTo(ms, MediaPlayer.SEEK_CLOSEST); mpB.seekTo(ms, MediaPlayer.SEEK_CLOSEST); } catch (Exception ignored) {}
    }

    private void togglePlay() {
        if (!videosReady) return;
        if (playing) pausePlayback();
        else { vidA.start(); vidB.start(); playing = true; }
    }

    private void pausePlayback() {
        if (!videosReady) return;
        try { vidA.pause(); vidB.pause(); } catch (Exception ignored) {}
        playing = false;
        try { timeMs = vidA.getCurrentPosition(); } catch (Exception ignored) {}
        seek.setProgress((int) timeMs);
        showTime();
    }

    private void syncLoop() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing()) return;
                if (playMode && playing && videosReady) {
                    try {
                        int pa = vidA.getCurrentPosition(), pb = vidB.getCurrentPosition();
                        timeMs = pa;
                        seek.setProgress(pa);
                        showTime();
                        if (Math.abs(pa - pb) > 300) mpB.seekTo(pa, MediaPlayer.SEEK_CLOSEST);
                    } catch (Exception ignored) {}
                }
                ui.postDelayed(this, 250);
            }
        }, 250);
    }

    // ---------------- common ----------------
    private void jump(long deltaMs) {
        if (playMode && videosReady) { try { timeMs = vidA.getCurrentPosition(); } catch (Exception ignored) {} }
        timeMs = Math.max(0, Math.min(durMs, timeMs + deltaMs));
        seek.setProgress((int) timeMs);
        showTime();
        if (playMode) seekVideos(timeMs); else loadFrames();
    }

    private void showTime() {
        long s = timeMs / 1000;
        timeText.setText(String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
    }

    private void updateButtons() {
        modeFrames.setBackgroundResource(playMode ? R.drawable.btn : R.drawable.btn_red);
        modeFrames.setTextColor(playMode ? getColor(R.color.ink) : 0xFFFFFFFF);
        modePlay.setBackgroundResource(playMode ? R.drawable.btn_red : R.drawable.btn);
        modePlay.setTextColor(playMode ? 0xFFFFFFFF : getColor(R.color.ink));
        action.setText(playMode ? (playing ? "❚❚ Pause" : "▶ Play") : (zoom == 1 ? "Zoom: off" : "Zoom: " + zoom + "×"));
    }

    private static int parse(String s) {
        try { return s == null ? 0 : (int) Long.parseLong(s.trim()); } catch (Exception e) { return 0; }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (playing) { pausePlayback(); updateButtons(); }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        seq++;
        try { vidA.stopPlayback(); vidB.stopPlayback(); } catch (Exception ignored) {}
        exec.submit(() -> {
            try { if (ra != null) ra.release(); } catch (Exception ignored) {}
            try { if (rb != null) rb.release(); } catch (Exception ignored) {}
        });
        exec.shutdown();
        super.onDestroy();
    }
}
