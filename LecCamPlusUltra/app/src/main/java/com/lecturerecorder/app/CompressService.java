package com.lecturerecorder.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Background compression queue. Videos can be added at any time; they are converted one after
 * another while the app is closed or the screen is off. Progress is shown in a notification.
 */
public class CompressService extends Service {
    public static final String ACTION_ADD = "add", ACTION_RUN = "run", ACTION_CANCEL_ALL = "cancel_all", ACTION_SKIP = "skip";
    private static final String CHANNEL = "compress";
    private static final int NOTIF_ID = 2, DONE_NOTIF_ID = 3;

    public static final int QUEUED = 0, RUNNING = 1, DONE = 2, FAILED = 3, CANCELLED = 4;

    public static final int KIND_COMPRESS = 0, KIND_EDIT = 1, KIND_OVERLAY = 2, KIND_CONVERT = 3, KIND_PICS = 4, KIND_STT = 5, KIND_TRANSLATE = 6, KIND_STUDY = 7;

    private static final AtomicLong SEQ = new AtomicLong();

    public static class Job {
        public final long id = SEQ.incrementAndGet();   // to cancel one running job
        public int kind = KIND_COMPRESS;
        public Uri uri;                       // original (used for Compare); null for joins
        public String name, detail = "";
        public long inBytes;
        public Compressor.Options opt;        // compress
        public List<Compressor.Segment> segments;   // cut / join
        public Compressor.Overlay overlay;    // add sound
        public String quality = "balanced";
        public volatile String outName;     // can be renamed from the Queue at any time
        public String fmt = "mp4";           // convert: mp3 | m4a | wav | mp4
        public int kbps = 192;
        public int shortSide = 0;
        public boolean named;                 // the file-name pattern has been applied
        public boolean midi;                  // convert: a MIDI file, played by the built-in synthesizer
        public String lang, langName;
        public String trFrom, trTo;           // translate: language codes, e.g. "ja" → "en"
        public String aiPack, aiLang;         // study notes: the AI model (AiPacks id) and the notes' language ("en", "fil")
        public boolean aiAnki;                // study notes: also the flashcards for Anki
        public boolean burn;                  // transcript: also make a copy of the video with the subtitles
        public String words;                  // transcript: names and terms to expect (typed, commas between)
        public boolean readSlides;            // transcript: also read the video's slides for words to expect
        public String subject;                // transcript: built-in subject terms to expect (MedicalWords id; "" none)
        public Compressor.EditExtras extras;   // cut: title card, crop & zoom
        public boolean picSheet, picZip;       // pictures: contact sheet / slides as JPGs in a ZIP (else PDF)
        public boolean handout;               // pictures: lecture handout, each slide with what was said (lang: for a transcript if none is found)
        public boolean picChapters;           // pictures: a copy of the video with a chapter at each new slide (v1.9)
        public float picSens = 0.05f;
        public int picGrid = 4;
        public final List<Uri> sources = new ArrayList<>();
        public volatile int state = QUEUED, progress = 0;
        public volatile long outBytes;
        public volatile String outFile, error;
        public volatile Uri outUri;
        public volatile Uri srtUri;
        public List<Uri> deleteAfter;
        public String sub;                    // save in this sub-folder (e.g. Recordings) instead of the one for the file type
        public boolean toRecordings;          // save in the recordings location from Settings         // join of recording parts: the parts, removed once the joined video is saved          // transcript: the subtitle file, for the transcript viewer
        public volatile String note;          // e.g. saved to the default folder because the chosen one was missing

        public static Job compress(Uri uri, String name, long inBytes, Compressor.Options opt) {
            Job j = new Job();
            j.kind = KIND_COMPRESS; j.uri = uri; j.name = name; j.inBytes = inBytes; j.opt = opt;
            j.detail = opt.describe();
            j.outName = Compressor.baseName(name) + " (compressed).mp4";
            j.sources.add(uri);
            return j;
        }
    }

    /** The queue, shared with the screen (which reads it every half second). */
    public static final List<Job> jobs = Collections.synchronizedList(new ArrayList<>());
    public static volatile boolean active = false;

    /** Jobs running now, each with its own worker. Only touched on the main thread. */
    private final Map<Job, Compressor> running = new LinkedHashMap<>();
    private PowerManager.WakeLock wakeLock;
    private long lastNotify = 0;
    private int doneCount = 0, failCount = 0;

    /** Add videos to the queue (from the screen). Read permission travels with the intent. */
    public static void enqueue(Context ctx, List<Uri> uris, Compressor.Options o) {
        List<Job> list = new ArrayList<>();
        for (Uri u : uris) list.add(Job.compress(u, Compressor.displayName(ctx, u), Compressor.sizeOf(ctx, u), o));
        enqueueJobs(ctx, list);
    }

    /**
     * Add any jobs to the queue and make sure the background service is running them.
     * Returns false if Android didn't allow starting it now (the app is in the background):
     * the jobs wait in the queue and start the next time the app is opened ({@link #resume}).
     */
    public static boolean enqueueJobs(Context ctx, List<Job> list) {
        if (list.isEmpty()) return true;
        ClipData clip = null;
        for (Job j : list) for (Uri u : j.sources) {
            if (u == null) continue;
            if (clip == null) clip = ClipData.newRawUri("media", u);
            else clip.addItem(new ClipData.Item(u));
        }
        for (Job j : list) {   // the file-name pattern from the Queue tab (once per job)
            if (j.named) continue;
            j.named = true;
            Uri src = j.uri != null ? j.uri : (j.sources.isEmpty() ? null : j.sources.get(0));
            if (src != null) j.outName = Naming.outName(ctx, j.outName, Compressor.baseName(Compressor.displayName(ctx, src)));
        }
        jobs.addAll(list);
        SavedQueue.save(ctx);
        Intent i = new Intent(ctx, CompressService.class).setAction(ACTION_RUN);
        if (clip != null) {
            i.setClipData(clip);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);   // keep read access while we work
        }
        try {
            ctx.startForegroundService(i);
            return true;
        } catch (Exception e) {   // Android 12+: no starting from the background
            return false;
        }
    }

    /** Waiting jobs that couldn't start while the app was in the background: start them now. */
    public static void resume(Context ctx) {
        if (active || count(QUEUED) == 0) return;
        try { ctx.startForegroundService(new Intent(ctx, CompressService.class).setAction(ACTION_RUN)); } catch (Exception ignored) {}
    }

    public static int count(int state) {
        int n = 0;
        synchronized (jobs) { for (Job j : jobs) if (j.state == state) n++; }
        return n;
    }

    /**
     * One video made of several, one after another, re-encoded into one frame size.
     * shape: 0 the shape used most (by length), 1 like the first video, 2 landscape, 3 portrait.
     */
    public static Job joinJob(List<Uri> uris, List<Long> durMs, List<int[]> sizes, int shape, String outName, String quality) {
        Job j = new Job();
        j.kind = KIND_EDIT;
        j.segments = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < uris.size(); i++) {
            j.segments.add(new Compressor.Segment(uris.get(i), 0, durMs.get(i)));
            total += durMs.get(i);
        }
        int[] f = sizes.get(0);
        if (shape == 0) {   // the size whose videos last longest in total
            java.util.Map<String, Long> per = new java.util.HashMap<>();
            long best = -1;
            for (int i = 0; i < sizes.size(); i++) {
                int[] s = sizes.get(i);
                if (s[0] <= 0 || s[1] <= 0) continue;
                String k = s[0] + "x" + s[1];
                long t = per.getOrDefault(k, 0L) + durMs.get(i);
                per.put(k, t);
                if (t > best) { best = t; f = s; }
            }
        } else if (shape >= 2) {
            int big = 0;
            for (int[] s : sizes) big = Math.max(big, Math.max(s[0], s[1]));
            big = Math.min(1920, Math.max(640, big));
            int small = (int) Math.round(big * 9 / 16.0) & ~1;
            f = shape == 2 ? new int[]{big, small} : new int[]{small, big};
        }
        j.extras = new Compressor.EditExtras();
        if (f[0] >= 16 && f[1] >= 16) {   // sizes unknown: the first video's size is used
            j.extras.frameW = f[0] & ~1;
            j.extras.frameH = f[1] & ~1;
        }
        j.quality = quality;
        j.shortSide = 0;
        j.outName = outName;
        j.name = outName;
        j.detail = "Stitching " + uris.size() + " videos · " + RecordingSession.fmt(total) + (j.extras.frameW > 0 ? " · " + j.extras.frameW + "×" + j.extras.frameH : "");
        j.sources.addAll(new java.util.LinkedHashSet<>(uris));
        return j;
    }

    /** Removes one finished, failed or cancelled job from the list. */
    public static void remove(Job j) {
        if (j.state == QUEUED || j.state == RUNNING) return;
        jobs.remove(j);
    }

    /** Overall progress of the jobs that are waiting or running (0..100), or -1 when nothing is going on. */
    public static int overall() {
        int n = 0, sum = 0;
        synchronized (jobs) {
            for (Job j : jobs) {
                if (j.state == RUNNING) { n++; sum += j.progress; }
                else if (j.state == QUEUED) n++;
            }
        }
        return n == 0 ? -1 : sum / n;
    }

    public static void clearFinished() {
        synchronized (jobs) { jobs.removeIf(j -> j.state == DONE || j.state == FAILED || j.state == CANCELLED); }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Video queue", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Progress of the video compression queue");
        nm.createNotificationChannel(ch);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_RUN.equals(action) || ACTION_ADD.equals(action)) {
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            active = true;
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LecCamPlusUltra:work");
                wakeLock.acquire(10 * 60 * 60 * 1000L);
            }
            fill();
            notifyProgress(true);
        } else if (ACTION_CANCEL_ALL.equals(action)) {
            cancelAll();
        } else if (ACTION_SKIP.equals(action)) {
            long id = intent.getLongExtra("id", -1);
            for (Job j : new ArrayList<>(running.keySet())) {
                if (j.id != id) continue;
                Compressor c = running.remove(j);
                if (c != null) c.cancel();
                j.state = CANCELLED;
            }
            fill();
        } else if (running.isEmpty() && !active) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** How many jobs may run at the same time (Queue tab setting, 1–3). */
    static int limit(Context ctx) {
        return Math.max(1, Math.min(3, ctx.getSharedPreferences("settings", MODE_PRIVATE).getInt("parallel", 1) + 1));   // spinner position 0–2
    }

    /** Transcripts use the whole processor (or the phone's one speech recogniser), so they run alone. */
    private static boolean alone(Job j) { return j.kind == KIND_STT || j.kind == KIND_TRANSLATE || j.kind == KIND_STUDY || (j.kind == KIND_PICS && j.handout); }   // speech and translation: one at a time

    private boolean filling, fillAgain;

    /** Starts waiting jobs until the limit is reached; ends the service when nothing is left. */
    private void fill() {
        if (filling) { fillAgain = true; return; }   // a job that ends at once calls back in here
        filling = true;
        try {
            do { fillAgain = false; fillOnce(); } while (fillAgain);
        } finally { filling = false; }
    }

    private void fillOnce() {
        for (;;) {
            if (running.size() >= limit(this)) return;
            for (Job r : running.keySet()) if (alone(r)) return;
            Job job = null;
            synchronized (jobs) { for (Job j : jobs) if (j.state == QUEUED) { job = j; break; } }
            if (job == null) { if (running.isEmpty()) finishAll(); return; }
            if (alone(job) && !running.isEmpty()) return;   // waits until the others are done
            start(job);
        }
    }

    private void start(final Job j) {
        final Compressor compressor = new Compressor(this);
        compressor.forceSub = j.sub;
        compressor.toRecordings = j.toRecordings;
        running.put(j, compressor);
        j.state = RUNNING;
        j.progress = 0;
        notifyProgress(true);
        SavedQueue.save(this);
        Compressor.Callback cb = new Compressor.Callback() {
            @Override public void onProgress(int percent) { j.progress = percent; notifyProgress(false); }
            @Override public void onDone(long outBytes, String outName, Uri outUri) {
                if (running.get(j) != compressor) return;   // cancelled meanwhile
                j.outBytes = outBytes; j.outFile = outName; j.outUri = outUri; j.note = compressor.lastNote; j.srtUri = compressor.srtUri;
                if ((j.kind == KIND_PICS || j.kind == KIND_STT || j.kind == KIND_TRANSLATE || j.kind == KIND_STUDY || j.midi) && compressor.picNote != null) j.note = compressor.picNote + (j.note != null ? " · " + j.note : "");
                j.progress = 100; j.state = DONE; doneCount++;
                if (j.kind == KIND_STT && j.burn && compressor.srtText != null) subtitledCopy(j, compressor.srtText);
                running.remove(j); fill(); notifyProgress(true);
                if (j.deleteAfter != null && outUri != null) {
                    final List<Uri> parts = new ArrayList<>(j.deleteAfter);
                    final android.content.Context app = getApplicationContext();
                    final String before = j.note;
                    new Thread(() -> {
                        int gone = 0;
                        for (Uri u : parts) try {
                            boolean ok = android.provider.DocumentsContract.isDocumentUri(app, u)   // parts in a chosen folder
                                    ? android.provider.DocumentsContract.deleteDocument(app.getContentResolver(), u)
                                    : app.getContentResolver().delete(u, null, null) > 0;
                            if (ok) gone++;
                        } catch (Exception ignored) {}
                        j.note = (gone == parts.size() ? "the " + gone + " parts were replaced by this video"
                                : "the parts were kept; delete them in the Library if you don't need them") + (before != null ? " · " + before : "");
                    }, "remove-parts").start();
                }
                final String wanted = j.outName;   // renamed while it was being made
                if (outUri != null && wanted != null && !wanted.equals(outName)) {
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> {
                        Uri u = Compressor.renameSaved(app, outUri, wanted);
                        if (u != null) { j.outUri = u; j.outFile = Compressor.displayName(app, u); }
                    }, "rename").start();
                }
            }
            @Override public void onFailed(String error) {
                if (running.get(j) != compressor) return;   // cancelled meanwhile
                j.error = error; j.state = FAILED; failCount++;
                running.remove(j); fill(); notifyProgress(true);
            }
        };
        if (j.kind == KIND_EDIT) compressor.startEdit(j.segments, j.quality, j.shortSide, j.extras, j.outName, cb);
        else if (j.kind == KIND_STT) compressor.startTranscript(j.uri, j.lang, j.langName, j.name, j.outName, j.words, j.subject, j.readSlides, cb);
        else if (j.kind == KIND_TRANSLATE) compressor.startTranslate(j.uri, j.trFrom, j.trTo, j.name, j.outName, cb);
        else if (j.kind == KIND_STUDY) compressor.startStudy(j.uri, j.sources.size() > 1 ? j.sources : null, j.aiPack, j.aiLang, j.aiAnki, j.name, j.outName, cb);
        else if (j.kind == KIND_PICS && j.picChapters) compressor.startSlideChapters(j.uri, j.picSens, j.outName, cb);
        else if (j.kind == KIND_PICS && j.handout) compressor.startHandout(j.uri, j.lang, j.langName, j.picSens, j.name, j.outName, cb);
        else if (j.kind == KIND_PICS) compressor.startPictures(j.uri, j.picSheet, j.picZip, j.picSens, j.picGrid, j.name, j.outName, cb);
        else if (j.kind == KIND_OVERLAY) compressor.startOverlay(j.overlay, j.quality, j.outName, cb);
        else if (j.kind == KIND_CONVERT && j.midi) compressor.startMidi(j.uri, j.fmt, j.kbps, Compressor.baseName(j.name), j.outName, cb);
        else if (j.kind == KIND_CONVERT) compressor.startConvert(j.uri, j.fmt, j.kbps, j.outName, cb);
        else compressor.start(j.uri, j.outName, j.opt, cb);
    }

    /** After a transcript: a copy of the video with its subtitles drawn in (Merge tab style). Audio files are skipped. */
    private void subtitledCopy(Job t, String srt) {
        try {
            String type = getContentResolver().getType(t.uri);
            if (type != null && !type.startsWith("video/")) return;
            if (type == null && !t.name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(mp4|mkv|mov|webm|m4v|3gp)$")) return;
            Subtitles subs = Subtitles.parse(srt, "transcript.srt");
            android.content.SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
            subs.srtSize = p.getInt("subSize", 1);
            subs.posMode = p.getInt("subPos3", 0);
            subs.srtBox = p.getBoolean("subBox", false);
            subs.srtColor = p.getInt("subColor", 0xFFFFFFFF);
            subs.stack = new int[]{1, 2, 0}[Math.max(0, Math.min(2, p.getInt("subStack", 0)))];
            Compressor.Overlay o = new Compressor.Overlay();
            o.video = t.uri;
            o.subs = subs;
            Job j = new Job();
            j.kind = KIND_OVERLAY;
            j.uri = t.uri;
            j.overlay = o;
            j.name = t.name;
            j.named = true;
            j.outName = Compressor.baseName(t.name) + " (subtitled).mp4";
            j.inBytes = t.inBytes;
            j.quality = "balanced";
            j.detail = "Adds the transcript's subtitles to the video";
            j.sources.add(t.uri);
            List<Job> list = new ArrayList<>();
            list.add(j);
            enqueueJobs(this, list);
        } catch (Exception e) {
            t.note = (t.note != null ? t.note + " · " : "") + "the subtitled copy couldn't be started: " + e.getMessage();
        }
    }

    private void cancelAll() {
        synchronized (jobs) { for (Job j : jobs) if (j.state == QUEUED || j.state == RUNNING) j.state = CANCELLED; }
        for (Compressor c : running.values()) c.cancel();
        running.clear();
        finishAll();
    }

    /** Cancel one video from the screen: if it is the running one, move on to the next. */
    public static void cancelJob(Context ctx, Job j) {
        if (j.state == QUEUED) { j.state = CANCELLED; SavedQueue.save(ctx); return; }
        if (j.state == RUNNING) ctx.startService(new Intent(ctx, CompressService.class).setAction(ACTION_SKIP).putExtra("id", j.id));
    }

    private void finishAll() {
        active = false;
        SavedQueue.save(this);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (doneCount + failCount > 0) {
            Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pOpen = PendingIntent.getActivity(this, 5, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_rec)
                    .setContentTitle(doneCount + (doneCount == 1 ? " file ready" : " files ready"))
                    .setContentText((failCount > 0 ? failCount + " failed · " : "") + (Compressor.chosenFolder(this) != null ? "Saved in your chosen folder"
                            : "Saved in " + Folders.MAIN))
                    .setContentIntent(pOpen)
                    .setAutoCancel(true)
                    .build();
            getSystemService(NotificationManager.class).notify(DONE_NOTIF_ID, n);
        }
        doneCount = 0;
        failCount = 0;
        stopSelf();
    }

    private Notification buildNotification() {
        int total, finished;
        List<Job> runs = new ArrayList<>(running.keySet());
        Job run = runs.isEmpty() ? null : runs.get(0);
        int avg = 0;
        for (Job r : runs) avg += r.progress;
        if (!runs.isEmpty()) avg /= runs.size();
        synchronized (jobs) {
            total = 0; finished = 0;
            for (Job j : jobs) {
                if (j.state == CANCELLED) continue;
                if (j.state == QUEUED || j.state == RUNNING) total++;
            }
            for (Job j : jobs) if (j.state == DONE || j.state == FAILED) finished++;
        }
        int all = total + finished, position = finished + (run != null ? 1 : 0);
        String title = runs.size() > 1 ? "Working on " + runs.size() + " files · " + finished + " of " + all + " done"
                : run != null ? "Working on " + position + " of " + all : "Preparing videos";
        String text = runs.size() > 1 ? run.name + " and " + (runs.size() - 1) + " more · " + avg + "%"
                : run != null ? run.name + " · " + run.progress + "%" : "Starting…";
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pOpen = PendingIntent.getActivity(this, 4, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent pCancel = PendingIntent.getService(this, 6, new Intent(this, CompressService.class).setAction(ACTION_CANCEL_ALL),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_rec)
                .setContentTitle(title)
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setContentIntent(pOpen)
                .setProgress(100, avg, run == null)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stop), "Cancel all", pCancel).build());
        return b.build();
    }

    private void notifyProgress(boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastNotify < 1000) return;
        lastNotify = now;
        if (active) getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotification());
    }

    @Override
    public void onDestroy() {
        for (Map.Entry<Job, Compressor> e : running.entrySet()) { e.getValue().cancel(); e.getKey().state = CANCELLED; }
        running.clear();
        active = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
