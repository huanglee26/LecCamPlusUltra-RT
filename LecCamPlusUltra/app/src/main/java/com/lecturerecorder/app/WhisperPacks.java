package com.lecturerecorder.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Whisper model packs (LCPUltra + Whisper model only). The built-in model works offline from the start;
 * the others are downloaded once, when asked, and then also work offline.
 */
final class WhisperPacks {
    static final class Pack {
        final String id, file, name, size; final long minBytes; final boolean english, speedUp;
        Pack(String id, String file, String name, String size, long minBytes, boolean english, boolean speedUp) {
            this.id = id; this.file = file; this.name = name; this.size = size; this.minBytes = minBytes; this.english = english; this.speedUp = speedUp;
        }
        boolean builtIn() { return file == null; }
    }

    static final Pack[] PACKS = {
            new Pack("small", null, "Balanced", "built in", 0, false, false),
            new Pack("base", "ggml-base-q5_1.bin", "Fast", "57 MB", 50_000_000L, false, false),
            new Pack("turbo", "ggml-large-v3-turbo-q5_0.bin", "Most accurate (slow on phones)", "574 MB", 500_000_000L, false, true),   // Whisper large-v3-turbo
            new Pack("medium", "ggml-medium-q5_0.bin", "Accurate (older)", "514 MB", 400_000_000L, false, true),
            new Pack("base.en", "ggml-base.en-q5_1.bin", "English only, fast", "57 MB", 50_000_000L, true, false)};
    static final String SOURCE = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/";

    static Pack get(String id) {
        for (Pack p : PACKS) if (p.id.equals(id)) return p;
        return PACKS[0];
    }

    static File dir(Context ctx) {
        File d = ctx.getExternalFilesDir("whisper");
        if (d == null) d = new File(ctx.getFilesDir(), "whisper");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File file(Context ctx, Pack p) { return p.builtIn() ? null : new File(dir(ctx), p.file); }

    /** A complete Whisper model: big enough and starting with the model's mark ("lmgg"). */
    static boolean looksRight(File f, long minBytes) {
        if (f == null || !f.isFile() || f.length() < minBytes) return false;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[4];
            return in.read(b) == 4 && b[0] == 'l' && b[1] == 'm' && b[2] == 'g' && b[3] == 'g';
        } catch (Exception e) { return false; }
    }

    static boolean ready(Context ctx, Pack p) { return p.builtIn() || looksRight(file(ctx, p), p.minBytes); }

    /** The model's storage format (2 = Q4_0, the fast one), from its header; -1 if unreadable. */
    static int format(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[48];
            if (in.read(b) != 48) return -1;
            int v = (b[44] & 255) | ((b[45] & 255) << 8) | ((b[46] & 255) << 16) | (b[47] << 24);
            return v % 1000;
        } catch (Exception e) { return -1; }
    }

    /**
     * Big packs are converted once, on the phone, to the Q4_0 format that phones run much faster.
     * Progress 0–100. Returns false if cancelled.
     */
    static boolean speedUp(Context ctx, Pack p, java.util.function.IntConsumer progress, java.util.function.BooleanSupplier cancelled) throws Exception {
        File f = file(ctx, p);
        if (!p.speedUp || f == null || format(f) == 2) return true;
        File tmp = new File(f.getPath() + ".q4");
        int rc = WhisperEngine.nRequant(f.getAbsolutePath(), tmp.getAbsolutePath(), new WhisperEngine.Callback() {
            @Override public void progress(int pc) { progress.accept(pc); }
            @Override public boolean cancelled() { return cancelled.getAsBoolean(); }
        });
        if (rc == 1) return false;
        if (rc != 0 || !looksRight(tmp, p.minBytes / 2)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new Exception("The " + p.name + " pack couldn't be prepared, error " + rc + ". Please check that the phone has free storage.");
        }
        if (!f.delete() || !tmp.renameTo(f)) throw new Exception("The " + p.name + " pack couldn't be prepared. Please check that the phone has free storage.");
        return true;
    }

    // ---------------- the "Whisper model" row in the Convert tab ----------------
    private final Activity act;
    private final SharedPreferences prefs;
    private final Spinner spinner;
    private final TextView msg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean watching, quiet;

    WhisperPacks(Activity a, SharedPreferences prefs, TextView msg) {
        act = a;
        this.prefs = prefs;
        this.msg = msg;
        spinner = a.findViewById(R.id.spSttModel);
        a.findViewById(R.id.sttModelBox).setVisibility(View.VISIBLE);
        a.findViewById(R.id.btnSttPacks).setOnClickListener(v -> manage());
        fill();
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) {
                if (quiet) return;
                Pack k = PACKS[i];
                if (ready(act, k)) { prefs.edit().putString("whisperPack", k.id).apply(); return; }
                quiet = true; spinner.setSelection(indexOf(chosen().id)); quiet = false;
                if (downloading(k) >= 0) msg.setText(k.name + " is still downloading.");
                else askDownload(k);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        watch();
    }

    /** The pack to use (falls back to the built-in one if a downloaded pack was removed). */
    Pack chosen() {
        Pack p = get(prefs.getString("whisperPack", "small"));
        return ready(act, p) ? p : PACKS[0];
    }

    private static int indexOf(String id) {
        for (int i = 0; i < PACKS.length; i++) if (PACKS[i].id.equals(id)) return i;
        return 0;
    }

    private String label(Pack p) {
        if (p.builtIn()) return p.name + ", built in";
        long d = downloading(p);
        return p.name + (ready(act, p) ? "" : d >= 0 ? " · downloading" : " · download " + p.size);
    }

    private void fill() {
        List<String> labels = new ArrayList<>();
        for (Pack p : PACKS) labels.add(label(p));
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        quiet = true;
        spinner.setAdapter(ad);
        spinner.setSelection(indexOf(chosen().id));
        ui.post(() -> quiet = false);
    }

    private void askDownload(Pack p) {
        new AlertDialog.Builder(act).setTitle("Download " + p.name + "?")
                .setMessage(p.size + ". Downloaded once, then it works offline."
                        + (p.english ? " English only." : "") + " Use Wi-Fi if you can.")
                .setPositiveButton("Download", (d, w) -> start(p))
                .setNegativeButton("Cancel", null).show();
    }

    private void manage() {
        List<String> items = new ArrayList<>();
        for (Pack p : PACKS) {
            String state = p.builtIn() ? "built in" : ready(act, p) ? "downloaded, tap to remove" : downloading(p) >= 0 ? "downloading, tap to stop" : "tap to download, " + p.size;
            items.add(p.name + ": " + state);
        }
        new AlertDialog.Builder(act).setTitle("Whisper packs")
                .setItems(items.toArray(new String[0]), (d, i) -> {
                    Pack p = PACKS[i];
                    if (p.builtIn()) return;
                    long id = downloading(p);
                    if (id >= 0) { dm().remove(id); forget(p); msg.setText("Stopped downloading " + p.name + "."); fill(); }
                    else if (ready(act, p)) confirmRemove(p);
                    else askDownload(p);
                })
                .setNegativeButton("Close", null).show();
    }

    private void confirmRemove(Pack p) {
        new AlertDialog.Builder(act).setTitle("Remove " + p.name + "?")
                .setMessage("Frees " + p.size + ". You can download it again later.")
                .setPositiveButton("Remove", (d, w) -> {
                    //noinspection ResultOfMethodCallIgnored
                    file(act, p).delete();
                    msg.setText(p.name + " removed.");
                    fill();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- downloading with Android's download manager ----------------
    private DownloadManager dm() { return (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE); }

    private long downloading(Pack p) { return prefs.getLong("packDl_" + p.id, -1); }

    private void forget(Pack p) { prefs.edit().remove("packDl_" + p.id).apply(); }

    private void start(Pack p) {
        File part = new File(dir(act), p.file + ".part");
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(SOURCE + p.file))
                    .setTitle("Whisper " + p.name)
                    .setDescription("LCPUltra + Whisper model pack")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationUri(Uri.fromFile(part));
            long id = dm().enqueue(r);
            prefs.edit().putLong("packDl_" + p.id, id).apply();
            msg.setText("Downloading " + p.name + ", " + p.size + ". You can continue using the app.");
            fill();
            watch();
        } catch (Exception e) {
            msg.setText("The download couldn't start: " + e.getMessage());
        }
    }

    /** Checks running downloads every second; finished ones are checked and put in place. */
    private void watch() {
        if (watching) return;
        watching = true;
        ui.post(new Runnable() {
            @Override public void run() {
                boolean any = false;
                for (Pack p : PACKS) {
                    long id = downloading(p);
                    if (id < 0) continue;
                    any = true;
                    try (Cursor c = dm().query(new DownloadManager.Query().setFilterById(id))) {
                        if (c == null || !c.moveToFirst()) { forget(p); fill(); continue; }
                        int st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                        long got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                        long all = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                        if (st == DownloadManager.STATUS_SUCCESSFUL) {
                            forget(p);
                            File part = new File(dir(act), p.file + ".part"), f = file(act, p);
                            if (looksRight(part, p.minBytes) && part.renameTo(f)) {
                                msg.setText(p.name + " is ready. It works offline now.");
                                prefs.edit().putString("whisperPack", p.id).apply();
                            } else {
                                //noinspection ResultOfMethodCallIgnored
                                part.delete();
                                msg.setText(p.name + " didn't download completely. Please try again.");
                            }
                            fill();
                        } else if (st == DownloadManager.STATUS_FAILED) {
                            forget(p);
                            dm().remove(id);
                            msg.setText(p.name + " couldn't be downloaded. Check the internet connection and try again.");
                            fill();
                        } else if (all > 0) {
                            msg.setText("Downloading " + p.name + ": " + (got * 100 / all) + "%");
                        }
                    } catch (Exception ignored) {}
                }
                if (any) ui.postDelayed(this, 1000); else watching = false;
            }
        });
    }
}
