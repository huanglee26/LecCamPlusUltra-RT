package com.lecturerecorder.app;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The emulator check on GitHub (v1.9.1): opens every screen, then runs short jobs on a sample video and writes what
 * happened to the log ("SELFTEST" tag). Only in test builds (debuggable): release builds never run it.
 * Started with: am start -n PACKAGE/com.lecturerecorder.app.MainActivity --ez selftest true
 */
final class SelfTest {
    private SelfTest() {}

    static final String TAG = "SELFTEST";

    static boolean wanted(Activity a) {
        return (a.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0 && a.getIntent() != null && a.getIntent().getBooleanExtra("selftest", false);
    }

    interface Tabs { void show(int tab); }

    static void run(final Activity a, final int[] tabs, final Tabs show) {
        final Handler ui = new Handler(Looper.getMainLooper());
        final int[] fails = {0};
        // 1. every screen, one after another
        for (int i = 0; i < tabs.length; i++) {
            final int t = tabs[i];
            ui.postDelayed(() -> {
                try { show.show(t); Log.i(TAG, "screen " + t + " ok"); }
                catch (Throwable e) { fails[0]++; Log.e(TAG, "screen " + t + " FAILED: " + e, e); }
            }, 1500L + i * 700L);
        }
        // 2. short jobs on the sample video, pushed by the check into the app's own folder once the app has made it
        final File dir = a.getExternalFilesDir(null);
        Log.i(TAG, "waiting for " + new File(dir, "sample.mp4"));
        final long asked = System.currentTimeMillis();
        ui.postDelayed(new Runnable() { @Override public void run() {
            File f = new File(dir, "sample.mp4");
            if (!f.exists() || f.length() < 1000) {
                if (System.currentTimeMillis() - asked < 90_000L) { ui.postDelayed(this, 2000); return; }
                Log.e(TAG, "no sample video at " + f); Log.i(TAG, "RESULT pass=0 fail=" + (fails[0] + 1)); return;
            }
            Uri u;
            try { u = asMedia(a, f); }   // a content:// address, like a video chosen in the app (file:// can't be handed to the service)
            catch (Exception e) { Log.e(TAG, "couldn't add the sample video: " + e, e); Log.i(TAG, "RESULT pass=0 fail=" + (fails[0] + 1)); return; }
            List<CompressService.Job> jobs = new ArrayList<>();
            Compressor.Options o = new Compressor.Options();
            o.quality = "small";
            o.shortSide = 360;
            jobs.add(CompressService.Job.compress(u, "sample.mp4", f.length(), o));
            Compressor.Options fast = new Compressor.Options();
            fast.quality = "small";
            fast.shortSide = 360;
            fast.speed = 1.5f;
            fast.denoise = true;
            jobs.add(CompressService.Job.compress(u, "sample.mp4", f.length(), fast));
            CompressService.Job cut = new CompressService.Job();   // cut, a quiet part 2× faster, a blurred area, a title card
            cut.kind = CompressService.KIND_EDIT;
            cut.uri = u;
            cut.name = "sample.mp4";
            cut.segments = new ArrayList<>();
            cut.segments.add(new Compressor.Segment(u, 0, 3000));
            cut.segments.add(new Compressor.Segment(u, 3000, 7000, 2f));
            cut.segments.add(new Compressor.Segment(u, 8000, 12000));
            cut.quality = "small";
            cut.shortSide = 360;
            cut.extras = new Compressor.EditExtras();
            cut.extras.blur.add(new RectF(0.1f, 0.1f, 0.5f, 0.4f));
            cut.extras.title = "Self-test";
            cut.outName = "sample (edited).mp4";
            cut.detail = "cut + faster quiet part + blur + title";
            jobs.add(cut);
            jobs.add(pics(u, f, false, "sample (slides).pdf", "slides"));
            jobs.add(pics(u, f, true, "sample (contact sheet).jpg", "contact sheet"));
            CompressService.Job ch = pics(u, f, false, "sample (slide chapters).mp4", "chapters from slides");
            ch.picChapters = true;
            jobs.add(ch);
            CompressService.Job mp3 = new CompressService.Job();
            mp3.kind = CompressService.KIND_CONVERT;
            mp3.uri = u;
            mp3.name = "sample.mp4";
            mp3.fmt = "m4a";
            mp3.outName = "sample.m4a";
            mp3.detail = "video → M4A";
            mp3.inBytes = f.length();
            jobs.add(mp3);
            for (CompressService.Job j : jobs) if (j.sources.isEmpty()) j.sources.add(u);
            CompressService.enqueueJobs(a, jobs);
            Log.i(TAG, jobs.size() + " jobs added");
            final long start = System.currentTimeMillis();
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    int done = 0, failed = 0, waiting = 0;
                    for (CompressService.Job j : jobs) {
                        if (j.state == CompressService.DONE) done++;
                        else if (j.state == CompressService.FAILED || j.state == CompressService.CANCELLED) failed++;
                        else waiting++;
                    }
                    if (waiting > 0 && System.currentTimeMillis() - start < 9 * 60_000L) { ui.postDelayed(this, 3000); return; }
                    for (CompressService.Job j : jobs)
                        Log.i(TAG, "job " + (j.detail == null || j.detail.isEmpty() ? j.outName : j.detail) + ": "
                                + (j.state == CompressService.DONE ? "DONE " + j.outFile : j.state == CompressService.FAILED ? "FAILED " + j.error : "NOT FINISHED (state " + j.state + ")"));
                    Log.i(TAG, "RESULT pass=" + done + " fail=" + (failed + waiting + fails[0]));
                }
            }, 3000);
        }}, 1500L + tabs.length * 700L + 3000L);
    }

    private static Uri asMedia(Activity a, File f) throws Exception {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "sample.mp4");
        v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_MOVIES + "/LecCamSelfTest/");
        Uri u = a.getContentResolver().insert(android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (u == null) throw new Exception("MediaStore refused it");
        try (java.io.InputStream in = new java.io.FileInputStream(f); java.io.OutputStream out = a.getContentResolver().openOutputStream(u)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
        return u;
    }

    private static CompressService.Job pics(Uri u, File f, boolean sheet, String out, String detail) {
        CompressService.Job j = new CompressService.Job();
        j.kind = CompressService.KIND_PICS;
        j.uri = u;
        j.name = "sample.mp4";
        j.picSheet = sheet;
        j.picSens = 0.05f;
        j.picGrid = 3;
        j.outName = out;
        j.inBytes = f.length();
        j.detail = detail;
        return j;
    }
}
