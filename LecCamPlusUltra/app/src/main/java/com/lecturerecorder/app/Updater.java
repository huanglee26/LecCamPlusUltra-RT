package com.lecturerecorder.app;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Updates from this project's GitHub releases (github.com/huanglee26/LecCamPlusUltra-RT), for this same edition:
 * the light app or "LCPUltra + Whisper model". Each release has a small build-EDITION.json per build (version,
 * commit, file), so a newer build of the same edition is found exactly; test builds (pre-releases) only when asked.
 * The APK is downloaded with Android's download manager (it carries on in the background), then handed to
 * Android's installer, which asks the person to confirm. Settings are kept, as with any update.
 */
final class Updater {
    static final String REPO = "huanglee26/LecCamPlusUltra-RT";
    private static final String ACTION_DONE = "com.leccamplusultra.app.UPDATE_INSTALLED";
    private static final long AUTO_EVERY = 12L * 3600 * 1000;

    private final MainActivity act;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final TextView msg;
    private final Button btnGo, btnCheck;
    private final CheckBox cbAuto, cbTest;
    private boolean manual, destroyed;
    // what's available
    private String url, file, version, commit, notes;
    private long size;
    private boolean test;

    private final BroadcastReceiver installed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @SuppressWarnings("deprecation") Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { act.startActivity(confirm); } catch (Exception e) { say("Couldn't open Android's installer: " + e.getMessage()); }
                }
            } else if (st != PackageInstaller.STATUS_SUCCESS) {
                String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                say(st == PackageInstaller.STATUS_FAILURE_ABORTED ? "The update wasn't installed." : "The update couldn't be installed" + (m != null ? ": " + m : "."));
                btnGo.setEnabled(true);
            }
        }
    };

    Updater(MainActivity a, SharedPreferences p) {
        act = a;
        prefs = p;
        msg = a.findViewById(R.id.updMsg);
        btnGo = a.findViewById(R.id.btnUpdGo);
        btnCheck = a.findViewById(R.id.btnUpdCheck);
        cbAuto = a.findViewById(R.id.cbUpdAuto);
        cbTest = a.findViewById(R.id.cbUpdTest);
        ((TextView) a.findViewById(R.id.updVer)).setText("v" + BuildConfig.VERSION_NAME + " · "
                + (edition().endsWith("whisper") ? "with the Whisper model" : "light") + " · build "
                + ("dev".equals(BuildConfig.COMMIT) ? "(made on a computer, not by GitHub)" : BuildConfig.COMMIT.substring(0, Math.min(7, BuildConfig.COMMIT.length()))));
        cbAuto.setChecked(p.getBoolean("updAuto", true));
        cbTest.setChecked(p.getBoolean("updTest", false));
        cbAuto.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("updAuto", on).apply());
        cbTest.setOnCheckedChangeListener((b, on) -> { prefs.edit().putBoolean("updTest", on).apply(); check(true); });
        btnCheck.setOnClickListener(v -> check(true));
        btnGo.setOnClickListener(v -> download());
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(installed, new IntentFilter(ACTION_DONE), Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(installed, new IntentFilter(ACTION_DONE));
        // a download that was going when the app was closed
        if (p.getLong("updDl", -1) >= 0) ui.postDelayed(this::poll, 1000);
        else if (cbAuto.isChecked() && System.currentTimeMillis() - p.getLong("updLast", 0) > AUTO_EVERY)
            ui.postDelayed(() -> check(false), 6000);
    }

    static String edition() { return "whisper".equals(BuildConfig.FLAVOR) ? "android-whisper" : "android"; }

    void destroy() {
        destroyed = true;
        ui.removeCallbacksAndMessages(null);
        try { act.unregisterReceiver(installed); } catch (Exception ignored) { }
    }

    private void say(String s) { ui.post(() -> msg.setText(s)); }

    // ---------- checking ----------

    void check(boolean byHand) {
        manual = byHand;
        prefs.edit().putLong("updLast", System.currentTimeMillis()).apply();
        if (byHand) msg.setText("Checking…");
        boolean wantTest = cbTest.isChecked();
        new Thread(() -> {
            try {
                JSONArray rels = new JSONArray(get("https://api.github.com/repos/" + REPO + "/releases?per_page=15"));
                for (int r = 0; r < rels.length(); r++) {
                    JSONObject rel = rels.getJSONObject(r);
                    if (rel.optBoolean("draft")) continue;
                    boolean pre = rel.optBoolean("prerelease");
                    if (pre && !wantTest) continue;
                    JSONArray assets = rel.optJSONArray("assets");
                    if (assets == null) continue;
                    JSONObject info = find(assets, "build-" + edition() + ".json");
                    if (info == null) continue;   // no build of this edition in it (yet)
                    JSONObject b = new JSONObject(get(info.getString("browser_download_url")));
                    JSONObject apk = find(assets, b.optString("file"));
                    if (apk == null) continue;
                    String v = b.optString("version"), c = b.optString("commit");
                    int cmp = compare(v, BuildConfig.VERSION_NAME);
                    if (c.equals(BuildConfig.COMMIT) || cmp < 0 || (cmp == 0 && "dev".equals(BuildConfig.COMMIT))) { none(); return; }
                    String body = rel.optString("body");
                    ui.post(() -> found(apk.optString("browser_download_url"), apk.optString("name"), apk.optLong("size"), v, c, pre, body));
                    return;
                }
                none();
            } catch (Exception e) {
                if (manual) say("Couldn't check for updates: " + e.getMessage());
            }
        }, "update check").start();
    }

    private void none() {
        ui.post(() -> {
            url = null;
            btnGo.setVisibility(View.GONE);
            if (manual) msg.setText("You have the newest version.");
        });
    }

    private void found(String u, String f, long sz, String v, String c, boolean pre, String body) {
        if (destroyed || act.isFinishing()) return;
        url = u; file = f; size = sz; version = v; commit = c; test = pre; notes = changes(body);
        String what = v + (pre ? " (test build)" : "");
        long mb = Math.max(1, sz / 1048576);
        btnGo.setVisibility(View.VISIBLE);
        btnGo.setEnabled(true);
        msg.setText(what + " is out (" + mb + " MB). Your settings stay.");
        if (!manual && c.equals(prefs.getString("updSkip", ""))) return;
        ConnectivityManager cm = (ConnectivityManager) act.getSystemService(Context.CONNECTIVITY_SERVICE);
        boolean metered = cm != null && cm.isActiveNetworkMetered();
        new AlertDialog.Builder(act)
                .setTitle("Update to " + what + "?")
                .setMessage(mb + " MB" + (metered && mb > 50 ? ". You're on mobile data: a Wi-Fi connection may be better." : ".")
                        + (notes.isEmpty() ? "" : "\n\nWhat's new\n" + notes))
                .setPositiveButton("Update", (d, w) -> download())
                .setNegativeButton("Later", null)
                .setNeutralButton("Skip this version", (d, w) -> prefs.edit().putString("updSkip", c).apply())
                .show();
    }

    /** The release's own part of the changelog, as short plain lines. */
    private static String changes(String body) {
        if (body == null) return "";
        int i = body.indexOf("\n## v");
        String t = i >= 0 ? body.substring(i + 1) : body;
        StringBuilder sb = new StringBuilder();
        for (String l : t.split("\n")) {
            String s = l.trim();
            if (s.matches("^\\|\\s*-{3}.*") || s.matches("^\\|\\s*App\\s*\\|.*")) continue;
            if (s.startsWith("|")) {
                StringBuilder row = new StringBuilder("• ");
                String[] cells = s.split("\\|");
                for (String cell : cells) { String x = cell.trim(); if (!x.isEmpty()) row.append(row.length() > 2 ? " · " : "").append(x); }
                s = row.toString();
            } else s = s.replaceAll("^#+\\s*", "");
            sb.append(s.replace("**", "")).append('\n');
        }
        String r = sb.toString().trim();
        return r.length() > 1500 ? r.substring(0, 1500) + "…" : r;
    }

    // ---------- downloading and installing ----------

    private void download() {
        if (url == null) return;
        DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
        File out = new File(act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "update.apk");
        if (out.exists()) out.delete();
        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url))
                .setTitle("Lecture Cam Plus Ultra " + version)
                .setDescription("Update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(act, Environment.DIRECTORY_DOWNLOADS, "update.apk");
        long id = dm.enqueue(req);
        prefs.edit().putLong("updDl", id).putString("updDlVer", version).putLong("updDlSize", size).apply();
        btnGo.setEnabled(false);
        msg.setText("Downloading the update… 0%");
        ui.postDelayed(this::poll, 1000);
    }

    private void poll() {
        if (destroyed) return;
        long id = prefs.getLong("updDl", -1);
        if (id < 0) return;
        DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
        try (Cursor c = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (c == null || !c.moveToFirst()) { prefs.edit().remove("updDl").apply(); return; }
            int st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            long got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            if (st == DownloadManager.STATUS_SUCCESSFUL) {
                prefs.edit().remove("updDl").apply();
                File f = new File(act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "update.apk");
                long want = prefs.getLong("updDlSize", 0);
                if (want > 0 && f.length() != want) { msg.setText("The download stopped early. Tap Check for updates and try again."); btnGo.setEnabled(true); return; }
                install(f);
            } else if (st == DownloadManager.STATUS_FAILED) {
                prefs.edit().remove("updDl").apply();
                msg.setText("The download failed. Check the connection and try again.");
                btnGo.setEnabled(true);
            } else {
                if (total > 0) msg.setText("Downloading " + prefs.getString("updDlVer", "the update") + "… " + (got * 100 / total) + "%");
                ui.postDelayed(this::poll, 1000);
            }
        } catch (Exception e) {
            msg.setText("The download couldn't be followed: " + e.getMessage());
        }
    }

    private void install(File apk) {
        msg.setText("Handing the update to Android's installer…");
        new Thread(() -> {
            try {
                PackageInstaller pi = act.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(act.getPackageName());
                sp.setSize(apk.length());
                if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                int sid = pi.createSession(sp);
                try (PackageInstaller.Session s = pi.openSession(sid)) {
                    try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("update.apk", 0, apk.length())) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        s.fsync(out);
                    }
                    Intent done = new Intent(ACTION_DONE).setPackage(act.getPackageName());
                    PendingIntent cb = PendingIntent.getBroadcast(act, sid, done,
                            PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                    s.commit(cb.getIntentSender());
                }
                say("Confirm the update in Android's window. The app closes and opens as the new version.");
            } catch (Exception e) {
                say("The update couldn't be installed: " + e.getMessage());
                ui.post(() -> btnGo.setEnabled(true));
            }
        }, "update install").start();
    }

    // ---------- small helpers ----------

    private static JSONObject find(JSONArray assets, String name) {
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a != null && name.equals(a.optString("name"))) return a;
        }
        return null;
    }

    private static String get(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "LectureCamPlusUltra-updater");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new Exception("GitHub answered " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toString("UTF-8");
            }
        } finally { c.disconnect(); }
    }

    /** 1 if a is newer than b, -1 if older, 0 if the same ("v1.9.3" or "1.9.3"). */
    static int compare(String a, String b) {
        int[] x = parts(a), y = parts(b);
        for (int i = 0; i < 3; i++) if (x[i] != y[i]) return x[i] > y[i] ? 1 : -1;
        return 0;
    }

    private static int[] parts(String v) {
        int[] r = new int[3];
        String[] s = (v == null ? "" : v).replaceFirst("^[vV]", "").split("-")[0].split("\\.");
        for (int i = 0; i < 3 && i < s.length; i++) try { r[i] = Integer.parseInt(s[i].trim()); } catch (NumberFormatException ignored) { }
        return r;
    }
}
