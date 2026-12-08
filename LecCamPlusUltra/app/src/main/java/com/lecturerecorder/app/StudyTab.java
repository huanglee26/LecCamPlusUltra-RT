package com.lecturerecorder.app;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tools › Study notes (AI): the AI model (download, remove), what this phone has, and choosing transcripts. */
final class StudyTab {
    private final MainActivity act;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Spinner model, lang;
    private final TextView packText, msg;
    private boolean watching, checking;

    static final String[][] LANGS = {{"en", "English"}, {"fil", "Filipino (terms in English)"}};

    StudyTab(MainActivity a, SharedPreferences prefs) {
        act = a;
        this.prefs = prefs;
        model = a.findViewById(R.id.spAiModel);
        lang = a.findViewById(R.id.spAiLang);
        packText = a.findViewById(R.id.aiPackText);
        msg = a.findViewById(R.id.aiMsg);
        String[] names = new String[AiPacks.PACKS.length];
        for (int i = 0; i < names.length; i++) names[i] = AiPacks.PACKS[i].name + " (" + AiPacks.PACKS[i].model + ", " + AiPacks.PACKS[i].size + ")";
        spinner(model, names, "aiModel", AiPacks.PACKS[0].id, i -> AiPacks.PACKS[i].id, id -> { for (int i = 0; i < AiPacks.PACKS.length; i++) if (AiPacks.PACKS[i].id.equals(id)) return i; return 0; });
        String[] ln = new String[LANGS.length];
        for (int i = 0; i < ln.length; i++) ln[i] = LANGS[i][1];
        spinner(lang, ln, "aiLang", "en", i -> LANGS[i][0], id -> "fil".equals(id) ? 1 : 0);
        CheckBox anki = a.findViewById(R.id.cbAiAnki);
        anki.setChecked(prefs.getBoolean("aiAnki", true));
        anki.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("aiAnki", on).apply());
        a.findViewById(R.id.btnAiGet).setOnClickListener(v -> askDownload());
        a.findViewById(R.id.btnAiStop).setOnClickListener(v -> { AiPacks.stop(act, pack()); msg.setText("Download stopped."); fill(); });
        a.findViewById(R.id.btnAiDel).setOnClickListener(v -> new AlertDialog.Builder(act)
                .setMessage("Remove " + pack().name + " (" + pack().size + ")? It can be downloaded again later.")
                .setPositiveButton("Remove", (d, w) -> { AiPacks.delete(act, pack()); fill(); })
                .setNegativeButton("Cancel", null).show());
        double ram = AiEngine.ramGb(a);
        ((TextView) a.findViewById(R.id.aiThisPhone)).setText(!AiEngine.processorOk()
                ? "This phone's processor is too old for the study notes AI."
                : !AiEngine.available() ? "Study notes come with “LCPUltra + Whisper model”: install that version of the app to use them."
                : String.format(Locale.US, "This phone has %.1f GB of memory (RAM): ", ram)
                  + (ram + AiEngine.RESERVED >= 12 ? "enough for both models." : ram + AiEngine.RESERVED >= 8 ? "enough for the Light model; the Better model needs 12 GB." : "less than the 8 GB the Light model needs."));
        fill();
    }

    private interface Pos { String id(int i); }
    private interface Id { int pos(String id); }

    private void spinner(Spinner s, String[] labels, String key, String def, Pos toId, Id toPos) {
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        s.setSelection(toPos.pos(prefs.getString(key, def)));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { prefs.edit().putString(key, toId.id(i)).apply(); fill(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    AiPacks.Pack pack() { return AiPacks.PACKS[Math.max(0, Math.min(AiPacks.PACKS.length - 1, model.getSelectedItemPosition()))]; }

    private String langId() { return LANGS[Math.max(0, Math.min(LANGS.length - 1, lang.getSelectedItemPosition()))][0]; }

    /** The model's state, and the buttons that fit it. Also called when the app comes back to the front. */
    void fill() {
        AiPacks.Pack p = pack();
        long[] st = AiPacks.status(act, p);
        boolean ready = AiPacks.ready(act, p), dl = st != null, can = AiEngine.cantRun(act, p) == null;
        String t;
        if (checking) t = "Checking " + p.name + "…";
        else if (dl) t = st[0] == DownloadManager.STATUS_PAUSED ? "Downloading " + p.name + ": waiting for the connection (" + (st[1] * 100 / p.bytes) + "%)."
                : "Downloading " + p.name + ": " + (st[1] * 100 / p.bytes) + "%. You can keep using the app.";
        else if (ready) t = p.name + " (" + p.model + ") is ready. It works offline.";
        else t = p.name + " (" + p.model + ") isn't downloaded yet (" + p.size + ", once; Wi-Fi recommended).";
        String why = AiEngine.cantRun(act, p);
        packText.setText(why != null ? t + "\n" + why : t);
        act.findViewById(R.id.btnAiGet).setVisibility(!ready && !dl && can && !AiPacks.anyDownloading(act) && !checking ? View.VISIBLE : View.GONE);
        act.findViewById(R.id.btnAiStop).setVisibility(dl ? View.VISIBLE : View.GONE);
        act.findViewById(R.id.btnAiDel).setVisibility(ready && !checking ? View.VISIBLE : View.GONE);
        if (dl) watch();
    }

    private void askDownload() {
        AiPacks.Pack p = pack();
        new AlertDialog.Builder(act)
                .setTitle("Download " + p.name + "?")
                .setMessage(p.model + " is " + p.size + ". Use Wi-Fi if you can: on mobile data it uses a lot of your data. "
                        + "It's downloaded once; after that, study notes work offline. The download carries on if the connection drops.")
                .setPositiveButton("Download", (d, w) -> {
                    try { AiPacks.start(act, p); msg.setText("Downloading " + p.name + ", " + p.size + ". You can keep using the app."); }
                    catch (Exception e) { msg.setText("The download couldn't start: " + e.getMessage()); }
                    fill();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Every second while a download runs; a finished one is checked (size and SHA-256) and put in place. */
    private void watch() {
        if (watching) return;
        watching = true;
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                boolean again = false;
                for (AiPacks.Pack p : AiPacks.PACKS) {
                    long[] st = AiPacks.status(act, p);
                    if (st == null) continue;
                    if (st[0] == DownloadManager.STATUS_SUCCESSFUL) {
                        AiPacks.forget(act, p);   // now, so the check below runs once
                        checking = true;
                        new Thread(() -> {
                            String err = AiPacks.finish(act, p);
                            ui.post(() -> { checking = false; msg.setText(err == null ? p.name + " is ready. It works offline now." : err); fill(); });
                        }, "ai-check").start();
                    } else if (st[0] == DownloadManager.STATUS_FAILED) {
                        AiPacks.stop(act, p);
                        msg.setText(p.name + " couldn't be downloaded. Check the internet connection and free space, then try again.");
                    } else again = true;
                }
                fill();
                if (again) ui.postDelayed(this, 1000); else watching = false;
            }
        }, 1000);
    }

    String summary() {
        AiPacks.Pack p = pack();
        return p.name + " (" + p.model + "), notes in " + LANGS[Math.max(0, lang.getSelectedItemPosition())][1]
                + (((CheckBox) act.findViewById(R.id.cbAiAnki)).isChecked() ? ", plus flashcards for Anki" : "");
    }

    /** Transcripts chosen with "Choose transcripts" (or sent from the Library). */
    void add(List<Uri> uris) {
        AiPacks.Pack p = pack();
        String why = AiEngine.cantRun(act, p);
        if (why != null) { msg.setText(why); return; }
        if (!AiPacks.ready(act, p)) { msg.setText("Download the AI model first (button above)."); return; }
        List<CompressService.Job> list = new ArrayList<>();
        List<Uri> pics = new ArrayList<>();
        List<String> picNames = new ArrayList<>();
        for (Uri u : uris) {
            String n = Compressor.displayName(act, u);
            if (n == null) n = "transcript.txt";
            String low = n.toLowerCase(Locale.ROOT), mime = act.getContentResolver().getType(u);
            if (StudyInput.isPicture(low, mime)) { pics.add(u); picNames.add(n); continue; }   // several slide pictures make one set of notes
            boolean video = (mime != null && mime.startsWith("video/")) || low.matches(".*\\.(mp4|m4v|mov|mkv|webm|3gp)$");
            if (!low.endsWith(".srt") && !low.endsWith(".vtt") && !low.endsWith(".txt") && !low.endsWith(".pdf") && !"application/pdf".equals(mime) && !video) continue;
            CompressService.Job j = new CompressService.Job();
            j.kind = CompressService.KIND_STUDY;
            j.uri = u;
            j.name = n;
            j.aiPack = p.id;
            j.aiLang = langId();
            j.aiAnki = ((CheckBox) act.findViewById(R.id.cbAiAnki)).isChecked();
            j.outName = StudyNotes.title(n) + " (study notes).txt";
            j.inBytes = Compressor.sizeOf(act, u);
            j.detail = "Study notes (AI) · " + p.name + (low.endsWith(".pdf") ? " · slides from a PDF" : video ? " · slides from the video" : "");
            j.sources.add(u);
            list.add(j);
        }
        if (!pics.isEmpty()) {   // in name order, as one set
            Integer[] order = new Integer[pics.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            java.util.Arrays.sort(order, (x, y) -> picNames.get(x).compareToIgnoreCase(picNames.get(y)));
            CompressService.Job j = new CompressService.Job();
            j.kind = CompressService.KIND_STUDY;
            for (Integer k : order) j.sources.add(pics.get(k));
            j.uri = j.sources.get(0);
            String first = picNames.get(order[0]), base = StudyNotes.title(first);
            if (pics.size() > 1) { base = base.replaceAll("[\\s_-]*\\d+$", ""); if (base.isEmpty()) base = "Slides"; }
            j.name = first;
            j.aiPack = p.id;
            j.aiLang = langId();
            j.aiAnki = ((CheckBox) act.findViewById(R.id.cbAiAnki)).isChecked();
            j.outName = base + " (study notes).txt";
            for (Uri u : pics) j.inBytes += Compressor.sizeOf(act, u);
            j.detail = "Study notes (AI) · " + p.name + " · " + (pics.size() == 1 ? "a slide picture" : pics.size() + " slide pictures");
            list.add(j);
        }
        if (list.isEmpty()) { msg.setText("Those files can't be used. Choose a transcript (.srt, .vtt, .txt), typed notes (.txt), slide pictures, a PDF or a lecture video."); return; }
        CompressService.enqueueJobs(act, list);
        msg.setText((list.size() == 1 ? "1 set of notes" : list.size() + " sets of notes") + " added to the queue." + (pics.size() > 1 ? " The " + pics.size() + " pictures make one set, in name order." : "")
                + " Keep the phone charging: it takes a while, and the phone gets warm.");
    }
}
