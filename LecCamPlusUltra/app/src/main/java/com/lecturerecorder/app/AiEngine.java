package com.lecturerecorder.app;

import android.app.ActivityManager;
import android.content.Context;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * The AI for study notes: a Gemma 4 model run by llama.cpp (liblcpai.so, from ai/lcp_ai.c) on the phone's processor.
 * Only in "LCPUltra + Whisper model"; phones' graphics chips aren't used (not reliable with these models yet).
 */
final class AiEngine {
    private AiEngine() {}

    private static Boolean loaded;

    /** True when this app has the AI library (the Whisper edition) and it loads. */
    static synchronized boolean available() {
        if (loaded == null) {
            try { System.loadLibrary("lcpai"); loaded = true; }
            catch (Throwable t) { loaded = false; }
        }
        return loaded;
    }

    /** The AI library needs a processor with the "dot product" instructions (most phones from 2018 on). Checked before loading it. */
    static boolean processorOk() {
        try {
            String s = new String(java.nio.file.Files.readAllBytes(new File("/proc/cpuinfo").toPath()), StandardCharsets.US_ASCII);
            return s.contains("asimddp");
        } catch (Exception e) { return false; }
    }

    /** The phone's memory (RAM) in GB. */
    static double ramGb(Context ctx) {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem / 1073741824.0;
    }

    /** Phones show less memory than their size (some is reserved): an 8 GB phone shows 7.2 to 7.6 GB, a 6 GB one about 5.5. */
    static final double RESERVED = 1.0;

    /** Why the AI can't run on this phone, or null if it can. */
    static String cantRun(Context ctx, AiPacks.Pack p) {
        if (!processorOk()) return "This phone's processor is too old for the study notes AI (it needs a phone from about 2018 or newer).";
        if (!available()) return "Study notes come with “LCPUltra + Whisper model”. Install that version of the app to use them.";
        double ram = ramGb(ctx);
        if (p != null && ram + RESERVED < p.minRamGb)
            return String.format(java.util.Locale.US, "This phone has %.1f GB of memory (RAM); %s needs %d GB.", ram, p.name, (int) p.minRamGb);
        return null;
    }

    interface Callback { void progress(int pc); boolean cancelled(); }

    static native long nOpen(String path, int threads, int nctx);
    static native byte[] nGenerate(long h, byte[] system, byte[] user, int maxTokens, Callback cb, int[] code);
    static native void nFree(long h);

    /** Opens the model (a few seconds). Returns 0 if it couldn't (usually: not enough free memory). */
    static long open(File model) {
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));   // the big cores; more threads only slow phones down
        return nOpen(model.getAbsolutePath(), threads, 8192);
    }

    /** Thrown with the library's code: -1 too long, -2 failed, -3 stopped, -4 out of memory. */
    static final class Failed extends Exception {
        final int code;
        Failed(int code) { super(code == -1 ? "too long" : code == -3 ? "cancelled" : code == -4 ? "out of memory" : "failed"); this.code = code; }
    }

    /** One answer. progress: 0–100 while reading the text, then 100. */
    static String ask(long h, String system, String user, int maxTokens, IntConsumer progress, BooleanSupplier cancelled) throws Failed {
        int[] code = {0};
        byte[] out = nGenerate(h, system.getBytes(StandardCharsets.UTF_8), user.getBytes(StandardCharsets.UTF_8), maxTokens, new Callback() {
            @Override public void progress(int pc) { progress.accept(pc); }
            @Override public boolean cancelled() { return cancelled.getAsBoolean(); }
        }, code);
        if (out == null || code[0] < 0) throw new Failed(code[0] < 0 ? code[0] : -2);
        return new String(out, StandardCharsets.UTF_8);
    }
}
