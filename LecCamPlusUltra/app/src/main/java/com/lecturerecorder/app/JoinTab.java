package com.lecturerecorder.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** "Stitch videos" in the Merge tab: several videos one after another in one file, portrait and landscape fitted into one shape. */
public class JoinTab {
    static final class Video { Uri uri; String name; long durMs, bytes; int w, h; boolean ready; }

    static final String[] SHAPES = {"The shape used most", "Like the first video", "Landscape (wide)", "Portrait (tall)"};
    private static final String[] QUALITY_LABELS = {"Smaller file", "Balanced", "High quality"};
    private static final String[] QUALITY = {"small", "balanced", "high"};

    private final MainActivity act;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Video> videos = new ArrayList<>();
    private final LinearLayout list;
    private final View opts;
    private final Spinner shape, quality;
    private final TextView msg;
    private final Button clear, queue;

    public JoinTab(MainActivity a, View.OnClickListener pick) {
        act = a;
        prefs = a.getSharedPreferences("settings", Context.MODE_PRIVATE);
        list = a.findViewById(R.id.joinList);
        opts = a.findViewById(R.id.joinOpts);
        shape = a.findViewById(R.id.spJoinShape);
        quality = a.findViewById(R.id.spJoinQuality);
        msg = a.findViewById(R.id.joinMsg);
        clear = a.findViewById(R.id.btnJoinClear);
        queue = a.findViewById(R.id.btnJoinQueue);
        spinner(shape, SHAPES, "joinShape");
        spinner(quality, QUALITY_LABELS, "joinQ");
        a.findViewById(R.id.btnJoinAdd).setOnClickListener(pick);
        clear.setOnClickListener(v -> reset());
        queue.setOnClickListener(v -> enqueue());
        render();
    }

    private void spinner(Spinner s, String[] labels, String key) {
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        s.setSelection(Math.max(0, Math.min(labels.length - 1, prefs.getInt(key, "joinQ".equals(key) ? 2 : 0))));   // joining: high quality unless changed
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { prefs.edit().putInt(key, pos).apply(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    /** Videos from the file picker or the Library, added at the end. */
    public void add(List<Uri> uris) {
        final Context app = act.getApplicationContext();
        for (Uri u : uris) {
            final Video v = new Video();
            v.uri = u;
            v.name = Compressor.displayName(app, u);
            if (v.name == null) v.name = "Video";
            videos.add(v);
            new Thread(() -> {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(app, u);
                    v.durMs = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                    v.w = (int) parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                    v.h = (int) parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                    String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                    if ("90".equals(rot) || "270".equals(rot)) { int t = v.w; v.w = v.h; v.h = t; }
                } catch (Exception ignored) {
                } finally { try { r.release(); } catch (Exception ignored) {} }
                try (android.os.ParcelFileDescriptor fd = app.getContentResolver().openFileDescriptor(u, "r")) { if (fd != null) v.bytes = fd.getStatSize(); } catch (Exception ignored) {}
                v.ready = true;
                ui.post(this::render);
            }, "join-probe").start();
        }
        msg.setText("");
        render();
    }

    private static long parse(String s) { try { return Long.parseLong(s); } catch (Exception e) { return 0; } }

    private void render() {
        list.removeAllViews();
        float dp = act.getResources().getDisplayMetrics().density;
        for (int i = 0; i < videos.size(); i++) {
            final int idx = i;
            Video v = videos.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, (int) (6 * dp), 0, (int) (6 * dp));
            android.widget.ImageView th = new android.widget.ImageView(act);
            th.setBackgroundResource(R.drawable.thumb_bg);
            th.setClipToOutline(true);
            th.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            Thumbs.load(act, v.uri, "video/*", th, 0);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams((int) (64 * dp), (int) (40 * dp));
            tlp.setMarginEnd((int) (10 * dp));
            row.addView(th, tlp);
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(act);
            t.setText((i + 1) + ".  " + v.name);
            t.setTextColor(act.getColor(R.color.ink));
            t.setTextSize(15);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            TextView m = new TextView(act);
            m.setTextSize(13);
            m.setTextColor(act.getColor(R.color.mute));
            m.setText(!v.ready ? "Reading…" : v.durMs <= 0 ? "This file can't be read as a video."
                    : RecordingSession.fmt(v.durMs) + " · " + (v.w >= v.h ? "landscape" : "portrait") + " " + v.w + "×" + v.h);
            col.addView(t);
            col.addView(m);
            LinearLayout icons = new LinearLayout(act);   // under the name, so the name keeps the full width
            icons.addView(icon(R.drawable.ic_up, "Move " + v.name + " up", dp, i > 0, x -> move(idx, -1)));
            icons.addView(icon(R.drawable.ic_down, "Move " + v.name + " down", dp, i < videos.size() - 1, x -> move(idx, 1)));
            icons.addView(icon(R.drawable.ic_close, "Remove " + v.name, dp, true, x -> { videos.remove(idx); render(); }));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = (int) (4 * dp);
            col.addView(icons, ilp);
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            list.addView(row);
        }
        if (videos.isEmpty()) {
            TextView e = new TextView(act);
            e.setText("No videos yet. Add two or more.");
            e.setTextColor(act.getColor(R.color.mute));
            list.addView(e);
        }
        clear.setEnabled(!videos.isEmpty());
        opts.setVisibility(videos.size() >= 2 ? View.VISIBLE : View.GONE);
        boolean ready = videos.size() >= 2;
        for (Video v : videos) if (!v.ready || v.durMs <= 0) ready = false;
        queue.setEnabled(ready);
        long total = 0;
        for (Video v : videos) total += v.durMs;
        queue.setText(videos.size() >= 2 ? "Stitch " + videos.size() + " videos (" + RecordingSession.fmt(total) + ") and add to queue" : "Stitch and add to queue");
    }

    private View icon(int res, String label, float dp, boolean enabled, View.OnClickListener l) {
        ImageButton b = new ImageButton(act);
        b.setImageResource(res);
        b.setImageTintList(android.content.res.ColorStateList.valueOf(act.getColor(R.color.ink)));
        b.setBackgroundResource(R.drawable.btn);
        b.setContentDescription(label);
        b.setTooltipText(label);
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.35f);
        b.setOnClickListener(l);
        int pad = (int) (9 * dp);
        b.setPadding(pad, pad, pad, pad);
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (40 * dp), (int) (40 * dp));
        lp.setMarginEnd((int) (6 * dp));
        b.setLayoutParams(lp);
        return b;
    }

    private void move(int i, int d) {
        int j = i + d;
        if (j < 0 || j >= videos.size()) return;
        Video t = videos.get(i);
        videos.set(i, videos.get(j));
        videos.set(j, t);
        render();
    }

    /** Start over: no videos chosen. */
    public void reset() { videos.clear(); msg.setText(""); render(); }

    private void enqueue() {
        List<Uri> uris = new ArrayList<>();
        List<Long> durs = new ArrayList<>();
        List<int[]> sizes = new ArrayList<>();
        long bytes = 0;
        for (Video v : videos) { uris.add(v.uri); durs.add(v.durMs); sizes.add(new int[]{v.w, v.h}); bytes += v.bytes; }
        String name = Compressor.baseName(videos.get(0).name) + " (stitched).mp4";
        CompressService.Job j = CompressService.joinJob(uris, durs, sizes, shape.getSelectedItemPosition(), name, QUALITY[quality.getSelectedItemPosition()]);
        j.inBytes = bytes;
        List<CompressService.Job> one = new ArrayList<>();
        one.add(j);
        CompressService.enqueueJobs(act, one);
        int n = videos.size();
        reset();   // ready for the next one
        msg.setText(n + " videos added to the queue as one: " + name + ". Cleared for the next one.");
    }
}
