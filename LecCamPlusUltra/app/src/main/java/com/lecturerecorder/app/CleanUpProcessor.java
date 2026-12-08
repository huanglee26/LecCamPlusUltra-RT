package com.lecturerecorder.app;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Sound clean-up for Media3: noise reduction (steady background noise turned down, band by band)
 * and/or volume levelling (quiet parts louder, loud parts softer, with a soft limiter).
 * Works on mono and stereo; output has the same format as the input.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects and processors marked "unstable" are used on purpose
public final class CleanUpProcessor extends BaseAudioProcessor {
    private final boolean denoise, level;
    private VocalRemover nr;
    private float[] l = new float[0], r = new float[0];
    private double env = 0.01, gain = 1, aE, aG;

    public CleanUpProcessor(boolean denoise, boolean level) { this.denoise = denoise; this.level = level; }

    @Override
    protected AudioFormat onConfigure(AudioFormat in) throws AudioProcessor.UnhandledAudioFormatException {
        if (in.encoding != C.ENCODING_PCM_16BIT && in.encoding != C.ENCODING_PCM_FLOAT) throw new AudioProcessor.UnhandledAudioFormatException(in);
        if ((!denoise && !level) || in.channelCount < 1 || in.channelCount > 2) return AudioFormat.NOT_SET;   // inactive: passes through
        aE = Math.exp(-1.0 / (in.sampleRate * 0.4));
        aG = Math.exp(-1.0 / (in.sampleRate * 1.2));
        return in;
    }

    @Override protected void onFlush() { nr = denoise ? VocalRemover.noiseReducer(inputAudioFormat.sampleRate) : null; env = 0.01; gain = 1; }
    @Override protected void onReset() { nr = null; }

    @Override
    public void queueInput(ByteBuffer input) {
        input.order(ByteOrder.nativeOrder());
        boolean isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT;
        int ch = inputAudioFormat.channelCount, frameBytes = (isFloat ? 4 : 2) * ch, n = input.remaining() / frameBytes;
        if (n == 0) { input.position(input.limit()); return; }
        if (l.length < n) { l = new float[n]; r = new float[n]; }
        for (int i = 0; i < n; i++) {
            float a = isFloat ? input.getFloat() : input.getShort() / 32768f;
            float b = ch == 2 ? (isFloat ? input.getFloat() : input.getShort() / 32768f) : a;
            l[i] = a; r[i] = b;
        }
        input.position(input.limit());
        if (nr != null) {
            nr.push(l, r, n);
            write(nr.outLeft(), nr.outRight(), nr.outCount(), isFloat, ch);
        } else write(l, r, n, isFloat, ch);
    }

    @Override
    protected void onQueueEndOfStream() {
        if (nr == null) return;
        nr.flush();
        boolean isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT;
        write(nr.outLeft(), nr.outRight(), nr.outCount(), isFloat, inputAudioFormat.channelCount);
    }

    private void write(float[] ol, float[] or, int n, boolean isFloat, int ch) {
        if (n == 0) return;
        ByteBuffer out = replaceOutputBuffer(n * (isFloat ? 4 : 2) * ch);
        for (int i = 0; i < n; i++) {
            double a = ol[i], b = or[i];
            if (level) {
                double e = ch == 2 ? (a * a + b * b) / 2 : a * a;
                env = aE * env + (1 - aE) * e;
                double rms = Math.sqrt(env);
                if (rms > 0.003) gain = aG * gain + (1 - aG) * Math.max(0.3, Math.min(8, 0.1 / rms));
                a = limit(a * gain); b = limit(b * gain);
            }
            put(out, a, isFloat);
            if (ch == 2) put(out, b, isFloat);
        }
        out.flip();
    }

    private static double limit(double y) {
        double m = Math.abs(y);
        return m > 0.9 ? Math.signum(y) * (0.9 + 0.1 * Math.tanh((m - 0.9) / 0.1)) : y;
    }

    private static void put(ByteBuffer out, double v, boolean isFloat) {
        float f = (float) Math.max(-1, Math.min(1, v));
        if (isFloat) out.putFloat(f); else out.putShort((short) Math.round(f * 32767f));
    }
}
