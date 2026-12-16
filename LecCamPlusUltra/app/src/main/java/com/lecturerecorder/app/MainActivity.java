package com.lecturerecorder.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_PERMS = 10, REQ_CAPTURE = 11, REQ_PICK = 12,
            REQ_CUT_ADD = 13, REQ_AUD_VIDEO = 14, REQ_AUD_SOUND = 15, REQ_AUD_SUBS = 16, REQ_AUD_PICS = 17, REQ_CONV = 18, REQ_DEST = 19, REQ_PICS_VID = 20, REQ_STT = 21, REQ_JOIN = 22, REQ_KARA_LYR = 23, REQ_KARA_SRT = 24, REQ_REC_DEST = 25, REQ_VIDEOS = 26, REQ_TRANS = 27, REQ_STUDY = 28;

    // Recording presets: label, short side (px), fps, video bitrate, audio bitrate
    private static final String[] PRESET_LABELS = {
            "Slides saver: 720p, 5 fps",
            "Balanced: 720p, 10 fps",
            "Small text: 1080p, 10 fps",
            "Videos in lecture: 720p, 30 fps",
            "Smooth: 720p, 20 fps",
            "Sharp videos: 1080p, 30 fps",
            "Extra smooth: 720p, 60 fps",
            "Best quality: full screen, 30 fps",
            "Movie-like: 720p, 24 fps"};
    private static final int[][] PRESETS = {
            {720, 5, 350_000, 48_000},
            {720, 10, 600_000, 48_000},
            {1080, 10, 1_200_000, 64_000},
            {720, 30, 1_800_000, 64_000},
            {720, 20, 1_300_000, 64_000},
            {1080, 30, 3_000_000, 64_000},
            {720, 60, 2_800_000, 64_000},
            {1440, 30, 8_000_000, 128_000},
            {720, 24, 1_500_000, 64_000}};

    private static final int[] TAB_IDS = {R.id.tabRecord, R.id.tabCompress, R.id.tabConvert, R.id.tabCut, R.id.tabAudio, R.id.tabLibrary, R.id.tabQueue, R.id.tabSettings,
            R.id.tabToolList, R.id.tabText, R.id.tabSlides, R.id.tabStudy};
    /** The four tabs at the bottom: Record, Tools (Compress, Convert, Cut, Merge), Library, Queue. */
    private static final int[] BOTTOM = {R.id.tab0, R.id.tabTools, R.id.tabLib, R.id.tab4};
    private static final int TAB_COMPRESS = 1, TAB_FORMAT = 2, TAB_EDIT = 3, TAB_SOUND = 4, TAB_LIBRARY = 5, TAB_QUEUE = 6, TAB_SETTINGS = 7,
            TAB_TOOLS = 8, TAB_TEXT = 9, TAB_SLIDES = 10, TAB_STUDY = 11;   // TAB_TOOLS: the list of tools; the others after it are tools too
    /** A tool's screen (reached from Tools), and its name in the bar above it. */
    private static String toolName(int t) {
        switch (t) {
            case TAB_COMPRESS: return "Compress";
            case TAB_FORMAT: return "Change format";
            case TAB_EDIT: return "Edit videos";
            case TAB_SOUND: return "Sound & subtitles";
            case TAB_TEXT: return "Transcripts & translation";
            case TAB_SLIDES: return "Slides & handouts";
            case TAB_STUDY: return "Study notes (AI)";
            default: return null;
        }
    }
    private int tab = 0;

    private TextView status, timer, sizeNow, recMsg, est, saved, cMsg, meterTxt;
    private View queueEmpty, meterRow;
    private ProgressBar meter, gbar;
    private LinearLayout toastBox;
    private long quietSince = 0;
    private final java.util.Set<Long> seenFinished = new java.util.HashSet<>(), openErrors = new java.util.HashSet<>();
    private boolean firstQueuePass = true;
    private View dot;
    private LinearLayout queueList;
    private Button btnStart, btnPause, btnStop, btnPick, btnClear, btnCancelAll, btnTheme;
    private Spinner spPreset, spCodec, spAudio, spSplit, spCq, spCres, spCfps, spRecWhat, spStopAfter;
    private long startAtMs = 0;   // 0 = right away
    private EditText etTarget, etRecName;
    private TextView destText, markList;
    private EditText etNote;
    private View recMarks;
    private int marksShown = -1;
    private View targetRow;
    private CheckBox cbNoAudio, cbDenoise, cbLevel;
    private Spinner spCspeed;
    private String queueSig = "";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Updater updater;
    private CutTab cutTab;
    private AudioTab audioTab;
    private ConvertTab convertTab;
    private StudyTab studyTab;
    private LibraryTab libraryTab;
    private JoinTab joinTab;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        tintTagged(findViewById(android.R.id.content));   // icons tagged "tint:red" etc. (android:tint in XML trips a support-library lint rule)
        prefs = getSharedPreferences("settings", MODE_PRIVATE);

        status = findViewById(R.id.status);
        timer = findViewById(R.id.timer);
        sizeNow = findViewById(R.id.sizeNow);
        recMsg = findViewById(R.id.recMsg);
        est = findViewById(R.id.est);
        saved = findViewById(R.id.saved);
        dot = findViewById(R.id.dot);
        btnStart = findViewById(R.id.btnStart);
        btnPause = findViewById(R.id.btnPause);
        btnStop = findViewById(R.id.btnStop);
        spPreset = findViewById(R.id.spPreset);
        spCodec = findViewById(R.id.spCodec);
        spAudio = findViewById(R.id.spAudio);
        spSplit = findViewById(R.id.spSplit);

        queueEmpty = findViewById(R.id.queueEmpty);
        meterRow = findViewById(R.id.meterRow);
        meter = findViewById(R.id.meter);
        meterTxt = findViewById(R.id.meterTxt);
        gbar = findViewById(R.id.gbar);
        toastBox = findViewById(R.id.toastBox);
        findViewById(R.id.qGoRecord).setOnClickListener(v -> showTab(0));
        findViewById(R.id.qGoTools).setOnClickListener(v -> showTab(TAB_TOOLS));
        findViewById(R.id.btnTour).setOnClickListener(v -> tour(0));
        findViewById(R.id.stageGo).setOnClickListener(v -> {
            List<Uri> us = stageUris;
            int req = stageReq;
            stageTab = -1;
            showStage();
            if (us != null) deliver(req, us);   // with the settings now on the screen
        });
        findViewById(R.id.stageX).setOnClickListener(v -> { stageTab = -1; stageUris = null; showStage(); });
        queueList = findViewById(R.id.queueList);
        cMsg = findViewById(R.id.cMsg);
        btnPick = findViewById(R.id.btnPick);
        btnClear = findViewById(R.id.btnClear);
        btnCancelAll = findViewById(R.id.btnCancelAll);
        btnTheme = findViewById(R.id.btnTheme);
        spCq = findViewById(R.id.spCq);
        spCres = findViewById(R.id.spCres);
        spCfps = findViewById(R.id.spCfps);
        etTarget = findViewById(R.id.etTarget);
        etRecName = findViewById(R.id.etRecName);
        etNote = findViewById(R.id.etNote);
        markList = findViewById(R.id.markList);
        recMarks = findViewById(R.id.recMarks);
        findViewById(R.id.btnMark).setOnClickListener(v -> mark(null));
        findViewById(R.id.btnNote).setOnClickListener(v -> mark(etNote.getText().toString()));
        etNote.setOnEditorActionListener((v, id, ev) -> { mark(etNote.getText().toString()); return true; });
        recoverInterruptedRecordings();
        new Thread(() -> Folders.cleanUp(getApplicationContext()), "clean-up").start();   // unfinished files left on a removed card
        showVersion();
        destText = findViewById(R.id.destText);
        findViewById(R.id.btnDestPick).setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_DEST);
        });
        findViewById(R.id.btnDestDefault).setOnClickListener(v -> setDestination(null));
        findViewById(R.id.btnRecDestPick).setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQ_REC_DEST));
        findViewById(R.id.btnRecDestDefault).setOnClickListener(v -> setRecDestination(null));
        updateRecDestination();
        {   // how many queue jobs run side by side (transcripts always run alone)
            Spinner spPar = findViewById(R.id.spParallel);
            ArrayAdapter<String> pa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[]{"1 at a time", "2 at a time", "3 at a time, for strong phones"});
            pa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spPar.setAdapter(pa);
            spPar.setSelection(Math.max(0, Math.min(2, prefs.getInt("parallel", 1))));
            spPar.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (prefs.getInt("parallel", 1) == pos) return;
                    prefs.edit().putInt("parallel", pos).apply();
                    if (CompressService.active) startService(new Intent(MainActivity.this, CompressService.class).setAction(CompressService.ACTION_RUN));
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
        }
        android.widget.CheckBox cbSort = findViewById(R.id.cbSortFolders);
        cbSort.setChecked(Folders.sorted(this));
        cbSort.setOnCheckedChangeListener((cbx, on) -> { prefs.edit().putBoolean("sortFolders", on).apply(); updateDestination(); });
        updateDestination();
        etRecName.setText(prefs.getString("recName", ""));
        targetRow = findViewById(R.id.targetRow);
        cbNoAudio = findViewById(R.id.cbNoAudio);
        cbDenoise = findViewById(R.id.cbDenoise);
        cbLevel = findViewById(R.id.cbLevel);
        spCspeed = findViewById(R.id.spCspeed);
        setup(spCspeed, "cspeed", 0, new String[]{"Normal speed", "1.25× faster", "1.5× faster", "1.75× faster", "2× faster"});
        cbDenoise.setChecked(prefs.getBoolean("denoise", false));
        cbLevel.setChecked(prefs.getBoolean("level", false));
        cbDenoise.setOnCheckedChangeListener((cbx, on) -> prefs.edit().putBoolean("denoise", on).apply());
        cbLevel.setOnCheckedChangeListener((cbx, on) -> prefs.edit().putBoolean("level", on).apply());
        setupMyPresets();
        setup(findViewById(R.id.spTurn), "turn", 0, new String[]{"New part that fills the screen, stitched into one video afterwards", "Keep one video, picture shrinks to fit", "New part that fills the screen, kept as separate files"});
        fold(R.id.recMoreBtn, R.id.recMore);
        fold(R.id.compMoreBtn, R.id.compMore);
        fold(R.id.cutMoreBtn, R.id.cutMore);
        final Button btnTips = findViewById(R.id.btnTips);
        applyTips(prefs.getBoolean("tips", false));
        btnTips.setOnClickListener(v -> { boolean on = !prefs.getBoolean("tips", false); prefs.edit().putBoolean("tips", on).apply(); applyTips(on); });
        final EditText etTpl = findViewById(R.id.etNameTpl);
        final TextView tplNote = findViewById(R.id.nameTplNote);
        final String tplHelp = "";
        etTpl.setText(prefs.getString("nameTpl", ""));
        Runnable tplEx = () -> {
            String t = etTpl.getText().toString().trim();
            tplNote.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
            tplNote.setText(tplHelp + (t.isEmpty() ? "" : "Example: " + Naming.apply(t, "Week 3 class", "compressed", ".mp4")
                    + (t.matches("(?is).*\\{(name|date|time)\\}.*") ? "" : "\nEvery file will get this same name; duplicates are numbered, so nothing is replaced. Add {name} or {date} {time} to tell them apart.")));
        };
        tplEx.run();
        etTpl.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { prefs.edit().putString("nameTpl", e.toString()).apply(); tplEx.run(); }
        });

        setup(spPreset, "preset", 1, PRESET_LABELS);
        fillSubjects();
        setup(spCodec, "codec", 0, new String[]{"H.264, plays everywhere", "HEVC, about 40% smaller"});
        setup(spAudio, "audio", 1, new String[]{"No sound", "Phone audio", "Microphone", "Phone audio + microphone"});
        setup(spSplit, "split", 2, new String[]{"Don't split", "Every 30 minutes", "Every 60 minutes"});
        spRecWhat = findViewById(R.id.spRecWhat);
        spStopAfter = findViewById(R.id.spStopAfter);
        setup(spRecWhat, "recWhat", 0, new String[]{"Screen and sound", "Sound only"});
        setup(spStopAfter, "stopAfter", 0, new String[]{"Don't stop automatically", "30 minutes", "45 minutes", "1 hour", "1 hour 30 minutes", "2 hours", "3 hours", "4 hours"});
        findViewById(R.id.btnStartAt).setOnClickListener(v -> pickStartTime());
        findViewById(R.id.btnStartNow).setOnClickListener(v -> { startAtMs = 0; showStartTime(); });
        setup(spCq, "cq", 1, new String[]{"Smaller file", "Balanced", "High quality", "Target file size…"});
        setup(spCres, "cres", 2, new String[]{"Keep original", "1080p", "720p", "480p", "360p"});
        setup(spCfps, "cfps", 0, new String[]{"Keep original", "30 fps", "15 fps", "10 fps, slides", "5 fps, still slides"});
        etTarget.setText(String.valueOf(prefs.getInt("target", 100)));

        btnStart.setOnClickListener(v -> startFlow());
        btnPause.setOnClickListener(v -> sendToService(RecorderService.paused ? RecorderService.ACTION_RESUME : RecorderService.ACTION_PAUSE));
        btnStop.setOnClickListener(v -> sendToService(RecorderService.ACTION_STOP));
        btnPick.setOnClickListener(v -> pick(REQ_PICK, true, false));
        btnClear.setOnClickListener(v -> { CompressService.clearFinished(); queueSig = ""; renderQueue(); });
        btnCancelAll.setOnClickListener(v -> startService(new Intent(this, CompressService.class).setAction(CompressService.ACTION_CANCEL_ALL)));

        cutTab = new CutTab(this, prefs);
        updater = new Updater(this, prefs);   // Settings › Updates, and a check when the app opens
        audioTab = new AudioTab(this, prefs);
        findViewById(R.id.btnCutAdd).setOnClickListener(v -> pick(REQ_CUT_ADD, true, false));
        convertTab = new ConvertTab(this, prefs);
        studyTab = new StudyTab(this, prefs);
        libraryTab = new LibraryTab(this);
        joinTab = new JoinTab(this, v -> pick(REQ_JOIN, true, false));
        for (int[] k : new int[][]{{R.id.btnKaraLyr, REQ_KARA_LYR}, {R.id.btnKaraSrt, REQ_KARA_SRT}}) {
            final int req = k[1];
            findViewById(k[0]).setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), req));   // .txt, .srt, .vtt and .ass often have no proper type
        }
        findViewById(R.id.btnConvPick).setOnClickListener(v -> pick(REQ_CONV, true, true));
        findViewById(R.id.btnPicsPick).setOnClickListener(v -> pick(REQ_PICS_VID, true, false));
        findViewById(R.id.btnSttPick).setOnClickListener(v -> pick(REQ_STT, true, true));
        findViewById(R.id.btnTrPick).setOnClickListener(v -> pick(REQ_TRANS, true, false));
        findViewById(R.id.btnAiPick).setOnClickListener(v -> pick(REQ_STUDY, true, false));
        findViewById(R.id.btnSongPics).setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_AUD_PICS);
        });
        findViewById(R.id.btnAudVideo).setOnClickListener(v -> pick(REQ_AUD_VIDEO, false, true));   // a video, or a song to turn into one
        findViewById(R.id.btnAudSound).setOnClickListener(v -> pick(REQ_AUD_SOUND, false, true));
        findViewById(R.id.btnAudSubs).setOnClickListener(v -> {
            // subtitle files have many different (or no) MIME types, so allow any file
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, REQ_AUD_SUBS);
        });

        findViewById(R.id.tab0).setOnClickListener(v -> showTab(0));
        findViewById(R.id.tabTools).setOnClickListener(v -> showTab(TAB_TOOLS));
        int[][] tiles = {{R.id.tileCompress, TAB_COMPRESS}, {R.id.tileEdit, TAB_EDIT}, {R.id.tileText, TAB_TEXT},
                {R.id.tileSlides, TAB_SLIDES}, {R.id.tileStudy, TAB_STUDY}, {R.id.tileSound, TAB_SOUND}, {R.id.tileFormat, TAB_FORMAT}};
        for (int[] t : tiles) findViewById(t[0]).setOnClickListener(v -> showTab(t[1]));
        findViewById(R.id.btnAllTools).setOnClickListener(v -> showTab(TAB_TOOLS));
        findViewById(R.id.btnToolReset).setOnClickListener(v -> startOver(tab));
        View.OnClickListener said = v -> { showTab(TAB_LIBRARY); if (libraryTab != null) libraryTab.searchSaidMode(); };
        findViewById(R.id.btnToolsSaid).setOnClickListener(said);
        findViewById(R.id.btnTextSaid).setOnClickListener(said);
        findViewById(R.id.tabLib).setOnClickListener(v -> showTab(TAB_LIBRARY));
        findViewById(R.id.tab4).setOnClickListener(v -> showTab(TAB_QUEUE));
        findViewById(R.id.btnSettings).setOnClickListener(v -> showTab(TAB_SETTINGS));
        ((android.widget.ImageButton) findViewById(R.id.btnSettings)).setImageTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.ink)));   // in code: android:tint trips a support-library lint rule
        setupTheme();
        showTab(prefs.getInt("tab", 0));
        offerSavedQueue();
        if (!prefs.getBoolean("tourDone", false)) ui.postDelayed(() -> tour(0), 400);

        handleShare(getIntent());
        updateEstimate();
        tick();
        if (SelfTest.wanted(this)) {   // the emulator check on GitHub (test builds only)
            int[] all = new int[TAB_IDS.length];
            for (int i = 0; i < all.length; i++) all[i] = i;
            SelfTest.run(this, all, this::showTab);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    private void setup(Spinner s, String key, int def, String[] labels) {
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(Math.min(prefs.getInt(key, def), labels.length - 1));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                prefs.edit().putInt(key, pos).apply();
                updateEstimate();
                targetRow.setVisibility(spCq.getSelectedItemPosition() == 3 ? View.VISIBLE : View.GONE);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    // ======================= TABS & THEME =======================

    private void showTab(int t) {
        t = Math.max(0, Math.min(TAB_IDS.length - 1, t));
        if (stageTab >= 0 && t != stageTab && (toolName(t) != null || t == TAB_TOOLS)) { stageTab = -1; stageUris = null; }   // it was left for another tool
        tab = t;
        boolean tool = toolName(tab) != null;
        prefs.edit().putInt("tab", tab).apply();
        for (int i = 0; i < TAB_IDS.length; i++) findViewById(TAB_IDS[i]).setVisibility(i == tab ? View.VISIBLE : View.GONE);
        int on = tab == 0 ? 0 : tool || tab == TAB_TOOLS ? 1 : tab == TAB_LIBRARY ? 2 : tab == TAB_QUEUE ? 3 : -1;
        for (int i = 0; i < BOTTOM.length; i++) {
            TextView tb = findViewById(BOTTOM[i]);
            int c = getColor(i == on ? R.color.red : R.color.mute);
            tb.setTextColor(c);
            tb.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(c));
            tb.setSelected(i == on);
        }
        ((android.widget.ImageButton) findViewById(R.id.btnSettings)).setImageTintList(android.content.res.ColorStateList.valueOf(getColor(tab == TAB_SETTINGS ? R.color.red : R.color.ink)));
        findViewById(R.id.toolBar).setVisibility(tool ? View.VISIBLE : View.GONE);
        if (tool) ((TextView) findViewById(R.id.toolTitle)).setText(toolName(tab));
        if (tab == TAB_LIBRARY && libraryTab != null) libraryTab.refresh();
        showStage();
    }

    private void updateTabBadge() {
        int run = CompressService.count(CompressService.RUNNING), wait = CompressService.count(CompressService.QUEUED), n = run + wait;
        TextView q = findViewById(R.id.tab4);
        q.setText(run > 0 ? run + " working…" : wait > 0 ? wait + " waiting" : "Queue");   // like a badge: what's going on, at a glance
        q.setContentDescription(n > 0 ? "Queue, " + n + (n == 1 ? " job" : " jobs") + " waiting or running" : "Queue");
        TextView r = findViewById(R.id.tab0);
        r.setText(RecorderService.recording ? "Recording" : "Record");
        int o = CompressService.overall();
        gbar.setVisibility(o >= 0 ? View.VISIBLE : View.GONE);
        if (o >= 0) gbar.setProgress(o);
    }

    /** The main action of a screen is red; everything else is a plain button. */
    /** Back from a tool's screen goes to the list of tools. */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (toolName(tab) != null) { showTab(TAB_TOOLS); return; }
        super.onBackPressed();
    }

    /** Tints every icon tagged "tint:COLOUR" (a colour resource name) under v. */
    void tintTagged(View v) {
        if (v instanceof android.widget.ImageView && v.getTag() instanceof String && ((String) v.getTag()).startsWith("tint:")) {
            String c = ((String) v.getTag()).substring(5);
            int id = "red".equals(c) ? R.color.red : "mute".equals(c) ? R.color.mute : R.color.ink;
            ((android.widget.ImageView) v).setImageTintList(android.content.res.ColorStateList.valueOf(getColor(id)));
        }
        if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) tintTagged(((android.view.ViewGroup) v).getChildAt(i));
    }

    static void primary(Button b, boolean main) {
        if (b == null) return;
        b.setBackgroundResource(main ? R.drawable.btn_red : R.drawable.btn);
        b.setTextColor(main ? 0xFFFFFFFF : b.getContext().getColor(R.color.ink));
    }

    // ======================= FIRST-RUN TOUR =======================

    private static final String[][] TOUR = {
            {"Record", "Tap Record to capture the screen and its sound during a class. While it records, you can add bookmarks and notes, also from the notification."},
            {"Tools", "Pick what you'd like to do: compress, edit videos, write down and translate what was said, save the slides, add sound or subtitles, or change a file's format. “‹ All tools” brings you back to this list."},
            {"Library and Queue", "Files you make are processed in the Queue, in the background. Everything is saved in Documents › LecCamPlusUltra and listed in the Library."}};

    private void tour(int step) {
        if (step >= TOUR.length) { prefs.edit().putBoolean("tourDone", true).apply(); return; }
        showTab(step == 0 ? 0 : step == 1 ? TAB_TOOLS : TAB_LIBRARY);
        new AlertDialog.Builder(this)
                .setTitle(TOUR[step][0] + "  ·  " + (step + 1) + " of " + TOUR.length)
                .setMessage(TOUR[step][1])
                .setCancelable(false)
                .setPositiveButton(step == TOUR.length - 1 ? "Get started" : "Next", (d, w) -> {
                    if (step == TOUR.length - 1) { prefs.edit().putBoolean("tourDone", true).apply(); showTab(0); }
                    else tour(step + 1);
                })
                .setNegativeButton(step == TOUR.length - 1 ? null : "Skip", (d, w) -> { prefs.edit().putBoolean("tourDone", true).apply(); showTab(0); })
                .show();
    }

    /** Android 12+: let the user force dark or light for this app. Older phones follow the system setting. */
    private void setupTheme() {
        if (Build.VERSION.SDK_INT < 31) { findViewById(R.id.themeRow).setVisibility(View.GONE); return; }
        final UiModeManager um = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        final int[] modes = {UiModeManager.MODE_NIGHT_AUTO, UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO};
        final String[] names = {"Automatic", "Dark", "Light"};
        int cur = prefs.getInt("theme", 0);
        btnTheme.setText(names[cur]);
        btnTheme.setOnClickListener(v -> {
            int next = (prefs.getInt("theme", 0) + 1) % modes.length;
            prefs.edit().putInt("theme", next).apply();
            btnTheme.setText(names[next]);
            um.setApplicationNightMode(modes[next]);   // the screen redraws in the new theme
        });
    }

    // ======================= RECORDER =======================

    private int[] preset() { return PRESETS[spPreset.getSelectedItemPosition()]; }

    private void updateEstimate() {
        if (spPreset == null || spCodec == null || spAudio == null || est == null) return;
        int[] p = preset();
        boolean hevc = spCodec.getSelectedItemPosition() == 1;
        boolean soundOnly = spRecWhat != null && spRecWhat.getSelectedItemPosition() == 1;
        int v = soundOnly ? 0 : (int) (p[2] * (hevc ? 0.65 : 1.0));
        int a = spAudio.getSelectedItemPosition() == 0 ? 0 : p[3];
        if (v + a == 0) { est.setText("Choose a sound source to record sound only."); return; }
        double mbHr = (v + a) * 3600.0 / 8 / 1e6;
        long free = 0;
        try { free = new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes(); } catch (Exception ignored) {}
        String room = free > 0 ? String.format(Locale.US, " Free space: %s (room for about %d hours).", Compressor.mb(free), (long) (free / 1e6 / mbHr)) : "";
        est.setText(String.format(Locale.US, "Estimated size: about %d MB per hour (less when slides are still).%s", Math.round(mbHr), room));
    }

    private void startFlow() {
        recMsg.setText("");
        boolean soundOnly = spRecWhat.getSelectedItemPosition() == 1;
        if (soundOnly && spAudio.getSelectedItemPosition() == 0) { recMsg.setText("Sound only needs a sound source: choose Microphone or Phone audio under Sound."); return; }
        if (startAtMs > 0 && startAtMs < System.currentTimeMillis()) { startAtMs = 0; showStartTime(); recMsg.setText("That start time has passed, so recording starts right away."); }
        List<String> need = new ArrayList<>();
        if (spAudio.getSelectedItemPosition() != 0 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) { requestPermissions(need.toArray(new String[0]), REQ_PERMS); return; }
        if (spAudio.getSelectedItemPosition() != 0 && RecorderService.inCall(this)) {
            // a call (Zoom, Meet, Teams, a phone call) is going on: Android won't let us record its sound
            new AlertDialog.Builder(this).setTitle("A call is using the sound")
                    .setMessage(RecorderService.CALL_NOTE + "\n\nThe screen can still be recorded, without the call's sound.")
                    .setPositiveButton("Record without sound", (d, w) -> askCapture())
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        askCapture();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_VIDEOS) {
            if (LibraryTab.canSeePhoneVideos(this)) {
                if (libraryTab != null) libraryTab.refresh();
                if (LibraryTab.onlyPicked(this)) toast("Only the videos you picked are listed. Hold Phone recordings to choose others.");
            }
            else toast("Phone recordings stay hidden: permission to see videos wasn't given.");
            return;
        }
        if (code != REQ_PERMS) return;
        if (spAudio.getSelectedItemPosition() != 0 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recMsg.setText("Sound permission was refused, so this recording will have no sound.");
            spAudio.setSelection(0);
        }
        askCapture();
    }

    /** Library › "Show phone recordings": asks to see the videos the phone's own screen recorder made. */
    void askVideoAccess() {
        String[] want = LibraryTab.videoPermissions();
        android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        boolean askedBefore = prefs.getBoolean("videosAsked", false);
        if (askedBefore && !LibraryTab.onlyPicked(this) && !shouldShowRequestPermissionRationale(want[0])) {
            // Android won't ask again after a second "Don't allow": the switch is in the app's settings
            new AlertDialog.Builder(this).setTitle("Allow access to videos")
                    .setMessage("To list your phone's screen recordings here, allow Videos (or Photos and videos) in LecCamPlusUltra's permissions.")
                    .setPositiveButton("Open settings", (d, w) -> {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", getPackageName(), null)));
                        } catch (Exception e) { toast("Couldn't open the settings."); }
                    })
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        prefs.edit().putBoolean("videosAsked", true).apply();
        requestPermissions(want, REQ_VIDEOS);
    }

    private void toast(String t) { android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show(); }

    private void askCapture() {
        // a microphone-only sound recording doesn't need permission to capture the screen
        if (spRecWhat.getSelectedItemPosition() == 1 && spAudio.getSelectedItemPosition() == 2) { beginRecording(0, null); return; }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @SuppressWarnings("deprecation")
    private int[] screenSize() {
        DisplayMetrics m = new DisplayMetrics();
        Display d = ((DisplayManager) getSystemService(Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY);
        d.getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels, m.densityDpi};
    }

    private void beginRecording(int resultCode, Intent data) {
        int[] p = preset();
        int[] s = screenSize();
        int sw = s[0], sh = s[1];
        double scale = Math.min(1.0, (double) p[0] / Math.min(sw, sh));
        int w = align16((int) Math.round(sw * scale));
        int h = align16((int) Math.round(sh * scale));
        int dpi = Math.max(120, (int) (s[2] * scale));
        boolean hevc = spCodec.getSelectedItemPosition() == 1;
        int vbr = (int) (p[2] * (hevc ? 0.65 : 1.0));
        int split = new int[]{0, 30, 60}[spSplit.getSelectedItemPosition()];
        boolean followTurns = ((Spinner) findViewById(R.id.spTurn)).getSelectedItemPosition() != 1;

        Intent i = new Intent(this, RecorderService.class).setAction(RecorderService.ACTION_START)
                .putExtra("code", resultCode).putExtra("data", data)
                .putExtra("w", w).putExtra("h", h).putExtra("dpi", dpi).putExtra("followTurns", followTurns)
                .putExtra("fps", p[1]).putExtra("vbr", vbr).putExtra("abr", p[3])
                .putExtra("audio", spAudio.getSelectedItemPosition())
                .putExtra("split", split).putExtra("hevc", hevc)
                .putExtra("title", recordingTitle())
                .putExtra("audioOnly", spRecWhat.getSelectedItemPosition() == 1)
                .putExtra("stopAfterMin", new int[]{0, 30, 45, 60, 90, 120, 180, 240}[spStopAfter.getSelectedItemPosition()])
                .putExtra("startAt", startAtMs);
        startForegroundService(i);
        String what = spRecWhat.getSelectedItemPosition() == 1 ? "sound only"
                : String.format(Locale.US, "%d×%d at up to %d fps", w, h, p[1]);
        recMsg.setText(startAtMs > System.currentTimeMillis()
                ? "Ready: recording " + what + " starts at " + RecorderService.clock(startAtMs) + ". Keep the phone on."
                : "Recording " + what + ". You can switch to your lecture app now.");
        startAtMs = 0;
        showStartTime();
    }

    private static int align16(int v) { return Math.max(16, (v + 8) / 16 * 16); }

    private void sendToService(String action) {
        startService(new Intent(this, RecorderService.class).setAction(action));
    }

    private Integer recPrimary = null;
    private static final String SAVING_NOTE = "Saving takes about a minute per hour recorded. You can use other apps meanwhile.";
    private boolean meterOn = false;

    /** Sound level while recording, about 8 times a second, with a warning after 10 seconds of silence. */
    private void meterTick() {
        if (!meterOn || !onScreen) { meterOn = false; return; }
        float lv = RecorderService.level();
        if (lv < 0) { meterOn = false; meterRow.setVisibility(View.GONE); meterTxt.setVisibility(View.GONE); return; }
        meterRow.setVisibility(View.VISIBLE);
        double db = 20 * Math.log10(Math.max(lv, 1e-5));   // about -60 dB (silence) to 0 dB (loudest)
        meter.setProgress((int) Math.max(0, Math.min(100, (db + 60) * 100 / 60)));
        long now = android.os.SystemClock.elapsedRealtime();
        if (RecorderService.paused || lv > 0.003f) quietSince = 0;
        else if (quietSince == 0) quietSince = now;
        long quiet = quietSince == 0 ? 0 : (now - quietSince) / 1000;
        if (quiet >= 10) {
            meterTxt.setText("No sound for " + quiet + " seconds. Check that the right sound is chosen and the volume is up.");
            meterTxt.setTextColor(getColor(R.color.red));
            meterTxt.setVisibility(View.VISIBLE);
        } else meterTxt.setVisibility(View.GONE);
        meter.setContentDescription("Sound level " + meter.getProgress() + " percent");
        ui.postDelayed(this::meterTick, 120);
    }

    private boolean onScreen = true, ticking = true;

    @Override
    protected void onStart() {
        super.onStart();
        onScreen = true;
        CompressService.resume(this);   // jobs added while the app was in the background
        if (!ticking) { ticking = true; queueSig = ""; tick(); }
        if (tab == TAB_LIBRARY && libraryTab != null) libraryTab.refresh();   // e.g. back from Settings or from the screen recorder
        if (convertTab != null) convertTab.showFixes();
        if (studyTab != null) studyTab.fill();   // a model download may have moved on meanwhile   // corrections saved in a transcript just now
    }

    @Override
    protected void onStop() {
        onScreen = false;   // tick() and the meter stop at their next run
        super.onStop();
    }

    private void tick() {
        if (!onScreen) { ticking = false; return; }
        boolean rec = RecorderService.recording, fin = RecorderService.finishing;
        boolean p = RecorderService.paused;
        long ms = RecorderService.elapsedMs();
        long s = ms / 1000;
        timer.setText(String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
        sizeNow.setText("Size so far " + Compressor.mb(RecorderService.bytes()));
        long wait = RecorderService.waitingUntil;
        status.setText(fin ? "Saving… " + (RecordingSession.saveProgress >= 0 ? RecordingSession.saveProgress + "%" : "") : wait > 0 ? "Starts at " + RecorderService.clock(wait) : rec ? (p ? "Paused" : "Recording") : "Ready");
        if (wait > 0) { long left = Math.max(0, wait - System.currentTimeMillis()) / 1000; timer.setText(String.format(Locale.US, "−%02d:%02d:%02d", left / 3600, (left / 60) % 60, left % 60)); }
        btnStop.setText(wait > 0 ? "Cancel" : "■ Stop");
        dot.setBackgroundColor(getColor(rec && !p ? R.color.red : R.color.line));
        btnStart.setEnabled(!rec && !fin);
        btnPause.setEnabled(rec && !fin && wait == 0);
        btnStop.setEnabled(rec && !fin);
        btnPause.setText(p ? "Resume" : "Pause");
        int phase = fin ? 2 : rec ? 1 : 0;   // ready, recording, saving: the main button is red; none while saving
        if (recPrimary == null || recPrimary != phase) { recPrimary = phase; primary(btnStart, phase == 0); primary(btnStop, phase == 1); }
        boolean metering = rec && !fin && wait == 0 && RecorderService.level() >= 0;
        if (metering && !meterOn) { meterOn = true; quietSince = 0; ui.post(this::meterTick); }
        if (!metering && meterOn) { meterOn = false; meterRow.setVisibility(View.GONE); meterTxt.setVisibility(View.GONE); }
        for (Spinner sp : new Spinner[]{spPreset, spCodec, spAudio, spSplit, spRecWhat, spStopAfter}) sp.setEnabled(!rec && !fin);
        findViewById(R.id.btnStartAt).setEnabled(!rec && !fin);
        if (rec) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        recMarks.setVisibility(rec && !fin && wait == 0 ? View.VISIBLE : View.GONE);
        findViewById(R.id.quickRow).setVisibility(rec || fin ? View.GONE : View.VISIBLE);   // out of the way while recording, so bookmarks come first
        if (rec && !fin && wait == 0) {
            List<Mp4Chapters.Chapter> ms2 = RecorderService.marks();
            if (ms2.size() != marksShown) {
                marksShown = ms2.size();
                StringBuilder sb = new StringBuilder();
                for (int i = Math.max(0, ms2.size() - 6); i < ms2.size(); i++)
                    sb.append(RecordingSession.fmt(ms2.get(i).ms)).append("  ").append(ms2.get(i).title).append('\n');
                markList.setText(ms2.isEmpty() ? "None yet." : (ms2.size() > 6 ? "… " + (ms2.size() - 6) + " earlier\n" : "") + sb.toString().trim());
            }
        } else marksShown = -1;
        if (RecorderService.lastError != null) { recMsg.setText(RecorderService.lastError); RecorderService.lastError = null; }
        String gone = RecorderService.clearedWarning;
        if (gone != null) { RecorderService.clearedWarning = null; if (gone.contentEquals(recMsg.getText())) recMsg.setText(""); }
        if (fin && recMsg.getText().length() == 0) recMsg.setText(SAVING_NOTE);
        if (!fin && SAVING_NOTE.contentEquals(recMsg.getText())) recMsg.setText("");
        synchronized (RecorderService.saved) {
            if (!RecorderService.saved.isEmpty()) {
                StringBuilder sb = new StringBuilder("Saved to " + (RecordingSession.savedPlace != null ? RecordingSession.savedPlace : Folders.place(this, Folders.RECORDINGS)) + ":\n");
                for (String n : RecorderService.saved) sb.append("• ").append(n).append('\n');
                saved.setText(sb.toString().trim());
            }
        }
        Uri ls = RecordingSession.lastSaved;
        if (ls != null && !ls.equals(nextShown)) showNext(ls, RecordingSession.lastSavedAudio);
        if (rec && nextShown != null) { findViewById(R.id.nextBox).setVisibility(View.GONE); }
        renderQueue();
        updateTabBadge();
        ui.postDelayed(this::tick, 500);
    }

    // ======================= PICKING FILES =======================

    private void pick(int req, boolean multiple, boolean audioToo) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 99);   // for the progress notification
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        if (req == REQ_TRANS) i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/x-subrip", "text/*", "application/octet-stream"});
        else if (req == REQ_STUDY) i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/x-subrip", "text/*", "application/octet-stream", "image/*", "application/pdf", "video/*"});   // .srt files often have no proper type
        else if (req == REQ_CONV) i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*", "audio/midi", "audio/x-midi", "application/x-midi", "application/octet-stream"});   // .kar files often have no media type
        else if (audioToo) i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
        else i.setType("video/*");
        if (multiple) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, req);
    }

    @SuppressWarnings("deprecation")
    private void handleShare(Intent in) {
        if (in == null) return;
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Uri> us = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (us != null) uris.addAll(us);
        }
        if (!uris.isEmpty()) {
            for (Uri u : uris) try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
            stageFor(REQ_PICK, uris);   // shared from another app: choose the settings first
            in.setAction(null);   // don't add them again
        }
    }

    /** "More options": a line that opens or closes a group of less-used settings. */
    private void fold(int toggleId, int groupId) {
        final TextView t = findViewById(toggleId);
        final View g = findViewById(groupId);
        final String label = t.getText().toString().replaceFirst("^[▸▾]\\s*", "");
        t.setText("▸  " + label);
        t.setOnClickListener(v -> {
            boolean open = g.getVisibility() != View.VISIBLE;
            g.setVisibility(open ? View.VISIBLE : View.GONE);
            t.setText((open ? "▾  " : "▸  ") + label);
        });
    }

    /** Tips: the explanations under the options are hidden until switched on. */
    private void applyTips(boolean on) {
        Button b = findViewById(R.id.btnTips);
        if (b != null) b.setText(on ? "On" : "Off");
        showTagged(findViewById(android.R.id.content), "tip", on);
    }

    private static void showTagged(View v, String tag, boolean on) {
        if (v == null) return;
        if (tag.equals(v.getTag())) v.setVisibility(on ? View.VISIBLE : View.GONE);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) showTagged(g.getChildAt(i), tag, on);
        }
    }

    // ---- my compress presets (saved settings) ----
    private Spinner spMyComp;
    private boolean myCompLoading;

    private org.json.JSONArray myComp() {
        try { return new org.json.JSONArray(prefs.getString("myComp", "[]")); } catch (Exception e) { return new org.json.JSONArray(); }
    }

    private void renderMyComp(int select) {
        org.json.JSONArray a = myComp();
        List<String> names = new ArrayList<>();
        names.add(a.length() == 0 ? "No presets yet: set things up, then Save" : "Choose a preset…");
        for (int i = 0; i < a.length(); i++) names.add(a.optJSONObject(i).optString("name"));
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        myCompLoading = true;
        spMyComp.setAdapter(ad);
        spMyComp.setSelection(select + 1);
        myCompLoading = false;
        findViewById(R.id.btnMyCompDel).setEnabled(select >= 0);
    }

    private void setupMyPresets() {
        spMyComp = findViewById(R.id.spMyComp);
        renderMyComp(-1);
        spMyComp.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                findViewById(R.id.btnMyCompDel).setEnabled(pos > 0);
                if (myCompLoading || pos == 0) return;
                org.json.JSONObject o = myComp().optJSONObject(pos - 1);
                if (o == null) return;
                spCq.setSelection(o.optInt("q", 1));
                etTarget.setText(String.valueOf(o.optInt("t", 100)));
                spCres.setSelection(o.optInt("r", 0));
                spCfps.setSelection(o.optInt("f", 0));
                cbNoAudio.setChecked(o.optBoolean("na"));
                spCspeed.setSelection(o.optInt("sp", 0));
                cbDenoise.setChecked(o.optBoolean("n"));
                cbLevel.setChecked(o.optBoolean("l"));
                cMsg.setText("Using " + o.optString("name") + ".");
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        findViewById(R.id.btnMyCompSave).setOnClickListener(v -> {
            final EditText et = new EditText(this);
            et.setSingleLine(true);
            et.setHint("e.g. Small, 1.5× speed");
            new AlertDialog.Builder(this).setTitle("Name for these settings").setView(et)
                    .setPositiveButton("Save", (d, w) -> {
                        String n = et.getText().toString().trim();
                        if (n.isEmpty()) return;
                        try {
                            org.json.JSONArray a = myComp();
                            a.put(new org.json.JSONObject().put("name", n.length() > 40 ? n.substring(0, 40) : n)
                                    .put("q", spCq.getSelectedItemPosition()).put("t", currentOptions().targetMb)
                                    .put("r", spCres.getSelectedItemPosition()).put("f", spCfps.getSelectedItemPosition())
                                    .put("na", cbNoAudio.isChecked()).put("sp", spCspeed.getSelectedItemPosition())
                                    .put("n", cbDenoise.isChecked()).put("l", cbLevel.isChecked()));
                            prefs.edit().putString("myComp", a.toString()).apply();
                            renderMyComp(a.length() - 1);
                        } catch (Exception ignored) {}
                    })
                    .setNegativeButton("Cancel", null).show();
        });
        findViewById(R.id.btnMyCompDel).setOnClickListener(v -> {
            final int i = spMyComp.getSelectedItemPosition() - 1;
            org.json.JSONArray a = myComp();
            if (i < 0 || i >= a.length()) return;
            new AlertDialog.Builder(this).setTitle("Delete " + a.optJSONObject(i).optString("name") + "?")
                    .setPositiveButton("Delete", (d, w) -> {
                        org.json.JSONArray b = new org.json.JSONArray();
                        for (int k = 0; k < a.length(); k++) if (k != i) b.put(a.opt(k));
                        prefs.edit().putString("myComp", b.toString()).apply();
                        renderMyComp(-1);
                    })
                    .setNegativeButton("Cancel", null).show();
        });
    }

    private Compressor.Options currentOptions() {
        Compressor.Options o = new Compressor.Options();
        o.quality = new String[]{"small", "balanced", "high", "target"}[spCq.getSelectedItemPosition()];
        try { o.targetMb = Math.max(1, Integer.parseInt(etTarget.getText().toString().trim())); } catch (Exception e) { o.targetMb = 100; }
        prefs.edit().putInt("target", o.targetMb).apply();
        o.shortSide = new int[]{0, 1080, 720, 480, 360}[spCres.getSelectedItemPosition()];
        o.fps = new int[]{0, 30, 15, 10, 5}[spCfps.getSelectedItemPosition()];
        o.removeAudio = cbNoAudio.isChecked();
        o.speed = new float[]{1f, 1.25f, 1.5f, 1.75f, 2f}[Math.max(0, spCspeed.getSelectedItemPosition())];
        o.denoise = cbDenoise.isChecked();
        o.level = cbLevel.isChecked();
        return o;
    }

    private void addVideos(List<Uri> uris) {
        Compressor.Options o = currentOptions();
        CompressService.enqueue(this, uris, o);
        cMsg.setText((uris.size() == 1 ? "1 video" : uris.size() + " videos") + " added to the queue · " + o.describe() + ". You can leave the app while they are processed.");
    }

    // ======================= QUEUE =======================

    private static final String[] STATE_WORD = {"Waiting", "Working", "Done", "Failed", "Cancelled"};
    private static final int[] STATE_COLOR = {0xFF6B7280, 0xFF2563EB, 0xFF2E9E5B, 0xFFD7322B, 0xFF6B7280};

    private void renderQueue() {
        List<CompressService.Job> snap;
        synchronized (CompressService.jobs) { snap = new ArrayList<>(CompressService.jobs); }
        StringBuilder sig = new StringBuilder();
        for (CompressService.Job j : snap) sig.append(j.id).append(':').append(j.state).append(':').append(j.progress).append(':').append(j.outName)
                .append(':').append(j.outFile).append(':').append(j.note).append(':').append(openErrors.contains(j.id)).append(';');
        boolean anyActive = false, anyFinished = false;
        for (CompressService.Job j : snap) {
            if (j.state == CompressService.QUEUED || j.state == CompressService.RUNNING) anyActive = true;
            else anyFinished = true;
            if ((j.state == CompressService.DONE || j.state == CompressService.FAILED) && seenFinished.add(j.id) && !firstQueuePass) popup(j);
        }
        firstQueuePass = false;
        btnCancelAll.setEnabled(anyActive);
        btnClear.setEnabled(anyFinished);
        queueEmpty.setVisibility(snap.isEmpty() ? View.VISIBLE : View.GONE);
        if (sig.toString().equals(queueSig)) return;
        queueSig = sig.toString();

        queueList.removeAllViews();
        float dp = getResources().getDisplayMetrics().density;
        for (final CompressService.Job j : snap) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, (int) (10 * dp), 0, (int) (6 * dp));

            android.widget.ImageView th = new android.widget.ImageView(this);
            th.setBackgroundResource(R.drawable.thumb_bg);
            th.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            th.setClipToOutline(true);
            th.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            boolean outPic = j.state == CompressService.DONE && j.outUri != null
                    && (j.kind == CompressService.KIND_COMPRESS || j.kind == CompressService.KIND_EDIT || j.kind == CompressService.KIND_OVERLAY
                    || j.kind == CompressService.KIND_PICS || (j.kind == CompressService.KIND_CONVERT && "mp4".equals(j.fmt)));
            Uri picOf = outPic ? j.outUri : j.uri != null ? j.uri : j.sources.isEmpty() ? null : j.sources.get(0);
            Thumbs.load(this, picOf, null, th, 0);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams((int) (72 * dp), (int) (48 * dp));
            tlp.setMarginEnd((int) (12 * dp));
            row.addView(th, tlp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            String shown = j.state == CompressService.DONE && j.outFile != null ? j.outFile : j.outName != null ? j.outName : j.name;
            name.setText(shown);
            name.setTextSize(15);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            name.setTextColor(getColor(R.color.ink));
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            col.addView(name);

            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            int st = Math.max(0, Math.min(STATE_WORD.length - 1, j.state));
            TextView chip = new TextView(this);
            chip.setText(STATE_WORD[st]);
            chip.setTextSize(11);
            chip.setTypeface(null, android.graphics.Typeface.BOLD);
            chip.setTextColor(0xFFFFFFFF);
            chip.setBackgroundResource(R.drawable.chip_state);
            chip.setBackgroundTintList(android.content.res.ColorStateList.valueOf(STATE_COLOR[st]));
            chip.setPadding((int) (8 * dp), (int) (2 * dp), (int) (8 * dp), (int) (2 * dp));
            line.addView(chip);
            TextView info = new TextView(this);
            info.setTextSize(13);
            info.setTextColor(getColor(j.state == CompressService.FAILED ? R.color.red : R.color.mute));
            info.setText(statusLine(j));
            info.setMaxLines(openErrors.contains(j.id) ? 20 : 2);
            info.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.setPadding((int) (8 * dp), 0, 0, 0);
            line.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            llp.topMargin = (int) (3 * dp);
            col.addView(line, llp);
            if (j.state == CompressService.RUNNING) {
                ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100);
                bar.setProgress(j.progress);
                bar.setProgressTintList(android.content.res.ColorStateList.valueOf(STATE_COLOR[1]));
                bar.setContentDescription(j.progress + " percent");
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) (4 * dp));
                blp.topMargin = (int) (6 * dp);
                col.addView(bar, blp);
            }
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            // one main action, the rest under ⋯, on their own line under the text so the text keeps the full width
            LinearLayout acts = new LinearLayout(this);
            acts.setGravity(Gravity.CENTER_VERTICAL);
            if (j.state == CompressService.QUEUED || j.state == CompressService.RUNNING)
                acts.addView(rowButton("Cancel", dp, v -> { CompressService.cancelJob(this, j); queueSig = ""; renderQueue(); }));
            else if (j.state == CompressService.DONE && (j.outUri != null || j.srtUri != null))
                acts.addView(rowButton(j.kind == CompressService.KIND_STT && j.srtUri != null ? "View" : "Open", dp, v -> openResult(j)));
            else if (j.state == CompressService.FAILED)
                acts.addView(rowButton(openErrors.contains(j.id) ? "Less" : "Details", dp, v -> {
                    if (!openErrors.remove(j.id)) openErrors.add(j.id);
                    queueSig = "";
                    renderQueue();
                }));
            android.widget.ImageButton more = new android.widget.ImageButton(this);
            more.setImageResource(R.drawable.ic_more);
            more.setImageTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.ink)));
            more.setBackgroundResource(R.drawable.btn);
            more.setContentDescription("More actions for " + shown);
            more.setOnClickListener(v -> jobMenu(v, j));
            int mp = (int) (9 * dp);
            more.setPadding(mp, mp, mp, mp);
            more.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams((int) (40 * dp), (int) (40 * dp));
            mlp.setMarginStart((int) (8 * dp));
            acts.addView(more, mlp);
            if (acts.getChildCount() > 1) ((LinearLayout.LayoutParams) acts.getChildAt(0).getLayoutParams()).setMarginStart(0);
            else mlp.setMarginStart(0);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.addView(row);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            alp.setMarginStart((int) (84 * dp));   // lines up with the text, right of the picture
            alp.bottomMargin = (int) (4 * dp);
            card.addView(acts, alp);
            queueList.addView(card);
        }
    }

    /** For testers (v1.9.1): what failed, on which phone and app version, and the app's recent log, copied to send to the developer. */
    private void copyErrorDetails(CompressService.Job j) {
        new Thread(() -> {
            StringBuilder sb = new StringBuilder("Lecture Cam Plus Ultra: error details\n");
            try { sb.append("App: ").append(getPackageName()).append(' ').append(getPackageManager().getPackageInfo(getPackageName(), 0).versionName).append('\n'); } catch (Exception ignored) {}
            sb.append("Phone: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
              .append(", Android ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
            try { sb.append("Memory: ").append(String.format(java.util.Locale.US, "%.1f GB", AiEngine.ramGb(this))).append('\n'); } catch (Throwable ignored) {}
            sb.append("Job: kind ").append(j.kind).append(", ").append(j.detail).append('\n');
            sb.append("File: ").append(j.name).append(" → ").append(j.outName).append('\n');
            sb.append("Error: ").append(j.error).append("\n\nRecent log:\n");
            try {
                Process pr = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "150", "--pid=" + android.os.Process.myPid()});
                try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(pr.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append('\n');
                }
            } catch (Exception e) { sb.append("(the log couldn't be read: ").append(e.getMessage()).append(")\n"); }
            final String text = sb.toString();
            ui.post(() -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Error details", text));
                toast("Error details copied. Paste them in a message to the developer. They include your phone model and the file's name, nothing else.");
            });
        }, "error-details").start();
    }

    /** ⋯ on a Queue card: the less-used actions. */
    private void jobMenu(View anchor, CompressService.Job j) {
        android.widget.PopupMenu m = new android.widget.PopupMenu(this, anchor);
        boolean active = j.state == CompressService.QUEUED || j.state == CompressService.RUNNING, done = j.state == CompressService.DONE;
        if (done && j.outUri != null) m.getMenu().add(0, 1, 0, "Open");
        if (done && j.kind == CompressService.KIND_STT && j.srtUri != null) m.getMenu().add(0, 2, 0, "View and edit the transcript");
        if (done && j.outUri != null && j.uri != null && j.kind != CompressService.KIND_PICS && j.kind != CompressService.KIND_STT
                && !(j.kind == CompressService.KIND_CONVERT && !"mp4".equals(j.fmt))) m.getMenu().add(0, 3, 0, "Compare with the original");
        if (j.outName != null && (active || (done && j.outUri != null))) m.getMenu().add(0, 4, 0, "Rename");
        if (done && j.outUri != null) m.getMenu().add(0, 5, 0, "Share");
        if (done) m.getMenu().add(0, 6, 0, "Show in the Library");
        if (j.state == CompressService.FAILED) m.getMenu().add(0, 9, 0, "Copy error details");
        if (active) m.getMenu().add(0, 7, 0, "Cancel");
        else m.getMenu().add(0, 8, 0, "Remove from the list");
        m.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 1: openUri(j.outUri, j.outFile); break;
                case 2: openTranscript(j); break;
                case 3: startActivity(new Intent(this, CompareActivity.class).putExtra("a", j.uri).putExtra("b", j.outUri).putExtra("nameB", j.outFile)); break;
                case 4: askRename(j); break;
                case 5: {
                    Intent s = new Intent(Intent.ACTION_SEND).setType(mimeOf(j.outUri, j.outFile)).putExtra(Intent.EXTRA_STREAM, j.outUri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivity(Intent.createChooser(s, "Share " + j.outFile)); } catch (Exception ignored) {}
                    break;
                }
                case 6: showTab(TAB_LIBRARY); break;
                case 7: CompressService.cancelJob(this, j); break;
                case 9: copyErrorDetails(j); break;
                default: CompressService.remove(j); break;
            }
            queueSig = "";
            renderQueue();
            return true;
        });
        m.show();
    }

    private String mimeOf(Uri u, String name) {
        String t = null;
        try { t = u == null ? null : getContentResolver().getType(u); } catch (Exception ignored) {}
        if (t != null) return t;
        String ext = name == null ? "" : Compressor.extOf(name).replace(".", "").toLowerCase(Locale.ROOT);
        String g = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return g != null ? g : "*/*";
    }

    private void openUri(Uri u, String name) {
        if (u == null) return;
        if (TextViewerActivity.isText(name)) { TextViewerActivity.open(this, u, name); return; }   // text opens in the app
        try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, mimeOf(u, name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
        catch (Exception e) { android.widget.Toast.makeText(this, "No app on this phone can open " + name + ".", android.widget.Toast.LENGTH_LONG).show(); }
    }

    /** Open a finished job: transcripts open in the transcript viewer, everything else in the phone's app for it. */
    private void openResult(CompressService.Job j) {
        if (j.kind == CompressService.KIND_STT && j.srtUri != null) openTranscript(j);
        else openUri(j.outUri, j.outFile);
    }

    private void openTranscript(CompressService.Job j) {
        Intent i = new Intent(this, TranscriptActivity.class).putExtra("srt", j.srtUri).putExtra("title", j.name);
        String m = j.uri == null ? null : mimeOf(j.uri, j.name);
        if (m != null && m.startsWith("video/")) i.putExtra("video", j.uri);
        startActivity(i);
    }

    /** First sentence of an error, short enough for one line; the rest is under Details. */
    static String shortErr(String e) {
        if (e == null || e.isEmpty()) return "Something went wrong.";
        int dot = e.indexOf(". ");
        String s = dot > 0 ? e.substring(0, dot + 1) : e;
        return s.length() > 90 ? s.substring(0, 88).trim() + "…" : s;
    }

    /** "… is ready" or "… couldn't be made", above the tab bar on any screen, for a few seconds. */
    private void popup(CompressService.Job j) {
        float dp = getResources().getDisplayMetrics().density;
        boolean ok = j.state == CompressService.DONE;
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.toast_bg);
        card.setElevation(8 * dp);
        card.setPadding((int) (14 * dp), (int) (12 * dp), (int) (14 * dp), (int) (12 * dp));
        card.setClickable(true);
        TextView t = new TextView(this);
        String name = ok && j.outFile != null ? j.outFile : j.outName != null ? j.outName : j.name;
        t.setText(ok ? name + " is ready" : name + " couldn't be made");
        t.setTextSize(15);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(getColor(R.color.ink));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        card.addView(t);
        TextView sub = new TextView(this);
        sub.setText(ok ? "Saved in " + Folders.place(this, j.sub != null ? j.sub : Folders.subFor(j.outFile == null ? "" : j.outFile)) : shortErr(j.error));
        sub.setTextSize(13);
        sub.setTextColor(getColor(ok ? R.color.mute : R.color.red));
        sub.setMaxLines(2);
        card.addView(sub);
        LinearLayout acts = new LinearLayout(this);
        acts.setPadding(0, (int) (8 * dp), 0, 0);
        Runnable close = () -> { if (card.getParent() != null) toastBox.removeView(card); };
        if (ok && (j.outUri != null || j.srtUri != null)) {
            Button open = rowButton(j.kind == CompressService.KIND_STT && j.srtUri != null ? "View transcript" : "Open", dp, v -> { close.run(); openResult(j); });
            primary(open, true);
            acts.addView(open);
        }
        Button q = rowButton(ok ? "Library" : "Details", dp, v -> {
            close.run();
            if (ok) showTab(TAB_LIBRARY);
            else { openErrors.add(j.id); queueSig = ""; showTab(TAB_QUEUE); }
        });
        acts.addView(q);
        Button x = rowButton("Close", dp, v -> close.run());
        acts.addView(x);
        ((LinearLayout.LayoutParams) acts.getChildAt(0).getLayoutParams()).setMarginStart(0);
        card.addView(acts);
        while (toastBox.getChildCount() >= 2) toastBox.removeViewAt(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (8 * dp);
        toastBox.addView(card, lp);
        card.announceForAccessibility(t.getText());
        ui.postDelayed(close, 8000);
    }

    /** Ask for a new name. Waiting jobs use it when they start; finished files are renamed in their folder. */
    private void askRename(CompressService.Job j) {
        String current = j.state == CompressService.DONE && j.outFile != null ? j.outFile : j.outName;
        final String ext = Compressor.extOf(current);
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(current.substring(0, current.length() - ext.length()));
        input.selectAll();
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Rename" + (ext.isEmpty() ? "" : " (" + ext + " is kept)"))
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Rename", (dlg, w) -> {
                    String name = Compressor.cleanName(input.getText().toString(), ext);
                    if (name == null || name.equals(current)) return;
                    j.outName = name;   // a waiting or running job is saved under this name
                    if (j.state == CompressService.DONE && j.outUri != null) {
                        final Uri u = j.outUri;
                        new Thread(() -> {
                            Uri nu = Compressor.renameSaved(getApplicationContext(), u, name);
                            String got = nu == null ? null : Compressor.displayName(getApplicationContext(), nu);
                            ui.post(() -> {
                                if (got != null) { j.outUri = nu; j.outFile = got; }
                                else android.widget.Toast.makeText(this, "Couldn't rename " + current + ".", android.widget.Toast.LENGTH_LONG).show();
                                queueSig = "";
                                renderQueue();
                            });
                        }, "rename").start();
                    }
                    queueSig = "";
                    renderQueue();
                })
                .create();
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        d.show();
        input.requestFocus();
    }

    /** Folder for results: null = default (Documents › LecCamPlusUltra). Keeps access to the folder after restarts. */
    private void setDestination(Uri tree) {
        final int rw = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        Uri old = Compressor.chosenFolder(this);
        if (tree != null) {
            try { getContentResolver().takePersistableUriPermission(tree, rw); }
            catch (Exception e) { destText.setText("Android did not allow saving to that folder. Please choose another one."); return; }
        }
        if (old != null && !old.equals(tree) && !old.equals(Compressor.recordingsFolder(this)))
            try { getContentResolver().releasePersistableUriPermission(old, rw); } catch (Exception ignored) {}
        prefs.edit().putString("outTree", tree == null ? null : tree.toString()).apply();
        updateDestination();
    }

    /** Folder for recordings: null = default (Documents › LecCamPlusUltra › Recordings). Separate from the folder for other results. */
    private void setRecDestination(Uri tree) {
        final int rw = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        Uri old = Compressor.recordingsFolder(this);
        if (tree != null) {
            try { getContentResolver().takePersistableUriPermission(tree, rw); }
            catch (Exception e) { ((TextView) findViewById(R.id.recDestText)).setText("Android did not allow saving to that folder. Please choose another one."); return; }
        }
        // keep access if the same folder is also the general save location
        if (old != null && !old.equals(tree) && !old.equals(Compressor.chosenFolder(this)))
            try { getContentResolver().releasePersistableUriPermission(old, rw); } catch (Exception ignored) {}
        prefs.edit().putString("recTree", tree == null ? null : tree.toString()).apply();
        updateRecDestination();
        if (libraryTab != null) libraryTab.refresh();
    }

    private void updateRecDestination() {
        final TextView t = findViewById(R.id.recDestText);
        final Uri tree = Compressor.recordingsFolder(this);
        findViewById(R.id.btnRecDestDefault).setEnabled(tree != null);
        if (tree == null) { t.setText("Default: " + Folders.place(this, Folders.RECORDINGS) + "."); return; }
        t.setText("Saving recordings to your chosen folder…");
        new Thread(() -> {
            String name = null;
            try {
                Uri doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree));
                name = Compressor.displayName(this, doc);
                if (name != null && name.equals(doc.getLastPathSegment())) name = null;   // folder not reachable
            } catch (Exception ignored) {}
            final String n = name;
            ui.post(() -> t.setText(n != null ? "Saving recordings to “" + n + "”."
                    : "Saving recordings to your chosen folder, but it isn't available right now (insert the card or plug in the drive). "
                    + "Until then, recordings go to " + Folders.place(this, Folders.RECORDINGS) + "."));
        }, "rec-dest").start();
    }

    private void updateDestination() {
        final Uri tree = Compressor.chosenFolder(this);
        if (convertTab != null) convertTab.update();
        findViewById(R.id.btnDestDefault).setEnabled(tree != null);
        if (tree == null) { destText.setText("Default: everything goes in " + Folders.MAIN + (Folders.sorted(this) ? ", sorted into folders." : ".")); return; }
        destText.setText("Saving to your chosen folder…");
        new Thread(() -> {
            String name = null;
            try {
                Uri doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree));
                name = Compressor.displayName(this, doc);
                if (name != null && name.equals(doc.getLastPathSegment())) name = null;   // query failed: folder not reachable
            } catch (Exception ignored) {}
            final String n = name;
            ui.post(() -> destText.setText(n != null ? "Saving to “" + n + "”."
                    : "Saving to your chosen folder, but it isn't available right now (insert the card or plug in the drive). "
                    + "Until then, results go to " + Folders.MAIN + "."));
        }, "dest").start();
    }

    /** "LecCamPlusUltra  v0.2" in the header, so it matches the zip/version you installed. */
    @SuppressWarnings("deprecation")
    private void showVersion() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            final String lead = "Lecture Cam Plus ", head = lead + "Ultra", full = head + "  v" + v;
            android.text.SpannableString sp = new android.text.SpannableString(full);
            // "Ultra" in a red gradient
            sp.setSpan(new android.text.style.CharacterStyle() {
                @Override public void updateDrawState(android.text.TextPaint tp) {
                    float x0 = tp.measureText(lead), x1 = x0 + tp.measureText("Ultra");
                    tp.setShader(new android.graphics.LinearGradient(x0, 0, x1, 0, new int[]{0xFFFF6B6B, 0xFFEF233C, 0xFFB5001B},
                            new float[]{0f, 0.45f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                }
            }, lead.length(), head.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new android.text.style.RelativeSizeSpan(0.5f), head.length(), full.length(), 0);
            sp.setSpan(new android.text.style.ForegroundColorSpan(getColor(R.color.mute)), head.length(), full.length(), 0);
            TextView title = findViewById(R.id.screenTitle);
            title.setText(sp);
            final int[] taps = {0}; final long[] last = {0};
            title.setOnClickListener(x -> {   // a little thank-you: tap the title 7 times
                long now = android.os.SystemClock.uptimeMillis();
                taps[0] = now - last[0] < 1500 ? taps[0] + 1 : 1; last[0] = now;
                if (taps[0] == 7) { taps[0] = 0; toast("Lecture Cam Plus Ultra: thought up by MakiTiAn ✦ thanks for using it!"); }
            });
        } catch (Exception ignored) {}
    }

    // ---------------- the subject chosen now (v1.9): its folder gets everything saved from now on ----------------
    private boolean fillingSubjects;

    private void fillSubjects() {
        Spinner sp = findViewById(R.id.spRecSubject);
        if (sp == null) return;
        final java.util.List<String> list = Folders.subjects(this);
        java.util.List<String> labels = new java.util.ArrayList<>();
        labels.add("No subject");
        labels.addAll(list);
        labels.add("New subject…");
        if (!list.isEmpty()) labels.add("Remove a subject from this list…");
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        fillingSubjects = true;
        sp.setAdapter(ad);
        String now = Folders.subject(this);
        sp.setSelection(now.isEmpty() ? 0 : 1 + list.indexOf(now));
        sp.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int i, long id) {
                if (fillingSubjects) { fillingSubjects = false; return; }
                if (i == 0) { Folders.setSubject(MainActivity.this, ""); }
                else if (i <= list.size()) { Folders.setSubject(MainActivity.this, list.get(i - 1)); }
                else if (i == list.size() + 1) { askNewSubject(); return; }
                else { askRemoveSubject(); return; }
                updateRecDestination();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
    }

    private void askNewSubject() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("e.g. Pharmacology");
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(et);
        new android.app.AlertDialog.Builder(this).setTitle("New subject").setView(box)
                .setPositiveButton("Add", (d, w) -> { String n = Folders.cleanSubject(et.getText().toString()); if (!n.isEmpty()) Folders.setSubject(this, n); fillSubjects(); updateRecDestination(); })
                .setNegativeButton("Cancel", (d, w) -> fillSubjects())
                .setOnCancelListener(d -> fillSubjects())
                .show();
    }

    private void askRemoveSubject() {
        final java.util.List<String> list = Folders.subjects(this);
        new android.app.AlertDialog.Builder(this).setTitle("Remove a subject from this list (its folders and files stay)")
                .setItems(list.toArray(new String[0]), (d, w) -> { Folders.removeSubject(this, list.get(w)); fillSubjects(); updateRecDestination(); })
                .setNegativeButton("Cancel", (d, w) -> fillSubjects())
                .setOnCancelListener(d -> fillSubjects())
                .show();
    }

    /** "Start at": pick a time today (tomorrow if it has already passed). */
    private void pickStartTime() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        if (startAtMs > 0) c.setTimeInMillis(startAtMs); else c.add(java.util.Calendar.MINUTE, 30);
        new android.app.TimePickerDialog(this, (tp, h, m) -> {
            java.util.Calendar t = java.util.Calendar.getInstance();
            t.set(java.util.Calendar.HOUR_OF_DAY, h);
            t.set(java.util.Calendar.MINUTE, m);
            t.set(java.util.Calendar.SECOND, 0);
            t.set(java.util.Calendar.MILLISECOND, 0);
            if (t.getTimeInMillis() < System.currentTimeMillis()) t.add(java.util.Calendar.DAY_OF_MONTH, 1);
            startAtMs = t.getTimeInMillis();
            showStartTime();
        }, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(this)).show();
    }

    private void showStartTime() {
        ((Button) findViewById(R.id.btnStartAt)).setText(startAtMs > 0 ? "At " + RecorderService.clock(startAtMs) : "Right away");
        findViewById(R.id.btnStartNow).setEnabled(startAtMs > 0);
    }

    /** Bookmark (null/empty) or note at this moment of the recording. */
    private void mark(String text) {
        String t = RecorderService.addMark(this, text);
        if (t == null) return;
        etNote.setText("");
        android.widget.Toast.makeText(this, "Added: " + t, android.widget.Toast.LENGTH_SHORT).show();
        marksShown = -1;
    }

    /** A recording cut short by a crash, a dead battery or a force-stop is saved from its checkpoints. */
    private void recoverInterruptedRecordings() {
        if (RecorderService.recording || RecorderService.finishing) return;
        new Thread(() -> {
            List<String> names = RecordingSession.recoverAll(getApplicationContext());
            if (names.isEmpty()) return;
            ui.post(() -> {
                for (String n : names) RecorderService.saved.add(0, n);
                recMsg.setText("A recording was interrupted because the app closed or the phone switched off. Everything up to the last few minutes was saved:\n• "
                        + String.join("\n• ", names));
            });
        }, "recover").start();
    }

    /** The name typed on the Record tab (remembered), or "Lecture". */
    private String recordingTitle() {
        String t = etRecName.getText().toString().trim();
        prefs.edit().putString("recName", t).apply();
        return t.isEmpty() ? "Lecture" : t;
    }

    private Button rowButton(String text, float dp, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(text);
        x.setAllCaps(false);
        x.setTextSize(13);
        x.setTextColor(getColor(R.color.ink));
        x.setBackgroundResource(R.drawable.btn);
        x.setOnClickListener(l);
        x.setMinWidth((int) (64 * dp));
        x.setPadding((int) (14 * dp), 0, (int) (14 * dp), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (int) (40 * dp));
        lp.setMarginStart((int) (8 * dp));
        x.setLayoutParams(lp);
        return x;
    }

    private String statusLine(CompressService.Job j) {
        switch (j.state) {
            case CompressService.QUEUED: return Compressor.mb(j.inBytes) + " · " + j.detail;
            case CompressService.RUNNING: return j.progress + "% · " + j.detail;
            case CompressService.DONE: {
                String note = j.note != null ? "\n" + j.note : "";
                if (j.kind != CompressService.KIND_COMPRESS) return "Saved as " + j.outFile + " · " + Compressor.mb(j.outBytes) + note;
                long pct = j.inBytes > 0 ? Math.round((1 - (double) j.outBytes / j.inBytes) * 100) : 0;
                return Compressor.mb(j.inBytes) + " → " + Compressor.mb(j.outBytes)
                        + (pct >= 0 ? " · " + pct + "% smaller" : " · " + (-pct) + "% larger, so keeping the original is better")
                        + "\nSaved as " + j.outFile + note;
            }
            case CompressService.FAILED: return openErrors.contains(j.id) ? j.error : shortErr(j.error);
            default: return j.detail;
        }
    }

    // ======================= RESULTS =======================

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE) {
            if (res == RESULT_OK && data != null) beginRecording(res, data);
            else recMsg.setText("Screen recording was not allowed.");
            return;
        }
        if (req == LibraryTab.REQ_PERMISSION) { if (libraryTab != null) libraryTab.onPermission(res == RESULT_OK); return; }
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_DEST) { setDestination(data.getData()); return; }
        if (req == REQ_REC_DEST) { setRecDestination(data.getData()); return; }
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        for (Uri u : uris) {
            // keep read access even after this screen closes
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        }
        if (uris.isEmpty()) return;
        deliver(req, uris);   // chosen inside the tool, right under its settings: straight to the queue
    }

    /** Start over in a tool: no files chosen, the one-off choices back to how they start, and no file waiting.
     *  Settings people keep (quality, language, words to expect…) stay as they are. */
    private void startOver(int t) {
        if (stageTab == t) { stageTab = -1; stageUris = null; showStage(); }
        if (t == TAB_COMPRESS) { spCspeed.setSelection(0); cMsg.setText(""); }
        else if (t == TAB_EDIT) { if (cutTab != null) cutTab.reset(); if (joinTab != null) joinTab.reset(); }
        else if (t == TAB_SOUND) { if (audioTab != null) audioTab.reset(); }
        toast("Cleared. Ready for a new one.");
    }

    /** Files sent from another app or the Library wait behind the "ready" bar, so the settings can be checked first. False for other tools. */
    private boolean stageFor(int req, List<Uri> uris) {
        if (req == REQ_PICK) stage(TAB_COMPRESS, uris, "compress", REQ_PICK, R.id.btnPick);
        else if (req == REQ_CONV) stage(TAB_FORMAT, uris, "convert", REQ_CONV, R.id.btnConvPick);
        else if (req == REQ_STT) stage(TAB_TEXT, uris, "transcribe", REQ_STT, R.id.btnSttPick);
        else if (req == REQ_PICS_VID) stage(TAB_SLIDES, uris, "create the slides", REQ_PICS_VID, R.id.btnPicsPick);
        else if (req == REQ_TRANS) stage(TAB_TEXT, uris, "translate", REQ_TRANS, R.id.btnTrPick);
        else if (req == REQ_STUDY) stage(TAB_STUDY, uris, "make study notes", REQ_STUDY, R.id.btnAiPick);
        else return false;
        return true;
    }

    /** Files for a tab: from the file picker, or sent from the Library. */
    void deliver(int req, List<Uri> uris) {
        if (req == REQ_PICK) addVideos(uris);
        else if (req == REQ_CUT_ADD) cutTab.addUris(uris);
        else if (req == REQ_AUD_VIDEO) audioTab.setVideo(uris.get(0));
        else if (req == REQ_AUD_SOUND) audioTab.setSound(uris.get(0));
        else if (req == REQ_AUD_SUBS) audioTab.setSubtitles(uris.get(0));
        else if (req == REQ_AUD_PICS) audioTab.addPictures(uris);
        else if (req == REQ_CONV) convertTab.add(uris);
        else if (req == REQ_PICS_VID) convertTab.addPictures(uris);
        else if (req == REQ_STT) convertTab.addTranscripts(uris);
        else if (req == REQ_TRANS) convertTab.addTranslations(uris);
        else if (req == REQ_STUDY) studyTab.add(uris);
        else if (req == REQ_JOIN) joinTab.add(uris);
        else if (req == REQ_KARA_LYR) audioTab.setKaraLyrics(uris.get(0));
        else if (req == REQ_KARA_SRT) audioTab.setKaraTimes(uris.get(0));
    }

    // ---- a file sent from the Library waits on its tool's screen until Start, so its settings can be chosen first ----
    private int stageTab = -1, stageReq;
    private List<Uri> stageUris;

    private void stage(int tab, List<Uri> uris, String verb, int req, int anchor) {
        stageTab = tab;
        stageReq = req;
        stageUris = uris;
        String b = Character.toUpperCase(verb.charAt(0)) + verb.substring(1), name = Compressor.displayName(this, uris.get(0));
        ((TextView) findViewById(R.id.stageTitle)).setText((uris.size() == 1 ? (name != null ? name : "1 file") : uris.size() + " files") + " — ready to " + verb);
        stageVerb = b;
        ((Button) findViewById(R.id.stageGo)).setText(b);
        showTab(tab);
        refreshStage();
        // show the tool's settings: the card that holds the anchor
        final View card = (View) findViewById(anchor).getParent();
        final android.widget.ScrollView sv = findViewById(TAB_IDS[tab]);
        sv.post(() -> sv.smoothScrollTo(0, Math.max(0, card.getTop() - (int) (8 * getResources().getDisplayMetrics().density))));
    }

    private void showStage() {
        findViewById(R.id.stageBar).setVisibility(stageTab >= 0 && stageTab == tab ? View.VISIBLE : View.GONE);
    }

    private String stageVerb = "";

    /** The settings the files will get, kept up to date on the bar while it shows. */
    private void refreshStage() {
        if (stageTab < 0) return;
        String now = null;
        try {
            if (stageReq == REQ_PICK) now = currentOptions().describe();
            else if (stageReq == REQ_CONV) now = convertTab.convertSummary();
            else if (stageReq == REQ_STT) now = convertTab.sttSummary();
            else if (stageReq == REQ_PICS_VID) now = convertTab.picturesSummary();
            else if (stageReq == REQ_TRANS) now = convertTab.translateSummary();
            else if (stageReq == REQ_STUDY) now = studyTab.summary();
        } catch (Exception ignored) {}
        ((TextView) findViewById(R.id.stageSub)).setText((now != null ? "Settings now: " + now + ". " : "")
                + "Check the settings below, then tap " + stageVerb + ".");
        View bar = findViewById(R.id.stageBar);
        bar.removeCallbacks(stageTick);   // one timer only, however often files are chosen
        bar.postDelayed(stageTick, 700);
    }

    private final Runnable stageTick = this::refreshStage;

    private Uri nextShown;

    /** After a recording: the usual next steps, right under the Record button. */
    private void showNext(Uri u, boolean audioOnly) {
        nextShown = u;
        String name = Compressor.displayName(this, u);
        ((TextView) findViewById(R.id.nextTitle)).setText("Next, with " + (name != null ? name : "this recording"));
        int vid = audioOnly ? View.GONE : View.VISIBLE;
        findViewById(R.id.nextCompress).setVisibility(vid);
        findViewById(R.id.nextCut).setVisibility(vid);
        findViewById(R.id.nextSlides).setVisibility(vid);
        findViewById(R.id.nextCompress).setOnClickListener(v -> openIn("compress", u));
        findViewById(R.id.nextCut).setOnClickListener(v -> openIn("cut", u));
        findViewById(R.id.nextStt).setOnClickListener(v -> openIn("stt", u));
        findViewById(R.id.nextStudy).setOnClickListener(v -> openIn("study", u));
        findViewById(R.id.nextSlides).setOnClickListener(v -> openIn("pictures", u));
        findViewById(R.id.nextBox).setVisibility(View.VISIBLE);
    }

    /** "Send to…" from the Library. */
    void openIn(String what, Uri u) {
        List<Uri> one = new ArrayList<>();
        one.add(u);
        switch (what) {
            case "compress": stageFor(REQ_PICK, one); break;
            case "convert": stageFor(REQ_CONV, one); break;
            case "stt": stageFor(REQ_STT, one); break;
            case "pictures": stageFor(REQ_PICS_VID, one); break;
            case "translate": stageFor(REQ_TRANS, one); break;
            case "study": stageFor(REQ_STUDY, one); break;
            case "cut": showTab(TAB_EDIT); deliver(REQ_CUT_ADD, one); break;
            case "join": showTab(TAB_EDIT); deliver(REQ_JOIN, one); findViewById(R.id.joinCard).post(() -> findViewById(R.id.joinCard).requestRectangleOnScreen(new android.graphics.Rect(0, 0, 1, 1))); break;
            default: showTab(TAB_SOUND); deliver(REQ_AUD_VIDEO, one); break;
        }
    }

    /** Jobs that weren't finished when the app was closed: offer to put them back in the queue. */
    private void offerSavedQueue() {
        if (CompressService.active || !CompressService.jobs.isEmpty()) return;
        final int[] skipped = {0};
        final List<CompressService.Job> saved = SavedQueue.load(this, skipped);
        if (saved.isEmpty() && skipped[0] == 0) return;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < Math.min(4, saved.size()); i++) names.append(i == 0 ? "" : ", ").append(saved.get(i).outName);
        if (saved.size() > 4) names.append("…");
        String m = (saved.isEmpty() ? "" : (saved.size() == 1 ? "1 job was" : saved.size() + " jobs were") + " not finished when the app closed: " + names
                + ". Resume starts " + (saved.size() == 1 ? "it" : "them") + " again from the beginning.")
                + (skipped[0] > 0 ? (saved.isEmpty() ? "" : "\n\n") + (skipped[0] == 1 ? "1 job" : skipped[0] + " jobs") + " from Sound & subtitles can't be resumed; please add them again." : "");
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Unfinished jobs").setMessage(m)
                .setNegativeButton(saved.isEmpty() ? "OK" : "Discard", (d, w) -> SavedQueue.clear(this));
        if (!saved.isEmpty()) b.setPositiveButton("Resume", (d, w) -> { CompressService.enqueueJobs(this, saved); showTab(TAB_QUEUE); });
        b.setCancelable(false).show();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (cutTab != null) cutTab.destroy();
        if (audioTab != null) audioTab.destroy();
        if (updater != null) updater.destroy();
        super.onDestroy();
    }
}
