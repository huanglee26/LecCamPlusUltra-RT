package com.lecturerecorder.app;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * Transcripts with the Whisper model, offline, in Filipino, Taglish, English and many more languages.
 * Only the "LCPUltra + Whisper model" APK has it: the model in assets/whisper and the native code (lcp_whisper.c).
 * In the normal APK {@link #available} is false and the phone's own speech recognition is used instead.
 */
final class WhisperEngine {
    /** Language codes and names; the codes go to Whisper ("tl" also understands Taglish). */
    static final String[][] LANGS = {
            {"tl", "Filipino / Taglish"}, {"en", "English"}, {"auto", "Detect the language"},
            {"es", "Spanish"}, {"zh", "Chinese"}, {"ja", "Japanese"}, {"ko", "Korean"}, {"id", "Indonesian"},
            {"ms", "Malay"}, {"vi", "Vietnamese"}, {"th", "Thai"}, {"hi", "Hindi"}, {"ar", "Arabic"},
            {"fr", "French"}, {"de", "German"}, {"it", "Italian"}, {"pt", "Portuguese"}, {"ru", "Russian"}};

    private static Boolean ok;
    private static String asset;

    private WhisperEngine() {}

    static synchronized boolean available(Context ctx) {
        if (ok == null) {
            ok = false;
            try {
                String[] a = ctx.getAssets().list("whisper");
                if (a != null) for (String n : a) if (n.startsWith("ggml-") && n.endsWith(".bin")) asset = "whisper/" + n;
                if (asset != null) { System.loadLibrary("lcpwhisper"); ok = true; }
            } catch (Throwable ignored) {}
        }
        return ok;
    }

    static String name(String code) {
        for (String[] l : LANGS) if (l[0].equals(code)) return l[1];
        return code;
    }

    /** Called from native code while Whisper works. */
    interface Callback { void progress(int percent); boolean cancelled(); }

    static native long nInitAsset(AssetManager am, String asset, String libDir);
    static native long nInitFile(String path, String libDir);
    static native byte[] nRun(long ctx, float[] pcm, String lang, String prompt, int threads, Callback cb);
    static native void nFree(long ctx);
    /** 0 = done, 1 = cancelled, negative = failed. */
    static native int nRequant(String in, String out, Callback cb);

    /** Parts of at most ~5 minutes, cut at pauses; long silences between parts are skipped (Whisper invents text in silence). */
    static List<long[]> parts(List<long[]> pieces) {
        final long MAX = 16000L * 300, GAP = 16000L * 5;
        List<long[]> out = new ArrayList<>();
        long[] cur = null;
        for (long[] p : pieces) {
            if (cur != null && p[1] - cur[0] <= MAX && p[0] - cur[1] <= GAP) cur[1] = p[1];
            else { cur = new long[]{p[0], p[1]}; out.add(cur); }
        }
        return out;
    }

    /** 16 kHz mono 16-bit sound from the raw file, as -1…1 floats. */
    static float[] read(RandomAccessFile f, long from, long to) throws IOException {
        int n = (int) (to - from);
        byte[] b = new byte[n * 2];
        f.seek(from * 2);
        f.readFully(b);
        float[] s = new float[n];
        for (int i = 0; i < n; i++) s[i] = (short) ((b[i * 2] & 255) | (b[i * 2 + 1] << 8)) / 32768f;
        return s;
    }

    /** The built-in model from the APK, or a downloaded pack (file). */
    static long open(Context ctx, File pack) throws Exception {
        String lib = ctx.getApplicationInfo().nativeLibraryDir;
        long c = pack != null ? nInitFile(pack.getAbsolutePath(), lib) : nInitAsset(ctx.getAssets(), asset, lib);
        if (c == 0) throw new Exception("The Whisper model couldn't be loaded, possibly because memory is low. Close other apps and try again.");
        return c;
    }

    /**
     * Whole transcript of the raw 16 kHz file. pieces: speech found by SpeechTranscriber.pieces().
     * Progress 0–100. Returns null when cancelled.
     */
    static List<SpeechTranscriber.Seg> transcribe(long ctx, File raw, List<long[]> pieces, String lang, String glossary, IntConsumer progress, BooleanSupplier cancelled,
                                                 java.util.function.BiConsumer<List<SpeechTranscriber.Seg>, Long> partDone) throws Exception {
        List<long[]> parts = parts(pieces);
        long total = 0, done = 0;
        for (long[] p : parts) total += p[1] - p[0];
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        List<SpeechTranscriber.Seg> segs = new ArrayList<>();
        String prompt = null;
        try (RandomAccessFile f = new RandomAccessFile(raw, "r")) {
            for (long[] p : parts) {
                if (cancelled.getAsBoolean()) return null;
                final long before = done, len = p[1] - p[0], all = Math.max(1, total);
                float[] pcm = read(f, p[0], p[1]);
                // the prompt: the words to expect, then the end of the previous part, so a long recording reads as one
                String pr = glossary == null ? prompt : prompt == null ? glossary : glossary + " " + prompt;
                byte[] r = nRun(ctx, pcm, lang, pr, threads, new Callback() {
                    @Override public void progress(int pc) { progress.accept((int) ((before + len * pc / 100) * 100 / all)); }
                    @Override public boolean cancelled() { return cancelled.getAsBoolean(); }
                });
                if (cancelled.getAsBoolean()) return null;
                if (r == null) throw new Exception("Whisper stopped on part of the file.");
                long offMs = p[0] / 16;
                StringBuilder tail = new StringBuilder();
                for (String line : new String(r, StandardCharsets.UTF_8).split("\n")) {
                    String[] t = line.split("\t", 3);
                    if (t.length < 3) continue;
                    String text = t[2].trim();
                    if (text.isEmpty() || text.matches("^([\\[(][^\\])]*[\\])]\\s*)+$")) continue;   // only a sound label
                    segs.add(new SpeechTranscriber.Seg(offMs + Long.parseLong(t[0]), offMs + Long.parseLong(t[1]), text));
                    tail.append(text).append(' ');
                }
                String tl = tail.toString().trim();
                prompt = tl.isEmpty() ? prompt : tl.substring(Math.max(0, tl.length() - 200));
                if (partDone != null) partDone.accept(new ArrayList<>(segs), p[1] / 16);   // saved, to carry on from here if the run stops
                done += len;
                progress.accept((int) (done * 100 / all));
            }
        }
        return segs;
    }

    /** For tests: raw file length in samples. */
    static long samples(File raw) throws IOException { try (FileInputStream in = new FileInputStream(raw)) { return in.getChannel().size() / 2; } }
}
