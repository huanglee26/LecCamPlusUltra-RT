package com.lecturerecorder.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One recording on disk while it is being made: a folder of 3-minute checkpoint MP4s plus a small
 * log (session.txt). When the recording stops, or after a crash the next time the app opens, the
 * checkpoints are joined without re-encoding into the final video(s) in Movies/LecCamPlusUltra, with
 * bookmarks and notes as chapters, and a notes file in Documents/LecCamPlusUltra.
 */
public final class RecordingSession {
    private static final String TAG = "RecordingSession";
    public final File dir;
    private final File log;

    public interface Saved { void part(String name, long bytes); }
    /** Parts that exist only because the phone was turned, to be joined into one video: its name, the parts and their lengths. */
    public interface Joined { void chain(String name, List<Uri> parts, List<Long> durMs, List<int[]> sizes); }
    public interface Problem { void error(String message); }

    private RecordingSession(File dir) { this.dir = dir; this.log = new File(dir, "session.txt"); }

    static File root(Context ctx) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) base = ctx.getFilesDir();
        return new File(base, "recordings-in-progress");
    }

    /** The folder of the recording that is running now (never recovered while in use). */
    static volatile File activeDir = null;

    /** Progress of saving after Stop, 0..100, or -1 when not saving (shown in the app and the notification). */
    static volatile int saveProgress = -1;
    private static long saveTotal = 1, saveDone = 0;

    public static RecordingSession create(Context ctx, String title, String stamp) {
        File dir = new File(root(ctx), "rec-" + System.currentTimeMillis());
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        RecordingSession s = new RecordingSession(dir);
        s.line("title\t" + clean(title));
        s.line("stamp\t" + stamp);
        activeDir = dir;
        return s;
    }

    private static String clean(String t) {
        String s = t == null ? "" : t.replaceAll("[\\\\/:*?\"<>|\\t\\r\\n]+", "-").trim();
        return s.isEmpty() ? "Lecture" : s;
    }

    /** Append one line to the log and make sure it reaches the disk (it must survive a crash). */
    public synchronized void line(String l) {
        try (FileOutputStream fo = new FileOutputStream(log, true)) {
            fo.write((l + "\n").getBytes(StandardCharsets.UTF_8));
            fo.getFD().sync();
        } catch (Exception e) {
            Log.w(TAG, "log write failed", e);
        }
    }

    // ---------------- reading the log ----------------
    private static final class Cp { final File file; final long offsetUs; Cp(File f, long o) { file = f; offsetUs = o; } }
    private static final class Group { long startUs; boolean turn; final List<Cp> cps = new ArrayList<>(); }   // turn: began because the phone was turned

    private static final class Log2 {
        String title = "Lecture", stamp = "";
        boolean audioOnly = false;
        final List<Group> groups = new ArrayList<>();
        final List<Mp4Chapters.Chapter> marks = new ArrayList<>();   // ms on the whole-recording timeline
    }

    private static Log2 parse(File dir) {
        Log2 r = new Log2();
        java.util.Map<Integer, Group> byNo = new java.util.TreeMap<>();
        boolean turned = false;
        try (BufferedReader br = new BufferedReader(new java.io.InputStreamReader(new FileInputStream(new File(dir, "session.txt")), StandardCharsets.UTF_8))) {
            String l;
            while ((l = br.readLine()) != null) {
                String[] f = l.split("\t", 4);
                try {
                    switch (f[0]) {
                        case "title": r.title = f[1]; break;
                        case "stamp": r.stamp = f[1]; break;
                        case "audio": r.audioOnly = true; break;
                        case "size": turned = true; break;   // the picture changed shape: the next part follows a turn
                        case "group": { Group g = new Group(); g.startUs = Long.parseLong(f[2]); g.turn = turned && !byNo.isEmpty(); turned = false; byNo.put(Integer.parseInt(f[1]), g); break; }
                        case "cp": { Group g = byNo.get(Integer.parseInt(f[1])); if (g != null) g.cps.add(new Cp(new File(dir, f[3]), Long.parseLong(f[2]))); break; }
                        case "mark": r.marks.add(new Mp4Chapters.Chapter(Long.parseLong(f[1]) / 1000, f.length > 2 ? f[2] : "")); break;
                        default: break;
                    }
                } catch (Exception ignored) {}   // a half-written last line after a crash
            }
        } catch (Exception e) {
            Log.w(TAG, "no log in " + dir, e);
        }
        r.groups.addAll(byNo.values());
        return r;
    }

    // ---------------- joining ----------------
    /**
     * Turn a session folder into finished videos and remove it. Used on Stop and for recovery.
     * Returns how many videos were saved.
     */
    /** The newest recording saved (and whether it's sound only), for the next steps shown under the Record button. */
    public static volatile Uri lastSaved;
    public static volatile boolean lastSavedAudio;

    public static int finish(Context ctx, File dir, boolean recovered, Saved saved, Problem problem) {
        return finish(ctx, dir, recovered, saved, problem, null);
    }

    public static int finish(Context ctx, File dir, boolean recovered, Saved saved, Problem problem, Joined joined) {
        Log2 s = parse(dir);
        int made = 0;
        boolean anyFailed = false;
        // checkpoints that are still on disk (a finished part's files are already gone)
        for (Group g : s.groups) g.cps.removeIf(c -> !c.file.isFile() || c.file.length() == 0);
        int parts = 0;
        for (Group g : s.groups) if (!g.cps.isEmpty()) parts++;
        saveTotal = 1;
        saveDone = 0;
        for (Group g : s.groups) for (Cp c : g.cps) saveTotal += c.file.length();
        if (!recovered) saveProgress = 0;
        int partNo = 0;
        List<String> savedNames = new ArrayList<>();
        // runs of parts linked by turns of the phone: each run becomes one video afterwards
        List<List<Uri>> runs = new ArrayList<>();
        List<List<Integer>> runNos = new ArrayList<>();
        List<List<Long>> runDur = new ArrayList<>();
        List<List<int[]>> runSize = new ArrayList<>();
        boolean[] fellBack = {false};   // the recordings folder failed: the rest of this recording goes to the default folder
        for (int gi = 0; gi < s.groups.size(); gi++) {
            Group g = s.groups.get(gi);
            if (g.cps.isEmpty()) continue;
            partNo++;
            long endUs = gi + 1 < s.groups.size() ? s.groups.get(gi + 1).startUs : Long.MAX_VALUE;
            List<Mp4Chapters.Chapter> chapters = new ArrayList<>();
            for (Mp4Chapters.Chapter c : s.marks) {
                long us = c.ms * 1000;
                if (us >= g.startUs && us < endUs) chapters.add(new Mp4Chapters.Chapter((us - g.startUs) / 1000, c.title));
            }
            String tpl = Naming.pattern(ctx);
            String name = !tpl.isEmpty()
                    ? Naming.apply(tpl, s.title, "recording" + (parts > 1 ? " part " + partNo : "") + (recovered ? " recovered" : ""), s.audioOnly ? ".m4a" : ".mp4")
                    : s.title + " " + s.stamp + (parts > 1 ? " part " + partNo : "") + (recovered ? " (recovered)" : "") + (s.audioOnly ? ".m4a" : ".mp4");
            try {
                Uri[] got = new Uri[1];
                long bytes = join(ctx, g, name, chapters, s.audioOnly, got, fellBack);
                if (bytes > 0) {
                    made++;
                    lastSaved = got[0]; lastSavedAudio = s.audioOnly;   // for the next steps under the Record button
                    String real = Compressor.displayName(ctx, got[0]);   // a folder may add " (1)" when the name is taken
                    if (real != null && !real.isEmpty()) name = real;
                    savedNames.add(name);
                    if (saved != null) saved.part(name, bytes);
                    if (!g.turn || runs.isEmpty()) { runs.add(new ArrayList<>()); runNos.add(new ArrayList<>()); runDur.add(new ArrayList<>()); runSize.add(new ArrayList<>()); }
                    int last = runs.size() - 1;
                    runs.get(last).add(got[0]);
                    runNos.get(last).add(partNo);
                    long[] info = probe(ctx, got[0]);
                    runDur.get(last).add(info[0]);
                    runSize.get(last).add(new int[]{(int) info[1], (int) info[2]});
                } else if (!g.turn) { runs.add(new ArrayList<>()); runNos.add(new ArrayList<>()); runDur.add(new ArrayList<>()); runSize.add(new ArrayList<>()); }
                for (Cp c : g.cps) //noinspection ResultOfMethodCallIgnored
                    c.file.delete();   // saved, or nothing in them could be read

            } catch (Exception e) {
                Log.e(TAG, "join failed", e);
                anyFailed = true;
                if (problem != null) problem.error("Part " + partNo + " couldn't be saved: " + e.getMessage());
            }
        }
        if (fellBack[0]) savedPlace = Folders.place(ctx, Folders.RECORDINGS) + " (your recordings folder wasn't available)";
        if (!s.marks.isEmpty() && made > 0) saveNotes(ctx, s, savedNames, recovered, fellBack[0]);
        if (joined != null && !s.audioOnly) {
            for (int r = 0; r < runs.size(); r++) {
                List<Integer> nos = runNos.get(r);
                if (nos.size() < 2) continue;
                boolean all = nos.size() == parts;
                String tpl = Naming.pattern(ctx);
                String what = all ? "" : " parts " + nos.get(0) + "-" + nos.get(nos.size() - 1);
                String name = !tpl.isEmpty()
                        ? Naming.apply(tpl, s.title, "recording" + what + (recovered ? " recovered" : ""), ".mp4")
                        : s.title + " " + s.stamp + what + (recovered ? " (recovered)" : "") + ".mp4";
                joined.chain(name, runs.get(r), runDur.get(r), runSize.get(r));
            }
        }
        if (!recovered) saveProgress = -1;
        if (!anyFailed) deleteDir(dir);
        if (activeDir != null && activeDir.equals(dir)) activeDir = null;
        return made;
    }

    /** Copy the checkpoints of one part, in order, into one MP4 (or M4A) in Documents › LecCamPlusUltra › Recordings. Returns its size, or 0 if nothing was usable. */
    /** Length (ms), width and height of a saved video. */
    private static long[] probe(Context ctx, Uri u) {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, u);
            long d = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
            long w = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            long h = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String rot = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if ("90".equals(rot) || "270".equals(rot)) { long t = w; w = h; h = t; }
            return new long[]{d, w, h};
        } catch (Exception e) {
            return new long[]{0, 0, 0};
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    /** Where the last recording was saved, e.g. "your chosen folder › Recordings", for the Record tab. */
    static volatile String savedPlace = null;

    /**
     * A new file for a recording: straight into the recordings location chosen in Settings when there is one,
     * otherwise in Documents › LecCamPlusUltra › Recordings. isDoc[0] tells which.
     */
    private static Uri newFile(Context ctx, String name, String mime, boolean pending, boolean useChosen, boolean[] isDoc) {
        Uri tree = useChosen ? Compressor.recordingsFolder(ctx) : null;
        if (tree != null) {
            try {
                Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                String subj = Folders.subject(ctx);
                if (!subj.isEmpty()) dir = Folders.childDir(ctx, tree, dir, subj);   // the subject chosen now gets its own folder
                // videos are written under a "(saving…)" name and renamed when complete; the small notes file directly
                Uri u = pending ? Folders.createSaving(ctx, dir, mime, name) : DocumentsContract.createDocument(ctx.getContentResolver(), dir, mime, name);
                if (u != null) {
                    isDoc[0] = true;
                    savedPlace = "your recordings folder" + (Folders.subject(ctx).isEmpty() ? "" : " › " + Folders.subject(ctx));
                    return u;
                }
            } catch (Exception e) {
                Log.w(TAG, "recordings folder not available", e);
            }
            savedPlace = Folders.place(ctx, Folders.RECORDINGS) + " (your recordings folder isn't available right now)";
            lastFellBack = true;
        } else savedPlace = Folders.place(ctx, Folders.RECORDINGS);
        isDoc[0] = false;
        return Folders.insert(ctx, name, mime, Folders.RECORDINGS, pending);
    }

    /** Set when a recording that should go to the recordings folder was saved in the default folder instead. */
    private static boolean lastFellBack = false;

    /**
     * Saves one part. Once the recordings folder has failed (e.g. the card was removed), the remaining parts of the same
     * recording go to the default folder too, so they stay together.
     */
    private static long join(Context ctx, Group g, String name, List<Mp4Chapters.Chapter> chapters, boolean audioOnly, Uri[] savedAs, boolean[] fellBack) throws Exception {
        if (!fellBack[0]) {
            try {
                lastFellBack = false;
                long b = join(ctx, g, name, chapters, audioOnly, savedAs, true);
                if (lastFellBack) fellBack[0] = true;
                return b;
            } catch (Exception e) {
                if (Compressor.recordingsFolder(ctx) == null) throw e;
                Log.w(TAG, "saving in the recordings folder failed; using the default folder", e);   // e.g. the card was pulled while saving
                fellBack[0] = true;
            }
        }
        return join(ctx, g, name, chapters, audioOnly, savedAs, false);
    }

    private static long join(Context ctx, Group g, String name, List<Mp4Chapters.Chapter> chapters, boolean audioOnly, Uri[] savedAs, boolean useChosen) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        boolean[] isDoc = {false};
        Uri uri = newFile(ctx, name, audioOnly ? "audio/mp4" : "video/mp4", true, useChosen, isDoc);
        if (uri == null) throw new Exception("storage unavailable");
        boolean ok = false;
        long size = 0;
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "rw")) {
            if (pfd == null) throw new Exception("can't write the video file");
            MediaMuxer mux = null;
            int outV = -1, outA = -1;
            long lastV = -1, lastA = -1, samples = 0;
            ByteBuffer buf = ByteBuffer.allocateDirect(4 << 20);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            try {
                for (Cp cp : g.cps) {
                    MediaExtractor ex = new MediaExtractor();
                    try {
                        try { ex.setDataSource(cp.file.getAbsolutePath()); }
                        catch (Exception e) { continue; }   // unfinished (e.g. the app died while writing it): skip
                        int inV = -1, inA = -1;
                        for (int i = 0; i < ex.getTrackCount(); i++) {
                            String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                            if (m == null) continue;
                            if (m.startsWith("video/") && inV < 0) inV = i;
                            else if (m.startsWith("audio/") && inA < 0) inA = i;
                        }
                        if (audioOnly) inV = -1;
                        if (inV < 0 && inA < 0) continue;
                        if (mux == null) {
                            mux = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                            if (inV >= 0) outV = mux.addTrack(ex.getTrackFormat(inV));
                            if (inA >= 0) outA = mux.addTrack(ex.getTrackFormat(inA));
                            mux.start();
                        }
                        if (inV >= 0 && outV >= 0) ex.selectTrack(inV);
                        else if (outV >= 0) continue;   // this piece has no picture: can't join it into a video
                        if (inA >= 0 && outA >= 0) ex.selectTrack(inA);
                        while (true) {
                            int n = ex.readSampleData(buf, 0);
                            if (n < 0) break;
                            int ti = ex.getSampleTrackIndex();
                            boolean isV = inV >= 0 && ti == inV;
                            long pts = ex.getSampleTime() + cp.offsetUs;
                            if (isV) { if (pts <= lastV) pts = lastV + 1; lastV = pts; }
                            else { if (pts <= lastA) pts = lastA + 1; lastA = pts; }
                            int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                            info.set(0, n, pts, flags);
                            mux.writeSampleData(isV ? outV : outA, buf, info);
                            samples++;
                            saveDone += n;
                            if ((samples & 255) == 0 && saveProgress >= 0) saveProgress = (int) Math.min(99, saveDone * 100 / saveTotal);
                            ex.advance();
                        }
                    } finally {
                        ex.release();
                    }
                }
            } finally {
                if (mux != null) {
                    try { mux.stop(); } catch (Exception e) { samples = 0; }
                    try { mux.release(); } catch (Exception ignored) {}
                }
            }
            if (samples > 0) {
                // chapters: bookmarks and notes
                if (!chapters.isEmpty()) {
                    try (FileChannel in = new FileInputStream(pfd.getFileDescriptor()).getChannel();
                         FileChannel out = new FileOutputStream(pfd.getFileDescriptor()).getChannel()) {
                        Mp4Chapters.write(in, out, chapters);
                    } catch (Exception e) {
                        Log.w(TAG, "chapters not written", e);
                    }
                }
                size = pfd.getStatSize();
                ok = true;
            }
        } finally {
            if (ok && !isDoc[0]) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(uri, done, null, null);
            } else if (ok) {
                uri = Folders.finished(ctx, uri, name);   // complete: the "(saving…)" name becomes the real one
            } else if (isDoc[0]) {
                Folders.abandon(ctx, uri);                 // removed now, or once the card is back
            } else {
                try { cr.delete(uri, null, null); } catch (Exception ignored) {}
            }
        }
        if (ok) savedAs[0] = uri;
        return ok ? size : 0;
    }

    /** A readable list of bookmarks and notes in Documents/LecCamPlusUltra. */
    private static void saveNotes(Context ctx, Log2 s, List<String> names, boolean recovered, boolean toDefault) {
        StringBuilder sb = new StringBuilder();
        sb.append(s.title).append(' ').append(s.stamp).append(recovered ? " (recovered)" : "").append("\r\n");
        for (String n : names) sb.append("Video: ").append(n).append("\r\n");
        sb.append("\r\n");
        List<Mp4Chapters.Chapter> marks = Mp4Chapters.tidy(s.marks);
        for (Mp4Chapters.Chapter c : marks) {
            int part = 1;
            for (int i = 0; i < s.groups.size(); i++) if (c.ms * 1000 >= s.groups.get(i).startUs) part = i + 1;
            long within = c.ms - s.groups.get(part - 1).startUs / 1000;
            sb.append(names.size() > 1 ? "Part " + part + "  " : "").append(fmt(within)).append("  ").append(c.title).append("\r\n");
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            String saved = savedPlace;
            Uri u = newFile(ctx, s.title + " " + s.stamp + (recovered ? " (recovered)" : "") + " notes.txt", "text/plain", false, !toDefault, new boolean[1]);   // next to the videos
            savedPlace = saved;   // the videos decide what the Record tab shows
            if (u == null) return;
            try (OutputStream o = cr.openOutputStream(u)) {
                if (o != null) o.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.w(TAG, "notes not saved", e);
        }
    }

    static String fmt(long ms) {
        long sec = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60);
    }

    private static void deleteDir(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        d.delete();
    }

    // ---------------- recovery after a crash ----------------
    /** Finish any recording left behind by a crash, a dead battery or a force-stop. Returns the saved names. */
    public static List<String> recoverAll(Context ctx) {
        List<String> out = new ArrayList<>();
        File[] dirs = root(ctx).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory() || d.equals(activeDir)) continue;
            finish(ctx, d, true, (name, bytes) -> out.add(name), null);
            if (d.exists()) {
                // nothing usable left in it (e.g. the app died in the first seconds): tidy up
                boolean hasVideo = false;
                File[] fs = d.listFiles();
                if (fs != null) for (File f : fs) if (f.getName().endsWith(".mp4") && f.length() > 0) hasVideo = true;
                if (!hasVideo) deleteDir(d);
            }
        }
        return out;
    }
}
