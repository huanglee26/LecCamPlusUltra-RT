package com.lecturerecorder.app;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * "Videoke" vocal reduction for Media3: removes the lead voice (the sound that is identical in left
 * and right) band by band, keeping bass and stereo. Mono sound passes through unchanged.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects and processors marked "unstable" are used on purpose
public final class VocalCutProcessor extends BaseAudioProcessor {
    private final boolean strong;
    private VocalRemover vr;
    private float[] l = new float[0], r = new float[0];

    public VocalCutProcessor(boolean strong) { this.strong = strong; }

    @Override
    protected AudioFormat onConfigure(AudioFormat in) throws AudioProcessor.UnhandledAudioFormatException {
        if (in.encoding != C.ENCODING_PCM_16BIT && in.encoding != C.ENCODING_PCM_FLOAT) {
            throw new AudioProcessor.UnhandledAudioFormatException(in);
        }
        if (in.channelCount != 2) return AudioFormat.NOT_SET;   // inactive: passes through
        return in;
    }

    @Override
    protected void onFlush() { vr = new VocalRemover(inputAudioFormat.sampleRate, strong); }

    @Override
    protected void onReset() { vr = null; }

    @Override
    public void queueInput(ByteBuffer input) {
        input.order(ByteOrder.nativeOrder());
        boolean isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT;
        int frameBytes = isFloat ? 8 : 4, n = input.remaining() / frameBytes;
        if (n == 0) { input.position(input.limit()); return; }
        if (vr == null) vr = new VocalRemover(inputAudioFormat.sampleRate, strong);
        if (l.length < n) { l = new float[n]; r = new float[n]; }
        for (int i = 0; i < n; i++) {
            if (isFloat) { l[i] = input.getFloat(); r[i] = input.getFloat(); }
            else { l[i] = input.getShort() / 32768f; r[i] = input.getShort() / 32768f; }
        }
        input.position(input.limit());
        vr.push(l, r, n);
        write(isFloat);
    }

    @Override
    protected void onQueueEndOfStream() {
        if (vr == null) return;
        vr.flush();
        write(inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT);
    }

    private void write(boolean isFloat) {
        int n = vr.outCount();
        if (n == 0) return;
        float[] ol = vr.outLeft(), or = vr.outRight();
        ByteBuffer out = replaceOutputBuffer(n * (isFloat ? 8 : 4));
        for (int i = 0; i < n; i++) {
            float a = Math.max(-1f, Math.min(1f, ol[i])), b = Math.max(-1f, Math.min(1f, or[i]));
            if (isFloat) { out.putFloat(a); out.putFloat(b); }
            else { out.putShort((short) Math.round(a * 32767f)); out.putShort((short) Math.round(b * 32767f)); }
        }
        out.flip();
    }
}
