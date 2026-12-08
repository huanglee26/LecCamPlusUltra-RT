package com.lecturerecorder.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.ChannelMixingAudioProcessor;
import androidx.media3.common.audio.ChannelMixingMatrix;
import androidx.media3.effect.FrameDropEffect;
import androidx.media3.effect.OverlayEffect;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import com.google.common.collect.ImmutableList;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Exports videos to H.264 + AAC MP4 with Media3 Transformer: compress one video, cut/join clips,
 * or add another sound. Results go to Movies/LecCamPlusUltra. Call from the main thread.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects and processors marked "unstable" are used on purpose
public class Compressor {

    public static class Options {
        public String quality = "balanced";   // small | balanced | high | target
        public int targetMb = 100;
        public int shortSide = 720;            // 0 = keep
        public int fps = 0;                    // 0 = keep
        public boolean removeAudio = false;
        public float speed = 1f;               // > 1: faster playback, voice pitch kept
        public boolean denoise = false, level = false;   // sound clean-up

        public String describe() {
            String q = "target".equals(quality) ? targetMb + " MB target" : quality;
            return q + ", " + (shortSide > 0 ? shortSide + "p" : "original size") + (fps > 0 ? ", " + fps + " fps" : "") + (removeAudio ? ", no audio" : "")
                    + (speed > 1.01f ? ", " + (speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(speed)) + "× speed" : "")
                    + (!removeAudio && denoise ? ", less noise" : "") + (!removeAudio && level ? ", even volume" : "");
        }
    }

    /** A kept piece of a video: [startMs, endMs). */
    public static class Segment {
        public final Uri uri;
        public final long startMs, endMs;
        public float speed = 1f;   // > 1: a quiet part played faster (same voice pitch)
        public Segment(Uri uri, long startMs, long endMs) { this.uri = uri; this.startMs = startMs; this.endMs = endMs; }
        public Segment(Uri uri, long startMs, long endMs, float speed) { this(uri, startMs, endMs); this.speed = speed; }
    }

    /** Extras for Cut: a title card at the start and/or crop & zoom (fractions of the picture). */
    public static class EditExtras {
        public String title = "", subtitle = "";
        public int titleSeconds = 4;
        public boolean titleOver = false;          // over the video instead of a full dark screen
        public android.graphics.RectF crop;        // left, top, right, bottom as 0..1; null = whole picture
        public int frameW, frameH;                 // > 0: every video is fitted into this frame (joining portrait and landscape videos)
        public List<android.graphics.RectF> blur = new ArrayList<>();   // areas to blur, as fractions of the picture (v1.9)
        public boolean hasTitle() { return !title.trim().isEmpty() || !subtitle.trim().isEmpty(); }
        public boolean any() { return hasTitle() || crop != null || frameW > 0 || !blur.isEmpty(); }
    }

    /** Add a sound (audio file or another video's audio), subtitles and/or vocal reduction to a video. */
    public static class Overlay {
        public Uri video, sound;                  // sound is optional
        public boolean replace = false, loop = false;
        public float origVolume = 1f, soundVolume = 1f;
        public long soundStartMs = 0;
        public int vocalCut = 0;                  // 0 off, 1 video's own sound, 2 added sound
        public boolean vocalStrong = false;       // removes more of the voice (thinner sound)
        public long endMs = 0;                    // > 0: the video ends here (e.g. when the added audio ends)
        public long repeatToMs = 0;               // > 0: the video is played again and again until this length
        public Subtitles subs;                    // optional: burned into the picture
        public long subShiftMs = 0;               // + shows subtitles later
        public Slideshow.Opts song;               // set when "video" is a song without a picture
    }

    public interface Callback {
        void onProgress(int percent);
        void onDone(long outBytes, String outName, Uri outUri);
        void onFailed(String error);
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Transformer current;
    private Callback cb;
    private volatile boolean cancelled;
    private final List<File> temps = new ArrayList<>();

    public Compressor(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public void cancel() {
        cancelled = true;
        main.removeCallbacksAndMessages(null);
        Transformer t = current;
        current = null;
        if (t != null) try { t.cancel(); } catch (Exception ignored) {}
        cleanTemps();
    }

    // ---------------- probing ----------------
    /** Returns {displayWidth, displayHeight, durationMs, fps*100}. */
    private int[] probe(Uri uri) throws Exception {
        int w = 0, h = 0, rot = 0, dur = 0, fps100 = 3000;
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            w = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            h = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            rot = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            dur = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            int frames = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT));
            if (frames > 0 && dur > 0) fps100 = (int) (frames * 100000L / dur);
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        if (w <= 0 || h <= 0) throw new Exception("No video found in this file.");
        return rot % 180 != 0 ? new int[]{h, w, dur, fps100} : new int[]{w, h, dur, fps100};
    }

    private static int[] fitShortSide(int dw, int dh, int shortSide) {
        int s = Math.min(dw, dh);
        if (shortSide <= 0 || s <= shortSide) return new int[]{even(dw), even(dh)};
        double k = (double) shortSide / s;
        return new int[]{even((int) Math.round(dw * k)), even((int) Math.round(dh * k))};
    }

    private static int qualityBitrate(String quality, int w, int h, float fps) {
        double base = "small".equals(quality) ? 900_000 : "high".equals(quality) ? 2_800_000 : 1_600_000;
        double fpsFactor = Math.min(1.3, Math.max(0.3, Math.pow(fps / 30.0, 0.7)));
        return (int) (base * (w * (double) h / 921_600.0) * fpsFactor);
    }

    /**
     * "Videoke" vocal reduction: removes the sound that is the same in left and right (the lead voice)
     * band by band, keeping bass, drums and stereo instruments. Mono sound is left as is.
     */
    private static List<AudioProcessor> vocalCut(float v, boolean strong) {
        List<AudioProcessor> list = volume(v);          // volume first (also applies to mono sound)
        list.add(new VocalCutProcessor(strong));
        return list;
    }

    private static List<AudioProcessor> volume(float v) {
        List<AudioProcessor> list = new ArrayList<>();
        if (Math.abs(v - 1f) < 0.01f) return list;
        ChannelMixingAudioProcessor p = new ChannelMixingAudioProcessor();
        p.putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1).scaleBy(v));
        p.putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2).scaleBy(v));
        list.add(p);
        return list;
    }

    // ---------------- export building blocks ----------------
    /** One export step: either it finishes (ok) or it fails with a message. */
    private interface Step { void ok(); void fail(String error); }

    private File newTemp() { return newTemp(".mp4"); }

    private File newTemp(String ext) {
        File f = new File(ctx.getCacheDir(), "export-" + System.nanoTime() + ext);
        temps.add(f);
        return f;
    }

    private void cleanTemps() {
        for (File f : temps) f.delete();
        temps.clear();
    }

    /** Re-encode to H.264 + AAC at a chosen bitrate. */
    private Transformer.Builder transcoder(int bitrate) {
        return new Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(new DefaultEncoderFactory.Builder(ctx)
                        .setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(Math.max(100_000, bitrate)).build())
                        .setEnableFallback(true)
                        .build());
    }

    /** Keep the source formats so Transformer can copy streams instead of re-encoding them. */
    private Transformer.Builder copier(boolean smartTrim, boolean aacAudio) {
        Transformer.Builder b = new Transformer.Builder(ctx);
        if (aacAudio) b.setAudioMimeType(MimeTypes.AUDIO_AAC);
        if (smartTrim) b.experimentalSetTrimOptimizationEnabled(true);   // re-encode only around the cut points
        return b;
    }

    /** Run one export into a file. Progress is mapped into [base, base+span] of the overall job. */
    private void export(Composition comp, File out, Transformer.Builder builder, final int base, final int span, final Step step) {
        if (cancelled) return;
        final Transformer[] holder = new Transformer[1];
        Transformer t = builder.addListener(new Transformer.Listener() {
            @Override public void onCompleted(Composition composition, ExportResult result) {
                if (current != holder[0] || cancelled) return;
                current = null;
                step.ok();
            }
            @Override public void onError(Composition composition, ExportResult result, ExportException e) {
                if (current != holder[0] || cancelled) return;
                current = null;
                step.fail(friendly(e));
            }
        }).build();
        holder[0] = t;
        out.delete();
        current = t;
        try {
            t.start(comp, out.getAbsolutePath());
        } catch (Exception e) {
            current = null;
            step.fail(e.getMessage() == null ? e.toString() : e.getMessage());
            return;
        }
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (current != t) return;
                ProgressHolder ph = new ProgressHolder();
                if (t.getProgress(ph) == Transformer.PROGRESS_STATE_AVAILABLE) cb.onProgress(base + ph.progress * span / 100);
                main.postDelayed(this, 700);
            }
        }, 700);
    }

    /** Final step for every job: move the result into Movies/LecCamPlusUltra. */
    private Step saveTo(final File f, final String outName) {
        return new Step() {
            @Override public void ok() { saveOutput(f, outName); }
            @Override public void fail(String error) { cleanTemps(); cb.onFailed(error); }
        };
    }

    private void failSoon(Exception e) {
        final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
        main.post(() -> { if (!cancelled) { cleanTemps(); cb.onFailed(msg); } });
    }

    private static MediaItem clipped(Uri uri, long startMs, long endMs) {
        MediaItem.ClippingConfiguration.Builder c = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs);
        if (endMs > 0) c.setEndPositionMs(endMs);
        return new MediaItem.Builder().setUri(uri).setClippingConfiguration(c.build()).build();
    }

    private static EditedMediaItem plain(MediaItem mi) { return new EditedMediaItem.Builder(mi).build(); }

    // ---------------- 1. compress one video ----------------
    public void start(final Uri uri, final String outName, Options opt, Callback callback) {
        cb = callback;
        outChapters = chaptersOf(uri);
        cancelled = false;
        try {
            int[] p = probe(uri);
            int dw = p[0], dh = p[1];
            long durMs = p[2];
            float srcFps = p[3] / 100f;
            int[] out = fitShortSide(dw, dh, opt.shortSide);
            boolean scale = out[0] != even(dw) || out[1] != even(dh);

            float speed = opt.speed > 1.01f ? opt.speed : 1f;
            if (speed != 1f) {   // chapters move with the faster timeline
                List<Mp4Chapters.Chapter> sped = new ArrayList<>();
                for (Mp4Chapters.Chapter c : outChapters) sped.add(new Mp4Chapters.Chapter(Math.round(c.ms / speed), c.title));
                outChapters = sped;
                durMs = Math.round(durMs / speed);
            }
            float outFps = srcFps;
            List<Effect> video = new ArrayList<>();
            if (speed != 1f) video.add(new androidx.media3.effect.SpeedChangeEffect(speed));
            if (opt.fps > 0 && srcFps > opt.fps + 0.5f) {
                video.add(FrameDropEffect.createDefaultFrameDropEffect(opt.fps));
                outFps = opt.fps;
            } else if (speed != 1f) video.add(FrameDropEffect.createDefaultFrameDropEffect(srcFps));   // faster play makes more frames per second: keep the rate
            if (scale) video.add(Presentation.createForWidthAndHeight(out[0], out[1], Presentation.LAYOUT_SCALE_TO_FIT));

            int bitrate;
            if ("target".equals(opt.quality) && durMs > 0) {
                double audio = opt.removeAudio ? 0 : 128_000;
                bitrate = (int) Math.max(150_000, opt.targetMb * 8e6 * 0.96 / (durMs / 1000.0) - audio);
            } else {
                bitrate = qualityBitrate(opt.quality, out[0], out[1], outFps);
            }

            List<AudioProcessor> audio = new ArrayList<>();
            if (!opt.removeAudio && (opt.denoise || opt.level)) audio.add(new CleanUpProcessor(opt.denoise, opt.level));
            if (!opt.removeAudio && speed != 1f) {   // time-stretch: faster, same voice pitch
                androidx.media3.common.audio.SonicAudioProcessor sonic = new androidx.media3.common.audio.SonicAudioProcessor();
                sonic.setSpeed(speed);
                sonic.setPitch(1f);
                audio.add(sonic);
            }
            EditedMediaItem edited = new EditedMediaItem.Builder(MediaItem.fromUri(uri))
                    .setRemoveAudio(opt.removeAudio)
                    .setEffects(new Effects(audio, video))
                    .build();
            Composition comp = new Composition.Builder(new EditedMediaItemSequence(Collections.singletonList(edited))).setHdrMode(SDR).build();
            File tmp = newTemp();
            export(comp, tmp, transcoder(bitrate), 0, 100, saveTo(tmp, outName));
        } catch (Exception e) {
            failSoon(e);
        }
    }

    // ---------------- 2. cut / join ----------------
    public void startEdit(final List<Segment> segments, final String quality, final int shortSide, final String outName, Callback callback) {
        startEdit(segments, quality, shortSide, null, outName, callback);
    }

    public void startEdit(final List<Segment> segments, final String quality, final int shortSide, final EditExtras extras, final String outName, Callback callback) {
        cb = callback;
        outChapters = editChapters(segments);
        cancelled = false;
        try {
            if (segments.isEmpty()) throw new Exception("Nothing left to save: everything was cut.");
            final int[] p = probe(segments.get(0).uri);
            boolean sameSource = true;
            for (Segment sg : segments) if (!sg.uri.equals(segments.get(0).uri)) { sameSource = false; break; }
            boolean keepSize = shortSide <= 0 || Math.min(p[0], p[1]) <= shortSide;
            for (Segment sg : segments) if (sg.speed != 1f) { keepSize = false; break; }   // sped-up parts are re-encoded
            final Runnable slow = () -> slowEdit(segments, quality, shortSide, extras, outName, p);
            // Copying is only safe when every kept piece starts on a key frame. Re-encoding just the frames
            // after a cut ("smart trim") gives that stretch different encoder settings than the rest of the
            // file, and players then show a broken picture after the first cut (seen with HEVC recordings).
            if (sameSource && keepSize && (extras == null || !extras.any()) && startsOnKeyFrames(segments)) fastEdit(segments, outName, slow);
            else slow.run();
        } catch (Exception e) {
            failSoon(e);
        }
    }

    /** True if every piece starts at the beginning or exactly on a key frame of its video. */
    private boolean startsOnKeyFrames(List<Segment> segs) {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(ctx, segs.get(0).uri, null);
            int vt = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String m = ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { vt = i; break; }
            }
            if (vt < 0) return false;
            ex.selectTrack(vt);
            for (Segment sg : segs) {
                if (sg.startMs <= 0) continue;
                long us = sg.startMs * 1000;
                ex.seekTo(us, android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                long t = ex.getSampleTime();
                if (t < 0 || Math.abs(t - us) > 40_000) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            ex.release();
        }
    }

    /** FAST: copy pieces that start on key frames out of one video, then join them by copying (no re-encode). */
    private void fastEdit(final List<Segment> segs, final String outName, final Runnable fallback) {
        final int n = segs.size();
        final int share = n == 1 ? 100 : 80 / n;          // progress share per piece; the join takes the rest
        final List<File> pieces = new ArrayList<>();
        final Step[] next = new Step[1];
        final int[] i = {0};
        next[0] = new Step() {
            @Override public void ok() {
                if (n == 1) { saveOutput(pieces.get(0), outName); return; }
                if (++i[0] < n) { cutPiece(); return; }
                // join all pieces by copying the streams
                List<EditedMediaItem> items = new ArrayList<>();
                for (File f : pieces) items.add(plain(MediaItem.fromUri(Uri.fromFile(f))));
                Composition join = new Composition.Builder(new EditedMediaItemSequence(items))
                        .setTransmuxVideo(true).setTransmuxAudio(true).build();
                File joined = newTemp();
                export(join, joined, copier(false, false), 80, 20, saveTo(joined, outName));
            }
            @Override public void fail(String error) { retry(fallback); }
            private void cutPiece() {
                Segment sg = segs.get(i[0]);
                Composition c = new Composition.Builder(new EditedMediaItemSequence(
                        Collections.singletonList(plain(clipped(sg.uri, sg.startMs, sg.endMs)))))
                        .setTransmuxVideo(true).setTransmuxAudio(true).build();
                File f = newTemp();
                pieces.add(f);
                export(c, f, copier(false, false), i[0] * share, share, next[0]);
            }
        };
        // start with the first piece
        Segment first = segs.get(0);
        Composition c0 = new Composition.Builder(new EditedMediaItemSequence(
                Collections.singletonList(plain(clipped(first.uri, first.startMs, first.endMs)))))
                .setTransmuxVideo(true).setTransmuxAudio(true).build();
        File f0 = newTemp();
        pieces.add(f0);
        export(c0, f0, copier(false, false), 0, share, next[0]);
    }

    /** SLOW but universal: re-encode every piece to one common size. */
    private void slowEdit(List<Segment> segments, String quality, int shortSide, EditExtras extras, String outName, int[] p) {
        android.graphics.RectF cr = extras == null ? null : extras.crop;
        int[] out;
        if (cr != null) {   // crop & zoom: the chosen part fills the picture, enlarged up to the original size (or the chosen resolution)
            double cw = p[0] * cr.width(), ch = p[1] * cr.height();
            double sc = Math.min(3, (shortSide > 0 ? shortSide : Math.min(p[0], p[1])) / Math.min(cw, ch));
            sc = Math.min(sc, 1920 / Math.max(cw, ch));
            out = new int[]{Math.max(16, even((int) Math.round(cw * sc))), Math.max(16, even((int) Math.round(ch * sc)))};
        } else if (extras != null && extras.frameW > 0 && extras.frameH > 0) out = fitShortSide(extras.frameW, extras.frameH, shortSide);
        else out = fitShortSide(p[0], p[1], shortSide);
        Presentation size = Presentation.createForWidthAndHeight(out[0], out[1], Presentation.LAYOUT_SCALE_TO_FIT);
        List<EditedMediaItem> items = new ArrayList<>();
        for (Segment sg : segments) {
            List<Effect> fx = new ArrayList<>();
            List<AudioProcessor> au = new ArrayList<>();
            if (sg.speed != 1f) {   // a quiet part played faster: same frames per second, same voice pitch
                fx.add(new androidx.media3.effect.SpeedChangeEffect(sg.speed));
                fx.add(FrameDropEffect.createDefaultFrameDropEffect(Math.max(1f, p[3] / 100f)));
                androidx.media3.common.audio.SonicAudioProcessor sonic = new androidx.media3.common.audio.SonicAudioProcessor();
                sonic.setSpeed(sg.speed);
                sonic.setPitch(1f);
                au.add(sonic);
            }
            if (extras != null && !extras.blur.isEmpty()) fx.add(new BlurAreas(extras.blur));   // before the crop: the areas are in the original picture
            if (cr != null) fx.add(new androidx.media3.effect.Crop(-1 + 2 * cr.left, -1 + 2 * cr.right, 1 - 2 * cr.bottom, 1 - 2 * cr.top));
            fx.add(size);   // same frame size for every piece, even from different videos
            if (items.isEmpty() && extras != null && extras.hasTitle())   // the title card goes on the first piece
                fx.add(new OverlayEffect(ImmutableList.of(new TitleOverlay(extras.title, extras.subtitle, extras.titleSeconds, extras.titleOver, out[0], out[1]))));
            items.add(new EditedMediaItem.Builder(clipped(sg.uri, sg.startMs, sg.endMs))
                    .setEffects(new Effects(au, fx)).build());
        }
        Composition comp = new Composition.Builder(new EditedMediaItemSequence(items))
                .experimentalSetForceAudioTrack(true)
                .setHdrMode(SDR)
                .build();
        File tmp = newTemp();
        export(comp, tmp, transcoder(qualityBitrate(quality, out[0], out[1], p[3] / 100f)), 0, 100, saveTo(tmp, outName));
    }

    // ---------------- Slide creator ----------------
    /** Slides (PDF, or JPGs in a ZIP) or a contact sheet (JPG) from one video. */
    /** A slide's title for its chapter: the first line of its text with a few letters in it, shortened ("" if none). */
    static String slideTitle(String text) {
        if (text == null) return "";
        for (String l : text.split("\\r?\\n")) {
            String t = l.replaceAll("\\s+", " ").trim();
            int letters = 0;
            for (int i = 0; i < t.length(); i++) if (Character.isLetter(t.charAt(i))) letters++;
            if (letters >= 3) return t.length() > 60 ? t.substring(0, 57).trim() + "…" : t;
        }
        return "";
    }

    /** Chapters from slides (v1.9): a copy of the video (not re-encoded) with a chapter at each new slide, named from its text when it can be read. */
    public void startSlideChapters(final Uri uri, final float sens, final String outName, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        new Thread(() -> {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            com.google.mlkit.vision.text.TextRecognizer rec = null;
            try {
                mmr.setDataSource(ctx, uri);
                long dur = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                if (parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)) <= 0) throw new Exception("This file has no picture, so it has no slides.");
                if (dur <= 0) throw new Exception("This video's length is unknown.");
                final int[] last = {-1};
                java.util.function.IntConsumer prog = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                List<byte[]> jpgs = new ArrayList<>();
                List<int[]> sizes = new ArrayList<>();
                List<Long> times = new ArrayList<>();
                if (!PictureMaker.collect(mmr, dur, sens, jpgs, sizes, times, () -> cancelled, pc -> prog.accept(pc * 55 / 100))) return;
                if (jpgs.isEmpty()) throw new Exception("No slides were found in this video.");
                List<Mp4Chapters.Chapter> chs = new ArrayList<>(chaptersOf(uri));   // bookmarks already in the video stay
                try { rec = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS); } catch (Throwable t) { rec = null; }
                int named = 0;
                for (int i = 0; i < jpgs.size(); i++) {
                    if (cancelled) return;
                    prog.accept(55 + i * 15 / jpgs.size());
                    String title = "Slide " + (i + 1);
                    if (rec != null) {
                        android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(jpgs.get(i), 0, jpgs.get(i).length);
                        if (bm != null) try {
                            com.google.mlkit.vision.text.Text t = com.google.android.gms.tasks.Tasks.await(rec.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bm, 0)), 30, java.util.concurrent.TimeUnit.SECONDS);
                            String l = slideTitle(t.getText());
                            if (!l.isEmpty()) { title = (i + 1) + ". " + l; named++; }
                        } catch (Exception e) {
                            if (named == 0 && i >= 1) { try { rec.close(); } catch (Exception ignored) {} rec = null; }   // text recognition isn't ready on this phone
                        } finally { bm.recycle(); }
                    }
                    chs.add(new Mp4Chapters.Chapter(i == 0 && times.get(i) < 3000 ? 0 : times.get(i), title));
                }
                outChapters = Mp4Chapters.tidy(chs);
                picNote = jpgs.size() + (jpgs.size() == 1 ? " chapter" : " chapters") + ", one at each new slide" + (named > 0 ? ", " + named + " named from the slide's text" : "");
                main.post(() -> {   // a copy of the video, not re-encoded; the chapters go in when it's saved
                    if (cancelled) return;
                    Composition c = new Composition.Builder(new EditedMediaItemSequence(Collections.singletonList(plain(MediaItem.fromUri(uri)))))
                            .setTransmuxVideo(true).setTransmuxAudio(true).build();
                    File f = newTemp();
                    export(c, f, copier(false, false), 70, 30, new Step() {
                        @Override public void ok() { saveOutput(f, outName); }
                        @Override public void fail(String error) {   // some videos can't be copied as they are (e.g. WebM): make a new copy instead
                            try {
                                int[] p = probe(uri);
                                File g = newTemp();
                                Composition re = new Composition.Builder(new EditedMediaItemSequence(Collections.singletonList(plain(MediaItem.fromUri(uri))))).setHdrMode(SDR).build();
                                export(re, g, transcoder(qualityBitrate("high", even(p[0]), even(p[1]), p[3] / 100f)), 70, 30, saveTo(g, outName));
                            } catch (Exception e) { cleanTemps(); cb.onFailed(error); }
                        }
                    });
                });
            } catch (Exception e) {
                failSoon(e);
            } catch (OutOfMemoryError e) {
                failSoon(new Exception("Not enough memory for this video. Try the PC app."));
            } finally {
                if (rec != null) try { rec.close(); } catch (Exception ignored) {}
                try { mmr.release(); } catch (Exception ignored) {}
            }
        }, "slide-chapters").start();
    }

    public void startPictures(final Uri uri, final boolean sheet, final boolean zip, final float sens, final int grid,
                              final String title, final String outName, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        final File out = newTemp(sheet ? ".jpg" : zip ? ".zip" : ".pdf");
        new Thread(() -> {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(ctx, uri);
                long dur = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                if (parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)) <= 0) throw new Exception("This file has no picture.");
                if (dur <= 0) throw new Exception("This video's length is unknown.");
                final int[] last = {-1};
                java.util.function.IntConsumer prog = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                String note = sheet ? PictureMaker.contactSheet(mmr, dur, grid, title, out, () -> cancelled, prog)
                                    : PictureMaker.slides(mmr, dur, zip, sens, out, () -> cancelled, prog);
                if (cancelled) return;
                picNote = note;
                main.post(() -> { if (!cancelled) saveOutput(out, outName); });
            } catch (Exception e) {
                failSoon(e);
            } catch (OutOfMemoryError e) {
                failSoon(new Exception("Not enough memory for this video. Try the PC app, or a contact sheet with a smaller grid."));
            } finally {
                try { mmr.release(); } catch (Exception ignored) {}
            }
        }, "pictures").start();
    }

    /** MIDI (.mid/.midi/.kar) → WAV, MP3 or M4A with the built-in synthesizer; karaoke lyrics are saved as an .ass file too. */
    public void startMidi(final Uri uri, final String fmt, final int kbps, final String title, final String outName, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        picNote = null;
        final File wav = newTemp(".wav");
        new Thread(() -> {
            try {
                byte[] bytes;
                try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Exception("The MIDI file couldn't be opened.");
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    for (int r; (r = in.read(buf)) > 0; ) bo.write(buf, 0, r);
                    bytes = bo.toByteArray();
                }
                MidiSynth.Song song = MidiSynth.parse(bytes);
                final int[] last = {-1};
                java.util.function.IntConsumer prog = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                MidiSynth.renderWav(song, wav, prog, () -> cancelled);
                if (cancelled) return;
                String ass = MidiSynth.lyricsToAss(song.lyrics, title);
                String lyricsNote = null;
                if (ass != null) {   // save the karaoke lyrics next to the result
                    File af = newTemp(".ass");
                    MidiSynth.writeText(af, ass);
                    String an = baseName(outName) + " (karaoke).ass";
                    Uri tree = chosenFolder(ctx);
                    try { if (tree != null) saveToFolder(af, tree, an); else saveToDefault(af, an); lyricsNote = "lyrics saved as " + an; }
                    catch (Exception e) { try { saveToDefault(af, an); lyricsNote = "lyrics saved as " + an + " in " + defaultFolder(an); } catch (Exception ignored) {} }
                }
                picNote = song.notes.size() + " notes" + (lyricsNote != null ? " · " + lyricsNote : "");
                final File result;
                if ("wav".equals(fmt)) result = wav;
                else if ("mp3".equals(fmt)) {
                    result = newTemp(".mp3");
                    AudioConverter.run(ctx, Uri.fromFile(wav), "mp3", kbps, result, pc -> prog.accept(90 + pc / 10), () -> cancelled);
                } else result = null;
                if (cancelled) return;
                if (result != null) { main.post(() -> { if (!cancelled) saveOutput(result, outName); }); return; }
                main.post(() -> {   // M4A (AAC)
                    if (cancelled) return;
                    EditedMediaItem item = new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build();
                    Composition comp = new Composition.Builder(new EditedMediaItemSequence(Collections.singletonList(item))).build();
                    File tmp = newTemp(".m4a");
                    export(comp, tmp, new Transformer.Builder(ctx).setAudioMimeType(MimeTypes.AUDIO_AAC), 90, 10, saveTo(tmp, outName));
                });
            } catch (Exception e) {
                failSoon(e);
            } catch (OutOfMemoryError e) {
                failSoon(new Exception("Not enough memory for this MIDI file."));
            }
        }, "midi").start();
    }

    /** Offline transcript (text file) and subtitles (.srt, saved next to it) with the phone's speech recognizer. */
    public void startTranscript(final Uri uri, final String lang, final String langName, final String title, final String outName,
                                final String typedWords, final String subject, final boolean readSlides, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        picNote = null;
        new Thread(() -> {
            try {
                final boolean whisper = lang.startsWith("w:");
                final int[] last = {-1};
                java.util.function.IntConsumer prog0 = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                final String engine = whisper ? "Whisper" : "the phone's speech recognition";
                // words to expect: typed, read off the video's slides, and from saved corrections
                java.util.List<String> fromSlides = new ArrayList<>();
                String slideNote = null;
                Transcripts.Part part = Transcripts.loadPart(ctx, Transcripts.partKey(uri.toString(), sizeOf(ctx, uri), lang));
                final boolean again = part != null && !part.words.isEmpty();   // carrying on: the first run's words; the slides aren't read again
                final int start = readSlides && !again ? 15 : 0;
                if (readSlides && !again) {
                    String[] n = new String[1];
                    fromSlides = SlideWords.read(ctx, uri, pc -> prog0.accept(pc * start / 100), () -> cancelled, n);
                    slideNote = n[0];
                    if (cancelled) return;
                }
                final java.util.List<String> words = again ? part.words : Transcripts.expectWords(ctx, typedWords, fromSlides, subject);
                final java.util.List<String> subWords = Transcripts.subjectWords(subject);
                int own = 0;
                for (String w : words) if (!subWords.contains(w)) own++;   // typed, slides, corrections
                final String subName = Transcripts.subjectName(subject);
                final String wordsNote = (own > 0 ? " · " + own + (own == 1 ? " word to expect" : " words to expect") + (slideNote != null ? " (" + slideNote + ")" : "")
                        : slideNote != null ? " · slides: " + slideNote : "") + (subName != null ? (own > 0 ? " + " : " · ") + subName + " terms" : "");
                java.util.function.IntConsumer prog = pc -> prog0.accept(start + pc * (100 - start) / 100);
                SpeechTranscriber.Done after = new SpeechTranscriber.Done() {
                    @Override public void ok(java.util.List<SpeechTranscriber.Seg> heard) {
                        if (cancelled) return;
                        final java.util.List<SpeechTranscriber.Seg> segs = Transcripts.clean(ctx, heard);   // no invented lines; saved corrections
                        final int dropped = heard.size() - segs.size();
                        if (segs.isEmpty()) { failSoon(new Exception("No speech was recognised. Check the language, and that the file has clear speech.")); return; }
                        new Thread(() -> {
                            try {
                                File txt = newTemp(".txt"), srt = newTemp(".srt");
                                MidiSynth.writeText(txt, "\uFEFF" + SpeechTranscriber.text(segs, title, langName, engine));
                                srtText = SpeechTranscriber.srt(segs);
                                MidiSynth.writeText(srt, "\uFEFF" + srtText);
                                String sn = baseName(title) + " (subtitles).srt", note = null;
                                Uri tree = chosenFolder(ctx);
                                try { srtUri = tree != null ? saveToFolder(srt, tree, sn) : saveToDefault(srt, sn); note = "subtitles saved as " + sn; }
                                catch (Exception e) { try { srtUri = saveToDefault(srt, sn); note = "subtitles saved as " + sn + " in " + defaultFolder(sn); } catch (Exception ignored) {} }
                                picNote = segs.size() + (segs.size() == 1 ? " speech segment, " : " speech segments, ") + langName + (note != null ? " · " + note : "") + wordsNote
                                        + (resumedFrom > 0 ? " · carried on from " + SpeechTranscriber.clock(resumedFrom) + ", where the last run stopped" : "")
                                        + (dropped > 0 ? " · " + dropped + (dropped == 1 ? " invented or repeated line" : " invented or repeated lines") + " left out" : "");
                                main.post(() -> { if (!cancelled) saveOutput(txt, outName); });
                            } catch (Exception e) { failSoon(e); }
                        }, "transcript-save").start();
                    }
                    @Override public void fail(String error) { failSoon(new Exception(error)); }
                };
                transcribe(uri, lang, prog, after, words);
            } catch (Exception e) {
                failSoon(e);
            }
        }, "transcript").start();
    }

    /** What is said in a file, with the phone's speech recognition or Whisper. Calls after.ok(segments) or after.fail.
     *  Runs on the calling (background) thread; progress 0-99. */
    /** Where the last transcribe() carried on from an unfinished run (ms), or 0. */
    private volatile long resumedFrom;

    /**
     * Transcribes the file's speech. An unfinished earlier run of the same file, language and model (the phone or app stopped)
     * is carried on: its lines are kept and only the speech after where it stopped is recognised.
     */
    private void transcribe(Uri uri, String lang, java.util.function.IntConsumer prog, SpeechTranscriber.Done done, java.util.List<String> words) throws Exception {
                final String key = Transcripts.partKey(uri.toString(), sizeOf(ctx, uri), lang), fileName = displayName(ctx, uri);
                final Transcripts.Part part = Transcripts.loadPart(ctx, key);
                final java.util.List<SpeechTranscriber.Seg> prev = part != null ? part.segs : new ArrayList<>();
                final long fromMs = part != null ? part.upto : 0;
                resumedFrom = fromMs;
                final long[] lastSave = {0};
                final java.util.function.BiConsumer<java.util.List<SpeechTranscriber.Seg>, Long> keep = (so, upto) -> {
                    long now = System.currentTimeMillis();
                    if (now - lastSave[0] < 5000 && !lang.startsWith("w:")) return;   // short pieces: at most every 5 seconds
                    lastSave[0] = now;
                    java.util.List<SpeechTranscriber.Seg> all = new ArrayList<>(prev);
                    all.addAll(so);
                    Transcripts.savePart(ctx, key, fileName, all, upto, words);
                };
                final SpeechTranscriber.Done after = new SpeechTranscriber.Done() {
                    @Override public void ok(java.util.List<SpeechTranscriber.Seg> segs) {
                        java.util.List<SpeechTranscriber.Seg> all = new ArrayList<>(prev);
                        all.addAll(segs);
                        Transcripts.dropPart(ctx, key);
                        done.ok(all);
                    }
                    @Override public void fail(String error) { done.fail(error); }
                };
                final boolean whisper = lang.startsWith("w:");
                if (!whisper && !SpeechTranscriber.supported(ctx)) throw new Exception("Transcripts need Android 13 or newer with offline speech recognition (Google speech services).");
                if (whisper && !WhisperEngine.available(ctx)) throw new Exception("Whisper isn't in this app. Install the LCPUltra + Whisper model app.");
                final File wav = newTemp(".wav"), raw = newTemp(".pcm");
                AudioConverter.run(ctx, uri, "wav", 0, wav, pc -> prog.accept(pc * 15 / 100), () -> cancelled);
                if (cancelled) return;
                long n = SpeechTranscriber.toMono16k(wav, raw);
                wav.delete();
                java.util.List<long[]> pcs = SpeechTranscriber.pieces(raw, n);
                if (pcs.isEmpty()) throw new Exception("No speech was found in this file.");
                if (fromMs > 0) {   // carrying on: only the speech after where the last run stopped (16 samples a millisecond)
                    java.util.List<long[]> rest = new ArrayList<>();
                    for (long[] p : pcs) if (p[1] > fromMs * 16 + 16000) rest.add(new long[]{Math.max(p[0], fromMs * 16), p[1]});
                    pcs = rest;
                    if (pcs.isEmpty()) { raw.delete(); prog.accept(99); after.ok(new ArrayList<>()); return; }   // it had nearly finished
                }
                prog.accept(20);
                if (whisper) {
                    long wctx = 0;
                    try {
                        String[] w = lang.split(":");   // "w:LANG:PACK"
                        WhisperPacks.Pack pack = WhisperPacks.get(w.length > 2 ? w[2] : "small");
                        if (!WhisperPacks.ready(ctx, pack)) throw new Exception("The " + pack.name + " Whisper pack isn't downloaded. Download it under Tools › Transcripts & translation › Whisper model, or choose another model.");
                        // once per pack: convert to the faster format (a few seconds to a minute)
                        if (!WhisperPacks.speedUp(ctx, pack, pc -> prog.accept(15 + pc * 5 / 100), () -> cancelled)) return;
                        wctx = WhisperEngine.open(ctx, WhisperPacks.file(ctx, pack));
                        java.util.List<SpeechTranscriber.Seg> segs = WhisperEngine.transcribe(wctx, raw, pcs, w[1], Transcripts.glossary(words), pc -> prog.accept(20 + pc * 79 / 100), () -> cancelled, keep);
                        if (segs != null) after.ok(segs);
                    } finally {
                        if (wctx != 0) WhisperEngine.nFree(wctx);
                        raw.delete();
                    }
                } else SpeechTranscriber.recognise(ctx, raw, pcs, lang, words, pc -> prog.accept(20 + pc * 79 / 100), () -> cancelled, after, keep);
    }

    // ---------------- translate subtitles (ML Kit on-device translation) ----------------
    /** A translated copy of a subtitle file, with the same times. The two languages' models are downloaded once (about 30 MB each). */
    public void startTranslate(final Uri uri, final String from, final String to, final String title, final String outName, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        picNote = null;
        new Thread(() -> {
            com.google.mlkit.nl.translate.Translator tr = null;
            try {
                final int[] last = {-1};
                java.util.function.IntConsumer prog = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                String text = readText(ctx, uri);
                if (text == null) throw new Exception("This subtitle file couldn't be opened.");
                java.util.List<TranscriptActivity.Line> cues = TranscriptActivity.parse(text);
                if (cues.isEmpty()) throw new Exception("This file has no subtitle lines with times. Choose an .srt or .vtt file.");
                String f = com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(from), t = com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(to);
                if (f == null || t == null) throw new Exception("That language can't be translated on the phone.");
                if (f.equals(t)) throw new Exception("“From” and “To” are the same language.");
                tr = com.google.mlkit.nl.translate.Translation.getClient(new com.google.mlkit.nl.translate.TranslatorOptions.Builder().setSourceLanguage(f).setTargetLanguage(t).build());
                prog.accept(1);
                try { com.google.android.gms.tasks.Tasks.await(tr.downloadModelIfNeeded(new com.google.mlkit.common.model.DownloadConditions.Builder().build())); }
                catch (Exception e) { throw new Exception("The language files couldn't be downloaded. Connect to the internet once for this language pair, then try again."); }
                prog.accept(10);
                int done = 0, total = cues.size();
                for (TranscriptActivity.Line c : cues) {
                    if (cancelled) return;
                    String one = c.text.replaceAll("\\s*\n\\s*", " ").trim();
                    if (!one.isEmpty()) c.text = subLines(com.google.android.gms.tasks.Tasks.await(tr.translate(one)));
                    prog.accept(10 + (++done) * 89 / total);
                }
                File out = newTemp(".srt");
                MidiSynth.writeText(out, "\uFEFF" + TranscriptActivity.toSrt(cues));
                picNote = total + (total == 1 ? " line, " : " lines, ") + ConvertTab.trName(from) + " → " + ConvertTab.trName(to);
                main.post(() -> { if (!cancelled) saveOutput(out, outName); });
            } catch (Exception e) {
                failSoon(e);
            } finally {
                if (tr != null) tr.close();
            }
        }, "translate").start();
    }

    // ---------------- study notes: summary, key points, key terms and flashcards by the AI on the phone ----------------
    /** A notes file (and the flashcards for Anki) from a transcript, made by Gemma 4 on this phone (AiEngine). */
    public void startStudy(final Uri uri, final String packId, final String lang, final boolean anki, final String title, final String outName, Callback callback) {
        startStudy(uri, null, packId, lang, anki, title, outName, callback);
    }

    /** pics: several slide pictures that make one set of notes (v1.9), or null. */
    public void startStudy(final Uri uri, final List<Uri> pics, final String packId, final String lang, final boolean anki, final String title, final String outName, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        picNote = null;
        new Thread(null, () -> {
            long h = 0;
            try {
                final int[] last = {-1};
                java.util.function.IntConsumer prog0 = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                AiPacks.Pack pack = AiPacks.get(packId == null ? "e2b" : packId);
                String why = AiEngine.cantRun(ctx, pack);
                if (why != null) throw new Exception(why);
                if (!AiPacks.ready(ctx, pack)) throw new Exception("The AI model (" + pack.name + ") isn't downloaded. Download it under Tools › Study notes (AI).");
                String[] input;
                try { input = StudyInput.read(ctx, uri, pics, title, prog0, () -> cancelled); }
                catch (Exception e) { if ("cancelled".equals(e.getMessage())) return; throw e; }
                final String src = input[0], kind = input[1];
                final boolean slides = "slides".equals(kind);
                final java.util.function.IntConsumer prog = slides ? pc -> prog0.accept(25 + pc * 3 / 4) : prog0;   // reading the slides took the first quarter
                if (StudyNotes.words(src) < (slides ? 30 : 80)) throw new Exception("This " + (slides ? "slide text" : "notes".equals(kind) ? "file" : "transcript")
                        + " is too short for study notes (it needs at least about " + (slides ? 30 : 80) + " words).");
                String name = StudyNotes.title(title), sys = StudyNotes.system(lang, kind);
                prog.accept(1);
                h = AiEngine.open(AiPacks.file(ctx, pack));
                if (h == 0) throw new Exception("The AI model couldn't be loaded, possibly because memory is low. Close other apps and try again.");
                if (cancelled) return;
                java.util.List<String> chunks = StudyNotes.chunks(src, 1500);
                java.util.List<StudyNotes.Notes> parts = new ArrayList<>();
                for (int i = 0; i < chunks.size(); i++) {
                    if (cancelled) return;
                    final int at = i, n = chunks.size();
                    String out;
                    try {
                        out = AiEngine.ask(h, sys, StudyNotes.partPrompt(chunks.get(i), i + 1, n, name, kind), 900,
                                pc -> prog.accept(3 + (at * 100 + pc / 2) * 88 / (n * 100)), () -> cancelled);   // reading the text is about half of each part
                    } catch (AiEngine.Failed f) {
                        if (f.code == -3) return;
                        if (f.code == -1 && StudyNotes.words(chunks.get(i)) > 200) {   // too long for the model: in two
                            java.util.List<String> half = StudyNotes.chunks(chunks.get(i), (StudyNotes.words(chunks.get(i)) + 1) / 2);
                            chunks.remove(i);
                            chunks.addAll(i, half);
                            i--;
                            continue;
                        }
                        throw new Exception(f.code == -4 ? "The phone ran out of memory. Close other apps, then try again (or use the Light model)." : "The AI stopped on part " + (i + 1) + ". Try again.");
                    }
                    parts.add(StudyNotes.parse(out));
                    prog.accept(3 + (at + 1) * 88 / n);
                }
                StudyNotes.Notes notes = StudyNotes.merge(parts);
                if (notes.points.isEmpty() && notes.cards.isEmpty()) throw new Exception("The AI's notes couldn't be read. Try again, or try the Better model.");
                if (cancelled) return;
                try {
                    notes.summary = StudyNotes.cleanSummary(AiEngine.ask(h, sys, StudyNotes.summaryPrompt(notes.points.subList(0, Math.min(60, notes.points.size())), name), 450,
                            pc -> prog.accept(91 + pc * 8 / 100), () -> cancelled));
                } catch (AiEngine.Failed f) {
                    if (f.code == -3) return;
                    notes.summary = "";   // the notes are still useful without it
                }
                AiEngine.nFree(h);
                h = 0;
                File out = newTemp(".txt");
                MidiSynth.writeText(out, "\uFEFF" + StudyNotes.doc(notes, name, pics != null && pics.size() > 1 ? pics.size() + " pictures" : title, pack.model, kind));
                String note = notes.cards.size() + (notes.cards.size() == 1 ? " flashcard, " : " flashcards, ") + notes.terms.size()
                        + (notes.terms.size() == 1 ? " key term, " : " key terms, ") + notes.points.size() + " key points"
                        + (input[2] != null ? " · " + input[2] : "");
                if (anki && !notes.cards.isEmpty()) {
                    File ak = newTemp(".txt");
                    MidiSynth.writeText(ak, "\uFEFF" + StudyNotes.anki(notes.cards));
                    String an = name + " (flashcards for Anki).txt";
                    Uri tree = chosenFolder(ctx);
                    try { if (tree != null) saveToFolder(ak, tree, an); else saveToDefault(ak, an); note += " · flashcards for Anki saved as " + an; }
                    catch (Exception e) { try { saveToDefault(ak, an); note += " · flashcards for Anki saved as " + an + " in " + defaultFolder(an); } catch (Exception ignored) {} }
                }
                picNote = note;
                main.post(() -> { if (!cancelled) saveOutput(out, outName); });
            } catch (Throwable e) {
                failSoon(e instanceof Exception ? (Exception) e : new Exception("The AI stopped: " + e));
            } finally {
                if (h != 0) AiEngine.nFree(h);
            }
        }, "study", 8L << 20).start();   // a roomy stack for the AI's native code
    }

    /** Two lines at most: a long line is broken at the space nearest its middle. */
    static String subLines(String t) {
        t = t.replaceAll("\\s+", " ").trim();
        if (t.length() <= 42) return t;
        int m = t.length() / 2, best = -1;
        for (int i = 0; i < t.length(); i++) if (t.charAt(i) == ' ' && (best < 0 || Math.abs(i - m) < Math.abs(best - m))) best = i;
        return best > 0 ? t.substring(0, best) + "\n" + t.substring(best + 1) : t;
    }

    // ---------------- lecture handout: each slide with what was said ----------------
    /** A PDF with each slide followed by what was said while it was on screen. The words come from a transcript of the video
     *  already saved (same name + " (subtitles).srt"), or a new transcript in the chosen language, which is saved too. */
    public void startHandout(final Uri uri, final String lang, final String langName, final float sens, final String title,
                             final String outName, Callback callback) {
        cb = callback;
        outChapters = null;
        cancelled = false;
        picNote = null;
        new Thread(() -> {
            try {
                final int[] last = {-1};
                final java.util.function.IntConsumer prog = pc -> { if (pc != last[0]) { last[0] = pc; main.post(() -> { if (!cancelled) cb.onProgress(pc); }); } };
                String[] found = findSubtitles(ctx, title);   // {name, text}
                if (found != null) { handoutPages(uri, TranscriptActivity.parse(found[1]), sens, title, outName, "words from " + found[0], 0, prog); return; }
                if (lang == null || lang.isEmpty())
                    throw new Exception("No transcript of this video was found. Choose the language spoken under Transcript & subtitles so one can be made.");
                transcribe(uri, lang, pc -> prog.accept(pc * 70 / 100), new SpeechTranscriber.Done() {
                    @Override public void ok(java.util.List<SpeechTranscriber.Seg> heard) {
                        if (cancelled) return;
                        final java.util.List<SpeechTranscriber.Seg> segs = Transcripts.clean(ctx, heard);
                        if (segs.isEmpty()) { failSoon(new Exception("No speech was recognised. Check the language, and that the file has clear speech.")); return; }
                        new Thread(() -> {
                            try {
                                String srtText = SpeechTranscriber.srt(segs), note = "transcript in " + langName;
                                File srt = newTemp(".srt");   // kept, so it can be searched and used again
                                MidiSynth.writeText(srt, "\uFEFF" + srtText);
                                String sn = baseName(title) + " (subtitles).srt";
                                Uri tree = chosenFolder(ctx);
                                try { if (tree != null) saveToFolder(srt, tree, sn); else saveToDefault(srt, sn); note += ", saved as " + sn; }
                                catch (Exception e) { try { saveToDefault(srt, sn); note += ", saved as " + sn; } catch (Exception ignored) {} }
                                handoutPages(uri, TranscriptActivity.parse(srtText), sens, title, outName, note, 70, prog);
                            } catch (Exception e) { failSoon(e); }
                        }, "handout").start();
                    }
                    @Override public void fail(String error) { failSoon(new Exception(error)); }
                }, Transcripts.expectWords(ctx, null, null, ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("sttSubject", "")));
            } catch (Exception e) {
                failSoon(e);
            } catch (OutOfMemoryError e) {
                failSoon(new Exception("Not enough memory for this video. Try the PC app."));
            }
        }, "handout").start();
    }

    private void handoutPages(Uri uri, java.util.List<TranscriptActivity.Line> cues, float sens, String title, String outName, String note,
                              int from, java.util.function.IntConsumer prog) throws Exception {
        File out = newTemp(".pdf");
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            long dur = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            if (parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)) <= 0) throw new Exception("This file has no picture.");
            if (dur <= 0) throw new Exception("This video's length is unknown.");
            String n = PictureMaker.handout(mmr, dur, sens, cues, baseName(title), out, () -> cancelled, pc -> prog.accept(from + pc * (100 - from) / 100));
            if (cancelled) return;
            picNote = n + " · " + note;
            main.post(() -> { if (!cancelled) saveOutput(out, outName); });
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    /** A transcript already saved for this video: {name, text}, or null. Looks for "<name> (subtitles).srt" in the app's folders. */
    static String[] findSubtitles(Context ctx, String videoName) {
        String b = baseName(videoName);
        java.util.List<String> names = new ArrayList<>();
        for (String x : new String[]{b, b.replaceAll("\\s*\\((compressed|subtitled|edited|highlights)\\)$", "")}) {
            if (!names.contains(x + " (subtitles).srt")) { names.add(x + " (subtitles).srt"); names.add(x + " (subtitles).srt.txt"); }
        }
        // the app's own folder
        String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME};
        try (android.database.Cursor c = ctx.getContentResolver().query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), proj,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[]{"%" + Folders.ROOT + "%"}, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            while (c != null && c.moveToNext()) {
                if (!names.contains(c.getString(1))) continue;
                String t = readText(ctx, android.content.ContentUris.withAppendedId(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), c.getLong(0)));
                if (t != null && !TranscriptActivity.parse(t).isEmpty()) return new String[]{c.getString(1), t};
            }
        } catch (Exception ignored) {}
        // the folder chosen in Settings: its top level and its Transcripts folder
        Uri tree = chosenFolder(ctx);
        if (tree != null) try {
            String root = DocumentsContract.getTreeDocumentId(tree);
            java.util.List<String> dirs = new ArrayList<>();
            dirs.add(root);
            String[] dp = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
            for (int k = 0; k < dirs.size(); k++) {
                try (android.database.Cursor c = ctx.getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirs.get(k)), dp, null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) { if (k == 0 && Folders.TRANSCRIPTS.equalsIgnoreCase(c.getString(1))) dirs.add(c.getString(0)); continue; }
                        if (!names.contains(c.getString(1))) continue;
                        String t = readText(ctx, DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)));
                        if (t != null && !TranscriptActivity.parse(t).isEmpty()) return new String[]{c.getString(1), t};
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    static String readText(Context ctx, Uri u) {
        try (java.io.InputStream in = ctx.getContentResolver().openInputStream(u)) {
            if (in == null) return null;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }

    /** "12 slides" / "16 frames" for the last pictures job. */
    public volatile String picNote;

    // ---------------- 3. add a sound ----------------
    public void startOverlay(final Overlay o, final String quality, final String outName, Callback callback) {
        cb = callback;
        outChapters = new ArrayList<>();
        if (o.song == null) for (Mp4Chapters.Chapter c : chaptersOf(o.video)) if (o.endMs <= 0 || c.ms < o.endMs) outChapters.add(c);
        cancelled = false;
        try {
            if (o.song != null) { startSong(o, quality, outName); return; }
            final int[] p = probe(o.video);
            final Runnable slow = () -> {
                File f = newTemp();
                export(overlayComposition(o, false, p), f, transcoder(qualityBitrate(quality, even(p[0]), even(p[1]), p[3] / 100f)),
                        0, 100, saveTo(f, outName));
            };
            if (o.subs != null) { slow.run(); return; }   // subtitles change the picture, so it must be re-encoded
            // FAST: copy the picture untouched, only mix/encode the sound
            File fast = newTemp();
            export(overlayComposition(o, true, p), fast, copier(false, true), 0, 100, new Step() {
                @Override public void ok() { saveOutput(fast, outName); }
                @Override public void fail(String error) { retry(slow); }   // SLOW fallback: re-encode the picture too
            });
        } catch (Exception e) {
            failSoon(e);
        }
    }

    private Composition overlayComposition(Overlay o, boolean copyVideo, int[] p) {
        List<AudioProcessor> own = o.replace ? new ArrayList<AudioProcessor>()
                : (o.vocalCut == 1 ? vocalCut(o.origVolume, o.vocalStrong) : volume(o.origVolume));
        List<Effect> picture = new ArrayList<>();
        if (o.subs != null) {
            picture.add(new OverlayEffect(ImmutableList.of(new SubtitleOverlay(o.subs, o.subShiftMs, even(p[0]), even(p[1])))));
        }
        List<EditedMediaItem> mains = new ArrayList<>();
        long videoMs = p[2];
        if (o.repeatToMs > 0 && videoMs > 0) {   // play the video again and again until the wanted length; the last copy is cut
            for (long at = 0; at < o.repeatToMs; at += videoMs) {
                long left = o.repeatToMs - at;
                MediaItem m = left < videoMs ? clipped(o.video, 0, left) : MediaItem.fromUri(o.video);
                List<AudioProcessor> ownCopy = o.replace ? new ArrayList<AudioProcessor>()
                        : (o.vocalCut == 1 ? vocalCut(o.origVolume, o.vocalStrong) : volume(o.origVolume));
                mains.add(new EditedMediaItem.Builder(m).setRemoveAudio(o.replace && o.sound != null)
                        .setEffects(new Effects(ownCopy, picture)).build());
            }
        } else {
            MediaItem mainMedia = o.endMs > 0 ? clipped(o.video, 0, o.endMs) : MediaItem.fromUri(o.video);
            mains.add(new EditedMediaItem.Builder(mainMedia)
                    .setRemoveAudio(o.replace && o.sound != null)
                    .setEffects(new Effects(own, picture))
                    .build());
        }
        List<EditedMediaItemSequence> seqs = new ArrayList<>();
        seqs.add(new EditedMediaItemSequence(mains));
        if (o.sound != null) {
            MediaItem soundItem = o.soundStartMs > 0 ? clipped(o.sound, o.soundStartMs, 0) : MediaItem.fromUri(o.sound);
            EditedMediaItem sound = new EditedMediaItem.Builder(soundItem)
                    .setRemoveVideo(true)
                    .setEffects(new Effects(o.vocalCut == 2 ? vocalCut(o.soundVolume, o.vocalStrong) : volume(o.soundVolume), new ArrayList<Effect>()))
                    .build();
            seqs.add(new EditedMediaItemSequence(Collections.singletonList(sound), o.loop));
        }
        Composition.Builder cb = new Composition.Builder(seqs)
                .experimentalSetForceAudioTrack(true)
                .setTransmuxVideo(copyVideo);
        if (!copyVideo) cb.setHdrMode(SDR);
        return cb.build();
    }

    /** How long a sound or video file plays, in ms (0 if unknown). */
    public static long durationMs(Context ctx, Uri uri) {
        long ms = 0;
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            ms = parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        if (ms > 0) return ms;
        // some files (e.g. fragmented MP4 from YouTube downloads) have no length in the header: ask each track
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(ctx, uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                if (f.containsKey(android.media.MediaFormat.KEY_DURATION)) ms = Math.max(ms, f.getLong(android.media.MediaFormat.KEY_DURATION) / 1000);
            }
        } catch (Exception ignored) {
        } finally {
            ex.release();
        }
        return ms;
    }

    /** A song without a picture becomes a video: colour or slideshow background, lyrics drawn on top. */
    private void startSong(Overlay o, String quality, String outName) throws Exception {
        long durMs = durationMs(ctx, o.video);
        if (durMs <= 0) throw new Exception("Couldn't read how long this audio is.");
        int H = even(o.song.height), W = even(Math.round(H * 16 / 9f));
        // a plain frame for the picture track; the slideshow and lyrics are drawn over it
        File bg = newTemp(".png");
        Bitmap plain = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        plain.eraseColor(o.song.color);
        try (OutputStream fo = new FileOutputStream(bg)) { plain.compress(Bitmap.CompressFormat.PNG, 100, fo); }
        plain.recycle();

        List<Effect> picture = new ArrayList<>();
        picture.add(new OverlayEffect(ImmutableList.of(new SongOverlay(ctx, o.song, o.subs, o.subShiftMs, durMs, W, H))));
        MediaItem image = new MediaItem.Builder().setUri(Uri.fromFile(bg)).setMimeType("image/png").setImageDurationMs(durMs).build();
        EditedMediaItem imageItem = new EditedMediaItem.Builder(image)
                .setDurationUs(durMs * 1000)   // Media3 1.4 reads the picture's length from here
                .setFrameRate(25)
                .setEffects(new Effects(new ArrayList<AudioProcessor>(), picture))
                .build();
        List<EditedMediaItemSequence> seqs = new ArrayList<>();
        seqs.add(new EditedMediaItemSequence(Collections.singletonList(imageItem)));
        if (!(o.replace && o.sound != null)) {
            EditedMediaItem songItem = new EditedMediaItem.Builder(MediaItem.fromUri(o.video))
                    .setRemoveVideo(true)
                    .setEffects(new Effects(o.vocalCut == 1 ? vocalCut(o.origVolume, o.vocalStrong) : volume(o.origVolume), new ArrayList<Effect>()))
                    .build();
            seqs.add(new EditedMediaItemSequence(Collections.singletonList(songItem)));
        }
        if (o.sound != null) {
            MediaItem soundItem = o.soundStartMs > 0 ? clipped(o.sound, o.soundStartMs, 0) : MediaItem.fromUri(o.sound);
            EditedMediaItem sound = new EditedMediaItem.Builder(soundItem)
                    .setRemoveVideo(true)
                    .setEffects(new Effects(o.vocalCut == 2 ? vocalCut(o.soundVolume, o.vocalStrong) : volume(o.soundVolume), new ArrayList<Effect>()))
                    .build();
            seqs.add(new EditedMediaItemSequence(Collections.singletonList(sound), o.loop));
        }
        Composition comp = new Composition.Builder(seqs).experimentalSetForceAudioTrack(true).setHdrMode(SDR).build();
        int bitrate = qualityBitrate(quality, W, H, 25);
        boolean moving = !o.song.pictures.isEmpty() && (o.song.zoom || o.song.pictures.size() > 1);
        if (!moving) bitrate /= 2;   // a still picture needs few bits
        File f = newTemp();
        export(comp, f, transcoder(bitrate), 0, 100, saveTo(f, outName));
    }

    // ---------------- 4. convert to another format ----------------
    /** fmt: mp3 | m4a | wav (sound only) or mp4 (video). */
    public void startConvert(final Uri uri, final String fmt, final int kbps, final String outName, Callback callback) {
        cb = callback;
        outChapters = "mp4".equals(fmt) || "m4a".equals(fmt) ? chaptersOf(uri) : new ArrayList<Mp4Chapters.Chapter>();
        cancelled = false;
        try {
            if ("mp4".equals(fmt)) {
                int[] p;
                try { p = probe(uri); }
                catch (Exception e) { throw new Exception("This file has no picture to convert. To turn audio into a video, use Tools › Sound & subtitles."); }
                EditedMediaItem item = plain(MediaItem.fromUri(uri));
                Composition comp = new Composition.Builder(new EditedMediaItemSequence(Collections.singletonList(item))).setHdrMode(SDR).build();
                File tmp = newTemp();
                export(comp, tmp, transcoder(qualityBitrate("high", even(p[0]), even(p[1]), p[3] / 100f)), 0, 100, saveTo(tmp, outName));
            } else if ("m4a".equals(fmt)) {
                EditedMediaItem item = new EditedMediaItem.Builder(MediaItem.fromUri(uri)).setRemoveVideo(true).build();
                Composition comp = new Composition.Builder(new EditedMediaItemSequence(Collections.singletonList(item))).build();
                File tmp = newTemp(".m4a");
                export(comp, tmp, new Transformer.Builder(ctx).setAudioMimeType(MimeTypes.AUDIO_AAC), 0, 100, saveTo(tmp, outName));
            } else {
                final File tmp = newTemp("." + fmt);
                new Thread(() -> {
                    String err = null;
                    try {
                        AudioConverter.run(ctx, uri, fmt, kbps, tmp,
                                pct -> main.post(() -> { if (!cancelled) cb.onProgress(pct); }),
                                () -> cancelled);
                    } catch (Exception e) {
                        err = e.getMessage() == null ? e.toString() : e.getMessage();
                    } catch (Throwable t) {
                        err = "Conversion failed: " + t;
                    }
                    final String fe = err;
                    main.post(() -> {
                        if (cancelled) return;
                        if (fe == null) saveOutput(tmp, outName);
                        else { cleanTemps(); cb.onFailed(fe); }
                    });
                }, "convert-audio").start();
            }
        } catch (Exception e) {
            failSoon(e);
        }
    }

    /** A fast path failed: tidy up and run the safe path instead (on the next loop turn). */
    private void retry(Runnable fallback) {
        if (cancelled) return;
        cleanTemps();
        cb.onProgress(0);
        main.post(() -> { if (!cancelled) fallback.run(); });
    }

    /** Chapters (bookmarks/notes) to put into the result of the running job. */
    private volatile List<Mp4Chapters.Chapter> outChapters = new ArrayList<>();

    /** Chapters stored in an MP4/M4A file (empty if none or another format). */
    private List<Mp4Chapters.Chapter> chaptersOf(Uri uri) { return chaptersOf(ctx, uri); }

    public static List<Mp4Chapters.Chapter> chaptersOf(Context ctx, Uri uri) {
        try (android.os.ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) return new ArrayList<>();
            try (java.nio.channels.FileChannel ch = new FileInputStream(pfd.getFileDescriptor()).getChannel()) { return Mp4Chapters.read(ch); }
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** Chapters moved through cuts and joins: a chapter in a removed part moves to where the video continues. */
    private List<Mp4Chapters.Chapter> editChapters(List<Segment> segs) {
        List<Mp4Chapters.Chapter> out = new ArrayList<>();
        java.util.Map<Uri, List<Mp4Chapters.Chapter>> cache = new java.util.HashMap<>();
        java.util.Map<Uri, Long> prevEnd = new java.util.HashMap<>();
        long off = 0;
        for (Segment sg : segs) {
            List<Mp4Chapters.Chapter> src = cache.get(sg.uri);
            if (src == null) { src = chaptersOf(sg.uri); cache.put(sg.uri, src); }
            Long lo = prevEnd.get(sg.uri);
            long from = lo == null ? 0 : lo;
            for (Mp4Chapters.Chapter c : src) {
                if (c.ms < from || c.ms >= sg.endMs) continue;
                long t = off + Math.round(Math.max(0, c.ms - sg.startMs) / sg.speed);
                boolean dup = false;
                for (Mp4Chapters.Chapter o : out) if (Math.abs(o.ms - t) < 500) { dup = true; break; }
                if (!dup) out.add(new Mp4Chapters.Chapter(t, c.title));
            }
            prevEnd.put(sg.uri, sg.endMs);
            off += Math.round((sg.endMs - sg.startMs) / sg.speed);
        }
        return out;
    }

    /**
     * HDR phone videos (e.g. Samsung camera "HDR10+"/HLG, 10-bit) become normal colours: titles, subtitles
     * and crops can't be drawn onto HDR pictures, and normal videos play correctly everywhere. No effect on normal videos.
     */
    static final int SDR = Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL;

    /** The subtitles of the last transcript (for the optional subtitled copy of the video). */
    public volatile String srtText = null;
    public volatile Uri srtUri = null;
    /** Sub-folder for the result when it isn't decided by the file type (a joined recording goes in Recordings). */
    public volatile String forceSub = null;
    private String subOf(String name) { return forceSub != null ? forceSub : Folders.subFor(name); }
    /** Save in the recordings location from Settings (e.g. stitched recording parts) instead of the general one. */
    public volatile boolean toRecordings = false;

    /** A note about the last saved file (e.g. why it went to the default folder), read by the queue. */
    public volatile String lastNote = null;

    /** The folder chosen for recordings in Settings (files go straight into it), or null for Documents › LecCamPlusUltra › Recordings. */
    public static Uri recordingsFolder(Context ctx) {
        String t = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("recTree", null);
        return t == null ? null : Uri.parse(t);
    }

    /** The folder chosen in Settings (Android folder link), or null for the default Documents › LecCamPlusUltra. */
    public static Uri chosenFolder(Context ctx) {
        String t = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("outTree", null);
        return t == null ? null : Uri.parse(t);
    }

    private static String mimeFor(String name) {
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mp3") ? "audio/mpeg" : lower.endsWith(".m4a") ? "audio/mp4" : lower.endsWith(".wav") ? "audio/x-wav"
                : lower.endsWith(".jpg") ? "image/jpeg" : lower.endsWith(".pdf") ? "application/pdf" : lower.endsWith(".zip") ? "application/zip"
                // subtitles need their own types, or Android adds ".txt" to the name ("x.srt.txt")
                : lower.endsWith(".srt") ? "application/x-subrip" : lower.endsWith(".vtt") ? "text/vtt"
                : lower.endsWith(".ass") || lower.endsWith(".ssa") ? "application/octet-stream"
                : lower.endsWith(".txt") ? "text/plain" : "video/mp4";
    }

    private static void copy(File f, OutputStream out) throws Exception {
        try (InputStream in = new FileInputStream(f); OutputStream o = out) {
            if (o == null) throw new Exception("can't write there");
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
    }

    /** Save into the chosen folder (phone storage, SD card or USB drive), in its sub-folder. Returns the new file, or throws. */
    private Uri saveToFolder(File f, Uri tree, String outName) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        Uri dir = toRecordings ? DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))   // straight into it
                : Folders.dirIn(ctx, tree, subOf(outName));
        // written under a "(saving…)" name and renamed when complete, so a removed card never leaves a broken file that looks finished
        Uri dest = Folders.createSaving(ctx, dir, mimeFor(outName), outName);
        if (dest == null) throw new Exception("the folder isn't available");
        try {
            copy(f, cr.openOutputStream(dest, "w"));
        } catch (Exception e) {
            Folders.abandon(ctx, dest);
            throw e;
        }
        return Folders.finished(ctx, dest, outName);   // adds " (1)" if the name is taken
    }

    /** Where a result goes by default, e.g. "Documents › LecCamPlusUltra › Videos". */
    String defaultFolder(String outName) {
        return Folders.place(ctx, subOf(outName));
    }

    /** Save into Documents › LecCamPlusUltra › (Recordings, Videos, Audio, Pictures, PDFs or Transcripts). */
    private Uri saveToDefault(File f, String outName) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        Uri dest = Folders.insert(ctx, outName, mimeFor(outName), subOf(outName), true);
        if (dest == null) throw new Exception("storage unavailable");
        try {
            copy(f, cr.openOutputStream(dest));
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(dest, done, null, null);
        } catch (Exception e) {
            try { cr.delete(dest, null, null); } catch (Exception ignored) {}
            throw e;
        }
        return dest;
    }

    /** Copy the finished file from the cache to its destination (off the main thread). */
    private void saveOutput(final File f, final String outName) {
        lastNote = null;
        final List<Mp4Chapters.Chapter> chapters = outChapters;
        new Thread(() -> {
            String low = outName.toLowerCase(Locale.US);
            if (chapters != null && !chapters.isEmpty() && (low.endsWith(".mp4") || low.endsWith(".m4a"))) {
                try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "rw"); java.nio.channels.FileChannel ch = raf.getChannel()) {
                    Mp4Chapters.write(ch, ch, chapters);
                } catch (Exception ignored) {}   // chapters are a bonus; never lose the video over them
            }
            String err = null, note = null, savedName = outName;
            long outBytes = f.length();
            Uri dest = null;
            Uri tree = toRecordings ? recordingsFolder(ctx) : chosenFolder(ctx);
            if (tree != null) {
                try {
                    dest = saveToFolder(f, tree, outName);
                    savedName = displayName(ctx, dest);
                } catch (Exception e) {
                    note = "The chosen folder wasn't available, possibly because the card or drive was removed. The file was saved in "
                            + defaultFolder(outName) + " instead.";
                }
            }
            if (dest == null) {
                try { dest = saveToDefault(f, outName); }
                catch (Exception e) { err = "Couldn't save: " + e.getMessage(); }
            }
            final String fErr = err, fNote = note, fName = savedName;
            final Uri fDest = dest;
            main.post(() -> {
                cleanTemps();
                if (cancelled) return;
                lastNote = fNote;
                if (fErr == null) cb.onDone(outBytes, fName, fDest);
                else cb.onFailed(fErr);
            });
        }, "save-output").start();
    }

    private static String friendly(ExportException e) {
        String code = e.getErrorCodeName();
        String m = e.getMessage() == null ? "" : e.getMessage();
        String ref = code != null ? " Error code: " + code.replace("ERROR_CODE_", "") + "." : "";
        if (m.contains("Asset loader") || (code != null && code.contains("invalid"))) {
            return "A file couldn't be opened because its format isn't supported. Use MP4, MOV, MKV or WebM video and MP3, M4A, WAV or AAC audio." + ref;
        }
        if (code != null && code.contains("DECODER")) return "This phone can't read this video's format." + ref;
        if (code != null && code.contains("ENCODER")) return "This phone's video encoder doesn't support these settings. Try a lower resolution." + ref;
        if (code != null && code.contains("VIDEO_FRAME_PROCESSING")) return "The video couldn't be processed on this phone. Try a lower resolution, or turn off subtitles or the title card." + ref;
        return "The file couldn't be processed." + ref;
    }

    // ---------------- helpers ----------------
    private static int even(int v) { return Math.max(2, v - (v % 2)); }

    private static int parse(String s) {
        try { return s == null ? 0 : (int) Long.parseLong(s.trim()); } catch (Exception e) { return 0; }
    }

    /** The file extension, e.g. ".mp4" (or "" if none). */
    public static String extOf(String n) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\.[A-Za-z0-9]{1,5}$").matcher(n);
        return m.find() ? m.group() : "";
    }

    /** A safe file name from what was typed: no \\ / : * ? " < > |, no trailing dots or spaces, extension kept. Null if nothing usable. */
    public static String cleanName(String typed, String ext) {
        String b = typed == null ? "" : typed.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (!ext.isEmpty() && b.toLowerCase(Locale.US).endsWith(ext.toLowerCase(Locale.US))) b = b.substring(0, b.length() - ext.length());
        b = b.replaceAll("[. ]+$", "");
        if (b.length() > 150) b = b.substring(0, 150).trim();
        return b.isEmpty() ? null : b + ext;
    }

    /** Rename a file this app saved (default folders or the chosen folder). Returns its new link, or null if it couldn't. */
    public static Uri renameSaved(Context ctx, Uri uri, String name) {
        ContentResolver cr = ctx.getContentResolver();
        String base = baseName(name), ext = extOf(name);
        boolean doc = DocumentsContract.isDocumentUri(ctx, uri);
        for (int k = 1; k <= 20; k++) {
            String nm = k == 1 ? name : base + " " + k + ext;   // add a number if the name is taken
            try {
                if (doc) {
                    Uri u = DocumentsContract.renameDocument(cr, uri, nm);
                    if (u != null) return u;
                } else {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, nm);
                    if (cr.update(uri, v, null, null) > 0) return uri;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static String baseName(String n) {
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    public static String displayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) { String s = c.getString(0); if (s != null) return s; }
        } catch (Exception ignored) {}
        String p = uri.getLastPathSegment();
        return p != null ? p : "video";
    }

    public static long sizeOf(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Exception ignored) {}
        return 0;
    }

    public static String mb(long b) { return String.format(Locale.US, b >= 1e9 ? "%.2f GB" : "%.1f MB", b >= 1e9 ? b / 1e9 : b / 1e6); }
}
