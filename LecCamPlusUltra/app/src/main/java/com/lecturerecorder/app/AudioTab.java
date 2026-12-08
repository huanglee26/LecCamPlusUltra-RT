package com.lecturerecorder.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** "Merge" tab: add sound, reduce vocals (videoke), burn in .srt/.vtt/.ass subtitles, with a live preview. */
public class AudioTab {
    private final Activity act;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();

    private android.widget.Button btnSongBg, btnSubColor;
    private int bgColor, subColor;
    private static final int[] BG_COLORS = {0xFF111214, 0xFF000000, 0xFF0F1F3D, 0xFF4A0E1A, 0xFF0E3B2A, 0xFF2E1A47};

    private Uri video, sound;
    private boolean songMode = false;          // the main file is a song without a picture
    private long soundMs = 0;
    private final List<Uri> pictures = new ArrayList<>();
    private volatile Slideshow previewShow;   // used on the background thread only
    private String subsText, subsFile;
    private Subtitles subs;               // parsed copy used for the preview
    private long videoMs = 0, previewMs = 0;
    private MediaMetadataRetriever mmr;
    private int previewSeq = 0;

    private final TextView videoName, soundName, subsName, origLabel, soundLabel, msg, previewTime, assNote, picsName;
    private final View soundOpts, origRow, subOpts, srtOpts, previewCard, songOpts, slideOpts, vocalStrRow;
    private final Button btnSoundClear, btnSubsClear, btnPicsClear;
    private final Spinner spMode, spQuality, spVocal, spVocalStr, spSubSize, spSubPos, spSubStack, spSongSize, spSlidePer, spSlideTrans;
    private final SeekBar origVol, soundVol, previewSeek;
    private final EditText etStart, etShift;
    private final CheckBox cbBox, cbZoom;
    private final Spinner spLen;
    private final View lenRow;
    private final ImageView preview;

    public AudioTab(Activity a, SharedPreferences prefs) {
        act = a;
        this.prefs = prefs;
        videoName = a.findViewById(R.id.audVideoName);
        soundName = a.findViewById(R.id.audSoundName);
        subsName = a.findViewById(R.id.audSubsName);
        a.findViewById(R.id.btnKaraMake).setOnClickListener(v -> makeKaraoke());
        a.findViewById(R.id.btnKaraToggle).setOnClickListener(v -> {   // karaoke is folded away until it's wanted
            View box = a.findViewById(R.id.karaBox);
            boolean show = box.getVisibility() != View.VISIBLE;
            box.setVisibility(show ? View.VISIBLE : View.GONE);
            ((android.widget.Button) v).setText(show ? "Karaoke from song lyrics (optional) ▴" : "Karaoke from song lyrics (optional) ▾");
        });
        origLabel = a.findViewById(R.id.audOrigLabel);
        soundLabel = a.findViewById(R.id.audSoundLabel);
        msg = a.findViewById(R.id.audMsg);
        previewTime = a.findViewById(R.id.audPreviewTime);
        assNote = a.findViewById(R.id.audAssNote);
        soundOpts = a.findViewById(R.id.audSoundOpts);
        origRow = a.findViewById(R.id.audOrigRow);
        subOpts = a.findViewById(R.id.audSubOpts);
        srtOpts = a.findViewById(R.id.audSrtOpts);
        previewCard = a.findViewById(R.id.audPreviewCard);
        btnSoundClear = a.findViewById(R.id.btnAudSoundClear);
        btnSubsClear = a.findViewById(R.id.btnAudSubsClear);
        spMode = a.findViewById(R.id.spAudMode);
        spQuality = a.findViewById(R.id.spAudQuality);
        spVocal = a.findViewById(R.id.spVocal);
        spSubSize = a.findViewById(R.id.spSubSize);
        spSubPos = a.findViewById(R.id.spSubPos);
        spSubStack = a.findViewById(R.id.spSubStack);
        origVol = a.findViewById(R.id.audOrigVol);
        soundVol = a.findViewById(R.id.audSoundVol);
        previewSeek = a.findViewById(R.id.audPreviewSeek);
        etStart = a.findViewById(R.id.etAudStart);
        etShift = a.findViewById(R.id.etSubShift);
        cbBox = a.findViewById(R.id.cbSubBox);
        preview = a.findViewById(R.id.audPreview);
        picsName = a.findViewById(R.id.songPicsName);
        songOpts = a.findViewById(R.id.audSongOpts);
        slideOpts = a.findViewById(R.id.audSlideOpts);
        vocalStrRow = a.findViewById(R.id.audVocalStrRow);
        btnPicsClear = a.findViewById(R.id.btnSongPicsClear);
        spVocalStr = a.findViewById(R.id.spVocalStr);
        btnSongBg = a.findViewById(R.id.btnSongBg);
        btnSubColor = a.findViewById(R.id.btnSubColor);
        bgColor = prefs.getInt("songBgColor", BG_COLORS[Math.max(0, Math.min(BG_COLORS.length - 1, prefs.getInt("songBg", 0)))]);
        subColor = prefs.getInt("subColor", 0xFFFFFFFF);
        ColorPicker.paintButton(btnSongBg, bgColor, "Background colour: tap to change");
        ColorPicker.paintButton(btnSubColor, subColor, "Text colour: tap to change");
        btnSongBg.setOnClickListener(v -> ColorPicker.show(act, "Background colour", bgColor, c -> {
            bgColor = c; prefs.edit().putInt("songBgColor", c).apply();
            ColorPicker.paintButton(btnSongBg, c, "Background colour: tap to change"); refreshPreview(); }));
        btnSubColor.setOnClickListener(v -> ColorPicker.show(act, "Subtitle text colour", subColor, c -> {
            subColor = c; prefs.edit().putInt("subColor", c).apply();
            ColorPicker.paintButton(btnSubColor, c, "Text colour: tap to change"); refreshPreview(); }));
        spSongSize = a.findViewById(R.id.spSongSize);
        spSlidePer = a.findViewById(R.id.spSlidePer);
        spSlideTrans = a.findViewById(R.id.spSlideTrans);
        spLen = a.findViewById(R.id.spAudLen);
        lenRow = a.findViewById(R.id.audLenRow);
        cbZoom = a.findViewById(R.id.cbSlideZoom);

        spinner(spMode, "audMode", 0, new String[]{"Mix with the original sound", "Replace the original sound"});
        spinner(spQuality, "audQ", 1, new String[]{"Smaller file", "Balanced", "High quality"});
        spinner(spVocal, "audVocal", 0, new String[]{"Off", "On the video's or audio's own sound", "On the added sound"});
        spinner(spVocalStr, "vocalStr", 0, new String[]{"Normal", "Strong, removes more voice"});
        spinner(spSubSize, "subSize", 1, new String[]{"Small", "Medium", "Large"});
        spinner(spSubPos, "subPos3", 0, new String[]{"As in the file", "Always at the bottom", "Always at the top"});
        spinner(spSongSize, "songSize", 0, new String[]{"720p, smaller", "1080p, sharper"});
        spinner(spSlidePer, "slidePer", 0, new String[]{"Spread evenly over the audio", "Every 5 seconds", "Every 10 seconds", "Every 20 seconds", "Every 30 seconds"});
        spinner(spSlideTrans, "slideTrans", 0, new String[]{"Crossfade", "Slide", "None"});
        cbZoom.setChecked(prefs.getBoolean("slideZoom", true));
        cbZoom.setOnCheckedChangeListener((b, on) -> { prefs.edit().putBoolean("slideZoom", on).apply(); refreshPreview(); });
        spinner(spLen, "audLen", 2, new String[]{
                "Same as the video",
                "Same as the video, repeat the added sound to fill it",
                "Same as the added sound",
                "Until the last subtitle"});
        btnPicsClear.setOnClickListener(v -> { pictures.clear(); previewShow = null; picsName.setText("One picture, or several for a slideshow."); labels(); refreshPreview(); });
        picsName.setText("One picture, or several for a slideshow.");
        spinner(spSubStack, "subStack", 0, new String[]{"Two rows: newer line below", "Two rows: newer line above", "Exactly as in the file"});
        cbBox.setChecked(prefs.getBoolean("subBox", false));
        cbBox.setOnCheckedChangeListener((b, on) -> { prefs.edit().putBoolean("subBox", on).apply(); refreshPreview(); });

        SeekBar.OnSeekBarChangeListener vol = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { labels(); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        origVol.setOnSeekBarChangeListener(vol);
        soundVol.setOnSeekBarChangeListener(vol);
        previewSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { if (u) { previewMs = p; showPreviewTime(); } }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { refreshPreview(); }
        });
        etShift.setOnFocusChangeListener((v, has) -> { if (!has) refreshPreview(); });

        btnSoundClear.setOnClickListener(v -> { sound = null; soundMs = 0; soundName.setText("No sound added."); labels(); });
        btnSubsClear.setOnClickListener(v -> { subs = null; subsText = null; subsFile = null; subsName.setText("No subtitles."); labels(); });
        a.findViewById(R.id.btnAudQueue).setOnClickListener(v -> queue());
        videoName.setText("No video or audio chosen.");
        soundName.setText("No sound added.");
        subsName.setText("No subtitles.");
        labels();
    }

    private void spinner(Spinner s, String key, int def, String[] labels) {
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        s.setSelection(Math.min(prefs.getInt(key, def), labels.length - 1));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { prefs.edit().putInt(key, i).apply(); labels(); refreshPreview(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void labels() {
        boolean hasSound = sound != null;
        soundOpts.setVisibility(hasSound ? View.VISIBLE : View.GONE);
        btnSoundClear.setEnabled(hasSound);
        origRow.setVisibility(hasSound && spMode.getSelectedItemPosition() == 1 ? View.GONE : View.VISIBLE);
        origLabel.setText((songMode ? "Audio volume: " : "Video's own sound: ") + origVol.getProgress() + "%");
        songOpts.setVisibility(songMode ? View.VISIBLE : View.GONE);
        slideOpts.setVisibility(songMode && !pictures.isEmpty() ? View.VISIBLE : View.GONE);
        btnPicsClear.setEnabled(!pictures.isEmpty());
        vocalStrRow.setVisibility(spVocal.getSelectedItemPosition() != 0 ? View.VISIBLE : View.GONE);
        lenRow.setVisibility(!songMode && (hasSound || subs != null) ? View.VISIBLE : View.GONE);
        soundLabel.setText("Added sound: " + soundVol.getProgress() + "%");
        boolean hasSubs = subs != null;
        subOpts.setVisibility(hasSubs ? View.VISIBLE : View.GONE);
        btnSubsClear.setEnabled(hasSubs);
        srtOpts.setVisibility(hasSubs && !subs.ass ? View.VISIBLE : View.GONE);
        assNote.setVisibility(hasSubs && subs.ass ? View.VISIBLE : View.GONE);
        previewCard.setVisibility((hasSubs || songMode) && video != null ? View.VISIBLE : View.GONE);
    }

    // ---------------- choosing files ----------------
    public void setVideo(Uri u) {
        final String name = Compressor.displayName(act, u);
        if (isMidi(u, name)) {
            video = null;
            songMode = false;
            videoName.setText("✗  " + name + ": this is a MIDI file (music notes, not recorded sound). Turn it into audio in Tools › Change format first, then choose the result here.");
            labels();
            return;
        }
        video = u;
        previewShow = null;
        videoName.setText("🎬  " + name + "  (" + Compressor.mb(Compressor.sizeOf(act, u)) + ")");
        msg.setText("");
        exec.submit(() -> {
            try { if (mmr != null) mmr.release(); } catch (Exception ignored) {}
            mmr = new MediaMetadataRetriever();
            long d = 0;
            try {
                mmr.setDataSource(act, u);
                String s = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                d = s == null ? 0 : Long.parseLong(s);
            } catch (Exception e) { mmr = null; }
            boolean hasPicture = false;
            android.media.MediaExtractor ex = new android.media.MediaExtractor();
            try {
                ex.setDataSource(act, u, null);
                for (int i = 0; i < ex.getTrackCount(); i++) {
                    android.media.MediaFormat tf = ex.getTrackFormat(i);
                    String m = tf.getString(android.media.MediaFormat.KEY_MIME);
                    if (m != null && m.startsWith("video/")) hasPicture = true;
                    if (d <= 0 && tf.containsKey(android.media.MediaFormat.KEY_DURATION)) d = Math.max(d, tf.getLong(android.media.MediaFormat.KEY_DURATION) / 1000);   // e.g. fragmented MP4
                }
            } catch (Exception e) {
                hasPicture = true;   // let the export report the problem
            } finally {
                ex.release();
            }
            final long fd = d;
            final boolean song = !hasPicture;
            ui.post(() -> {
                if (video != u) return;
                videoMs = fd;
                songMode = song;
                previewShow = null;
                videoName.setText((song ? "♪  " : "🎬  ") + name + "  (" + Compressor.mb(Compressor.sizeOf(act, u)) + ")"
                        + (song ? "\nAudio without a picture: it will become a video with the background below." : ""));
                previewSeek.setMax((int) Math.max(1, Math.min(Integer.MAX_VALUE, fd)));
                labels();
                pickPreviewMoment();
            });
        });
    }

    private static boolean isMidi(Uri u, String name) {
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mid") || lower.endsWith(".midi") || lower.endsWith(".kar") || lower.endsWith(".rmi");
    }

    /** Background pictures for a song video (several = slideshow). */
    public void addPictures(List<Uri> uris) {
        pictures.addAll(uris);
        previewShow = null;
        List<String> names = new ArrayList<>();
        for (int i = 0; i < pictures.size() && i < 3; i++) names.add(Compressor.displayName(act, pictures.get(i)));
        picsName.setText(pictures.size() + (pictures.size() == 1 ? " picture: " : " pictures: ") + String.join(", ", names)
                + (pictures.size() > 3 ? " and " + (pictures.size() - 3) + " more" : ""));
        labels();
        pickPreviewMoment();
    }

    /** The song-video look chosen on screen. */
    private Slideshow.Opts slideOpts(Slideshow.Opts o) {
        o.color = bgColor;
        o.pictures.clear();
        o.pictures.addAll(pictures);
        o.perSec = new int[]{0, 5, 10, 20, 30}[Math.max(0, spSlidePer.getSelectedItemPosition())];
        o.trans = Math.max(0, spSlideTrans.getSelectedItemPosition());
        o.zoom = cbZoom.isChecked();
        o.height = spSongSize.getSelectedItemPosition() == 1 ? 1080 : 720;
        return o;
    }

    public void setSound(Uri u) {
        final String name = Compressor.displayName(act, u);
        String why = soundProblem(u, name);
        if (why != null) {
            sound = null;
            soundName.setText("✗  " + name + ": " + why);
            labels();
            return;
        }
        sound = u;
        soundMs = 0;
        soundName.setText("♪  " + name);
        msg.setText("");
        labels();
        exec.submit(() -> {
            long d = Compressor.durationMs(act, u);
            ui.post(() -> {
                if (sound != u) return;
                soundMs = d;
                if (d > 0) soundName.setText("♪  " + name + "  ·  " + CutTab.fmt(d));
            });
        });
    }

    /** Returns why a file can't be used as sound, or null if it looks fine. */
    private String soundProblem(Uri u, String name) {
        String lower = name.toLowerCase(Locale.US);
        String mime = act.getContentResolver().getType(u);
        if (lower.endsWith(".mid") || lower.endsWith(".midi") || lower.endsWith(".kar") || lower.endsWith(".rmi")
                || (mime != null && mime.contains("midi"))) {
            return "This is a MIDI file (music notes, not recorded sound). Turn it into audio in Tools › Change format first, then choose the result here.";
        }
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(act, u, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String m = ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/") && !m.contains("midi")) return null;
            }
            return "this file has no sound that can be used. Try an MP3, M4A, WAV or a video file.";
        } catch (Exception e) {
            return "this file couldn't be opened. Try an MP3, M4A, WAV or a video file.";
        } finally {
            ex.release();
        }
    }

    // ---------------- karaoke from a lyrics text + timed subtitles ----------------
    private Uri karaLyr, karaSrt;

    public void setKaraLyrics(Uri u) { karaLyr = u; karaShow(); }
    public void setKaraTimes(Uri u) { karaSrt = u; karaShow(); }

    private void karaShow() {
        String a = karaLyr == null ? "a. Lyrics: not chosen yet" : "a. Lyrics: ✓ " + Compressor.displayName(act, karaLyr),
                b = karaSrt == null ? "b. Timing: not chosen yet" : "b. Timing: ✓ " + Compressor.displayName(act, karaSrt);
        ((TextView) act.findViewById(R.id.karaNames)).setText(a + "\n" + b + (karaLyr != null && karaSrt != null ? "\nReady: press Make karaoke subtitles." : ""));
        if (karaLyr != null || karaSrt != null) act.findViewById(R.id.karaBox).setVisibility(View.VISIBLE);   // e.g. a file sent from the Library
        act.findViewById(R.id.btnKaraMake).setEnabled(karaLyr != null && karaSrt != null);
    }

    private void makeKaraoke() {
        final TextView km = act.findViewById(R.id.karaMsg);
        km.setText("Making karaoke subtitles…");
        final Uri lyr = karaLyr, srt = karaSrt;
        exec.submit(() -> {
            String result;
            Uri saved = null;
            try {
                String lyrName = Compressor.displayName(act, lyr), srtName = Compressor.displayName(act, srt);
                Subtitles st = Subtitles.parse(readText(srt), srtName);
                java.util.List<Double> starts = new java.util.ArrayList<>(), ends = new java.util.ArrayList<>();
                java.util.List<String> texts = new java.util.ArrayList<>();
                for (Subtitles.Event e : st.events) {
                    StringBuilder sb = new StringBuilder();
                    for (Subtitles.Line l : e.lines) { for (Subtitles.Seg g : l.segs) sb.append(g.text); sb.append(' '); }
                    starts.add(e.start / 1000.0);
                    ends.add(e.end / 1000.0);
                    texts.add(sb.toString());
                }
                Karaoke.Result r = Karaoke.timing(readText(lyr), starts, ends, texts);
                if (r.total < 2) throw new Exception("the lyrics file has no words");
                String base = Compressor.baseName(lyrName == null ? "Lyrics" : lyrName).replaceAll("(?i)\\s*\\((lyrics|transcript|subtitles)\\)$", "");
                String name = base + " (karaoke).ass", ass = MidiSynth.lyricsToAss(r.events, base);
                if (ass == null) throw new Exception("the lyrics are too short");
                saved = Folders.insert(act, name, "application/octet-stream", Folders.TRANSCRIPTS, true);
                if (saved == null) throw new Exception("storage unavailable");
                try (java.io.OutputStream o = act.getContentResolver().openOutputStream(saved)) {
                    if (o == null) throw new Exception("can't write the file");
                    o.write(((char) 0xFEFF + ass).getBytes(StandardCharsets.UTF_8));
                }
                android.content.ContentValues done = new android.content.ContentValues();
                done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                act.getContentResolver().update(saved, done, null, null);
                int pct = Math.round(r.matched * 100f / r.total);
                result = "Made " + name + ": " + pct + "% of the words were found in the timed subtitles; the rest are spread between them. "
                        + "Saved in " + Folders.place(act, Folders.TRANSCRIPTS) + ". It is now the subtitle file above; check it in the preview.";
            } catch (Exception e) {
                result = "Couldn't make karaoke subtitles: " + e.getMessage() + ".";
                saved = null;
            }
            final String fr = result;
            final Uri fs = saved;
            ui.post(() -> { km.setText(fr); if (fs != null) setSubtitles(fs); });
        });
    }

    public void setSubtitles(Uri u) {
        final String name = Compressor.displayName(act, u);
        subsName.setText("Reading " + name + "…");
        exec.submit(() -> {
            String text = null, err = null;
            Subtitles parsed = null;
            try {
                text = readText(u);
                parsed = Subtitles.parse(text, name);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String ft = text, fe = err;
            final Subtitles fp = parsed;
            ui.post(() -> {
                if (fp == null) {
                    subs = null;
                    subsText = null;
                    subsName.setText("Couldn't read " + name + ": " + fe);
                } else {
                    subs = fp;
                    subsText = ft;
                    subsFile = name;
                    subsName.setText("💬  " + name + "  ·  " + fp.events.size() + " lines, ends at " + CutTab.fmt(fp.lastEnd())
                            + (fp.karaoke ? "  ·  karaoke timing found 🎤" : ""));
                }
                labels();
                pickPreviewMoment();
            });
        });
    }

    /** Read a text file, honouring UTF-8 / UTF-16 byte-order marks. */
    private String readText(Uri u) throws Exception {
        try (InputStream in = act.getContentResolver().openInputStream(u)) {
            if (in == null) throw new Exception("can't open the file");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 20 * 1024 * 1024) throw new Exception("file is too large to be subtitles");
            }
            byte[] b = bo.toByteArray();
            Charset cs = StandardCharsets.UTF_8;
            int skip = 0;
            if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) { cs = StandardCharsets.UTF_16LE; skip = 2; }
            else if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) { cs = StandardCharsets.UTF_16BE; skip = 2; }
            else if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) skip = 3;
            return new String(b, skip, b.length - skip, cs);
        }
    }

    // ---------------- preview ----------------
    private long shiftMs() {
        try {
            String s = etShift.getText().toString().trim().replace(',', '.');
            return s.isEmpty() ? 0 : Math.round(Double.parseDouble(s) * 1000);
        } catch (Exception e) {
            return 0;
        }
    }

    private void pickPreviewMoment() {
        if (video == null || (subs == null && !songMode)) return;
        long t = subs == null || subs.events.isEmpty() ? 0 : subs.events.get(0).start + shiftMs() + 600;
        previewMs = Math.max(0, videoMs > 0 ? Math.min(videoMs - 1, t) : t);
        previewSeek.setProgress((int) previewMs);
        refreshPreview();
    }

    private void showPreviewTime() { previewTime.setText(CutTab.fmt(previewMs) + (videoMs > 0 ? " / " + CutTab.fmt(videoMs) : "")); }

    private void applySrtLook(Subtitles s) {
        s.srtSize = spSubSize.getSelectedItemPosition();
        s.srtTop = false;
        s.posMode = Math.max(0, spSubPos.getSelectedItemPosition());
        s.srtBox = cbBox.isChecked();
        s.srtColor = subColor;
        s.stack = new int[]{1, 2, 0}[spSubStack.getSelectedItemPosition()];
    }

    private void refreshPreview() {
        if (video == null || (subs == null && !songMode)) return;
        if (!songMode && mmr == null) return;
        showPreviewTime();
        if (subs != null) applySrtLook(subs);
        final Subtitles s = subs;
        final long t = previewMs, shift = shiftMs(), dur = videoMs;
        final int seq = ++previewSeq;
        if (songMode) {
            final Slideshow.Opts po = slideOpts(new Slideshow.Opts());   // a fresh copy: the screen may change it meanwhile
            exec.submit(() -> {
                if (seq != previewSeq) return;
                Slideshow show = previewShow;
                if (show == null || !show.samePictures(po)) { show = new Slideshow(act, po, dur); previewShow = show; }
                else show.setOpts(po);
                Bitmap out = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(out);
                show.draw(c, 960, 540, t, s != null && !po.pictures.isEmpty());
                if (s != null) SubtitleRenderer.draw(c, 960, 540, t - shift, s);
                ui.post(() -> { if (seq == previewSeq) preview.setImageBitmap(out); });
            });
            return;
        }
        exec.submit(() -> {
            if (seq != previewSeq || mmr == null) return;
            Bitmap frame = null;
            try { frame = mmr.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 960, 960); } catch (Exception ignored) {}
            if (frame == null) return;
            Bitmap out = frame.copy(Bitmap.Config.ARGB_8888, true);
            SubtitleRenderer.draw(new Canvas(out), out.getWidth(), out.getHeight(), t - shift, s);
            ui.post(() -> { if (seq == previewSeq) preview.setImageBitmap(out); });
        });
    }

    // ---------------- queue ----------------
    /** "1:30", "0:05", "1:02:00" or plain seconds → milliseconds. */
    static long parseTime(String s) {
        s = s.trim();
        if (s.isEmpty()) return 0;
        long total = 0;
        for (String part : s.split(":")) total = total * 60 + Long.parseLong(part.trim());
        return total * 1000;
    }

    private void queue() {
        if (video == null) { msg.setText("Choose a video first."); return; }
        int vocal = spVocal.getSelectedItemPosition();
        if (vocal == 2 && sound == null) { msg.setText("“Reduce vocals on the added sound” needs a sound. Add one, or choose the video's own sound."); return; }
        if (!songMode && sound == null && subsText == null && vocal == 0) { msg.setText("Add a sound, a subtitle file, or turn on vocal reduction."); return; }
        long start = 0;
        if (sound != null) {
            try { start = parseTime(etStart.getText().toString()); } catch (Exception e) { msg.setText("Write the start time in minutes and seconds, like 1:30."); return; }
        }
        Subtitles jobSubs = null;
        if (subsText != null) {
            try { jobSubs = Subtitles.parse(subsText, subsFile); } catch (Exception e) { msg.setText("The subtitle file couldn't be read: " + e.getMessage()); return; }
            applySrtLook(jobSubs);   // this job keeps today's look even if you change settings later
        }

        Compressor.Overlay o = new Compressor.Overlay();
        o.video = video;
        o.sound = sound;
        o.replace = sound != null && spMode.getSelectedItemPosition() == 1;
        o.origVolume = origVol.getProgress() / 100f;
        o.soundVolume = soundVol.getProgress() / 100f;
        o.soundStartMs = start;
        int len = spLen.getSelectedItemPosition();
        if (sound == null && (len == 1 || len == 2)) len = 0;
        if (jobSubs == null && len == 3) len = 0;
        o.loop = len == 1;
        o.vocalCut = vocal;
        o.vocalStrong = vocal != 0 && spVocalStr.getSelectedItemPosition() == 1;
        if (songMode) o.song = slideOpts(new Slideshow.Opts());
        else if (len == 2 && soundMs > 0) {   // as long as the added sound: cut the video, or repeat it
            long end = Math.max(1000, soundMs - start);
            if (videoMs <= 0 || end < videoMs) o.endMs = end;
            else if (end > videoMs + 300) o.repeatToMs = end;
        } else if (len == 3) {   // until the last subtitle
            long end = jobSubs.lastEnd() + shiftMs() + 500;
            if (videoMs > 0 && end > videoMs + 300) o.repeatToMs = end;
        }
        o.subs = jobSubs;
        o.subShiftMs = shiftMs();

        String name = Compressor.displayName(act, video);
        String tag = jobSubs != null && vocal != 0 ? " (videoke)" : songMode ? (jobSubs != null ? " (lyric video)" : " (video)")
                : jobSubs != null ? " (subtitled)" : sound != null ? " (with audio)" : " (vocals reduced)";
        List<String> what = new ArrayList<>();
        if (songMode) what.add("makes a video from the audio" + (pictures.size() > 1 ? " with a " + pictures.size() + "-picture slideshow"
                : pictures.size() == 1 ? " with your picture" : ""));
        if (sound != null) what.add((o.replace ? "replaces sound with " : "adds ") + Compressor.displayName(act, sound) + (o.loop ? ", repeating" : ""));
        if (o.endMs > 0) what.add("ends with the added sound at " + CutTab.fmt(o.endMs));
        if (o.repeatToMs > 0) what.add("repeats the video to " + CutTab.fmt(o.repeatToMs) + (len == 3 ? ", the last subtitle" : ", the length of the added sound"));
        if (vocal != 0) what.add(o.vocalStrong ? "removes vocals strongly" : "reduces vocals");
        if (jobSubs != null) what.add("burns in " + subsFile + (jobSubs.karaoke ? " as karaoke" : "")
                + (o.subShiftMs != 0 ? String.format(Locale.US, ", shifted %+.1f s", o.subShiftMs / 1000.0) : ""));

        CompressService.Job j = new CompressService.Job();
        j.kind = CompressService.KIND_OVERLAY;
        j.uri = video;
        j.overlay = o;
        j.name = name;
        j.outName = Compressor.baseName(name) + tag + ".mp4";
        j.inBytes = Compressor.sizeOf(act, video);
        j.quality = new String[]{"small", "balanced", "high"}[spQuality.getSelectedItemPosition()];
        String d = String.join(", ", what);
        j.detail = d.isEmpty() ? "" : Character.toUpperCase(d.charAt(0)) + d.substring(1);
        j.sources.add(video);
        if (sound != null) j.sources.add(sound);
        if (songMode) j.sources.addAll(pictures);
        List<CompressService.Job> list = new ArrayList<>();
        list.add(j);
        CompressService.enqueueJobs(act, list);
        reset();   // ready for the next one
        msg.setText("Added to the queue. Cleared for the next one."
                + (jobSubs != null || songMode ? " The picture is drawn frame by frame, so this takes about as long as compressing." : ""));
    }

    /** Start over: nothing chosen, and the one-off choices (start time, shift, volumes) back to how they start.
     *  Kept settings (quality, colours, subtitle size…) stay. */
    public void reset() {
        previewSeq++;
        video = null; songMode = false; videoMs = 0; previewMs = 0; previewShow = null;
        sound = null; soundMs = 0;
        subs = null; subsText = null; subsFile = null;
        pictures.clear();
        karaLyr = null; karaSrt = null;
        videoName.setText("No video or audio chosen.");
        soundName.setText("No sound added.");
        subsName.setText("No subtitles.");
        picsName.setText("One picture, or several for a slideshow.");
        etStart.setText("0:00");
        etShift.setText("0");
        origVol.setProgress(100);
        soundVol.setProgress(100);
        preview.setImageDrawable(null);
        ((TextView) act.findViewById(R.id.karaMsg)).setText("");
        karaShow();
        msg.setText("");
        labels();
    }

    public void destroy() {
        exec.submit(() -> { try { if (mmr != null) mmr.release(); } catch (Exception ignored) {} });
        exec.shutdown();
    }
}
