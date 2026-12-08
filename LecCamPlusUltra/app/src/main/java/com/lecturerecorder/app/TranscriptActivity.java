package com.lecturerecorder.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read and correct a transcript next to its video: tap a time to jump there, tap a line to change it,
 * then save the subtitle file. Extras: "srt" (Uri), "video" (Uri, optional), "title".
 */
public class TranscriptActivity extends Activity {
    private static final int REQ_VIDEO = 1, REQ_SAVE_AS = 2;
    private static final char BOM = (char) 0xFEFF;   // marks the file as UTF-8 for other apps

    static final class Line { long start, end; String text; }

    private final List<Line> lines = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Uri srtUri, videoUri;
    private long startAt = -1, openAt = -1;
    private String searched;
    private String title;
    private VideoView video;
    private FrameLayout videoBox;
    private Button pickVideo, save;
    private ListView list;
    private Adapter adapter;
    private TextView info;
    private int current = -1;
    private boolean dirty;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        srtUri = getIntent().getParcelableExtra("srt");
        videoUri = getIntent().getParcelableExtra("video");
        title = getIntent().getStringExtra("title");
        startAt = getIntent().getLongExtra("at", -1);   // from "Search what was said": open at that moment
        searched = getIntent().getStringExtra("find");
        if (title == null) title = "Transcript";
        float dp = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg));
        root.setPadding((int) (16 * dp), (int) (12 * dp), (int) (16 * dp), (int) (12 * dp));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(19);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(getColor(R.color.ink));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button replace = button("Replace", false, dp);
        replace.setOnClickListener(v -> askReplace());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMarginEnd((int) (8 * dp));
        head.addView(replace, rlp);
        Button check = button("Check", false, dp);   // check for likely mistakes, with the AI (Whisper version)
        check.setContentDescription("Check for likely mistakes with the AI");
        check.setOnClickListener(v -> askCheck());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMarginEnd((int) (8 * dp));
        if (AiEngine.available()) head.addView(check, clp);
        Button close = button("Close", false, dp);
        close.setOnClickListener(v -> finishAsked());
        head.addView(close);
        root.addView(head);

        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        videoBox.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        video.setOnPreparedListener(mp -> {
            if (startAt >= 0) { video.seekTo((int) Math.min(Integer.MAX_VALUE, startAt)); startAt = -1; }
            video.start();
        });
        video.setOnClickListener(v -> { if (video.isPlaying()) video.pause(); else video.start(); });
        video.setContentDescription("Video. Tap to play or pause.");
        // video on one side, lines on the other: side by side when the screen is wide, else one above the other
        body = new LinearLayout(this);
        leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        body.addView(leftCol);
        body.addView(rightCol);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        leftCol.addView(videoBox);
        pickVideo = button("Choose the video…", false, dp);
        pickVideo.setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), REQ_VIDEO));
        leftCol.addView(pickVideo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (48 * dp)));

        info = new TextView(this);
        info.setTextSize(13);
        info.setTextColor(getColor(R.color.mute));
        info.setPadding(0, (int) (8 * dp), 0, (int) (4 * dp));
        info.setText("Tap a time to jump there. Tap a line to correct it.");
        rightCol.addView(info);

        list = new ListView(this);
        list.setDivider(null);
        adapter = new Adapter();
        list.setAdapter(adapter);
        rightCol.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        arrange();

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(0, (int) (8 * dp), 0, 0);
        save = button("Save changes", true, dp);
        save.setEnabled(false);
        save.setOnClickListener(v -> save());
        Button share = button("Share", false, dp);
        share.setOnClickListener(v -> share());
        bar.addView(save, new LinearLayout.LayoutParams(0, (int) (52 * dp), 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, (int) (52 * dp), 1f);
        slp.setMarginStart((int) (8 * dp));
        bar.addView(share, slp);
        root.addView(bar);
        setContentView(root);

        openAt = startAt;
        showVideo();
        load();
        tick();
    }

    private LinearLayout body, leftCol, rightCol;

    /** Side by side when the phone is sideways or on a tablet; video above the lines otherwise. */
    private void arrange() {
        float dp = getResources().getDisplayMetrics().density;
        android.content.res.Configuration c = getResources().getConfiguration();
        boolean wide = c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE || c.screenWidthDp >= 600;
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams l = wide ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.topMargin = (int) (8 * dp);
        leftCol.setLayoutParams(l);
        LinearLayout.LayoutParams v = wide ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (210 * dp));
        videoBox.setLayoutParams(v);
        LinearLayout.LayoutParams r = wide ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        if (wide) r.setMarginStart((int) (14 * dp));
        rightCol.setLayoutParams(r);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        if (body != null) arrange();   // turning the phone: same screen, new arrangement, the video keeps playing
    }

    // ---------------- find and replace: fix a word that was misheard on every line at once ----------------
    private java.util.regex.Pattern findPattern(String find, boolean whole) {
        String q = java.util.regex.Pattern.quote(find.trim());
        return java.util.regex.Pattern.compile(whole ? "(?<![\\p{L}\\p{N}])" + q + "(?![\\p{L}\\p{N}])" : q,
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    }

    /** Keeps a capital at the start of a sentence: "Santo" → "Santos", "santo" → "Santos" as typed. */
    private static String fit(String found, String repl) {
        if (repl.isEmpty() || found.isEmpty()) return repl;
        boolean cap = Character.isUpperCase(found.charAt(0)), low = Character.isLowerCase(repl.charAt(0));
        return cap && low ? Character.toUpperCase(repl.charAt(0)) + repl.substring(1) : repl;
    }

    private void askReplace() {
        float dp = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * dp);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText find = new EditText(this), repl = new EditText(this);
        find.setHint("Wrong word, e.g. Dr. Santo");
        repl.setHint("Correct word, e.g. Dr. Santos");
        for (EditText e : new EditText[]{find, repl}) { e.setSingleLine(true); e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO); }
        final android.widget.CheckBox whole = new android.widget.CheckBox(this);
        whole.setText("Whole words only");
        whole.setChecked(true);
        final android.widget.CheckBox remember = new android.widget.CheckBox(this);
        remember.setText("Also fix it in future transcripts");
        remember.setChecked(true);
        final TextView count = new TextView(this);
        count.setTextColor(getColor(R.color.mute));
        count.setPadding(0, (int) (6 * dp), 0, 0);
        box.addView(find);
        box.addView(repl);
        box.addView(whole);
        box.addView(remember);
        box.addView(count);
        final AlertDialog d = new AlertDialog.Builder(this).setTitle("Find and replace").setView(box)
                .setPositiveButton("Replace all", null).setNegativeButton("Cancel", null).create();
        final Runnable counter = () -> {
            String f = find.getText().toString().trim();
            int n = 0, ln = 0;
            if (!f.isEmpty()) {
                java.util.regex.Pattern p = findPattern(f, whole.isChecked());
                for (Line l : lines) { int k = 0; java.util.regex.Matcher m = p.matcher(l.text); while (m.find()) k++; n += k; if (k > 0) ln++; }
            }
            count.setText(f.isEmpty() ? "" : n == 0 ? "Not found." : "Found " + n + (n == 1 ? " time" : " times") + " in " + ln + (ln == 1 ? " line." : " lines."));
            Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok != null) ok.setEnabled(n > 0);
        };
        find.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { counter.run(); }
        });
        whole.setOnCheckedChangeListener((b, on) -> counter.run());
        d.setOnShowListener(x -> {
            counter.run();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                java.util.regex.Pattern p = findPattern(find.getText().toString(), whole.isChecked());
                final String r = repl.getText().toString();
                final List<String> before = new ArrayList<>();
                int n = 0, ln = 0;
                for (Line l : lines) {
                    before.add(l.text);
                    java.util.regex.Matcher m = p.matcher(l.text);
                    StringBuffer sb = new StringBuffer();
                    int k = 0;
                    while (m.find()) { k++; m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(fit(m.group(), r))); }
                    m.appendTail(sb);
                    l.text = sb.toString();
                    n += k;
                    if (k > 0) ln++;
                }
                d.dismiss();
                dirty = true;
                save.setEnabled(true);
                adapter.notifyDataSetChanged();
                final String from = find.getText().toString().trim();
                final boolean kept = remember.isChecked() && n > 0;
                if (kept) Transcripts.addFix(this, from, r, whole.isChecked());   // new transcripts are fixed the same way
                new AlertDialog.Builder(this).setMessage("Replaced " + n + (n == 1 ? " time" : " times") + " in " + ln + (ln == 1 ? " line" : " lines") + ". Tap Save changes to keep it."
                        + (kept ? " New transcripts will be fixed the same way." : ""))
                        .setPositiveButton("OK", null)
                        .setNegativeButton("Undo", (dd, w) -> {
                            for (int i = 0; i < lines.size() && i < before.size(); i++) lines.get(i).text = before.get(i);
                            adapter.notifyDataSetChanged();
                            if (kept) {   // forget the correction too
                                List<String[]> fx = Transcripts.fixes(this);
                                for (int i = fx.size() - 1; i >= 0; i--) if (fx.get(i)[0].equalsIgnoreCase(from)) { Transcripts.removeFix(this, i); break; }
                            }
                        }).show();
            });
        });
        d.show();
        find.requestFocus();
    }

    private Button button(String text, boolean red, float dp) {
        Button x = new Button(this);
        x.setText(text);
        x.setAllCaps(false);
        x.setTextSize(15);
        x.setTypeface(null, Typeface.BOLD);
        MainActivity.primary(x, red);
        x.setMinHeight((int) (48 * dp));
        return x;
    }

    private void showVideo() {
        boolean has = videoUri != null;
        videoBox.setVisibility(has ? View.VISIBLE : View.GONE);
        pickVideo.setVisibility(has ? View.GONE : View.VISIBLE);
        if (has) video.setVideoURI(videoUri);
    }

    // ---------------- reading and writing .srt ----------------
    private static final Pattern TIME = Pattern.compile("(\\d+):(\\d\\d):(\\d\\d)[,.](\\d{1,3})\\s*-->\\s*(\\d+):(\\d\\d):(\\d\\d)[,.](\\d{1,3})");

    private static long ms(Matcher m, int g) {
        String f = m.group(g + 3);
        while (f.length() < 3) f += "0";
        return ((Long.parseLong(m.group(g)) * 60 + Long.parseLong(m.group(g + 1))) * 60 + Long.parseLong(m.group(g + 2))) * 1000 + Long.parseLong(f);
    }

    static List<Line> parse(String s) {
        List<Line> out = new ArrayList<>();
        if (!s.isEmpty() && s.charAt(0) == BOM) s = s.substring(1);
        for (String block : s.replace("\r", "").split("\n\\s*\n")) {
            String[] ls = block.trim().split("\n");
            for (int i = 0; i < ls.length; i++) {
                Matcher m = TIME.matcher(ls[i]);
                if (!m.find()) continue;
                Line l = new Line();
                l.start = ms(m, 1);
                l.end = ms(m, 5);
                StringBuilder sb = new StringBuilder();
                for (int k = i + 1; k < ls.length; k++) sb.append(k > i + 1 ? "\n" : "").append(ls[k].trim());   // keep two-line subtitles
                l.text = sb.toString();
                out.add(l);
                break;
            }
        }
        return out;
    }

    private static String stamp(long t) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", t / 3600000, t / 60000 % 60, t / 1000 % 60, t % 1000);
    }

    static String toSrt(List<Line> ls) {
        StringBuilder sb = new StringBuilder();
        int no = 0;
        for (int i = 0; i < ls.size(); i++) {
            Line l = ls.get(i);
            if (l.text.trim().isEmpty()) continue;   // a line whose words were all deleted is left out
            sb.append(++no).append('\n').append(stamp(l.start)).append(" --> ").append(stamp(l.end)).append('\n').append(l.text).append("\n\n");
        }
        return sb.toString();
    }

    private void load() {
        new Thread(() -> {
            String text = null;
            try (InputStream in = getContentResolver().openInputStream(srtUri)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                text = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            } catch (Exception ignored) {}
            original = text;
            final List<Line> got = text == null ? null : parse(text);
            ui.post(() -> {
                if (got == null) { info.setText("This subtitle file couldn't be opened."); return; }
                lines.clear();
                lines.addAll(got);
                adapter.notifyDataSetChanged();
                info.setText(got.isEmpty() ? "No lines with times were found in this file."
                        : got.size() + (got.size() == 1 ? " line" : " lines") + ". Tap a time to jump there. Tap a line to correct it.");
                if (openAt >= 0 && !got.isEmpty()) {   // the line that was found, in view
                    int k = 0;
                    while (k + 1 < got.size() && got.get(k).start < openAt - 1) k++;
                    current = k;
                    adapter.notifyDataSetChanged();
                    list.setSelection(Math.max(0, k - 1));
                    if (searched != null) info.setText("“" + searched + "” at " + RecordingSession.fmt(got.get(k).start) + ". Tap a time to jump there. Tap a line to correct it.");
                }
            });
        }, "transcript-load").start();
    }

    private void save() {
        final String body = BOM + toSrt(lines);
        final String before = checkedEdits && !backedUp ? original : null;
        new Thread(() -> {
            if (before != null) {   // the file as it was before the check, kept as a copy
                try {
                    Uri u = Folders.insert(this, title + " (before AI check).srt", "application/x-subrip", "Transcripts", false);
                    if (u != null) try (OutputStream o = getContentResolver().openOutputStream(u, "wt")) {
                        o.write((before.startsWith(String.valueOf(BOM)) ? before : BOM + before).getBytes(StandardCharsets.UTF_8));
                        backedUp = true;
                    }
                } catch (Exception ignored) {}
            }
            boolean ok;
            try (OutputStream o = getContentResolver().openOutputStream(srtUri, "wt")) {
                o.write(body.getBytes(StandardCharsets.UTF_8));
                ok = true;
            } catch (Exception e) { ok = false; }
            final boolean done = ok;
            ui.post(() -> {
                if (done) {
                    dirty = false;
                    save.setEnabled(false);
                    Toast.makeText(this, "Changes saved.", Toast.LENGTH_SHORT).show();
                    if (closeAfterSave) finish();
                } else {
                    // files saved by an earlier install, for example, can't be changed: save a copy instead
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/x-subrip").putExtra(Intent.EXTRA_TITLE, title + " (edited).srt"), REQ_SAVE_AS);
                }
            });
        }, "transcript-save").start();
    }

    private void share() {
        Intent s = new Intent(Intent.ACTION_SEND).setType("application/x-subrip").putExtra(Intent.EXTRA_STREAM, srtUri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(s, "Share the subtitles")); } catch (Exception ignored) {}
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_VIDEO) {
            try { getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
            videoUri = data.getData();
            showVideo();
        } else if (req == REQ_SAVE_AS) {
            srtUri = data.getData();
            save();
        }
    }

    // ---------------- following the video ----------------
    private void tick() {
        if (isFinishing()) return;
        if (videoUri != null && video.isPlaying()) {
            long t = video.getCurrentPosition();
            int now = -1;
            for (int i = 0; i < lines.size(); i++) if (lines.get(i).start <= t && t < Math.max(lines.get(i).end, lines.get(i).start + 500)) { now = i; break; }
            if (now != current) {
                current = now;
                adapter.notifyDataSetChanged();
                if (now >= 0 && (now < list.getFirstVisiblePosition() || now > list.getLastVisiblePosition())) list.smoothScrollToPosition(now);
            }
        }
        ui.postDelayed(this::tick, 300);
    }

    private void seek(Line l) {
        if (videoUri == null) { Toast.makeText(this, "Choose the video to play it here.", Toast.LENGTH_SHORT).show(); return; }
        video.seekTo((int) Math.min(Integer.MAX_VALUE, l.start));
        video.start();
    }

    private void edit(int i) {
        final Line l = lines.get(i);
        final EditText et = new EditText(this);
        et.setText(l.text);
        et.setSelection(et.length());
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this).setTitle("Line at " + RecordingSession.fmt(l.start)).setView(box)
                .setPositiveButton("Done", (d, w) -> {
                    String nt = et.getText().toString().trim();
                    if (nt.equals(l.text)) return;
                    l.text = nt;
                    dirty = true;
                    save.setEnabled(true);
                    adapter.notifyDataSetChanged();
                })
                .setNegativeButton("Cancel", null).show();
    }


    // ---------------- check for likely mistakes: words that sound like a known term, checked by the AI ----------------
    private String original;
    private volatile boolean checkedEdits, backedUp, stopCheck;

    private void askCheck() {
        if (lines.isEmpty()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        final AiPacks.Pack pack = AiPacks.get(prefs.getString("aiModel", AiPacks.PACKS[0].id));
        String why = AiEngine.cantRun(this, pack);
        if (why == null && !AiPacks.ready(this, pack)) why = "Download the AI model first, under Tools › Study notes (AI).";
        if (why != null) { new AlertDialog.Builder(this).setTitle("Check for likely mistakes").setMessage(why).setPositiveButton("OK", null).show(); return; }
        float dp = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * dp);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView about = new TextView(this);
        about.setText("Finds words that sound like a term from the subject, your words to expect or your saved corrections, and the AI checks each one in its sentence. Nothing changes until you accept it, and the file before the check is kept as a copy when you save.");
        about.setTextColor(getColor(R.color.mute));
        box.addView(about);
        TextView sl = new TextView(this);
        sl.setText("Subject");
        sl.setPadding(0, (int) (12 * dp), 0, 0);
        box.addView(sl);
        final android.widget.Spinner subj = new android.widget.Spinner(this);
        subj.setAdapter(ConvertTab.subjectAdapter(this));
        subj.setSelection(ConvertTab.subjectPos(prefs.getString("sttSubject", "")));
        box.addView(subj, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (48 * dp)));
        new AlertDialog.Builder(this).setTitle("Check for likely mistakes").setView(box)
                .setPositiveButton("Check", (d, w) -> runCheck(pack, ConvertTab.subjectId(subj.getSelectedItemPosition()), prefs.getString("sttWords", "")))
                .setNegativeButton("Cancel", null).show();
    }

    private void runCheck(final AiPacks.Pack pack, final String subject, final String typed) {
        stopCheck = false;
        float dp = getResources().getDisplayMetrics().density;
        final TextView msg = new TextView(this);
        msg.setPadding((int) (24 * dp), (int) (16 * dp), (int) (24 * dp), 0);
        msg.setTextSize(15);
        msg.setText("Looking for words that sound like a known term…");
        final AlertDialog wait = new AlertDialog.Builder(this).setTitle("Checking").setView(msg).setCancelable(false)
                .setNegativeButton("Stop", (d, w) -> stopCheck = true).show();
        final List<Line> snap = new ArrayList<>();
        for (Line l : lines) { Line c = new Line(); c.start = l.start; c.end = l.end; c.text = l.text; snap.add(c); }
        new Thread(null, () -> {
            long h = 0;
            String err = null;
            List<TranscriptCheck.Item> found = new ArrayList<>();
            int done = 0, asked = 0;
            try {
                List<String> saved = new ArrayList<>();
                List<String[]> fx = Transcripts.fixes(this);
                for (String[] f : fx) if (f[1].length() >= 3) saved.add(f[1]);
                found = TranscriptCheck.find(snap, TranscriptCheck.terms(subject, typed, saved), fx, 150);
                List<TranscriptCheck.Item> ask = new ArrayList<>();
                for (TranscriptCheck.Item x : found) { if (x.saved) x.ok = true; else ask.add(x); }
                asked = ask.size();
                if (!ask.isEmpty() && !stopCheck) {
                    ui.post(() -> msg.setText("Loading the AI (" + pack.name + ")…"));
                    h = AiEngine.open(AiPacks.file(this, pack));
                    if (h == 0) throw new Exception("The AI model couldn't be loaded, possibly because memory is low. Close other apps and try again.");
                    for (int b = 0; b < ask.size() && !stopCheck; b += 10) {
                        final List<TranscriptCheck.Item> items = ask.subList(b, Math.min(ask.size(), b + 10));
                        final String note = "Checking " + (b + 1) + "–" + (b + items.size()) + " of " + ask.size() + " possible mistakes…";
                        ui.post(() -> msg.setText(note));
                        String out;
                        try {
                            out = AiEngine.ask(h, TranscriptCheck.SYSTEM, TranscriptCheck.prompt(items, snap), 8 * items.size() + 16, pc -> {}, () -> stopCheck);
                        } catch (AiEngine.Failed f) {
                            if (f.code == -3) break;
                            throw new Exception(f.code == -4 ? "The phone ran out of memory. Close other apps, then try again (or use the Light model)." : "The AI stopped. Try again.");
                        }
                        Boolean[] r = TranscriptCheck.parse(out, items.size());
                        for (int k = 0; k < items.size(); k++) items.get(k).ok = Boolean.TRUE.equals(r[k]);
                        done += items.size();
                    }
                }
            } catch (Throwable e) {
                err = e.getMessage() == null ? e.toString() : e.getMessage();
            } finally {
                if (h != 0) AiEngine.nFree(h);
            }
            final String error = err;
            final List<TranscriptCheck.Item> result = found;
            final int checked = done, total = asked;
            ui.post(() -> {
                try { wait.dismiss(); } catch (Exception ignored) {}
                if (isFinishing()) return;
                if (error != null) { new AlertDialog.Builder(this).setTitle("Check for likely mistakes").setMessage(error).setPositiveButton("OK", null).show(); return; }
                showFound(result, checked, total);
            });
        }, "transcript-check", 8L << 20).start();   // a roomy stack for the AI's native code
    }

    private void showFound(final List<TranscriptCheck.Item> found, int checked, int total) {
        final List<TranscriptCheck.Item> show = new ArrayList<>();
        for (TranscriptCheck.Item x : found) if (Boolean.TRUE.equals(x.ok)) show.add(x);
        String head = (stopCheck ? "Stopped after " + checked + " of " + total + ". " : "")
                + (found.isEmpty() ? "Nothing sounds like a term from the subject, your words to expect or your saved corrections. Try another subject, or add names and terms to Words to expect (Transcripts)."
                : show.isEmpty() ? "No likely mistakes found." + (total > 0 ? (checked == 1 ? " The AI checked the 1 word that sounds like a known term and thinks it's right." : " The AI checked " + checked + " words that sound like a known term and thinks they're right.") : "")
                : show.size() + (show.size() == 1 ? " likely mistake" : " likely mistakes") + ". Accept or skip each one: nothing changes until you do. The AI can be wrong, so check by listening if unsure.");
        if (show.isEmpty()) { new AlertDialog.Builder(this).setTitle("Check for likely mistakes").setMessage(head).setPositiveButton("OK", null).show(); return; }
        float dp = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * dp);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        TextView top = new TextView(this);
        top.setText(head);
        top.setTextColor(getColor(R.color.mute));
        box.addView(top);
        final android.widget.CheckBox remember = new android.widget.CheckBox(this);
        remember.setText("Also fix accepted words in future transcripts");
        remember.setChecked(true);
        box.addView(remember);
        final List<Runnable> accepts = new ArrayList<>();
        for (final TranscriptCheck.Item x : show) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, (int) (10 * dp), 0, (int) (4 * dp));
            final Line l = lines.get(x.i);
            TextView what = new TextView(this);
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(RecordingSession.fmt(l.start) + "   ");
            int a = sb.length();
            sb.append(x.heard);
            sb.setSpan(new android.text.style.StrikethroughSpan(), a, sb.length(), 0);
            sb.setSpan(new android.text.style.ForegroundColorSpan(getColor(R.color.mute)), a, sb.length(), 0);
            sb.append("  →  ");
            int b = sb.length();
            sb.append(x.to);
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), b, sb.length(), 0);
            if (x.saved) sb.append("  (a saved correction)");
            what.setText(sb);
            what.setTextSize(15);
            what.setTextColor(getColor(R.color.ink));
            what.setOnClickListener(v -> seek(l));
            row.addView(what);
            TextView ctx = new TextView(this);
            String t = l.text;
            ctx.setText(x.at + x.len <= t.length() ? t.substring(0, x.at) + "«" + x.heard + "»" + t.substring(x.at + x.len) : t);
            ctx.setTextSize(13);
            ctx.setTextColor(getColor(R.color.mute));
            row.addView(ctx);
            final LinearLayout btns = new LinearLayout(this);
            final Button acc = button("Accept", true, dp), skip = button("Skip", false, dp);
            final TextView state = new TextView(this);
            state.setTextColor(getColor(R.color.mute));
            state.setVisibility(View.GONE);
            btns.addView(acc, new LinearLayout.LayoutParams(0, (int) (44 * dp), 1f));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, (int) (44 * dp), 1f);
            sp.setMarginStart((int) (8 * dp));
            btns.addView(skip, sp);
            row.addView(btns);
            row.addView(state);
            final Runnable doAccept = () -> {
                if (x.state != null) return;
                String r = accept(x, found, remember.isChecked());
                btns.setVisibility(View.GONE);
                state.setText(r);
                state.setVisibility(View.VISIBLE);
            };
            accepts.add(doAccept);
            acc.setOnClickListener(v -> doAccept.run());
            skip.setOnClickListener(v -> { x.state = "skipped"; btns.setVisibility(View.GONE); state.setText("Skipped"); state.setVisibility(View.VISIBLE); });
            box.addView(row);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        final AlertDialog d = new AlertDialog.Builder(this).setTitle("Likely mistakes").setView(sv)
                .setPositiveButton("Done", null).setNeutralButton("Accept all", null).show();
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { for (Runnable r : accepts) r.run(); });
    }

    /** Puts the suggested term into its line; returns what happened, for the list. */
    private String accept(TranscriptCheck.Item x, List<TranscriptCheck.Item> all, boolean remember) {
        Line l = lines.get(x.i);
        int at = x.at + x.len <= l.text.length() && l.text.substring(x.at, x.at + x.len).equals(x.heard) ? x.at : l.text.indexOf(x.heard);
        if (at < 0) { x.state = "changed"; return "The line was changed, so this wasn't applied."; }
        String to = fit(x.heard, x.to);
        l.text = l.text.substring(0, at) + to + l.text.substring(at + x.len);
        for (TranscriptCheck.Item y : all) if (y != x && y.i == x.i && y.at > at) y.at += to.length() - x.len;
        x.state = "accepted";
        checkedEdits = true;
        dirty = true;
        save.setEnabled(true);
        adapter.notifyDataSetChanged();
        if (remember && !x.heard.equalsIgnoreCase(x.to)) Transcripts.addFix(this, x.heard, x.to, true);
        return "Accepted. Save changes to keep it.";
    }

    private boolean closeAfterSave;

    private void finishAsked() {
        if (!dirty) { finish(); return; }
        new AlertDialog.Builder(this).setTitle("Save your changes?")
                .setPositiveButton("Save", (d, w) -> { closeAfterSave = true; save(); })   // closes once saved (also after "save a copy")
                .setNegativeButton("Discard", (d, w) -> finish())
                .setNeutralButton("Cancel", null).show();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() { finishAsked(); }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return lines.size(); }
        @Override public Object getItem(int i) { return lines.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            float dp = getResources().getDisplayMetrics().density;
            LinearLayout row;
            TextView time, text;
            if (v == null) {
                row = new LinearLayout(TranscriptActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, (int) (4 * dp), 0, (int) (4 * dp));
                time = new TextView(TranscriptActivity.this);
                time.setGravity(Gravity.CENTER);
                time.setTextSize(13);
                time.setTypeface(null, Typeface.BOLD);
                time.setBackgroundResource(R.drawable.btn);
                time.setMinWidth((int) (64 * dp));
                time.setMinHeight((int) (48 * dp));
                text = new TextView(TranscriptActivity.this);
                text.setTextSize(15);
                text.setMinHeight((int) (48 * dp));
                text.setGravity(Gravity.CENTER_VERTICAL);
                text.setPadding((int) (12 * dp), (int) (6 * dp), (int) (8 * dp), (int) (6 * dp));
                row.addView(time);
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                row = (LinearLayout) v;
                time = (TextView) row.getChildAt(0);
                text = (TextView) row.getChildAt(1);
            }
            final Line l = lines.get(i);
            time.setText(RecordingSession.fmt(l.start));
            time.setTextColor(getColor(i == current ? R.color.red : R.color.ink));
            time.setContentDescription("Play from " + RecordingSession.fmt(l.start));
            time.setOnClickListener(x -> seek(l));
            text.setText(l.text);
            text.setTextColor(getColor(R.color.ink));
            text.setTypeface(null, i == current ? Typeface.BOLD : Typeface.NORMAL);
            text.setContentDescription(l.text + ". Tap to correct.");
            text.setOnClickListener(x -> edit(i));
            return row;
        }
    }
}
