package com.lecturerecorder.app;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Transcripts with the phone's own on-device speech recognizer (Android 13+). The sound is turned into
 * 16 kHz mono, split at pauses into short pieces, and each piece is recognised offline, so every line
 * of the transcript has its time. Results: a text file and an .srt subtitle file.
 */
final class SpeechTranscriber {
    private SpeechTranscriber() {}

    static final class Seg { long s, e; String text; Seg(long s, long e, String t) { this.s = s; this.e = e; this.text = t; } }

    static boolean supported(Context ctx) {
        return Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx);
    }

    static Intent intent(String lang) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        if (lang != null && !lang.isEmpty()) i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        return i;
    }

    /** Languages: [installed list, downloadable list] (BCP-47 tags). Calls back on the main thread. */
    @android.annotation.TargetApi(33)   // only reached when supported() (Android 13+) is true
    static void languages(Context ctx, Consumer<List<List<String>>> done) {
        Handler main = new Handler(Looper.getMainLooper());
        if (!supported(ctx)) { main.post(() -> done.accept(null)); return; }
        main.post(() -> {
            final SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
            try {
                r.checkRecognitionSupport(intent(null), Executors.newSingleThreadExecutor(), new RecognitionSupportCallback() {
                    @Override public void onSupportResult(RecognitionSupport s) {
                        List<List<String>> out = new ArrayList<>();
                        List<String> inst = new ArrayList<>(s.getInstalledOnDeviceLanguages());
                        List<String> more = new ArrayList<>(s.getSupportedOnDeviceLanguages());
                        for (String p : s.getPendingOnDeviceLanguages()) if (!more.contains(p)) more.add(p);
                        more.removeAll(inst);
                        out.add(inst);
                        out.add(more);
                        main.post(() -> { r.destroy(); done.accept(out); });
                    }
                    @Override public void onError(int error) { main.post(() -> { r.destroy(); done.accept(null); }); }
                });
            } catch (Exception e) { r.destroy(); done.accept(null); }
        });
    }

    /** Asks Android to download a language for offline use. */
    static void download(Context ctx, String lang) {
        if (Build.VERSION.SDK_INT < 33) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
            try { r.triggerModelDownload(intent(lang)); } catch (Exception ignored) {}
            new Handler(Looper.getMainLooper()).postDelayed(r::destroy, 3000);
        });
    }

    // ---------------- sound: WAV (any rate/channels) → 16 kHz mono raw file ----------------
    /** Returns the number of 16 kHz samples written. */
    static long toMono16k(File wav, File raw) throws IOException {
        try (FileInputStream in = new FileInputStream(wav); OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(raw), 1 << 16)) {
            byte[] h = new byte[44];
            if (in.read(h) != 44) throw new IOException("bad WAV");
            int ch = (h[22] & 255) | ((h[23] & 255) << 8), rate = (h[24] & 255) | ((h[25] & 255) << 8) | ((h[26] & 255) << 16) | ((h[27] & 255) << 24);
            if (ch < 1 || rate < 8000) throw new IOException("bad WAV");
            double step = rate / 16000.0, pos = 0;
            byte[] buf = new byte[ch * 2 * 4096];
            float prev = 0;
            long inIndex = 0, written = 0;
            int n;
            float[] mono = new float[4096];
            while ((n = readFull(in, buf)) > 0) {
                int frames = n / (ch * 2);
                for (int i = 0; i < frames; i++) {
                    int s = 0;
                    for (int c = 0; c < ch; c++) { int o = (i * ch + c) * 2; s += (short) ((buf[o] & 255) | (buf[o + 1] << 8)); }
                    mono[i] = s / (float) ch;
                }
                for (int i = 0; i < frames; i++, inIndex++) {
                    float cur = mono[i];
                    while (pos <= inIndex) {   // linear interpolation between the previous and this input sample
                        double f = pos - (inIndex - 1);
                        int v = (int) Math.round(prev + (cur - prev) * Math.max(0, Math.min(1, f)));
                        out.write(v & 255); out.write((v >> 8) & 255);
                        written++;
                        pos += step;
                    }
                    prev = cur;
                }
            }
            return written;
        }
    }

    private static int readFull(java.io.InputStream in, byte[] b) throws IOException {
        int got = 0;
        while (got < b.length) { int r = in.read(b, got, b.length - got); if (r < 0) break; got += r; }
        return got;
    }

    /** Pieces of speech [startSample, endSample) split at pauses, each at most ~12 s. */
    static List<long[]> pieces(File raw, long samples) throws IOException {
        final int F = 320;   // 20 ms frames
        int nf = (int) (samples / F);
        float[] e = new float[nf];
        try (java.io.BufferedInputStream in = new java.io.BufferedInputStream(new FileInputStream(raw), 1 << 16)) {
            byte[] b = new byte[F * 2];
            for (int i = 0; i < nf; i++) {
                int got = 0;
                while (got < b.length) { int r = in.read(b, got, b.length - got); if (r < 0) break; got += r; }
                double sum = 0;
                for (int k = 0; k < F; k++) { int v = (short) ((b[k * 2] & 255) | (b[k * 2 + 1] << 8)); sum += (double) v * v; }
                e[i] = (float) Math.sqrt(sum / F);
            }
        }
        float[] sorted = e.clone();
        java.util.Arrays.sort(sorted);
        float floor = sorted.length > 0 ? sorted[(int) (sorted.length * 0.15)] : 0, speech = sorted.length > 0 ? sorted[(int) (sorted.length * 0.6)] : 0;
        float thr = Math.max(120, Math.min(floor * 2.5f, speech * 0.3f));   // above the background, well below normal speech
        List<long[]> out = new ArrayList<>();
        int i = 0, lastEnd = 0;
        while (i < nf) {
            while (i < nf && e[i] < thr) i++;
            if (i >= nf) break;
            int start = Math.max(lastEnd, i - 10), quiet = 0, j = i;
            while (j < nf) {
                if (e[j] < thr) { if (++quiet >= 15) break; } else quiet = 0;   // a 300 ms pause ends the piece
                if (j - start >= 600) {   // 12 s: cut at the quietest frame of the last 3 s
                    int best = j;
                    for (int k = j; k > j - 150; k--) if (e[k] < e[best]) best = k;
                    j = best;
                    break;
                }
                j++;
            }
            int end = Math.min(nf, j + 5);
            if (end - start >= 15) { out.add(new long[]{(long) start * F, (long) end * F}); lastEnd = end; }
            i = Math.max(j, i + 1);
        }
        return out;
    }

    // ---------------- recognition, one piece at a time (main thread) ----------------
    interface Done { void ok(List<Seg> segs); void fail(String error); }

    @android.annotation.TargetApi(33)   // only used when supported() (Android 13+) is true
    static void recognise(Context ctx, File raw, List<long[]> pcs, String lang, List<String> words, IntConsumer progress, BooleanSupplier cancelled, Done done,
                          java.util.function.BiConsumer<List<Seg>, Long> pieceDone) {
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            final SpeechRecognizer r;
            try { r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx); }
            catch (Exception e) { done.fail("The phone's speech recognizer couldn't start: " + e.getMessage()); return; }
            final List<Seg> segs = new ArrayList<>();
            final int[] idx = {0}, errors = {0};
            final Runnable[] next = new Runnable[1];
            final ParcelFileDescriptor[][] pipe = new ParcelFileDescriptor[1][];
            r.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle b) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float v) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onPartialResults(Bundle b) {}
                @Override public void onEvent(int t, Bundle b) {}
                @Override public void onResults(Bundle b) {
                    List<String> res = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    long[] pc = pcs.get(idx[0]);
                    if (res != null && !res.isEmpty() && !res.get(0).trim().isEmpty())
                        segs.add(new Seg(pc[0] / 16, pc[1] / 16, res.get(0).trim()));
                    errors[0] = 0;
                    idx[0]++;
                    if (pieceDone != null) pieceDone.accept(segs, pc[1] / 16);   // to carry on from here if the run stops
                    main.post(next[0]);
                }
                @Override public void onError(int error) {
                    if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                        r.destroy();
                        done.fail("This language isn't ready on the phone for offline use. Choose it again in the list to download it (Wi-Fi), or pick another language.");
                        return;
                    }
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        r.destroy();
                        done.fail("Allow the microphone for LecCamPlusUltra (phone Settings › Apps), then try again. The microphone itself isn't used.");
                        return;
                    }
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT && ++errors[0] >= 5) {
                        r.destroy();
                        done.fail("Speech recognition kept failing on this phone (error " + error + ").");
                        return;
                    }
                    idx[0]++;
                    main.postDelayed(next[0], error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ? 500 : 0);
                }
            });
            next[0] = () -> {
                if (cancelled.getAsBoolean()) { r.destroy(); done.fail("cancelled"); return; }
                if (idx[0] >= pcs.size()) { r.destroy(); done.ok(segs); return; }
                progress.accept(idx[0] * 100 / Math.max(1, pcs.size()));
                long[] pc = pcs.get(idx[0]);
                try {
                    pipe[0] = ParcelFileDescriptor.createPipe();
                    final ParcelFileDescriptor w = pipe[0][1];
                    new Thread(() -> {   // feed this piece's sound, then close: the end of the piece
                        try (RandomAccessFile f = new RandomAccessFile(raw, "r");
                             OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(w)) {
                            f.seek(pc[0] * 2);
                            byte[] b = new byte[(int) ((pc[1] - pc[0]) * 2)];
                            f.readFully(b);
                            o.write(b);
                        } catch (Exception ignored) {}
                    }, "speech-feed").start();
                    Intent it = intent(lang);
                    it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0][0]);
                    it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
                    it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
                    it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000);
                    if (words != null && !words.isEmpty()) it.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, new java.util.ArrayList<>(words.subList(0, Math.min(50, words.size()))));   // words to expect, most important first
                    r.startListening(it);
                } catch (Exception e) {
                    r.destroy();
                    done.fail("Speech recognition couldn't start: " + e.getMessage());
                }
            };
            next[0].run();
        });
    }

    // ---------------- results ----------------
    static String clock(long ms) {
        long t = ms / 1000;
        return String.format(Locale.US, "%02d:%02d:%02d", t / 3600, (t / 60) % 60, t % 60);
    }

    static String text(List<Seg> segs, String title, String lang, String engine) {
        StringBuilder sb = new StringBuilder("Transcript of " + title + "\r\nLanguage: " + lang + ". Made offline with " + engine + ". Check important parts by listening.\r\n\r\n");
        Seg para = null;
        for (Seg g : segs) {
            if (para != null && g.s - para.e < 1500 && para.text.length() < 450) { para.text += " " + g.text; para.e = g.e; }
            else { if (para != null) sb.append('[').append(clock(para.s)).append("] ").append(para.text).append("\r\n\r\n"); para = new Seg(g.s, g.e, g.text); }
        }
        if (para != null) sb.append('[').append(clock(para.s)).append("] ").append(para.text).append("\r\n");
        return sb.toString();
    }

    static String srt(List<Seg> segs) {
        List<Seg> cues = new ArrayList<>();
        for (Seg g : segs) {
            List<String> chunks = new ArrayList<>();
            String cur = "";
            for (String w : g.text.split("\\s+")) {
                if (w.isEmpty()) continue;
                if (!cur.isEmpty() && (cur + " " + w).length() > 84) { chunks.add(cur); cur = w; } else cur = cur.isEmpty() ? w : cur + " " + w;
            }
            if (!cur.isEmpty()) chunks.add(cur);
            int total = 0;
            for (String c : chunks) total += c.length();
            double t = g.s;
            for (String c : chunks) {
                double d = Math.max(1000, (g.e - g.s) * (double) c.length() / Math.max(1, total));
                cues.add(new Seg(Math.round(t), Math.round(t + d), c));
                t += d;
            }
        }
        for (int i = 0; i + 1 < cues.size(); i++) if (cues.get(i).e > cues.get(i + 1).s) cues.get(i).e = Math.max(cues.get(i).s + 300, cues.get(i + 1).s - 40);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cues.size(); i++) {
            Seg c = cues.get(i);
            String t = c.text;
            if (t.length() > 42) { int mid = t.lastIndexOf(' ', t.length() / 2 + 6); if (mid > 0) t = t.substring(0, mid) + "\r\n" + t.substring(mid + 1); }
            sb.append(i + 1).append("\r\n").append(ts(c.s)).append(" --> ").append(ts(c.e)).append("\r\n").append(t).append("\r\n\r\n");
        }
        return sb.toString();
    }

    private static String ts(long ms) { return clock(ms) + String.format(Locale.US, ",%03d", Math.max(0, ms) % 1000); }
}
