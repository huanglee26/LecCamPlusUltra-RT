package com.lecturerecorder.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.app.AlertDialog;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** "Cut" tab: remove downtime, split recordings into parts, join clips. */
public class CutTab {

    static class Clip {
        Uri uri;
        String name;
        long durMs, size;
        final List<long[]> cuts = new ArrayList<>();   // removed ranges, sorted, non-overlapping
        final List<long[]> fast = new ArrayList<>();   // quiet parts sped up: {start, end, speed}, sorted (v1.9)
        boolean highlights;   // cuts made by "Keep only the bookmarked moments": the result is named "(highlights)"
        final List<Long> splits = new ArrayList<>();   // sorted
        List<Mp4Chapters.Chapter> chapters = new ArrayList<>();   // bookmarks/notes stored in the file
        android.graphics.Bitmap[] strip;   // pictures along the timeline
        float[] peaks;                     // waveform
        boolean stripLoading;
    }

    private final Activity act;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private static final ExecutorService STRIPS = Executors.newSingleThreadExecutor();   // timeline pictures and waveforms
    private final List<Clip> clips = new ArrayList<>();
    private int selected = -1;
    private long pos = 0, pending = -1;
    private int frameSeq = 0;
    private MediaMetadataRetriever mmr;
    private AtomicBoolean silenceCancel;

    private final View editor, output;
    private final LinearLayout clipsList, marksList;
    private final TextView empty, editTitle, timeText, pendingText, silenceMsg, marksEmpty, summary, msg;
    private final ImageView preview;
    private final TimelineView timeline;
    private final SeekBar seek;
    private final Button btnClear, btnFrom, btnTo, btnSplit, btnFind, btnQueue;
    private final Spinner spSilence, spLevel, spSilenceDo, spMode, spQuality, spRes, spTitleStyle;
    private final EditText etTitle, etTitle2;
    private final Button btnCrop, btnCropClear;
    private final TextView cropText;
    private RectF crop;   // fractions of the picture, or null for the whole picture
    private final List<RectF> blur = new ArrayList<>();   // areas to blur, fractions of the picture (v1.9)
    private final TextView blurText;
    private final Button btnBlurClear;

    private static final long[] SILENCE_MS = {30_000, 10_000, 120_000};
    private static final double[] LEVEL_DB = {-45, -35};

    public CutTab(Activity a, SharedPreferences prefs) {
        act = a;
        this.prefs = prefs;
        editor = a.findViewById(R.id.cutEditor);
        output = a.findViewById(R.id.cutOutput);
        clipsList = a.findViewById(R.id.clipsList);
        marksList = a.findViewById(R.id.marksList);
        empty = a.findViewById(R.id.cutEmpty);
        editTitle = a.findViewById(R.id.cutEditTitle);
        timeText = a.findViewById(R.id.cutTime);
        pendingText = a.findViewById(R.id.cutPending);
        silenceMsg = a.findViewById(R.id.silenceMsg);
        marksEmpty = a.findViewById(R.id.marksEmpty);
        summary = a.findViewById(R.id.cutSummary);
        msg = a.findViewById(R.id.cutMsg);
        preview = a.findViewById(R.id.cutPreview);
        timeline = a.findViewById(R.id.timeline);
        seek = a.findViewById(R.id.cutSeek);
        btnClear = a.findViewById(R.id.btnCutClear);
        btnFrom = a.findViewById(R.id.btnCutFrom);
        btnTo = a.findViewById(R.id.btnCutTo);
        btnSplit = a.findViewById(R.id.btnSplit);
        btnFind = a.findViewById(R.id.btnFindSilence);
        btnQueue = a.findViewById(R.id.btnCutQueue);
        spSilence = a.findViewById(R.id.spSilence);
        spLevel = a.findViewById(R.id.spSilenceLevel);
        spSilenceDo = a.findViewById(R.id.spSilenceDo);
        spMode = a.findViewById(R.id.spCutMode);
        spQuality = a.findViewById(R.id.spCutQuality);
        spRes = a.findViewById(R.id.spCutRes);

        spinner(spSilence, "cutSil", 0, new String[]{"Quiet for 30 seconds or more", "Quiet for 10 seconds or more", "Quiet for 2 minutes or more"});
        spinner(spLevel, "cutLvl", 0, new String[]{"Quiet room", "Some background noise"});
        spinner(spSilenceDo, "cutSilDo", 0, new String[]{"Then cut them out", "Then speed them up, 2×", "Then speed them up, 4×"});
        spinner(spMode, "cutMode", 0, new String[]{"One video, all stitched together", "Separate videos at each split"});
        spinner(spQuality, "cutQ", 1, new String[]{"Smaller file", "Balanced", "High quality"});
        spinner(spRes, "cutRes", 0, new String[]{"Keep original", "1080p", "720p", "480p"});
        etTitle = a.findViewById(R.id.etCutTitle);
        etTitle2 = a.findViewById(R.id.etCutTitle2);
        spTitleStyle = a.findViewById(R.id.spCutTitleStyle);
        btnCrop = a.findViewById(R.id.btnCutCrop);
        btnCropClear = a.findViewById(R.id.btnCutCropClear);
        cropText = a.findViewById(R.id.cutCropText);
        spinner(spTitleStyle, "cutTitleStyle", 0, new String[]{"Title full screen for the first 4 s", "Title full screen for the first 6 s", "Title over the video for the first 5 s"});
        btnCrop.setOnClickListener(v -> chooseCrop());
        btnCropClear.setOnClickListener(v -> { crop = null; showCrop(); });
        blurText = a.findViewById(R.id.cutBlurText);
        btnBlurClear = a.findViewById(R.id.btnCutBlurClear);
        a.findViewById(R.id.btnCutBlur).setOnClickListener(v -> chooseBlur());
        btnBlurClear.setOnClickListener(v -> { blur.clear(); showBlur(); });

        btnClear.setOnClickListener(v -> reset());
        btnFrom.setOnClickListener(v -> { pending = pos; updateEditor(); });
        btnTo.setOnClickListener(v -> {
            Clip c = clip();
            if (c == null || pending < 0) return;
            addCut(c, Math.min(pending, pos), Math.max(pending, pos));
            pending = -1;
            updateEditor();
            renderMarks();
            render();
        });
        btnSplit.setOnClickListener(v -> {
            Clip c = clip();
            if (c == null || pos <= 500 || pos >= c.durMs - 500) return;
            if (!c.splits.contains(pos)) { c.splits.add(pos); c.splits.sort(Long::compare); }
            updateEditor();
            renderMarks();
            render();
        });
        a.findViewById(R.id.cutBack).setOnClickListener(v -> seekTo(pos - 5000, true));
        a.findViewById(R.id.cutFwd).setOnClickListener(v -> seekTo(pos + 5000, true));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) { if (fromUser) seekTo(p, false); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { seekTo(s.getProgress(), true); }
        });
        timeline.setOnSeek((ms, done) -> seekTo(ms, done));
        btnFind.setOnClickListener(v -> findSilences());
        spinner(a.findViewById(R.id.spHlBefore), "hlBefore", 1, new String[]{"Keep 10 seconds before each bookmark", "Keep 30 seconds before each bookmark", "Keep 1 minute before each bookmark", "Keep 2 minutes before each bookmark"});
        spinner(a.findViewById(R.id.spHlAfter), "hlAfter", 0, new String[]{"and 30 seconds after it", "and 1 minute after it", "and 2 minutes after it", "and 5 minutes after it"});
        a.findViewById(R.id.btnHighlights).setOnClickListener(v -> highlights());
        btnQueue.setOnClickListener(v -> queue());
        render();
    }

    private void spinner(Spinner s, String key, int def, String[] labels) {
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        s.setSelection(Math.min(prefs.getInt(key, def), labels.length - 1));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { prefs.edit().putInt(key, i).apply(); updateSummary(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private Clip clip() { return selected >= 0 && selected < clips.size() ? clips.get(selected) : null; }

    // ---------------- adding videos ----------------
    public void addUris(List<Uri> uris) {
        hideAddMsg();
        msg.setText("Reading " + uris.size() + (uris.size() == 1 ? " video…" : " videos…"));
        new Thread(() -> {
            List<Clip> added = new ArrayList<>();
            for (Uri u : uris) {
                Clip c = new Clip();
                c.uri = u;
                c.name = Compressor.displayName(act, u);
                c.size = Compressor.sizeOf(act, u);
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(act, u);
                    String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    c.durMs = d == null ? 0 : Long.parseLong(d);
                } catch (Exception ignored) {
                } finally {
                    try { r.release(); } catch (Exception ignored) {}
                }
                c.chapters = Compressor.chaptersOf(act, u);
                if (c.durMs > 0) added.add(c);
            }
            ui.post(() -> {
                clips.addAll(added);
                msg.setText(added.size() < uris.size() ? (uris.size() - added.size()) + " file(s) couldn't be read and were skipped." : "");
                if (selected < 0 && !clips.isEmpty()) select(clips.size() - added.size());
                render();
            });
        }, "cut-add").start();
    }

    // ---------------- list of clips ----------------
    private void render() {
        empty.setVisibility(clips.isEmpty() ? View.VISIBLE : View.GONE);
        output.setVisibility(clips.isEmpty() ? View.GONE : View.VISIBLE);
        btnClear.setEnabled(!clips.isEmpty());
        MainActivity.primary(act.findViewById(R.id.btnCutAdd), clips.isEmpty());   // later, "Add to queue" is the main action
        clipsList.removeAllViews();
        float dp = act.getResources().getDisplayMetrics().density;
        for (int i = 0; i < clips.size(); i++) {
            final int idx = i;
            Clip c = clips.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int pad = (int) (8 * dp);
            row.setPadding(pad, pad, pad, pad);
            if (i == selected) row.setBackgroundResource(R.drawable.row_selected);
            row.setOnClickListener(v -> { select(idx); render(); });

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(act);
            name.setText((i + 1) + ".  " + c.name);
            name.setTextColor(act.getColor(R.color.ink));
            name.setTextSize(15);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            TextView info = new TextView(act);
            info.setTextColor(act.getColor(R.color.mute));
            info.setTextSize(13);
            long kept = keptMs(c);
            info.setText(fmt(c.durMs) + (kept < c.durMs ? " → keeps " + fmt(kept) : "")
                    + (c.splits.isEmpty() ? "" : " · " + c.splits.size() + " split" + (c.splits.size() > 1 ? "s" : ""))
                    + (i == selected ? " · editing" : " · tap to edit"));
            col.addView(name);
            col.addView(info);
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (clips.size() > 1) {
                row.addView(small("▲", v -> move(idx, -1), i > 0));
                row.addView(small("▼", v -> move(idx, 1), i < clips.size() - 1));
            }
            row.addView(small("✕", v -> remove(idx), true));
            clipsList.addView(row);
        }
        updateSummary();
    }

    private Button small(String text, View.OnClickListener l, boolean enabled) {
        float dp = act.getResources().getDisplayMetrics().density;
        Button b = new Button(act);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(act.getColor(R.color.ink));
        b.setBackgroundResource(R.drawable.btn);
        b.setEnabled(enabled);
        b.setOnClickListener(l);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (44 * dp), (int) (40 * dp));
        lp.setMarginStart((int) (6 * dp));
        b.setLayoutParams(lp);
        return b;
    }

    private void move(int i, int d) {
        int j = i + d;
        if (j < 0 || j >= clips.size()) return;
        Clip c = clips.remove(i);
        clips.add(j, c);
        if (selected == i) selected = j; else if (selected == j) selected = i;
        render();
    }

    private void remove(int i) {
        if (i == selected) cancelSilence();
        clips.remove(i);
        if (selected == i) select(clips.isEmpty() ? -1 : Math.min(i, clips.size() - 1));
        else if (selected > i) selected--;
        render();
    }

    // ---------------- editor ----------------
    private void select(int i) {
        if (i != selected) cancelSilence();
        selected = i;
        pos = 0;
        pending = -1;
        silenceMsg.setText("");
        Clip c = clip();
        editor.setVisibility(c == null ? View.GONE : View.VISIBLE);
        if (c == null) return;
        editTitle.setText("Editing: " + c.name);
        seek.setMax((int) Math.min(Integer.MAX_VALUE, c.durMs));
        final Uri u = c.uri;
        preview.setImageBitmap(null);
        exec.submit(() -> {
            try { if (mmr != null) mmr.release(); } catch (Exception ignored) {}
            mmr = new MediaMetadataRetriever();
            try { mmr.setDataSource(act, u); } catch (Exception e) { mmr = null; }
        });
        timeline.setStrip(c.strip);
        timeline.setPeaks(c.peaks);
        if (c.strip == null && !c.stripLoading) {
            c.stripLoading = true;
            final Clip cc = c;
            final android.content.Context app = act.getApplicationContext();
            STRIPS.execute(() -> {   // one video at a time, so several long videos don't all decode at once
                cc.strip = Thumbs.strip(app, cc.uri, cc.durMs, 10);
                ui.post(() -> { if (clip() == cc) timeline.setStrip(cc.strip); });
                cc.peaks = SilenceDetector.peaks(app, cc.uri, cc.durMs, 240, null);
                ui.post(() -> { if (clip() == cc) timeline.setPeaks(cc.peaks); });
            });
        }
        updateEditor();
        renderMarks();
        loadFrame(true);
    }

    private void seekTo(long ms, boolean exact) {
        Clip c = clip();
        if (c == null) return;
        pos = Math.max(0, Math.min(c.durMs, ms));
        updateEditor();
        loadFrame(exact);
    }

    private void updateEditor() {
        Clip c = clip();
        if (c == null) return;
        seek.setProgress((int) pos);
        timeText.setText(fmt(pos) + " / " + fmt(c.durMs));
        timeline.set(c.durMs, c.cuts, c.splits, pos, pending);
        timeline.setFast(c.fast);
        List<Long> ct = new ArrayList<>();
        for (Mp4Chapters.Chapter ch : c.chapters) if (ch.ms <= c.durMs) ct.add(ch.ms);
        timeline.setChapters(ct);
        btnTo.setEnabled(pending >= 0);
        btnFrom.setText(pending >= 0 ? "Restart cut" : "Cut from here");
        pendingText.setText(pending >= 0
                ? "Cutting from " + fmt(pending) + ". Move to where the part to remove ends, then tap “…to here”."
                : "To remove a part: go to where it starts, tap “Cut from here”, go to where it ends, tap “…to here”.");
    }

    private void loadFrame(boolean exact) {
        final int s = ++frameSeq;
        final long t = pos;
        exec.submit(() -> {
            if (s != frameSeq || mmr == null) return;
            Bitmap b = null;
            try {
                b = mmr.getScaledFrameAtTime(t * 1000, exact ? MediaMetadataRetriever.OPTION_CLOSEST : MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640);
            } catch (Exception ignored) {}
            final Bitmap fb = b;
            ui.post(() -> { if (s == frameSeq && fb != null) preview.setImageBitmap(fb); });
        });
    }

    private void renderMarks() {
        Clip c = clip();
        marksList.removeAllViews();
        if (c == null) return;
        marksEmpty.setVisibility(c.cuts.isEmpty() && c.fast.isEmpty() && c.splits.isEmpty() && c.chapters.isEmpty() ? View.VISIBLE : View.GONE);
        List<Object[]> items = new ArrayList<>();
        for (long[] cut : c.cuts) items.add(new Object[]{cut[0], cut});
        for (long[] f : c.fast) items.add(new Object[]{f[0], f});
        for (Long sp : c.splits) items.add(new Object[]{sp, sp});
        for (Mp4Chapters.Chapter ch : c.chapters) if (ch.ms <= c.durMs) items.add(new Object[]{ch.ms, ch});
        items.sort((x, y) -> Long.compare((Long) x[0], (Long) y[0]));
        float dp = act.getResources().getDisplayMetrics().density;
        for (Object[] it : items) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, (int) (4 * dp), 0, (int) (4 * dp));
            TextView t = new TextView(act);
            t.setTextSize(14);
            t.setTextColor(act.getColor(R.color.ink));
            final Object mark = it[1];
            if (mark instanceof Mp4Chapters.Chapter) {
                final Mp4Chapters.Chapter ch = (Mp4Chapters.Chapter) mark;
                t.setText("★  " + fmt(ch.ms) + "  " + ch.title.replaceFirst("^★\\s*", ""));
                t.setOnClickListener(v -> seekTo(ch.ms, true));
                row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(small("Split here", v -> {
                    if (ch.ms > 500 && ch.ms < c.durMs - 500 && !c.splits.contains(ch.ms)) { c.splits.add(ch.ms); c.splits.sort(Long::compare); }
                    seekTo(ch.ms, true);
                    updateEditor();
                    renderMarks();
                    render();
                }, true));
                marksList.addView(row);
                continue;
            }
            if (mark instanceof long[]) {
                long[] cut = (long[]) mark;
                t.setText(cut.length > 2 ? "⏩  " + cut[2] + "× faster " + fmt(cut[0]) + " – " + fmt(cut[1]) + "  (" + fmt(cut[1] - cut[0]) + ")"
                        : "✂  Remove " + fmt(cut[0]) + " – " + fmt(cut[1]) + "  (" + fmt(cut[1] - cut[0]) + ")");
            } else {
                t.setText("┃  Split at " + fmt((Long) mark));
            }
            t.setOnClickListener(v -> seekTo(mark instanceof long[] ? ((long[]) mark)[0] : (Long) mark, true));
            row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(small("✕", v -> {
                if (mark instanceof long[]) { if (((long[]) mark).length > 2) c.fast.remove(mark); else c.cuts.remove(mark); } else c.splits.remove(mark);
                updateEditor();
                renderMarks();
                render();
            }, true));
            marksList.addView(row);
        }
    }

    private static void addCut(Clip c, long s, long e) {
        if (e - s < 200) return;
        List<long[]> all = new ArrayList<>(c.cuts);
        all.add(new long[]{Math.max(0, s), Math.min(c.durMs, e)});
        all.sort((x, y) -> Long.compare(x[0], y[0]));
        List<long[]> merged = new ArrayList<>();
        for (long[] r : all) {
            if (!merged.isEmpty() && r[0] <= merged.get(merged.size() - 1)[1]) {
                long[] last = merged.get(merged.size() - 1);
                last[1] = Math.max(last[1], r[1]);
            } else merged.add(new long[]{r[0], r[1]});
        }
        c.cuts.clear();
        c.cuts.addAll(merged);
    }

    // ---------------- bookmark highlights ----------------
    private static final long[] HL_BEFORE = {10_000, 30_000, 60_000, 120_000}, HL_AFTER = {30_000, 60_000, 120_000, 300_000};

    /** Everything except the time around each bookmark (chapter) becomes a cut. */
    private void highlights() {
        Clip c = clip();
        if (c == null) return;
        TextView m = act.findViewById(R.id.highlightMsg);
        long before = HL_BEFORE[Math.max(0, ((Spinner) act.findViewById(R.id.spHlBefore)).getSelectedItemPosition())];
        long after = HL_AFTER[Math.max(0, ((Spinner) act.findViewById(R.id.spHlAfter)).getSelectedItemPosition())];
        List<Long> times = new ArrayList<>();
        for (Mp4Chapters.Chapter ch : c.chapters) if (ch.ms >= 0 && ch.ms <= c.durMs) times.add(ch.ms);
        if (times.isEmpty()) { m.setText("This video has no bookmarks. Bookmarks are added with ★ (or a note) while recording."); return; }
        times.sort(Long::compare);
        List<long[]> keep = new ArrayList<>();
        for (long t : times) {
            long s = Math.max(0, t - before), e = Math.min(c.durMs, t + after);
            if (!keep.isEmpty() && s <= keep.get(keep.size() - 1)[1]) keep.get(keep.size() - 1)[1] = Math.max(keep.get(keep.size() - 1)[1], e);
            else keep.add(new long[]{s, e});
        }
        c.cuts.clear();
        long cur = 0, kept = 0;
        for (long[] k : keep) {
            if (k[0] - cur >= 200) c.cuts.add(new long[]{cur, k[0]});
            cur = k[1];
            kept += k[1] - k[0];
        }
        if (c.durMs - cur >= 200) c.cuts.add(new long[]{cur, c.durMs});
        c.highlights = true;
        updateEditor();
        renderMarks();
        render();
        m.setText("Keeps " + keep.size() + " moment" + (keep.size() > 1 ? "s" : "") + ", " + fmt(kept) + " in total. Everything else is marked as cut "
                + "(earlier cuts were replaced). Tap Add to queue to save the highlights.");
    }

    // ---------------- silence detection ----------------
    private void findSilences() {
        final Clip c = clip();
        if (c == null) return;
        if (silenceCancel != null) { cancelSilence(); silenceMsg.setText("Stopped."); return; }
        final long minMs = SILENCE_MS[spSilence.getSelectedItemPosition()];
        final double db = LEVEL_DB[spLevel.getSelectedItemPosition()];
        final long speed = new long[]{0, 2, 4}[spSilenceDo.getSelectedItemPosition()];   // 0: cut them out
        final AtomicBoolean cancel = new AtomicBoolean(false);
        silenceCancel = cancel;
        btnFind.setText("Stop searching");
        silenceMsg.setText("Listening through the video… 0%");
        new Thread(() -> {
            String result;
            List<long[]> found = null;
            try {
                found = SilenceDetector.detect(act, c.uri, minMs, db, 1000, p -> ui.post(() -> {
                    if (silenceCancel == cancel) silenceMsg.setText("Listening through the video… " + p + "%");
                }), cancel);
                long total = 0;
                for (long[] r : found) total += r[1] - r[0];
                result = found.isEmpty()
                        ? "No silences that long were found. Try a shorter length or “Some background noise”."
                        : "Found " + found.size() + " quiet part" + (found.size() > 1 ? "s" : "") + " (" + fmt(total) + " in total). "
                        + (speed > 0 ? "They're marked in blue and will play " + speed + "× faster (same voice pitch); tap ✕ on any you want at normal speed."
                                     : "They're marked in red as cuts; check them below and tap ✕ on any you want to keep.");
            } catch (Exception e) {
                result = "cancelled".equals(e.getMessage()) ? null : "Couldn't scan the sound: " + e.getMessage();
            }
            final String fr = result;
            final List<long[]> ff = found;
            ui.post(() -> {
                if (silenceCancel != cancel) return;
                silenceCancel = null;
                btnFind.setText("Find silences");
                if (fr != null) silenceMsg.setText(fr);
                if (ff != null) {
                    for (long[] r : ff) { if (speed > 0) addFast(c, r[0], r[1], speed); else addCut(c, r[0], r[1]); }
                    if (clip() == c) { updateEditor(); renderMarks(); }
                    render();
                }
            });
        }, "silence").start();
    }

    private void cancelSilence() {
        if (silenceCancel != null) silenceCancel.set(true);
        silenceCancel = null;
        if (btnFind != null) btnFind.setText("Find silences");
    }

    // ---------------- output ----------------
    private static List<long[]> keepRanges(Clip c, long from, long to) {
        List<long[]> keep = new ArrayList<>();
        long cur = from;
        for (long[] cut : c.cuts) {
            if (cut[1] <= from || cut[0] >= to) continue;
            if (cut[0] > cur) keep.add(new long[]{cur, Math.min(cut[0], to)});
            cur = Math.max(cur, cut[1]);
        }
        if (cur < to) keep.add(new long[]{cur, to});
        List<long[]> out = new ArrayList<>();
        for (long[] k : keep) if (k[1] - k[0] >= 300) out.add(k);
        return out;
    }

    /** The kept parts with their speed, {start, end, speed}: quiet parts that are sped up get their own pieces. */
    private static List<long[]> keepSp(Clip c, long from, long to) {
        List<long[]> out = new ArrayList<>();
        for (long[] k : keepRanges(c, from, to)) {
            long cur = k[0];
            for (long[] f : c.fast) {
                if (f[1] <= cur || f[0] >= k[1]) continue;
                if (f[0] > cur) out.add(new long[]{cur, f[0], 1});
                out.add(new long[]{Math.max(cur, f[0]), Math.min(k[1], f[1]), f[2]});
                cur = Math.min(k[1], f[1]);
            }
            if (cur < k[1]) out.add(new long[]{cur, k[1], 1});
        }
        List<long[]> ok = new ArrayList<>();
        for (long[] k : out) if (k[1] - k[0] >= 100) ok.add(k);
        return ok;
    }

    /** The result's length: kept parts, sped-up ones counted at their speed. */
    private static long keptMs(Clip c) {
        long t = 0;
        for (long[] k : keepSp(c, 0, c.durMs)) t += (k[1] - k[0]) / Math.max(1, k[2]);
        return t;
    }

    private static void addFast(Clip c, long s, long e, long speed) {
        if (e - s < 1000) return;
        List<long[]> all = new ArrayList<>(c.fast);
        all.add(new long[]{Math.max(0, s), Math.min(c.durMs, e), speed});
        all.sort((x, y) -> Long.compare(x[0], y[0]));
        List<long[]> m = new ArrayList<>();
        for (long[] r : all) {
            if (!m.isEmpty() && r[0] <= m.get(m.size() - 1)[1]) { long[] l = m.get(m.size() - 1); l[1] = Math.max(l[1], r[1]); l[2] = speed; }
            else m.add(new long[]{r[0], r[1], r[2]});
        }
        c.fast.clear();
        c.fast.addAll(m);
    }

    private void updateSummary() {
        if (clips.isEmpty()) return;
        long total = 0, kept = 0;
        int parts = 0;
        for (Clip c : clips) {
            total += c.durMs;
            kept += keptMs(c);
            parts += c.splits.size() + 1;
        }
        boolean separate = spMode.getSelectedItemPosition() == 1;
        boolean anyFast = false;
        for (Clip c : clips) if (!c.fast.isEmpty()) anyFast = true;
        summary.setText((anyFast ? "The result is about " + fmt(kept) + " long, from " + fmt(total) + " (cuts and faster quiet parts).\n"
                : "Keeps " + fmt(kept) + " of " + fmt(total) + " (removes " + fmt(total - kept) + ").\n")
                + (separate ? "Saves up to " + parts + " separate video" + (parts > 1 ? "s" : "") + "."
                            : "Saves one video" + (clips.size() > 1 ? " stitching " + clips.size() + " clips in this order." : ".")));
    }

    /** Drag over the current frame to choose the part to keep; it is enlarged to fill the video. */
    private void chooseCrop() {
        Bitmap frame = preview.getDrawable() instanceof BitmapDrawable ? ((BitmapDrawable) preview.getDrawable()).getBitmap() : null;
        if (frame == null || frame.isRecycled()) { msg.setText("Add a video and wait for its picture to show, then choose the area."); return; }
        final Bitmap copy = frame.copy(Bitmap.Config.ARGB_8888, false);
        final CropView cv = new CropView(act, copy, crop);
        final TextView hint = new TextView(act);
        hint.setText("Drag across the picture over the part to keep, for example just the slides. It is enlarged to fill the video and applies to every clip.");
        hint.setPadding(0, 0, 0, (int) (8 * act.getResources().getDisplayMetrics().density));
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * act.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(hint);
        box.addView(cv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        AlertDialog d = new AlertDialog.Builder(act).setTitle("Crop & zoom").setView(box)
                .setPositiveButton("Crop to this area", (x, w) -> { RectF r = cv.selection(); if (r != null) crop = r; showCrop(); })
                .setNeutralButton("Whole picture", (x, w) -> { crop = null; showCrop(); })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(x -> copy.recycle())
                .show();
    }

    /** Drag over the current frame to choose an area to blur (names, the chat…); up to 6 areas, for every clip. */
    private void chooseBlur() {
        if (blur.size() >= BlurAreas.MAX) { msg.setText("Up to " + BlurAreas.MAX + " areas can be blurred."); return; }
        Bitmap frame = preview.getDrawable() instanceof BitmapDrawable ? ((BitmapDrawable) preview.getDrawable()).getBitmap() : null;
        if (frame == null || frame.isRecycled()) { msg.setText("Add a video and wait for its picture to show, then choose the area."); return; }
        final Bitmap copy = frame.copy(Bitmap.Config.ARGB_8888, false);
        final CropView cv = new CropView(act, copy, null);
        final TextView hint = new TextView(act);
        hint.setText("Drag across the picture over the part to blur, for example a name, the chat or a phone number. It stays blurred for the whole video, in every clip.");
        hint.setPadding(0, 0, 0, (int) (8 * act.getResources().getDisplayMetrics().density));
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * act.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(hint);
        box.addView(cv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(act).setTitle("Blur an area").setView(box)
                .setPositiveButton("Blur this area", (x, w) -> { RectF r = cv.selection(); if (r != null) { blur.add(r); showBlur(); } })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(x -> copy.recycle())
                .show();
    }

    private void showBlur() {
        blurText.setText(blur.isEmpty() ? "Nothing is blurred. Hide names, the chat or a phone number before sharing."
                : blur.size() + (blur.size() == 1 ? " area is" : " areas are") + " blurred for the whole video. Tap Add to blur another.");
        btnBlurClear.setEnabled(!blur.isEmpty());
    }

    private void showCrop() {
        cropText.setText(crop == null ? "Whole picture"
                : Math.round(crop.width() * 100) + "% × " + Math.round(crop.height() * 100) + "% of the picture, enlarged to fill the video");
        btnCropClear.setEnabled(crop != null);
    }

    private Compressor.EditExtras extras(boolean withTitle) {
        Compressor.EditExtras x = new Compressor.EditExtras();
        if (withTitle) {
            x.title = etTitle.getText().toString().trim();
            x.subtitle = etTitle2.getText().toString().trim();
            int st = spTitleStyle.getSelectedItemPosition();
            x.titleSeconds = st == 1 ? 6 : st == 2 ? 5 : 4;
            x.titleOver = st == 2;
        }
        x.crop = crop == null ? null : new RectF(crop);
        for (RectF b : blur) x.blur.add(new RectF(b));
        return x.any() ? x : null;
    }

    private void queue() {
        if (clips.isEmpty()) return;
        String quality = new String[]{"small", "balanced", "high"}[spQuality.getSelectedItemPosition()];
        int res = new int[]{0, 1080, 720, 480}[spRes.getSelectedItemPosition()];
        boolean separate = spMode.getSelectedItemPosition() == 1;
        List<CompressService.Job> jobs = new ArrayList<>();
        if (!separate) {
            List<Compressor.Segment> segs = new ArrayList<>();
            long bytes = 0, kept = 0;
            for (Clip c : clips) {
                for (long[] k : keepSp(c, 0, c.durMs)) { segs.add(new Compressor.Segment(c.uri, k[0], k[1], k[2])); kept += (k[1] - k[0]) / Math.max(1, k[2]); }
                bytes += c.size;
            }
            if (segs.isEmpty()) { msg.setText("Everything is marked as cut, so there's nothing to save."); return; }
            String base = Compressor.baseName(clips.get(0).name);
            String out = base + (clips.size() > 1 ? " (stitched).mp4" : clips.get(0).highlights ? " (highlights).mp4" : " (edited).mp4");
            jobs.add(editJob(segs, out, bytes, quality, res,
                    (clips.size() > 1 ? "Stitches " + clips.size() + " clips" : segs.size() + " piece" + (segs.size() > 1 ? "s" : "")) + " · " + fmt(kept)));
        } else {
            for (Clip c : clips) {
                List<Long> bounds = new ArrayList<>();
                bounds.add(0L);
                bounds.addAll(c.splits);
                bounds.add(c.durMs);
                int part = 0;
                int partsTotal = bounds.size() - 1;
                for (int b = 0; b + 1 < bounds.size(); b++) {
                    List<long[]> keep = keepSp(c, bounds.get(b), bounds.get(b + 1));
                    if (keep.isEmpty()) continue;
                    part++;
                    List<Compressor.Segment> segs = new ArrayList<>();
                    long kept = 0;
                    for (long[] k : keep) { segs.add(new Compressor.Segment(c.uri, k[0], k[1], k[2])); kept += (k[1] - k[0]) / Math.max(1, k[2]); }
                    String base = Compressor.baseName(c.name);
                    String out = partsTotal > 1 ? base + " part " + part + ".mp4" : base + " (edited).mp4";
                    jobs.add(editJob(segs, out, c.size, quality, res, "Part " + part + " · " + fmt(kept)));
                }
            }
            if (jobs.isEmpty()) { msg.setText("Everything is marked as cut, so there's nothing to save."); return; }
        }
        for (int i = 0; i < jobs.size(); i++) {   // the title card goes on the first video only
            CompressService.Job j = jobs.get(i);
            j.extras = extras(i == 0);
            if (j.extras != null) j.detail += (j.extras.crop != null ? " · cropped" : "") + (!j.extras.blur.isEmpty() ? " · blurred" : "") + (j.extras.hasTitle() ? " · title card" : "");
        }
        CompressService.enqueueJobs(act, jobs);
        int n = jobs.size();
        reset();   // ready for the next one, with a way back in case a change is wanted
        TextView am = act.findViewById(R.id.cutAddMsg);
        am.setText((n == 1 ? "Added to the queue." : n + " videos added to the queue.") + " Cleared for the next one. Tap here to bring the last edit back.");
        am.setVisibility(View.VISIBLE);
        am.setOnClickListener(v -> bringBack());
    }

    // the last edit that went to the queue, so it can be brought back
    private List<Clip> lastClips;
    private RectF lastCrop;
    private List<RectF> lastBlur;
    private String lastTitle, lastTitle2;

    /** Start over: no videos, cuts, crop, blur or title card. Kept settings (quality, size…) stay. */
    public void reset() {
        if (!clips.isEmpty()) {
            lastClips = new ArrayList<>(clips); lastCrop = crop; lastBlur = new ArrayList<>(blur);
            lastTitle = etTitle.getText().toString(); lastTitle2 = etTitle2.getText().toString();
        }
        cancelSilence();
        clips.clear();
        select(-1);
        crop = null; blur.clear();
        etTitle.setText(""); etTitle2.setText("");
        showCrop(); showBlur();
        silenceMsg.setText("");
        msg.setText("");
        hideAddMsg();
        render();
    }

    private void hideAddMsg() {
        TextView am = act.findViewById(R.id.cutAddMsg);
        am.setVisibility(View.GONE); am.setOnClickListener(null);
    }

    private void bringBack() {
        if (lastClips == null) return;
        if (!clips.isEmpty()) { ((TextView) act.findViewById(R.id.cutAddMsg)).setText("Tap Start over first, then tap here to bring the last edit back."); return; }
        cancelSilence();
        clips.clear(); clips.addAll(lastClips);
        crop = lastCrop; blur.clear(); blur.addAll(lastBlur);
        etTitle.setText(lastTitle); etTitle2.setText(lastTitle2);
        lastClips = null;
        select(0);
        showCrop(); showBlur();
        hideAddMsg();
        msg.setText("The last edit is back. Change it, then add it to the queue again.");
        render();
    }

    private static CompressService.Job editJob(List<Compressor.Segment> segs, String outName, long bytes, String quality, int res, String detail) {
        CompressService.Job j = new CompressService.Job();
        j.kind = CompressService.KIND_EDIT;
        j.segments = segs;
        j.outName = outName;
        j.name = outName;
        j.inBytes = bytes;
        j.quality = quality;
        j.shortSide = res;
        j.detail = detail;
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        for (Compressor.Segment s : segs) uris.add(s.uri);
        j.sources.addAll(uris);
        return j;
    }

    static String fmt(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                         : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    public void destroy() {
        cancelSilence();
        exec.submit(() -> { try { if (mmr != null) mmr.release(); } catch (Exception ignored) {} });
        exec.shutdown();
    }
}
