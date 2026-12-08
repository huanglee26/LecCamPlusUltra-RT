package com.lecturerecorder.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds quiet stretches (breaks, dead air) in a video's sound track.
 * Runs on a background thread. Returns ranges {startMs, endMs} that can be cut.
 */
public class SilenceDetector {

    public interface Progress { void onProgress(int percent); }

    /**
     * @param minSilenceMs shortest quiet stretch to report
     * @param thresholdDb  loudness below this (e.g. -45 dBFS) counts as quiet
     * @param paddingMs    keep this much sound at each edge so speech isn't clipped
     */
    public static List<long[]> detect(Context ctx, Uri uri, long minSilenceMs, double thresholdDb, long paddingMs,
                                      Progress progress, java.util.concurrent.atomic.AtomicBoolean cancel) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        List<long[]> out = new ArrayList<>();
        try {
            ex.setDataSource(ctx, uri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) throw new Exception("This video has no sound, so silences can't be found.");
            ex.selectTrack(track);
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;

            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt, null, null, 0);
            dec.start();

            int rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int pcm = AudioFormat.ENCODING_PCM_16BIT;
            double threshold = Math.pow(10, thresholdDb / 20.0);   // linear amplitude (1.0 = full scale)

            // ---- running window state (counted in sample frames, not timestamps) ----
            long winFrames = 0, framesPerWindow = Math.max(1, rate / 2);   // 0.5 s windows
            double sumSq = 0;
            long winStartUs = -1, silentStartUs = -1, lastWindowEndUs = 0;
            short[] s16 = new short[0];
            float[] f32 = new float[0];

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            int lastPct = -1;
            while (!outputDone) {
                if (cancel != null && cancel.get()) throw new Exception("cancelled");
                boolean progressed = false;
                // 1) feed every free input buffer without waiting
                while (!inputDone) {
                    int in = dec.dequeueInputBuffer(0);
                    if (in < 0) break;
                    ByteBuffer ib = dec.getInputBuffer(in);
                    int n = ex.readSampleData(ib, 0);
                    if (n < 0) {
                        dec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        dec.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                    progressed = true;
                }
                // 2) drain every ready output; only wait briefly when nothing else happened
                while (true) {
                    int idx = dec.dequeueOutputBuffer(info, progressed ? 0 : 5_000);
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = dec.getOutputFormat();
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) { rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); framesPerWindow = Math.max(1, rate / 2); }
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcm = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                        continue;
                    }
                    if (idx < 0) continue;
                    progressed = true;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                    ByteBuffer ob = dec.getOutputBuffer(idx);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ob.order(ByteOrder.LITTLE_ENDIAN);
                        boolean isFloat = pcm == AudioFormat.ENCODING_PCM_FLOAT;
                        int samples = info.size / (isFloat ? 4 : 2);
                        int ch = Math.max(1, channels);
                        // bulk copy, then a tight loop over plain arrays
                        if (isFloat) { if (f32.length < samples) f32 = new float[samples]; ob.asFloatBuffer().get(f32, 0, samples); }
                        else { if (s16.length < samples) s16 = new short[samples]; ob.asShortBuffer().get(s16, 0, samples); }
                        long t0 = info.presentationTimeUs;
                        int frames = samples / ch;
                        for (int f = 0; f < frames; f++) {
                            if (winStartUs < 0) winStartUs = t0 + f * 1_000_000L / rate;
                            int base = f * ch;
                            double peak = 0;
                            for (int c = 0; c < ch; c++) {
                                double v = isFloat ? f32[base + c] : s16[base + c] * (1.0 / 32768.0);
                                if (v < 0) v = -v;
                                if (v > peak) peak = v;
                            }
                            sumSq += peak * peak;
                            if (++winFrames >= framesPerWindow) {
                                long t = t0 + f * 1_000_000L / rate;
                                boolean quiet = Math.sqrt(sumSq / winFrames) < threshold;
                                if (quiet && silentStartUs < 0) silentStartUs = winStartUs;
                                if (!quiet && silentStartUs >= 0) {
                                    addRange(out, silentStartUs, winStartUs, minSilenceMs, paddingMs);
                                    silentStartUs = -1;
                                }
                                lastWindowEndUs = t;
                                winStartUs = -1;
                                winFrames = 0;
                                sumSq = 0;
                            }
                        }
                        if (durUs > 0 && progress != null) {
                            int pct = (int) Math.min(100, t0 * 100 / durUs);
                            if (pct != lastPct) { lastPct = pct; progress.onProgress(pct); }
                        }
                    }
                    dec.releaseOutputBuffer(idx, false);
                    if (outputDone) break;
                }
            }
            if (silentStartUs >= 0) addRange(out, silentStartUs, Math.max(lastWindowEndUs, durUs), minSilenceMs, paddingMs);
            return out;
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) {}
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    private static void addRange(List<long[]> out, long startUs, long endUs, long minMs, long padMs) {
        long s = startUs / 1000 + padMs, e = endUs / 1000 - padMs;
        if (e - s >= minMs - 2 * padMs && e > s) out.add(new long[]{Math.max(0, s), e});
    }

    /**
     * Loudness of the sound track in {@code n} equal slices (0..1, loudest slice = 1), for the waveform in Cut.
     * Returns null when there is no sound. Slow for long files: call off the main thread.
     */
    public static float[] peaks(Context ctx, Uri uri, long durMs, int n, java.util.concurrent.atomic.AtomicBoolean cancel) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        float[] out = new float[n];
        try {
            ex.setDataSource(ctx, uri, null);
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { ex.selectTrack(i); fmt = f; break; }
            }
            if (fmt == null) return null;
            long durUs = Math.max(1, durMs * 1000);
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt, null, null, 0);
            dec.start();
            int channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT), pcm = AudioFormat.ENCODING_PCM_16BIT;
            short[] s16 = new short[0];
            float[] f32 = new float[0];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            while (!outputDone) {
                if (cancel != null && cancel.get()) return null;
                while (!inputDone) {
                    int in = dec.dequeueInputBuffer(0);
                    if (in < 0) break;
                    int len = ex.readSampleData(dec.getInputBuffer(in), 0);
                    if (len < 0) { dec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true; }
                    else { dec.queueInputBuffer(in, 0, len, ex.getSampleTime(), 0); ex.advance(); }
                }
                int idx = dec.dequeueOutputBuffer(info, 5_000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcm = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    continue;
                }
                if (idx < 0) continue;
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                ByteBuffer ob = dec.getOutputBuffer(idx);
                if (ob != null && info.size > 0) {
                    ob.position(info.offset);
                    ob.limit(info.offset + info.size);
                    ob.order(ByteOrder.LITTLE_ENDIAN);
                    boolean isFloat = pcm == AudioFormat.ENCODING_PCM_FLOAT;
                    int samples = info.size / (isFloat ? 4 : 2);
                    if (isFloat) { if (f32.length < samples) f32 = new float[samples]; ob.asFloatBuffer().get(f32, 0, samples); }
                    else { if (s16.length < samples) s16 = new short[samples]; ob.asShortBuffer().get(s16, 0, samples); }
                    int slot = (int) Math.max(0, Math.min(n - 1, info.presentationTimeUs * n / durUs));
                    float peak = out[slot];
                    for (int k = 0; k < samples; k += Math.max(1, channels)) {
                        float v = isFloat ? Math.abs(f32[k]) : Math.abs(s16[k]) / 32768f;
                        if (v > peak) peak = v;
                    }
                    out[slot] = peak;
                }
                dec.releaseOutputBuffer(idx, false);
            }
            float max = 0;
            for (float v : out) max = Math.max(max, v);
            if (max <= 0) return out;
            for (int i = 0; i < n; i++) out[i] /= max;
            return out;
        } catch (Throwable e) {
            return null;
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) {}
            try { ex.release(); } catch (Exception ignored) {}
        }
    }
}
