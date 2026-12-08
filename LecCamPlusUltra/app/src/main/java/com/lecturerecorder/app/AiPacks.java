package com.lecturerecorder.app;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;

/**
 * The AI models for study notes: Google Gemma 4 (Apache 2.0), the official GGUF files from ggml-org (the llama.cpp team).
 * Downloaded once with Android's download manager (it carries on after a dropped connection), then checked
 * against the exact size and SHA-256 that Hugging Face lists. The same files and checks as the PC (windows/Ai.cs).
 */
final class AiPacks {
    private AiPacks() {}

    static final class Pack {
        final String id, file, repo, name, model, size, sha256; final long bytes; final double minRamGb;
        Pack(String id, String file, String repo, String name, String model, String size, long bytes, String sha256, double minRamGb) {
            this.id = id; this.file = file; this.repo = repo; this.name = name; this.model = model; this.size = size; this.bytes = bytes; this.sha256 = sha256; this.minRamGb = minRamGb;
        }
    }

    static final Pack[] PACKS = {
            new Pack("e2b", "gemma-4-E2B-it-Q4_0.gguf", "gemma-4-E2B-it-GGUF", "Light model", "Gemma 4 E2B", "2.8 GB", 2841481184L,
                    "8e30dff3ac4c8434c49a7036fa15564bdbb6044e42bf04550bf1a096ad7e6a52", 8),
            new Pack("e4b", "gemma-4-E4B-it-Q4_0.gguf", "gemma-4-E4B-it-GGUF", "Better model", "Gemma 4 E4B", "4.6 GB", 4590807392L,
                    "a555b900214b477d8880e7832e0b8925e139b0159640036b09fe472b6f2097f2", 12)};

    static Pack get(String id) {
        for (Pack p : PACKS) if (p.id.equals(id)) return p;
        return PACKS[0];
    }

    static File dir(Context ctx) {
        File d = ctx.getExternalFilesDir("ai");
        if (d == null) d = new File(ctx.getFilesDir(), "ai");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File file(Context ctx, Pack p) { return new File(dir(ctx), p.file); }

    /** Ready when it has exactly the right size (its SHA-256 was checked when it was downloaded). */
    static boolean ready(Context ctx, Pack p) { File f = file(ctx, p); return f.isFile() && f.length() == p.bytes; }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    /** The download manager's id for this pack's download, or -1. */
    static long downloading(Context ctx, Pack p) { return prefs(ctx).getLong("aiDl_" + p.id, -1); }

    static boolean anyDownloading(Context ctx) { for (Pack p : PACKS) if (downloading(ctx, p) >= 0) return true; return false; }

    /** Starts the download (any connection; the app suggests Wi-Fi first). */
    static void start(Context ctx, Pack p) throws Exception {
        File part = new File(dir(ctx), p.file + ".part");
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse("https://huggingface.co/ggml-org/" + p.repo + "/resolve/main/" + p.file))
                .setTitle("Study notes AI: " + p.name)
                .setDescription(p.model + ", " + p.size)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationUri(Uri.fromFile(part));
        long id = ((DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(r);
        prefs(ctx).edit().putLong("aiDl_" + p.id, id).apply();
    }

    /** Forgets the download (it finished; the file stays, to be checked). */
    static void forget(Context ctx, Pack p) { prefs(ctx).edit().remove("aiDl_" + p.id).apply(); }

    static void stop(Context ctx, Pack p) {
        long id = downloading(ctx, p);
        if (id >= 0) try { ((DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE)).remove(id); } catch (Exception ignored) {}
        prefs(ctx).edit().remove("aiDl_" + p.id).apply();
        //noinspection ResultOfMethodCallIgnored
        new File(dir(ctx), p.file + ".part").delete();
    }

    static void delete(Context ctx, Pack p) {
        stop(ctx, p);
        //noinspection ResultOfMethodCallIgnored
        file(ctx, p).delete();
    }

    /** Where a download stands: {status (DownloadManager.STATUS_*), bytes so far}, or null if there is none. */
    static long[] status(Context ctx, Pack p) {
        long id = downloading(ctx, p);
        if (id < 0) return null;
        try (Cursor c = ((DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE)).query(new DownloadManager.Query().setFilterById(id))) {
            if (c == null || !c.moveToFirst()) { prefs(ctx).edit().remove("aiDl_" + p.id).apply(); return null; }
            return new long[]{c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))};
        } catch (Exception e) { return null; }
    }

    /**
     * After the download manager finished: checks the size and SHA-256 (about half a minute), then puts the model in place.
     * Returns null when ready, else why not. Runs off the main thread.
     */
    static String finish(Context ctx, Pack p) {
        prefs(ctx).edit().remove("aiDl_" + p.id).apply();
        File part = new File(dir(ctx), p.file + ".part"), f = file(ctx, p);
        try {
            if (part.length() != p.bytes) throw new Exception("it didn't download completely");
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 20];
            try (FileInputStream in = new FileInputStream(part)) { int n; while ((n = in.read(buf)) > 0) md.update(buf, 0, n); }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format("%02x", b));
            if (!hex.toString().equals(p.sha256)) throw new Exception("the file is damaged");
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            if (!part.renameTo(f)) throw new Exception("it couldn't be put in place");
            return null;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return p.name + " couldn't be used: " + e.getMessage() + ". Please download it again.";
        }
    }
}
