package com.lecturerecorder.app;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.net.Uri;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Low-storage screen recorder: MediaProjection → VirtualDisplay → hardware video encoder,
 * plus optional phone-audio and/or microphone capture → AAC. While recording, everything is written
 * into 3-minute checkpoint files, so a crash or a dead battery loses at most a few minutes; on Stop
 * they are joined (without re-encoding) into the final MP4 in Movies/LecCamPlusUltra, with bookmarks and
 * notes as chapters. Supports pause/resume and splitting into parts.
 */
public class ScreenRecorder {
    private static final String TAG = "ScreenRecorder";
    public static final int AUDIO_NONE = 0, AUDIO_PHONE = 1, AUDIO_MIC = 2, AUDIO_BOTH = 3;
    private static final int SAMPLE_RATE = 48000;

    public static class Config {
        public int width, height, dpi, fps, videoBitrate, audioBitrate, audioMode, splitMinutes;
        public boolean hevc, audioOnly;   // audioOnly: sound recording (no screen), saved as .m4a
        public String title = "Lecture";
    }

    public interface Listener {
        void onPartSaved(String name, long bytes);
        /** Recording has stopped capturing; saving the file follows. */
        default void onCaptureEnded() {}
        /** Parts made by turning the phone, ready to be joined into one video. */
        default void onPartsToJoin(String name, List<Uri> parts, List<Long> durMs, List<int[]> sizes) {}
        void onError(String message);
    }

    private final Context ctx;
    private final MediaProjection projection;
    private final Config cfg;
    private final Listener listener;

    private MediaCodec venc, aenc;
    private Surface inputSurface;
    private VirtualDisplay display;
    private AudioRecord recPhone, recMic;
    /** Loudness of the sound being recorded right now (0..1, root mean square), for the level meter. */
    public volatile float level = 0f;
    public boolean hasAudio() { return cfg != null && cfg.audioMode != AUDIO_NONE; }
    private Thread videoThread, audioThread;
    private volatile boolean running, stopping;

    // muxing state (guarded by lock)
    private static final long CHECKPOINT_US = 3 * 60_000_000L;   // a crash loses at most about this much
    private final Object lock = new Object();
    private final RecordingSession session;
    private MediaFormat vFormat, aFormat;
    private MediaMuxer muxer, prevMuxer;
    private File cpFile;
    private int vTrack = -1, aTrack = -1, prevATrack = -1, cpNo = 0, groupNo = 0, bookmarks = 0;
    private boolean needKey = true, splitRequested = false, rollRequested = false, resumeKey = false, pendingNewGroup = false;
    private volatile int[] pendingSize;          // the phone was turned: switch the picture shape (new part)
    private boolean newPartOnFormat = false, sameGroupOnFormat = false;
    private long recBaseUs = -1, groupBaseUs = 0, cpBaseUs = 0, prevCpBaseUs = 0, cpBytes = 0, lastV = -1, lastA = -1, prevLastA = -1;
    private final List<Mp4Chapters.Chapter> marks = new ArrayList<>();

    // pause state
    private volatile boolean paused;
    private long pauseStartUs, pausedTotalUs, dropBeforeUs;

    // stats
    public volatile long totalBytes = 0;

    public ScreenRecorder(Context ctx, MediaProjection projection, Config cfg, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.projection = projection;
        this.cfg = cfg;
        this.listener = listener;
        String stamp = new SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(new Date());
        this.session = RecordingSession.create(this.ctx, cfg.title, stamp);
    }

    private static long nowUs() { return System.nanoTime() / 1000; }

    public void start() throws Exception {
        if (cfg.audioOnly) {
            if (cfg.audioMode == AUDIO_NONE) throw new Exception("Sound-only recording needs a sound source: microphone or phone audio.");
            setupAudio();   // without sound there is nothing to record: let the error through
            session.line("audio\t1");
        } else {
            setupVideo();
            if (cfg.audioMode != AUDIO_NONE) {
                try { setupAudio(); } catch (Exception e) {
                    Log.w(TAG, "audio setup failed", e);
                    releaseAudio();
                    cfg.audioMode = AUDIO_NONE;
                    listener.onError("Sound couldn't be recorded (" + e.getMessage() + "). Recording video only.");
                }
            }
            display = projection.createVirtualDisplay("LectureCam", cfg.width, cfg.height, cfg.dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, inputSurface, null, null);
        }
        running = true;
        if (!cfg.audioOnly) {
            videoThread = new Thread(this::videoLoop, "rec-video");
            videoThread.start();
        }
        if (cfg.audioMode != AUDIO_NONE) {
            audioThread = new Thread(this::audioLoop, "rec-audio");
            audioThread.start();
        }
    }

    /** The phone was turned while recording: continue in a new part with the new shape. */
    public void turned(boolean landscape) {
        if (cfg.audioOnly || !running) return;
        int lo = Math.max(cfg.width, cfg.height), sh = Math.min(cfg.width, cfg.height);
        int w = landscape ? lo : sh, h = landscape ? sh : lo;
        if (w == cfg.width && h == cfg.height) { pendingSize = null; return; }   // turned back before the switch happened
        pendingSize = new int[]{w, h, cfg.dpi};
    }

    /** Swaps in a new encoder of the new size; the old one is drained into the current part, which then ends. */
    private void swapEncoder(int[] sz) {
        MediaCodec old = venc;
        android.view.Surface oldSurface = inputSurface;
        int ow = cfg.width, oh = cfg.height, odpi = cfg.dpi;
        try {
            cfg.width = sz[0]; cfg.height = sz[1]; cfg.dpi = sz[2];
            setupVideo();   // sets venc / inputSurface
        } catch (Exception e) {
            cfg.width = ow; cfg.height = oh; cfg.dpi = odpi;
            venc = old; inputSurface = oldSurface;
            Log.w(TAG, "new encoder failed; keeping the old shape", e);
            return;
        }
        try {
            display.setSurface(inputSurface);
            display.resize(cfg.width, cfg.height, cfg.dpi);
        } catch (Exception e) { Log.w(TAG, "display resize", e); }
        // finish the old encoder into the current part
        try { old.signalEndOfInputStream(); } catch (Exception ignored) {}
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long until = System.currentTimeMillis() + 800;
        try {
            while (System.currentTimeMillis() < until) {
                int idx = old.dequeueOutputBuffer(info, 10_000);
                if (idx >= 0) {
                    ByteBuffer b = old.getOutputBuffer(idx);
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && b != null) write(true, b, info);
                    old.releaseOutputBuffer(idx, false);
                    if (eos) break;
                }
            }
        } catch (Exception ignored) {}
        try { old.stop(); } catch (Exception ignored) {}
        try { old.release(); } catch (Exception ignored) {}
        try { if (oldSurface != null) oldSurface.release(); } catch (Exception ignored) {}
        synchronized (lock) {   // end this part; the next one opens when the new encoder reports its format
            closeMuxer(prevMuxer);
            prevMuxer = null;
            closeMuxer(muxer);
            muxer = null;
            vFormat = null;
            rollRequested = false;
            splitRequested = false;
            newPartOnFormat = true;
        }
        session.line("size\t" + cfg.width + "\t" + cfg.height);
    }

    private void setupVideo() throws Exception {
        String[] mimes = cfg.hevc
                ? new String[]{MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC}
                : new String[]{MediaFormat.MIMETYPE_VIDEO_AVC};
        Exception last = null;
        for (String mime : mimes) {
            for (int attempt = 0; attempt < 2; attempt++) {
                MediaCodec codec = null;
                try {
                    MediaFormat f = MediaFormat.createVideoFormat(mime, cfg.width, cfg.height);
                    f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                    f.setInteger(MediaFormat.KEY_BIT_RATE, cfg.videoBitrate);
                    f.setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps);
                    f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5);
                    if (attempt == 0) {
                        // Cap frames sent to the encoder, and repeat the last frame when the screen is still.
                        f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, cfg.fps);
                        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L);
                        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
                    }
                    codec = MediaCodec.createEncoderByType(mime);
                    codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    inputSurface = codec.createInputSurface();
                    codec.start();
                    venc = codec;
                    cfg.hevc = MediaFormat.MIMETYPE_VIDEO_HEVC.equals(mime);
                    return;
                } catch (Exception e) {
                    last = e;
                    if (codec != null) try { codec.release(); } catch (Exception ignored) {}
                }
            }
        }
        throw new Exception("This phone's video encoder refused the settings: " + (last != null ? last.getMessage() : ""));
    }

    @android.annotation.SuppressLint("MissingPermission")   // the microphone permission is checked before recording starts
    private void setupAudio() throws Exception {
        AudioFormat fmt = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min * 4, 16384);
        if (cfg.audioMode == AUDIO_PHONE || cfg.audioMode == AUDIO_BOTH) {
            AudioPlaybackCaptureConfiguration pc = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            recPhone = new AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(buf)
                    .setAudioPlaybackCaptureConfig(pc).build();
            if (recPhone.getState() != AudioRecord.STATE_INITIALIZED) throw new Exception("phone audio unavailable");
        }
        if (cfg.audioMode == AUDIO_MIC || cfg.audioMode == AUDIO_BOTH) {
            recMic = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(fmt).setBufferSizeInBytes(buf).build();
            if (recMic.getState() != AudioRecord.STATE_INITIALIZED) throw new Exception("microphone unavailable");
        }
        MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, cfg.audioBitrate);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        aenc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        aenc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        aenc.start();
    }

    // ---------------- video ----------------
    private void videoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long stopDeadline = 0;
        try {
            while (true) {
                int[] sz = pendingSize;
                if (sz != null && !stopping) { pendingSize = null; swapEncoder(sz); }
                if (stopping && stopDeadline == 0) stopDeadline = System.currentTimeMillis() + 3000;
                if (stopDeadline != 0 && System.currentTimeMillis() > stopDeadline) break;
                int idx = venc.dequeueOutputBuffer(info, 10_000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (lock) {
                        vFormat = venc.getOutputFormat();
                        if (newPartOnFormat) {
                            newPartOnFormat = false;
                            boolean newGroup = !sameGroupOnFormat;
                            sameGroupOnFormat = false;
                            try { openCheckpoint(newGroup); } catch (Exception e) { listener.onError("Couldn't continue the recording file: " + e.getMessage()); }
                            requestKeyFrame();
                        } else maybeOpenFirstPart();
                    }
                } else if (idx >= 0) {
                    ByteBuffer b = venc.getOutputBuffer(idx);
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && b != null) {
                        write(true, b, info);
                    }
                    venc.releaseOutputBuffer(idx, false);
                    if (eos) break;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "video loop", e);
            if (stopping) return;
            if (++videoRestarts <= 3) {
                // e.g. the encoder was reset by the system when the phone got hot: carry on with a new one
                if (restartEncoder()) { listener.onError("The video encoder had a problem and was restarted; a second or two may be missing."); videoLoop(); return; }
            }
            listener.onError("Video recording stopped: " + e.getMessage() + ". The sound is still being recorded; stop and start again to record the screen.");
        }
    }

    private int videoRestarts = 0;

    /** A new encoder of the same size after an error; the recording continues in the same part. */
    private boolean restartEncoder() {
        MediaCodec old = venc;
        Surface oldSurface = inputSurface;
        try {
            setupVideo();
            display.setSurface(inputSurface);
        } catch (Exception e) {
            Log.w(TAG, "encoder restart failed", e);
            venc = old;
            inputSurface = oldSurface;
            return false;
        }
        try { old.release(); } catch (Exception ignored) {}
        try { if (oldSurface != null) oldSurface.release(); } catch (Exception ignored) {}
        synchronized (lock) {   // finish this checkpoint; the next one opens when the new encoder reports its format
            closeMuxer(prevMuxer);
            prevMuxer = null;
            closeMuxer(muxer);
            muxer = null;
            vFormat = null;
            rollRequested = false;
            splitRequested = false;
            newPartOnFormat = true;
            sameGroupOnFormat = true;
        }
        return true;
    }

    // ---------------- audio ----------------
    private void audioLoop() {
        final int frames = 1024;
        short[] a = new short[frames], m = new short[frames];
        byte[] pcm = new byte[frames * 2];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            if (recPhone != null) recPhone.startRecording();
            if (recMic != null) recMic.startRecording();
            while (running) {
                int n;
                if (recPhone != null && recMic != null) {
                    int n1 = recPhone.read(a, 0, frames);
                    int n2 = recMic.read(m, 0, frames);
                    n = Math.max(0, Math.min(n1, n2));
                    for (int i = 0; i < n; i++) {
                        int s = a[i] + m[i];
                        a[i] = (short) Math.max(-32768, Math.min(32767, s));
                    }
                } else {
                    AudioRecord r = recPhone != null ? recPhone : recMic;
                    n = r.read(a, 0, frames);
                }
                if (n <= 0) {
                    // 0 = nothing yet; < 0 = the sound stopped (e.g. a call took the microphone, or the audio system restarted)
                    try { Thread.sleep(n == 0 ? 5 : 50); } catch (InterruptedException ie) { break; }
                    if (n < 0 && ++audioErrors % 40 == 0) reopenAudio();   // about every 2 seconds
                    continue;
                }
                if (audioErrors >= 40) listener.onError("The sound is being recorded again.");
                audioErrors = 0;
                long sq = 0;
                for (int i = 0; i < n; i++) sq += (long) a[i] * a[i];
                level = (float) (Math.sqrt((double) sq / n) / 32768.0);
                long pts = nowUs() - (n * 1_000_000L / SAMPLE_RATE);
                if (paused) { drainAudio(info, false); continue; }
                for (int i = 0; i < n; i++) { pcm[2 * i] = (byte) a[i]; pcm[2 * i + 1] = (byte) (a[i] >> 8); }
                int in = aenc.dequeueInputBuffer(10_000);
                if (in >= 0) {
                    ByteBuffer ib = aenc.getInputBuffer(in);
                    ib.clear();
                    ib.put(pcm, 0, n * 2);
                    aenc.queueInputBuffer(in, 0, n * 2, pts, 0);
                }
                drainAudio(info, false);
            }
            int in = aenc.dequeueInputBuffer(100_000);
            if (in >= 0) aenc.queueInputBuffer(in, 0, 0, nowUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drainAudio(info, true);
        } catch (Exception e) {
            Log.e(TAG, "audio loop", e);
        }
    }

    private int audioErrors = 0;

    /** The sound source stopped working: open it again (the encoder keeps running, so the file stays one piece). */
    @android.annotation.SuppressLint("MissingPermission")
    private void reopenAudio() {
        if (audioErrors == 40) listener.onError("The sound stopped (another app may be using the microphone). Trying to continue…");
        try {
            AudioFormat fmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
            int buf = Math.max(AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 4, 16384);
            if (recPhone != null) {
                try { recPhone.release(); } catch (Exception ignored) {}
                AudioPlaybackCaptureConfiguration pc = new AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
                recPhone = new AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(buf).setAudioPlaybackCaptureConfig(pc).build();
                recPhone.startRecording();
            }
            if (recMic != null) {
                try { recMic.release(); } catch (Exception ignored) {}
                recMic = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(fmt).setBufferSizeInBytes(buf).build();
                recMic.startRecording();
            }
        } catch (Exception e) {
            Log.w(TAG, "reopen audio", e);
        }
    }

    private void drainAudio(MediaCodec.BufferInfo info, boolean untilEos) {
        long deadline = System.currentTimeMillis() + 2000;
        while (true) {
            int idx = aenc.dequeueOutputBuffer(info, untilEos ? 10_000 : 0);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEos || System.currentTimeMillis() > deadline) return;
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (lock) { aFormat = aenc.getOutputFormat(); maybeOpenFirstPart(); }
            } else if (idx >= 0) {
                ByteBuffer b = aenc.getOutputBuffer(idx);
                boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && b != null && !paused) {
                    write(false, b, info);
                }
                aenc.releaseOutputBuffer(idx, false);
                if (eos) return;
            }
        }
    }

    // ---------------- muxing: 3-minute checkpoint files, joined when the recording stops ----------------
    private void maybeOpenFirstPart() {
        boolean wantAudio = cfg.audioMode != AUDIO_NONE;
        if (muxer == null && cpNo == 0 && (cfg.audioOnly || vFormat != null) && (!wantAudio || aFormat != null)) {
            try { openCheckpoint(true); } catch (Exception e) { listener.onError("Couldn't create the recording file: " + e.getMessage()); }
            requestKeyFrame();
        }
    }

    private void requestKeyFrame() {
        if (venc == null) return;
        try {
            Bundle p = new Bundle();
            p.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            venc.setParameters(p);
        } catch (Exception ignored) {}
    }

    /** A new checkpoint file in the session folder. Its time base is set by the first key frame written to it. */
    private void openCheckpoint(boolean newGroup) throws Exception {
        cpNo++;
        cpFile = new File(session.dir, String.format(Locale.US, "cp%04d.mp4", cpNo));
        muxer = new MediaMuxer(cpFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        vTrack = cfg.audioOnly ? -1 : muxer.addTrack(vFormat);
        aTrack = aFormat != null && cfg.audioMode != AUDIO_NONE ? muxer.addTrack(aFormat) : -1;
        muxer.start();
        needKey = true;
        pendingNewGroup = newGroup;
        cpBytes = 0;
        lastV = -1;
        lastA = -1;
    }

    private static void closeMuxer(MediaMuxer m) {
        if (m == null) return;
        try { m.stop(); } catch (Exception ignored) {}
        try { m.release(); } catch (Exception ignored) {}
    }

    private void write(boolean video, ByteBuffer buf, MediaCodec.BufferInfo info) {
        synchronized (lock) {
            if (muxer == null || paused) return;
            long raw = info.presentationTimeUs;
            if (raw < dropBeforeUs) return;
            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            boolean starter = cfg.audioOnly ? !video : (video && key);   // a frame a new file can begin with
            long t = raw - pausedTotalUs;

            // sound from just before a checkpoint change still belongs to the previous file
            if (!video && prevMuxer != null) {
                if (t < cpBaseUs) { writeTo(prevMuxer, prevATrack, buf, info, t - prevCpBaseUs, false, true); return; }
                closeMuxer(prevMuxer);
                prevMuxer = null;
            }
            if (starter && (rollRequested || splitRequested)) {
                boolean newGroup = splitRequested;
                rollRequested = false;
                splitRequested = false;
                closeMuxer(prevMuxer);   // (normally already closed)
                prevMuxer = muxer;
                prevATrack = aTrack;
                prevCpBaseUs = cpBaseUs;
                prevLastA = lastA;
                muxer = null;
                if (aTrack < 0 || cfg.audioOnly) { closeMuxer(prevMuxer); prevMuxer = null; }
                try { openCheckpoint(newGroup); }
                catch (Exception e) { listener.onError("Couldn't continue the recording file: " + e.getMessage()); return; }
            }
            if (resumeKey) {
                if (!starter) return;
                resumeKey = false;
            }
            if (needKey) {
                if (!starter) return;   // every checkpoint starts on a video key frame (or any sound frame)
                needKey = false;
                if (recBaseUs < 0) recBaseUs = t;
                if (pendingNewGroup) {
                    groupNo++;
                    groupBaseUs = t;
                    session.line("group\t" + groupNo + "\t" + (t - recBaseUs));
                    pendingNewGroup = false;
                }
                cpBaseUs = t;
                session.line("cp\t" + groupNo + "\t" + (t - groupBaseUs) + "\t" + cpFile.getName());
            }
            long pts = t - cpBaseUs;
            if (pts < 0) return;
            writeTo(muxer, video ? vTrack : aTrack, buf, info, pts, video, false);
            if (video || cfg.audioOnly) {
                if (cfg.splitMinutes > 0 && !splitRequested && t - groupBaseUs >= cfg.splitMinutes * 60_000_000L) { splitRequested = true; requestKeyFrame(); }
                else if (!rollRequested && !splitRequested && pts >= CHECKPOINT_US) { rollRequested = true; requestKeyFrame(); }
            }
        }
    }

    private final MediaCodec.BufferInfo outInfo = new MediaCodec.BufferInfo();

    private void writeTo(MediaMuxer m, int track, ByteBuffer buf, MediaCodec.BufferInfo info, long pts, boolean video, boolean prev) {
        if (m == null || track < 0) return;
        if (video) { if (pts <= lastV) pts = lastV + 1; lastV = pts; }
        else if (prev) { if (pts <= prevLastA) pts = prevLastA + 1; prevLastA = pts; }
        else { if (pts <= lastA) pts = lastA + 1; lastA = pts; }
        MediaCodec.BufferInfo out = outInfo;   // called under lock, so one object is enough
        out.set(info.offset, info.size, pts, info.flags);
        buf.position(info.offset);
        buf.limit(info.offset + info.size);
        try {
            m.writeSampleData(track, buf, out);
            cpBytes += info.size;
            totalBytes += info.size;
        } catch (Exception e) {
            Log.w(TAG, "write failed", e);
        }
    }

    // ---------------- bookmarks & notes ----------------
    /** Where the recording is now (pauses not counted), in ms. */
    public long positionMs() {
        synchronized (lock) {
            if (recBaseUs < 0) return 0;
            long now = paused ? pauseStartUs : nowUs();
            return Math.max(0, (now - pausedTotalUs - recBaseUs) / 1000);
        }
    }

    /** Adds a chapter at the current moment; a null/empty title means a numbered bookmark. Returns its title. */
    public String addMark(String title) {
        long ms = positionMs();
        String t;
        synchronized (lock) {
            if (title == null || title.trim().isEmpty()) { bookmarks++; t = "★ Bookmark " + bookmarks; }
            else t = title.trim().replaceAll("[\\t\\r\\n]+", " ");
            marks.add(new Mp4Chapters.Chapter(ms, t));
        }
        session.line("mark\t" + (ms * 1000) + "\t" + t);
        return t;
    }

    public List<Mp4Chapters.Chapter> marks() { synchronized (lock) { return new ArrayList<>(marks); } }

    // ---------------- controls ----------------
    public void pause() {
        synchronized (lock) {
            if (paused) return;
            paused = true;
            pauseStartUs = nowUs();
        }
    }

    public void resume() {
        synchronized (lock) {
            if (!paused) return;
            long now = nowUs();
            pausedTotalUs += now - pauseStartUs;
            dropBeforeUs = now;
            paused = false;
            // keep this part's timeline, but restart cleanly on a key frame
            resumeKey = true;
        }
        requestKeyFrame();
    }

    public boolean isPaused() { return paused; }

    public void stop() {
        if (!running) return;
        stopping = true;
        running = false;
        try { if (venc != null) venc.signalEndOfInputStream(); } catch (Exception ignored) {}
        try { if (audioThread != null) audioThread.join(4000); } catch (InterruptedException ignored) {}
        try { if (videoThread != null) videoThread.join(4000); } catch (InterruptedException ignored) {}
        synchronized (lock) {
            closeMuxer(prevMuxer);
            prevMuxer = null;
            closeMuxer(muxer);
            muxer = null;
        }
        try { if (display != null) display.release(); } catch (Exception ignored) {}
        try { if (venc != null) venc.stop(); } catch (Exception ignored) {}
        try { if (venc != null) venc.release(); } catch (Exception ignored) {}
        try { if (inputSurface != null) inputSurface.release(); } catch (Exception ignored) {}
        releaseAudio();
        listener.onCaptureEnded();
        // join the checkpoints into the final video(s) in Movies/LecCamPlusUltra
        RecordingSession.finish(ctx, session.dir, false, (name, bytes) -> listener.onPartSaved(name, bytes), listener::onError,
                listener::onPartsToJoin);
    }

    private void releaseAudio() {
        try { if (recPhone != null) { recPhone.stop(); } } catch (Exception ignored) {}
        try { if (recPhone != null) recPhone.release(); } catch (Exception ignored) {}
        try { if (recMic != null) { recMic.stop(); } } catch (Exception ignored) {}
        try { if (recMic != null) recMic.release(); } catch (Exception ignored) {}
        recPhone = null;
        recMic = null;
        try { if (aenc != null) { aenc.stop(); aenc.release(); } } catch (Exception ignored) {}
        aenc = null;
    }
}
