package com.lecturerecorder.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.net.Uri;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Foreground service that owns the MediaProjection and the ScreenRecorder. */
public class RecorderService extends Service {
    public static final String ACTION_START = "start", ACTION_PAUSE = "pause", ACTION_RESUME = "resume", ACTION_STOP = "stop",
            ACTION_BOOKMARK = "bookmark";
    private static final String CHANNEL = "recording2";   // "recording" (low importance) was shown folded away on some phones
    private static final int NOTIF_ID = 1;

    // Simple shared state that the screen polls.
    public static volatile boolean recording = false, paused = false, finishing = false;
    public static volatile long startedAt = 0, pausedMs = 0, pauseStartedAt = 0;
    public static volatile String lastError = null;
    public static volatile long waitingUntil = 0;   // > 0: "Start at" is set and the recording hasn't begun yet
    public static volatile long stopAfterMs = 0;
    private static volatile String warning = null;
    /** A warning that no longer applies; the app removes it from the screen. */
    public static volatile String clearedWarning = null;
    private ScreenRecorder.Config pendingCfg;
    public static final List<String> saved = Collections.synchronizedList(new ArrayList<>());
    private static volatile ScreenRecorder recorder;

    private MediaProjection projection;
    private PowerManager.WakeLock wakeLock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean stopRequested = false;

    public static long bytes() { ScreenRecorder r = recorder; return r == null ? 0 : r.totalBytes; }

    /** Sound level for the meter: 0..1, or -1 when the recording has no sound. */
    public static float level() { ScreenRecorder r = recorder; return r == null || !r.hasAudio() ? -1f : r.level; }

    private static volatile String lastMark = null;

    /** Bookmark (empty text) or note at the current moment. Returns its title, or null if not recording. */
    public static String addMark(Context ctx, String text) {
        ScreenRecorder r = recorder;
        if (r == null || !recording || finishing) return null;
        String t = r.addMark(text);
        lastMark = t + " at " + RecordingSession.fmt(r.positionMs());
        ctx.startService(new Intent(ctx, RecorderService.class).setAction("refresh"));   // update the notification
        return t;
    }

    /** Bookmarks and notes of the running recording, for the screen. */
    public static List<Mp4Chapters.Chapter> marks() {
        ScreenRecorder r = recorder;
        return r == null ? new ArrayList<Mp4Chapters.Chapter>() : r.marks();
    }

    /** Length of the recording when Stop was pressed: the timer stands still while the file is saved. */
    private static volatile long frozenMs = -1;

    public static long elapsedMs() {
        if (!recording || waitingUntil > 0) return 0;
        if (finishing && frozenMs >= 0) return frozenMs;
        long now = SystemClock.elapsedRealtime();
        return now - startedAt - pausedMs - (paused ? now - pauseStartedAt : 0);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(action)) {
            start(intent);
        } else if (ACTION_PAUSE.equals(action)) {
            if (recorder != null && !paused) { recorder.pause(); paused = true; pauseStartedAt = SystemClock.elapsedRealtime(); notifyUpdate(); }
        } else if (ACTION_RESUME.equals(action)) {
            if (recorder != null && paused) { recorder.resume(); pausedMs += SystemClock.elapsedRealtime() - pauseStartedAt; paused = false; notifyUpdate(); }
        } else if (ACTION_STOP.equals(action)) {
            stopRecording();
        } else if (ACTION_BOOKMARK.equals(action)) {
            addMark(this, null);
        } else if ("refresh".equals(action)) {
            if (recording && !finishing) notifyUpdate();
        }
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private void start(Intent intent) {
        if (recording) return;
        lastError = null;
        ScreenRecorder.Config cfg = new ScreenRecorder.Config();
        cfg.width = intent.getIntExtra("w", 720);
        cfg.height = intent.getIntExtra("h", 1280);
        cfg.dpi = intent.getIntExtra("dpi", 320);
        cfg.fps = intent.getIntExtra("fps", 5);
        cfg.videoBitrate = intent.getIntExtra("vbr", 500_000);
        cfg.audioBitrate = intent.getIntExtra("abr", 48_000);
        cfg.audioMode = intent.getIntExtra("audio", ScreenRecorder.AUDIO_NONE);
        cfg.splitMinutes = intent.getIntExtra("split", 0);
        cfg.hevc = intent.getBooleanExtra("hevc", false);
        cfg.audioOnly = intent.getBooleanExtra("audioOnly", false);
        followTurns = intent.getBooleanExtra("followTurns", true);
        stopAfterMs = intent.getIntExtra("stopAfterMin", 0) * 60_000L;
        long startAt = intent.getLongExtra("startAt", 0);
        warning = null;
        String title = intent.getStringExtra("title");
        if (title != null) cfg.title = title;

        createChannel();
        Intent data = intent.getParcelableExtra("data");
        boolean needProjection = data != null;   // not needed for microphone-only sound recordings
        int type = needProjection ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0;
        if (cfg.audioMode != ScreenRecorder.AUDIO_NONE && Build.VERSION.SDK_INT >= 30) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        if (type == 0) { fail("Nothing to record: choose a sound source or record the screen."); return; }
        try {
            startForeground(NOTIF_ID, buildNotification(), type);
        } catch (SecurityException e) {
            if (!needProjection || cfg.audioOnly) { fail("The microphone isn't allowed for LecCamPlusUltra. Allow it in the phone's app settings."); return; }
            // Microphone not allowed: continue without sound.
            cfg.audioMode = ScreenRecorder.AUDIO_NONE;
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        }

        if (needProjection) {
            int code = intent.getIntExtra("code", 0);
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(code, data);
            if (projection == null) { fail("Screen capture permission was not granted."); return; }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopRecording(); }
            }, main);
        } else if (!cfg.audioOnly) { fail("Screen capture permission was not granted."); return; }

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LecCamPlusUltra:rec");
        wakeLock.acquire(16 * 60 * 60 * 1000L);
        recording = true;
        if (startAt > System.currentTimeMillis() + 1500) {
            // wait for "Start at" with the permission in hand; the phone is kept awake meanwhile
            waitingUntil = startAt;
            pendingCfg = cfg;
            notifyUpdate();
            main.postDelayed(this::beginScheduled, 1000);
            return;
        }
        beginNow(cfg);
    }

    private void beginScheduled() {
        if (!recording || stopRequested || waitingUntil == 0) return;
        if (System.currentTimeMillis() < waitingUntil) { notifyUpdate(); main.postDelayed(this::beginScheduled, 1000); return; }
        waitingUntil = 0;
        ScreenRecorder.Config cfg = pendingCfg;
        pendingCfg = null;
        beginNow(cfg);
    }

    private void beginNow(ScreenRecorder.Config cfg) {
        recorder = new ScreenRecorder(this, projection, cfg, new ScreenRecorder.Listener() {
            @Override public void onPartSaved(String name, long b) { saved.add(0, name + "  (" + String.format(java.util.Locale.US, "%.1f MB", b / 1e6) + ")"); }
            @Override public void onError(String message) { lastError = message; }
            @Override public void onCaptureEnded() {
                // capture is over: end the screen share now, not after the file is saved
                main.post(() -> {
                    try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
                    projection = null;
                    notifyUpdate();
                });
            }
            @Override public void onPartsToJoin(String name, List<Uri> parts, List<Long> durMs, List<int[]> sizes) {
                // "New part that fills the screen, stitched into one video afterwards"
                if (getSharedPreferences("settings", MODE_PRIVATE).getInt("turn", 0) != 0) return;
                CompressService.Job j = CompressService.joinJob(parts, durMs, sizes, 0, name, "high");
                j.named = true;   // the recording's own name
                j.deleteAfter = new ArrayList<>(parts);
                j.sub = Folders.RECORDINGS;   // next to where the parts were
                j.toRecordings = true;
                j.detail = "Stitching the " + parts.size() + " parts of the recording" + j.detail.substring(j.detail.indexOf(" · "));
                long b = 0;
                for (Uri u : parts) try (android.os.ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(u, "r")) { if (fd != null) b += fd.getStatSize(); } catch (Exception ignored) {}
                j.inBytes = b;
                final List<CompressService.Job> one = new ArrayList<>();
                one.add(j);
                final android.content.Context app = getApplicationContext();
                saved.add(0, "Stitching the " + parts.size() + " parts into one video, " + name + ", in the Queue. The parts are removed once it is saved.");
                main.post(() -> {
                    if (!CompressService.enqueueJobs(app, one)) {
                        // the app is in the background, where Android doesn't let it start the queue: ask the user to open it
                        Notification n = new Notification.Builder(app, CHANNEL)
                                .setSmallIcon(R.drawable.ic_stat_rec)
                                .setContentTitle("Recording saved in " + parts.size() + " parts")
                                .setContentText("Open the app to stitch them into one video.")
                                .setAutoCancel(true)
                                .setContentIntent(PendingIntent.getActivity(app, 5, new Intent(app, MainActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                                .build();
                        getSystemService(NotificationManager.class).notify(NOTIF_ID + 10, n);
                    }
                });
            }
        });
        try {
            recorder.start();
        } catch (Exception e) {
            recorder = null;
            recording = false;
            fail(e.getMessage());
            return;
        }
        lastMark = null;
        paused = false;
        pausedMs = 0;
        watchTurns(true);
        startedAt = SystemClock.elapsedRealtime();
        notifyUpdate();
        main.postDelayed(this::watch, 5000);
    }

    static final String CALL_NOTE = "Zoom, Google Meet, Teams and phone calls keep their sound private on Android: apps you install can't record "
            + "the call or the microphone while the call is on. The phone's own screen recorder can on many phones, including Samsung "
            + "(Quick settings › Screen recorder, with media sounds on). Its videos are listed in Library › Phone recordings, "
            + "ready to compress, cut or transcribe. The Windows app also records live classes with sound.";

    /** True while a call app (Zoom, Meet, Teams, a phone call) holds the sound. */
    static boolean inCall(Context ctx) {
        android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        int m = am == null ? 0 : am.getMode();
        return m == android.media.AudioManager.MODE_IN_COMMUNICATION || m == android.media.AudioManager.MODE_IN_CALL;
    }

    private boolean callWarned = false;
    private String lastHealthWarning = null;

    /** Every few seconds while recording: the stop timer, free storage, battery, and calls that block the sound. */
    private void watch() {
        if (!recording || stopRequested || recorder == null) return;
        boolean call = recorder.hasAudio() && inCall(this);
        if (call && !callWarned) {   // a call started (or was on): its sound can't be recorded
            callWarned = true;
            warning = "A call (e.g. Zoom) is using the sound, so it isn't recorded. Use the phone's own screen recorder for live classes.";
            lastError = "A call is using the sound, so this part has no sound. " + CALL_NOTE;
            notifyUpdate();
        } else if (!call && callWarned) {
            callWarned = false;
            if (warning != null && warning.startsWith("A call")) { clearedWarning = warning; warning = null; notifyUpdate(); }
        }
        if (stopAfterMs > 0 && elapsedMs() >= stopAfterMs) {
            lastError = "Stopped automatically after " + RecordingSession.fmt(stopAfterMs) + ". Saving…";
            stopRecording();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastHealth >= 30_000) {
            lastHealth = now;
            String w = null;
            boolean stopNow = false;
            try {
                android.os.StatFs fs = new android.os.StatFs(RecordingSession.root(this).getParentFile().getAbsolutePath());
                long free = fs.getAvailableBytes(), need = bytes() + 300_000_000L;   // saving joins the parts, which needs about the recording's size again
                if (free < 100_000_000L) { stopNow = true; lastError = "The phone is almost full, so the recording was stopped and is being saved. Free some space if saving fails; it will be finished the next time you open the app."; }
                else if (free < need) w = "Storage is getting low (" + Compressor.mb(free) + " free). Stop soon, or free some space: saving needs about " + Compressor.mb(bytes()) + " more.";
            } catch (Exception ignored) {}
            try {
                Intent b = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                    boolean plugged = b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
                    int pct = level < 0 ? 100 : level * 100 / Math.max(1, scale);
                    // stop with enough charge left to save: saving takes about a minute per hour recorded
                    if (!plugged && pct <= 4) { stopNow = true; lastError = "The battery is almost empty, so the recording was stopped and saved."; }
                    else if (!plugged && pct <= 10) w = (w == null ? "" : w + " ") + "Battery at " + pct + "%: plug in the charger to keep recording.";
                }
            } catch (Exception ignored) {}
            if (stopNow) { stopRecording(); return; }
            if (w != null && !w.equals(warning) && !w.equals(lastHealthWarning)) { lastHealthWarning = w; if (!callWarned) warning = w; lastError = w; notifyUpdate(); }   // storage or battery, also during a call
            if (w == null) lastHealthWarning = null;
            if (w == null && warning != null && !callWarned) { clearedWarning = warning; warning = null; notifyUpdate(); }   // e.g. the charger was plugged in
        }
        main.postDelayed(this::watch, 5000);
    }

    private long lastHealth = 0;

    private void fail(String msg) {
        lastError = msg;
        recording = false;
        waitingUntil = 0;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        projection = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    // ---- turning the phone while recording ----
    private boolean followTurns = true;
    private android.hardware.display.DisplayManager.DisplayListener turnListener;

    /** When the phone turns (portrait ↔ landscape), the recorder continues in a new part with the new shape. */
    private void watchTurns(boolean on) {
        android.hardware.display.DisplayManager dm = getSystemService(android.hardware.display.DisplayManager.class);
        if (dm == null) return;
        if (turnListener != null) { try { dm.unregisterDisplayListener(turnListener); } catch (Exception ignored) {} turnListener = null; }
        if (!on || !followTurns || recorder == null) return;
        turnListener = new android.hardware.display.DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) {}
            @Override public void onDisplayRemoved(int id) {}
            @Override public void onDisplayChanged(int id) {
                if (id != android.view.Display.DEFAULT_DISPLAY || recorder == null) return;
                android.util.DisplayMetrics m = new android.util.DisplayMetrics();
                android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
                if (d == null) return;
                d.getRealMetrics(m);
                recorder.turned(m.widthPixels > m.heightPixels);
            }
        };
        dm.registerDisplayListener(turnListener, main);
    }

    private void stopRecording() {
        if (stopRequested) return;
        stopRequested = true;
        if (waitingUntil > 0) {   // "Start at" not reached yet: cancel, nothing recorded
            waitingUntil = 0;
            pendingCfg = null;
            recording = false;
            lastError = "Cancelled. Nothing was recorded.";
            try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
            projection = null;
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        frozenMs = elapsedMs();
        finishing = true;
        lastMark = null;
        if (recording) { notifyUpdate(); main.postDelayed(this::saveTick, 1000); }   // "Saving the recording…"
        final ScreenRecorder r = recorder;
        watchTurns(false);
        new Thread(() -> {
            if (r != null) r.stop();
            main.post(() -> {
                recorder = null;
                recording = false;
                paused = false;
                finishing = false;
                frozenMs = -1;
                try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
                projection = null;
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        }, "rec-stop").start();
    }

    /** Saving progress in the notification, once a second. */
    private void saveTick() {
        if (!finishing) return;
        notifyUpdate();
        main.postDelayed(this::saveTick, 1000);
    }

    // ---------------- notification ----------------
    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        try { nm.deleteNotificationChannel("recording"); } catch (Exception ignored) {}
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Shown while a lecture is being recorded, with Pause, Bookmark and Stop");
        ch.setSound(null, null);   // no sound or vibration, but shown in full with its buttons
        ch.enableVibration(false);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private PendingIntent action(String a, int req) {
        Intent i = new Intent(this, RecorderService.class).setAction(a);
        return PendingIntent.getService(this, req, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pOpen = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_rec)
                .setContentTitle(finishing ? "Saving the recording…" : waitingUntil > 0 ? "Recording starts at " + clock(waitingUntil)
                        : paused ? "Recording paused" : "Recording lecture")
                .setContentText(finishing ? (RecordingSession.saveProgress >= 0 ? RecordingSession.saveProgress + "% · " : "") + "You can use other apps meanwhile." : waitingUntil > 0 ? "Keep the phone on, or tap Cancel to stop."
                        : warning != null ? "⚠ " + warning : lastMark != null ? "★ " + lastMark.replaceFirst("^★ ", "")
                        : "Tap ★ to bookmark a moment.")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pOpen)
                .setVisibility(Notification.VISIBILITY_PUBLIC)   // buttons also on the lock screen
                .setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);   // no 10-second delay
        if (finishing) b.setProgress(100, Math.max(0, RecordingSession.saveProgress), RecordingSession.saveProgress < 0);
        if (recording && !finishing && waitingUntil > 0) {
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stop),
                    "Cancel", action(ACTION_STOP, 2)).build());
        } else if (recording && !finishing) {
            b.setUsesChronometer(!paused).setWhen(System.currentTimeMillis() - elapsedMs());
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, paused ? R.drawable.ic_play : R.drawable.ic_pause),
                    paused ? "Resume" : "Pause", action(paused ? ACTION_RESUME : ACTION_PAUSE, 1)).build());
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_bookmark),
                    "★ Bookmark", action(ACTION_BOOKMARK, 3)).build());
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stop),
                    "Stop & save", action(ACTION_STOP, 2)).build());
            // keep the three buttons visible even when the notification is folded
            b.setStyle(new Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2));
        }
        return b.build();
    }

    static String clock(long epochMs) {
        return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(epochMs));
    }

    private void notifyUpdate() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(NOTIF_ID, buildNotification());
    }

    @Override
    public void onDestroy() {
        if (recording && !stopRequested) stopRecording();
        super.onDestroy();
    }
}
