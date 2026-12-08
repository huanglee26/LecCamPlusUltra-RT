package com.lecturerecorder.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.Uri;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** "Convert" tab: change a file's format, e.g. MP4 → MP3, MKV/WebM → MP4. Separate from compression. */
public class ConvertTab {
    private static final String[] FMT = {"mp3", "m4a", "wav", "mp4"};
    private static final String[] FMT_LABEL = {"MP3 sound", "M4A sound", "WAV sound", "MP4 video"};
    private static final int[] KBPS = {128, 192, 256, 320};

    private final Activity act;
    private final SharedPreferences prefs;
    private final Spinner spFmt, spKbps, spPicMode, spPicFmt, spPicSens, spPicGrid;
    private final View kbpsRow, picSlidesRow, picGridRow;
    private final TextView msg, note, picNote, picMsg;
    private static final float[] SENS = {0.12f, 0.05f, 0.02f};
    private Spinner spSttLang;
    private WhisperPacks packs;
    private TextView sttNote, sttMsg;
    private final List<String> sttTags = new ArrayList<>();
    private int sttInstalled = 0;
    private boolean sttReady = false;
    private static final int[] GRID = {3, 4, 5, 6};

    public ConvertTab(Activity a, SharedPreferences prefs) {
        act = a;
        this.prefs = prefs;
        spFmt = a.findViewById(R.id.spConvFmt);
        spKbps = a.findViewById(R.id.spConvKbps);
        kbpsRow = a.findViewById(R.id.convKbpsRow);
        msg = a.findViewById(R.id.convMsg);
        note = a.findViewById(R.id.convNote);
        spinner(spFmt, "convFmt", 0, new String[]{"MP3 sound, plays everywhere", "M4A sound, smaller files",
                "WAV sound, uncompressed", "MP4 video, plays everywhere"});
        spinner(spKbps, "convKbps", 1, new String[]{"128 kbps, good", "192 kbps, very good", "256 kbps", "320 kbps, best"});
        spPicMode = a.findViewById(R.id.spPicMode);
        spPicFmt = a.findViewById(R.id.spPicFmt);
        spPicSens = a.findViewById(R.id.spPicSens);
        spPicGrid = a.findViewById(R.id.spPicGrid);
        picSlidesRow = a.findViewById(R.id.picSlidesRow);
        picGridRow = a.findViewById(R.id.picGridRow);
        picNote = a.findViewById(R.id.picNote);
        picMsg = a.findViewById(R.id.picMsg);
        spSttLang = a.findViewById(R.id.spSttLang);
        sttNote = a.findViewById(R.id.sttNote);
        sttMsg = a.findViewById(R.id.sttMsg);
        if (WhisperEngine.available(a)) packs = new WhisperPacks(a, prefs, sttMsg);
        android.widget.CheckBox burn = a.findViewById(R.id.cbSttBurn);
        burn.setChecked(prefs.getBoolean("sttBurn", false));
        burn.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("sttBurn", on).apply());
        // words to expect, slides, saved corrections
        final android.widget.EditText words = a.findViewById(R.id.etSttWords);
        words.setText(prefs.getString("sttWords", ""));
        words.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int s1, int c, int af) {}
            @Override public void onTextChanged(CharSequence x, int s1, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { prefs.edit().putString("sttWords", e.toString()).apply(); }
        });
        // subject: built-in terms to expect, grouped under field headings (stored by id, so the list can change)
        Spinner subj = a.findViewById(R.id.spSttSubject);
        subjectRows();
        int subPos = 0;
        String subNow = prefs.getString("sttSubject", "");
        for (int i = 0; i < subIds.length; i++) if (subNow.equals(subIds[i])) subPos = i;
        if (subPos == 0 && !subNow.isEmpty()) for (int i = 0; i < subIds.length; i++) if ("med".equals(subIds[i])) subPos = i;   // no longer listed: Medicine (general)
        ArrayAdapter<String> subAd = subjectAdapter(a);
        subAd.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        subj.setAdapter(subAd);
        subj.setSelection(subPos);
        subj.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { prefs.edit().putString("sttSubject", subjectId(i)).apply(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        android.widget.CheckBox slides = a.findViewById(R.id.cbSttSlides);
        slides.setChecked(prefs.getBoolean("sttSlides", true));
        slides.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("sttSlides", on).apply());
        a.findViewById(R.id.btnSttFixes).setOnClickListener(v -> manageFixes());
        a.findViewById(R.id.btnSttParts).setOnClickListener(v -> {
            Transcripts.clearParts(a);
            showParts();
            sttMsg.setText("Unfinished transcripts forgotten: they will start from the beginning.");
        });
        showFixes();
        loadSpeechLanguages();
        String[] trNames = new String[TR_LANGS.length];
        for (int i = 0; i < trNames.length; i++) trNames[i] = TR_LANGS[i][1];
        spinner(a.findViewById(R.id.spTrFrom), "trFrom", 2, trNames);
        spinner(a.findViewById(R.id.spTrTo), "trTo", 0, trNames);
        spinner(spPicMode, "picMode", 0, new String[]{"Slides: each new slide once", "Contact sheet: one picture of the whole video", "Lecture handout: each slide with what was said", "Chapters from slides: a copy of the video with a chapter at each new slide"});
        spinner(spPicFmt, "picFmt", 0, new String[]{"One PDF", "JPG pictures in a ZIP"});
        spinner(spPicSens, "picSens", 1, new String[]{"Only big changes", "Normal", "Small changes too"});
        spinner(spPicGrid, "picGrid", 1, new String[]{"9 frames, 3 × 3", "16 frames, 4 × 4", "25 frames, 5 × 5", "36 frames, 6 × 6"});
        update();
    }

    /** The subject spinner's rows: General, then each field's heading (id null) and its subjects. */
    private static String[] subIds, subLabels;

    private static void subjectRows() {
        if (subIds != null) return;
        List<String> ids = new ArrayList<>(), labels = new ArrayList<>();
        ids.add(""); labels.add("General (no subject)");
        String group = null;
        for (String[] s : MedicalWords.SUBJECTS) {
            if (!s[3].equals(group)) { group = s[3]; ids.add(null); labels.add(group.toUpperCase(Locale.ROOT)); }
            ids.add(s[0]); labels.add(s[1]);
        }
        subIds = ids.toArray(new String[0]); subLabels = labels.toArray(new String[0]);
    }

    /** The Subject list: General, then each field's heading (not pickable) and its subjects. Also used by the transcript check. */
    static ArrayAdapter<String> subjectAdapter(final Activity a) {
        subjectRows();
        ArrayAdapter<String> ad = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, subLabels) {
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int pos) { return subIds[pos] != null; }   // headings can't be picked
            @Override public View getDropDownView(int pos, View cv, android.view.ViewGroup parent) {
                TextView t = (TextView) super.getDropDownView(pos, cv, parent);
                boolean head = subIds[pos] == null;
                float dp = a.getResources().getDisplayMetrics().density;
                t.setTypeface(head ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
                t.setTextColor(a.getColor(head ? R.color.mute : R.color.ink));
                t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, head ? 13 : 16);
                t.setPadding((int) ((head || pos == 0 ? 16 : 28) * dp), t.getPaddingTop(), t.getPaddingRight(), t.getPaddingBottom());
                return t;
            }
        };
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return ad;
    }

    /** The position of a subject id in the Subject list (0, General, if it isn't listed). */
    static int subjectPos(String id) {
        subjectRows();
        for (int i = 0; i < subIds.length; i++) if (id != null && id.equals(subIds[i])) return i;
        return 0;
    }

    /** The subject spinner's position as a MedicalWords id ("" for General). */
    static String subjectId(int pos) { subjectRows(); return pos >= 0 && pos < subIds.length && subIds[pos] != null ? subIds[pos] : ""; }

    private void spinner(Spinner s, String key, int def, String[] labels) {
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        s.setSelection(Math.min(prefs.getInt(key, def), labels.length - 1));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { prefs.edit().putInt(key, i).apply(); update(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    void update() {
        if (spPicMode != null) {
            int mode = spPicMode.getSelectedItemPosition();   // 0 slides, 1 contact sheet, 2 lecture handout, 3 chapters from slides
            boolean slides = mode == 0, handout = mode == 2 || mode == 3;   // neither the handout nor the chapters asks how to save slides
            picSlidesRow.setVisibility(mode != 1 ? View.VISIBLE : View.GONE);
            picGridRow.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
            android.view.ViewGroup fr = (android.view.ViewGroup) spPicFmt.getParent();   // "Save slides as": not for the handout, which is always a PDF
            spPicFmt.setVisibility(handout ? View.GONE : View.VISIBLE);
            fr.getChildAt(fr.indexOfChild(spPicFmt) - 1).setVisibility(handout ? View.GONE : View.VISIBLE);
            String where = Compressor.chosenFolder(act) != null ? "Saved in the folder chosen in Settings."
                    : "Saved in " + Folders.MAIN + (Folders.sorted(act) ? " › Pictures, or › PDFs for a PDF." : ".");
            picNote.setText((mode == 3 ? "A copy of the video with a chapter at each new slide, named from the slide's text when it can be read, to skip through it slide by slide in VLC and most players. The video isn't re-encoded, so it's quick. "
                    : handout ? "Each slide is followed by what was said while it was on screen. The words come from a transcript of the video "
                    + "already saved (same name, “(subtitles).srt”); if there is none, one is made first, in the language chosen under Transcript & subtitles. "
                    : slides ? "A slide is saved once the picture has stayed the same for a moment, so animations aren't saved half-way. Slides shown for only a few seconds may be skipped. "
                    : "Frames are taken evenly from start to end, each with its time. ") + where);
        }
        int f = spFmt.getSelectedItemPosition();
        kbpsRow.setVisibility(f == 0 ? View.VISIBLE : View.GONE);
        String where = Compressor.chosenFolder(act) != null ? "Saved in the folder chosen in Settings."
                : "Saved in " + Folders.MAIN + (Folders.sorted(act) ? " › Audio or › Videos." : ".") + " This can be changed in Settings.";
        note.setText((f == 3 ? "Videos are re-encoded at high quality. " : "") + where);
    }

    // ---- transcripts ----
    private static String langName(String tag) {
        if (tag.startsWith("w:")) return WhisperEngine.name(tag.substring(2));
        java.util.Locale l = java.util.Locale.forLanguageTag(tag);
        String n = l.getDisplayName();
        if (n == null || n.isEmpty()) return tag;
        return n.replaceAll("\\s*\\(([^)]*)\\)$", ", $1");   // "Filipino (Philippines)" → "Filipino, Philippines"
    }

    private void loadSpeechLanguages() {
        sttNote.setText("Checking the phone's speech recognition…");
        final boolean whisper = WhisperEngine.available(act);
        SpeechTranscriber.languages(act, lists -> {
            sttTags.clear();
            List<String> labels = new ArrayList<>();
            if (whisper) for (String[] l : WhisperEngine.LANGS) { sttTags.add("w:" + l[0]); labels.add(l[1] + " · Whisper"); }
            if (lists != null) for (String t : lists.get(0)) { sttTags.add(t); labels.add(langName(t)); }
            sttInstalled = sttTags.size();
            if (lists != null) for (String t : lists.get(1)) { sttTags.add(t); labels.add(langName(t) + " · download first"); }
            if (whisper) sttNote.setText("Whisper supports Filipino, Taglish, English and many other languages, entirely on this phone. Processing takes about as long as the recording; keep the phone charging for long lectures.");
            else if (lists == null) sttNote.setText("This phone has no offline speech recognition. For Filipino and Taglish, install the LCPUltra + Whisper model app.");
            else sttNote.setText("Works best with clear speech. Languages marked “download first” are downloaded by Android when selected; Wi-Fi is recommended. For Filipino and Taglish, install the LCPUltra + Whisper model app.");
            if (sttTags.isEmpty()) labels.add("Not available on this phone");
            act.findViewById(R.id.btnSttPick).setEnabled(!sttTags.isEmpty());
            ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spSttLang.setAdapter(ad);
            String saved = prefs.getString("sttLang", java.util.Locale.getDefault().toLanguageTag());
            int sel = sttTags.indexOf(saved);
            if (sel < 0 && !whisper) for (int i = 0; i < sttTags.size(); i++) if (sttTags.get(i).startsWith("en")) { sel = i; break; }
            spSttLang.setSelection(Math.max(0, sel));   // with Whisper: Filipino / Taglish first
            sttReady = false;
            spSttLang.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) {
                    if (i >= sttTags.size()) return;
                    prefs.edit().putString("sttLang", sttTags.get(i)).apply();
                    if (sttReady && i >= sttInstalled) {
                        SpeechTranscriber.download(act, sttTags.get(i));
                        sttMsg.setText("Android is downloading " + langName(sttTags.get(i)) + " for offline use. This can take a few minutes; then add your files.");
                    }
                    sttReady = true;
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
        });
    }

    // ---- the settings now chosen, shown on the "ready" bar so they can be checked before Start ----
    String convertSummary() {
        int f = Math.max(0, spFmt.getSelectedItemPosition());
        return FMT_LABEL[f] + ("mp3".equals(FMT[f]) ? ", " + KBPS[Math.max(0, Math.min(KBPS.length - 1, spKbps.getSelectedItemPosition()))] + " kbps" : "");
    }

    String sttSummary() {
        int i = spSttLang.getSelectedItemPosition();
        if (i < 0 || i >= sttTags.size()) return "no language chosen yet";
        String tag = sttTags.get(i), name = langName(tag);
        if (tag.startsWith("w:") && packs != null) name += ", " + packs.chosen().name;
        String sub = Transcripts.subjectName(subjectId(((Spinner) act.findViewById(R.id.spSttSubject)).getSelectedItemPosition()));
        return name + ", " + (sub != null ? sub : "no subject")
                + (((android.widget.CheckBox) act.findViewById(R.id.cbSttBurn)).isChecked() ? ", plus a copy with the subtitles" : "");
    }

    String picturesSummary() {
        if (spPicMode.getSelectedItemPosition() == 3) return "chapters from slides, " + spPicSens.getSelectedItem();
        if (spPicMode.getSelectedItemPosition() == 2) return "lecture handout, " + spPicSens.getSelectedItem() + " slide changes; a transcript in " + sttSummary() + " if none is saved";
        if (spPicMode.getSelectedItemPosition() == 1) return "contact sheet, " + GRID[Math.max(0, Math.min(3, spPicGrid.getSelectedItemPosition()))] + " × " + GRID[Math.max(0, Math.min(3, spPicGrid.getSelectedItemPosition()))];
        return "slides as " + (spPicFmt.getSelectedItemPosition() == 1 ? "JPG pictures" : "one PDF") + ", " + spPicSens.getSelectedItem();
    }

    // ---- translate subtitles ----
    static final String[][] TR_LANGS = {{"en", "English"}, {"tl", "Filipino (Tagalog)"}, {"ja", "Japanese"}, {"ko", "Korean"}, {"zh", "Chinese"},
            {"es", "Spanish"}, {"fr", "French"}, {"de", "German"}, {"it", "Italian"}, {"pt", "Portuguese"}, {"ru", "Russian"}, {"ar", "Arabic"},
            {"hi", "Hindi"}, {"id", "Indonesian"}, {"ms", "Malay"}, {"th", "Thai"}, {"vi", "Vietnamese"}, {"nl", "Dutch"}, {"tr", "Turkish"},
            {"pl", "Polish"}, {"sv", "Swedish"}, {"el", "Greek"}, {"he", "Hebrew"}, {"uk", "Ukrainian"}, {"bn", "Bengali"}, {"ur", "Urdu"}, {"fa", "Persian"}};

    static String trName(String code) {
        for (String[] l : TR_LANGS) if (l[0].equals(code)) return l[1];
        return code;
    }

    String translateSummary() {
        return TR_LANGS[trPos(R.id.spTrFrom)][1] + " → " + TR_LANGS[trPos(R.id.spTrTo)][1];
    }

    private int trPos(int id) { return Math.max(0, Math.min(TR_LANGS.length - 1, ((Spinner) act.findViewById(id)).getSelectedItemPosition())); }

    /** Subtitle files chosen with "Choose subtitle files" under Translate subtitles. */
    public void addTranslations(List<Uri> uris) {
        TextView m = act.findViewById(R.id.trMsg);
        String from = TR_LANGS[trPos(R.id.spTrFrom)][0], to = TR_LANGS[trPos(R.id.spTrTo)][0];
        if (from.equals(to)) { m.setText("Choose two different languages."); return; }
        List<CompressService.Job> list = new ArrayList<>();
        for (Uri u : uris) {
            String n = Compressor.displayName(act, u);
            if (n == null) n = "subtitles.srt";
            CompressService.Job j = new CompressService.Job();
            j.kind = CompressService.KIND_TRANSLATE;
            j.uri = u;
            j.name = n;
            j.trFrom = from;
            j.trTo = to;
            String base = Compressor.baseName(n.replaceAll("(?i)\\.txt$", "")).replaceAll("(?i)\\s*\\((subtitles|transcript)\\)$", "");
            j.outName = base + " (" + trName(to).replaceAll("\\s*\\(.*\\)$", "") + ").srt";
            j.inBytes = Compressor.sizeOf(act, u);
            j.detail = "Translate subtitles · " + trName(from) + " → " + trName(to);
            j.sources.add(u);
            list.add(j);
        }
        CompressService.enqueueJobs(act, list);
        m.setText((list.size() == 1 ? "1 file" : list.size() + " files") + " added to the queue. The first time for a language, its files (about 30 MB) are downloaded.");
    }

    /** "3 saved corrections are applied to new transcripts", and the button to see or remove them. */
    void showFixes() {
        List<String[]> l = Transcripts.fixes(act);
        ((TextView) act.findViewById(R.id.sttFixText)).setText(l.isEmpty()
                ? "Corrections made with Replace in a transcript are remembered and applied to new transcripts."
                : l.size() + (l.size() == 1 ? " saved correction is" : " saved corrections are") + " applied to new transcripts, e.g. “"
                  + l.get(l.size() - 1)[0] + "” → “" + l.get(l.size() - 1)[1] + "”.");
        act.findViewById(R.id.btnSttFixes).setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
        showParts();
    }

    /** Unfinished transcripts, which carry on where they stopped when the same file is transcribed again. */
    void showParts() {
        List<Transcripts.Part> l = Transcripts.parts(act);
        TextView t = act.findViewById(R.id.sttPartText);
        t.setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
        act.findViewById(R.id.btnSttParts).setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
        if (l.isEmpty()) return;
        t.setText(l.size() == 1
                ? "“" + l.get(0).name + "” stopped at " + SpeechTranscriber.clock(l.get(0).upto) + ". Transcribe it again with the same language and model to carry on from there."
                : l.size() + " transcripts stopped partway. Transcribe them again with the same language and model to carry on where each stopped.");
    }

    private void manageFixes() {
        final List<String[]> l = Transcripts.fixes(act);
        if (l.isEmpty()) return;
        String[] items = new String[l.size()];
        for (int i = 0; i < items.length; i++) items[i] = "“" + l.get(i)[0] + "” → “" + l.get(i)[1] + "”";
        final boolean[] remove = new boolean[items.length];
        new android.app.AlertDialog.Builder(act).setTitle("Saved corrections").setMultiChoiceItems(items, remove, (d, i, on) -> remove[i] = on)
                .setPositiveButton("Remove ticked", (d, w) -> {
                    for (int i = remove.length - 1; i >= 0; i--) if (remove[i]) Transcripts.removeFix(act, i);
                    showFixes();
                })
                .setNegativeButton("Close", null).show();
    }

    /** The language (and Whisper model) chosen under Transcript & subtitles: {tag, name}, or null. */
    String[] sttChoice() {
        int i = spSttLang.getSelectedItemPosition();
        if (i < 0 || i >= sttTags.size()) return null;
        String tag = sttTags.get(i), name = langName(tag);
        if (tag.startsWith("w:") && packs != null) {   // Whisper: language and model pack, e.g. "w:tl:medium"
            WhisperPacks.Pack k = packs.chosen();
            if (k.english && !tag.equals("w:en")) { tag = "w:en"; name = "English"; }
            tag += ":" + k.id;
            name += ", " + k.name;
        }
        return new String[]{tag, name};
    }

    /** Files chosen with "Choose videos or audio" under Transcript & subtitles. */
    public void addTranscripts(List<Uri> uris) {
        int i = spSttLang.getSelectedItemPosition();
        String[] st = sttChoice();
        if (st == null) { sttMsg.setText("Choose the language spoken first."); return; }
        String tag = st[0], name = st[1];
        if (tag.startsWith("w:en:") && !sttTags.get(i).equals("w:en")) sttMsg.setText("The English-only pack makes English transcripts. For other languages choose another Whisper model.");
        List<CompressService.Job> list = new ArrayList<>();
        for (Uri u : uris) {
            String n = Compressor.displayName(act, u);
            CompressService.Job j = new CompressService.Job();
            j.kind = CompressService.KIND_STT;
            j.uri = u;
            j.name = n;
            j.lang = tag;
            j.burn = ((android.widget.CheckBox) act.findViewById(R.id.cbSttBurn)).isChecked();
            j.words = ((android.widget.EditText) act.findViewById(R.id.etSttWords)).getText().toString();
            j.readSlides = ((android.widget.CheckBox) act.findViewById(R.id.cbSttSlides)).isChecked();
            j.subject = subjectId(((Spinner) act.findViewById(R.id.spSttSubject)).getSelectedItemPosition());
            j.langName = name;
            j.outName = Compressor.baseName(n) + " (transcript).txt";
            j.inBytes = Compressor.sizeOf(act, u);
            j.detail = "Transcript and subtitles · " + name;
            j.sources.add(u);
            list.add(j);
        }
        CompressService.enqueueJobs(act, list);
        sttMsg.setText((list.size() == 1 ? "1 file" : list.size() + " files") + " added to the queue. "
                + (tag.startsWith("w:") ? "Whisper takes about as long as the recording." : "Transcribing takes about as long as the recording, or less.")
                + (i >= sttInstalled ? "\n" + name + " may still be downloading; if the job fails, wait a few minutes and add it again." : ""));
    }

    /** Videos chosen with "Choose videos" in the Slide creator. */
    public void addPictures(List<Uri> uris) {
        boolean sheet = spPicMode.getSelectedItemPosition() == 1, zip = spPicFmt.getSelectedItemPosition() == 1, handout = spPicMode.getSelectedItemPosition() == 2,
                chapters = spPicMode.getSelectedItemPosition() == 3;
        String[] st = sttChoice();   // for the handout: the language, if a transcript has to be made
        float sens = SENS[Math.max(0, Math.min(2, spPicSens.getSelectedItemPosition()))];
        int grid = GRID[Math.max(0, Math.min(3, spPicGrid.getSelectedItemPosition()))];
        List<CompressService.Job> list = new ArrayList<>();
        for (Uri u : uris) {
            String name = Compressor.displayName(act, u);
            CompressService.Job j = new CompressService.Job();
            j.kind = CompressService.KIND_PICS;
            j.uri = u;
            j.name = name;
            j.picSheet = sheet && !handout;
            j.handout = handout;
            j.picChapters = chapters;
            if (handout && st != null) { j.lang = st[0]; j.langName = st[1]; }
            j.picZip = zip;
            j.picSens = sens;
            j.picGrid = grid;
            j.outName = Compressor.baseName(name) + (chapters ? " (slide chapters).mp4" : handout ? " (handout).pdf" : sheet ? " (contact sheet).jpg" : zip ? " (slides).zip" : " (slides).pdf");
            j.inBytes = Compressor.sizeOf(act, u);
            j.detail = chapters ? "Chapters from slides · a copy of the video" : handout ? "Lecture handout · slides with what was said" : sheet ? "Contact sheet " + grid + " × " + grid : "Slides → " + (zip ? "JPG pictures" : "PDF");
            j.sources.add(u);
            list.add(j);
        }
        CompressService.enqueueJobs(act, list);
        picMsg.setText(list.isEmpty() ? "" : (list.size() == 1 ? "1 video" : list.size() + " videos") + " added to the queue. You can leave the app while they are processed.");
    }

    /** Files chosen with "Choose files to convert". */
    public void add(List<Uri> uris) {
        int f = Math.max(0, spFmt.getSelectedItemPosition());
        String fmt = FMT[f];
        int kbps = KBPS[Math.max(0, Math.min(KBPS.length - 1, spKbps.getSelectedItemPosition()))];
        List<CompressService.Job> list = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Uri u : uris) {
            String name = Compressor.displayName(act, u);
            String lower = name.toLowerCase(Locale.US);
            boolean midi = lower.endsWith(".mid") || lower.endsWith(".midi") || lower.endsWith(".kar") || lower.endsWith(".rmi");
            String jf = midi && "mp4".equals(fmt) ? "m4a" : fmt;   // MIDI is sound only
            if (midi) skipped.add(name);
            String base = Compressor.baseName(name);
            String outName = base + "." + jf;
            if (outName.equalsIgnoreCase(name)) outName = base + " (converted)." + fmt;
            int dot = name.lastIndexOf('.');
            String from = dot > 0 ? name.substring(dot + 1).toUpperCase(Locale.US) : "File";

            CompressService.Job j = new CompressService.Job();
            j.kind = CompressService.KIND_CONVERT;
            j.uri = u;
            j.name = name;
            j.fmt = jf;
            j.midi = midi;
            j.kbps = kbps;
            j.outName = outName;
            j.inBytes = Compressor.sizeOf(act, u);
            j.detail = from + " → " + (midi && "mp4".equals(fmt) ? "M4A sound" : FMT_LABEL[f]) + ("mp3".equals(jf) ? " " + kbps + " kbps" : "");
            j.sources.add(u);
            list.add(j);
        }
        CompressService.enqueueJobs(act, list);
        String m = list.isEmpty() ? "" : (list.size() == 1 ? "1 file" : list.size() + " files") + " added to the queue. You can leave the app while they are processed.";
        if (!skipped.isEmpty()) m += (m.isEmpty() ? "" : "\n") + "MIDI files are played by the app's built-in instruments. Karaoke lyrics (.kar files) are also saved as a subtitle file in the Transcripts folder, for use in Sound & subtitles.";
        msg.setText(m);
    }
}
