package com.lecturerecorder.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * Decodes the sound of any audio or video file on the phone and saves it as WAV or MP3.
 * Runs on a background thread. MP3 uses the LAME encoder (jump3r, LGPL), packed into the app.
 */
final class AudioConverter {
    private AudioConverter() {}

    interface Sink {
        void write(short[] l, short[] r, int n) throws Exception;
        void finish() throws Exception;
    }

    static void run(Context ctx, Uri uri, String fmt, int kbps, File out, IntConsumer progress, BooleanSupplier cancelled) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        Sink sink = null;
        try {
            ex.setDataSource(ctx, uri, null);
            int track = -1;
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat tf = ex.getTrackFormat(i);
                String m = tf.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { track = i; f = tf; break; }
            }
            if (track < 0) throw new Exception("This file has no sound to convert.");
            ex.selectTrack(track);
            long durUs = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0;
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int enc = AudioFormat.ENCODING_PCM_16BIT;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inEos = false, outEos = false;
            short[] L = new short[0], R = new short[0];
            int lastPct = -1;
            while (!outEos) {
                if (cancelled.getAsBoolean()) throw new Exception("cancelled");
                if (!inEos) {
                    int ii = dec.dequeueInputBuffer(10_000);
                    if (ii >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(ii);
                        int n = ib == null ? -1 : ex.readSampleData(ib, 0);
                        if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true; }
                        else { dec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 10_000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                } else if (oi >= 0) {
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset).limit(info.offset + info.size);
                        ob.order(ByteOrder.LITTLE_ENDIAN);
                        int bytesPer = enc == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2;
                        int frames = info.size / (bytesPer * Math.max(1, ch));
                        if (L.length < frames) { L = new short[frames]; R = new short[frames]; }
                        for (int k = 0; k < frames; k++) {
                            for (int c = 0; c < ch; c++) {
                                short v;
                                if (bytesPer == 4) { float x = ob.getFloat(); v = (short) Math.max(-32768, Math.min(32767, Math.round(x * 32767f))); }
                                else v = ob.getShort();
                                if (c == 0) L[k] = v;
                                else if (c == 1) R[k] = v;
                            }
                            if (ch == 1) R[k] = L[k];
                        }
                        if (sink == null) {
                            int outCh = Math.min(2, Math.max(1, ch));
                            sink = "mp3".equals(fmt) ? new Mp3Sink(out, rate, outCh, kbps) : new WavSink(out, rate, outCh);
                        }
                        sink.write(L, R, frames);
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true;
                    if (durUs > 0) {
                        int pct = (int) Math.max(0, Math.min(99, info.presentationTimeUs * 100 / durUs));
                        if (pct != lastPct) { lastPct = pct; progress.accept(pct); }
                    }
                }
            }
            if (sink == null) throw new Exception("No sound could be decoded from this file.");
            sink.finish();
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) {}
            ex.release();
        }
    }

    // ---------------- WAV ----------------
    static final class WavSink implements Sink {
        private final RandomAccessFile f;
        private final int ch;
        private long bytes = 0;
        private byte[] buf = new byte[0];

        WavSink(File out, int rate, int ch) throws Exception {
            this.ch = ch;
            f = new RandomAccessFile(out, "rw");
            f.setLength(0);
            ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            h.put(new byte[]{'R', 'I', 'F', 'F'}).putInt(0).put(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '})
                    .putInt(16).putShort((short) 1).putShort((short) ch).putInt(rate).putInt(rate * ch * 2)
                    .putShort((short) (ch * 2)).putShort((short) 16).put(new byte[]{'d', 'a', 't', 'a'}).putInt(0);
            f.write(h.array());
        }

        @Override public void write(short[] l, short[] r, int n) throws Exception {
            int need = n * ch * 2;
            if (buf.length < need) buf = new byte[need];
            int p = 0;
            for (int i = 0; i < n; i++) {
                buf[p++] = (byte) l[i]; buf[p++] = (byte) (l[i] >> 8);
                if (ch == 2) { buf[p++] = (byte) r[i]; buf[p++] = (byte) (r[i] >> 8); }
            }
            f.write(buf, 0, need);
            bytes += need;
        }

        @Override public void finish() throws Exception {
            ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            f.seek(4); f.write(b.putInt(0, (int) Math.min(0xFFFFFFFFL, 36 + bytes)).array());
            f.seek(40); f.write(b.putInt(0, (int) Math.min(0xFFFFFFFFL, bytes)).array());
            f.close();
        }
    }

    // ---------------- MP3 (LAME via jump3r, wired up the same way as its own LameEncoder) ----------------
    static final class Mp3Sink implements Sink {
        private static final String MP3 = "de.sciss.jump3r.mp3.", MPG = "de.sciss.jump3r.mpg.";
        private final OutputStream out;
        private final Object lame, gfp;
        private final Method encode, flush;
        private final boolean shortInput;
        private byte[] mp3 = new byte[16384];
        private int[] li = new int[0], ri = new int[0];

        Mp3Sink(File file, int rate, int ch, int kbps) throws Exception {
            try {
                Object ga = make(MP3 + "GainAnalysis"), bs = make(MP3 + "BitStream"), p = make(MP3 + "Presets"),
                        qupvt = make(MP3 + "QuantizePVT"), qu = make(MP3 + "Quantize"), vbr = make(MP3 + "VBRTag"),
                        ver = make(MP3 + "Version"), id3 = make(MP3 + "ID3Tag"), rv = make(MP3 + "Reservoir"),
                        tak = make(MP3 + "Takehiro"), mpg = make(MPG + "MPGLib"), intf = make(MPG + "Interface"),
                        common = make(MPG + "Common");
                lame = make(MP3 + "Lame");
                call(lame, "setModules", ga, bs, p, qupvt, qu, vbr, ver, id3, mpg);
                call(bs, "setModules", ga, mpg, ver, vbr);
                call(id3, "setModules", bs, ver);
                call(p, "setModules", lame);
                call(qu, "setModules", bs, rv, qupvt, tak);
                Object psy = field(field(lame, "enc"), "psy");
                call(qupvt, "setModules", tak, rv, psy);
                call(rv, "setModules", bs);
                call(tak, "setModules", qupvt);
                call(vbr, "setModules", lame, bs, ver);
                call(mpg, "setModules", intf, common);
                call(intf, "setModules", vbr, common);

                gfp = call(lame, "lame_init");
                setField(gfp, "num_channels", ch);
                setField(gfp, "in_samplerate", rate);
                setField(gfp, "brate", kbps);
                setField(gfp, "quality", 3);
                Class<?> modeCls = Class.forName(MP3 + "MPEGMode");
                setField(gfp, "mode", enumValue(modeCls, ch == 1 ? "MONO" : "JOINT_STEREO"));
                try { call(id3, "id3tag_init", gfp); } catch (Exception ignored) {}
                try { setField(gfp, "write_id3tag_automatic", false); } catch (Exception ignored) {}
                Object r = call(lame, "lame_init_params", gfp);
                if (r instanceof Integer && (Integer) r < 0) throw new Exception("settings refused (" + r + ")");

                Method m = find(lame.getClass(), "lame_encode_buffer", 7, short[].class);
                shortInput = m != null;
                if (m == null) m = find(lame.getClass(), "lame_encode_buffer_int", 7, int[].class);
                if (m == null) throw new Exception("encoder method missing");
                encode = m;
                flush = find(lame.getClass(), "lame_encode_flush", 4, null);
                if (flush == null) throw new Exception("flush method missing");
            } catch (ClassNotFoundException e) {
                throw new Exception("MP3 saving isn't included in this build. Please choose M4A, which plays everywhere MP3 does.");
            } catch (Exception e) {
                throw new Exception("The MP3 encoder couldn't start (" + (e.getMessage() == null ? e.toString() : e.getMessage()) + "). Choose M4A instead.");
            }
            out = new BufferedOutputStream(new FileOutputStream(file), 1 << 16);
        }

        @Override public void write(short[] l, short[] r, int n) throws Exception {
            for (int off = 0; off < n; off += 4096) {
                int c = Math.min(4096, n - off);
                int need = (int) (1.25 * c) + 7200;
                if (mp3.length < need) mp3 = new byte[need];
                Object res;
                if (shortInput) {
                    short[] a = off == 0 && c == l.length ? l : java.util.Arrays.copyOfRange(l, off, off + c);
                    short[] b = off == 0 && c == r.length ? r : java.util.Arrays.copyOfRange(r, off, off + c);
                    res = encode.invoke(lame, gfp, a, b, c, mp3, 0, mp3.length);
                } else {
                    if (li.length < c) { li = new int[c]; ri = new int[c]; }
                    for (int i = 0; i < c; i++) { li[i] = l[off + i] << 16; ri[i] = r[off + i] << 16; }
                    res = encode.invoke(lame, gfp, li, ri, c, mp3, 0, mp3.length);
                }
                int got = (Integer) res;
                if (got < 0) throw new Exception("MP3 encoding failed (" + got + ")");
                out.write(mp3, 0, got);
            }
        }

        @Override public void finish() throws Exception {
            int got = (Integer) flush.invoke(lame, gfp, mp3, 0, mp3.length);
            if (got > 0) out.write(mp3, 0, got);
            out.close();
        }

        // ---- reflection helpers ----
        private static Object make(String cls) throws Exception {
            java.lang.reflect.Constructor<?> k = Class.forName(cls).getDeclaredConstructor();
            k.setAccessible(true);
            return k.newInstance();
        }

        private static Method find(Class<?> c, String name, int params, Class<?> second) {
            for (Class<?> k = c; k != null; k = k.getSuperclass()) {
                for (Method m : k.getDeclaredMethods()) {
                    if (!m.getName().equals(name) || m.getParameterTypes().length != params) continue;
                    if (second != null && m.getParameterTypes()[1] != second) continue;
                    m.setAccessible(true);
                    return m;
                }
            }
            return null;
        }

        private static Object call(Object target, String name, Object... args) throws Exception {
            for (Class<?> k = target.getClass(); k != null; k = k.getSuperclass()) {
                for (Method m : k.getDeclaredMethods()) {
                    if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    boolean ok = true;
                    for (int i = 0; i < pt.length && ok; i++) ok = args[i] == null || box(pt[i]).isInstance(args[i]);
                    if (!ok) continue;
                    m.setAccessible(true);
                    return m.invoke(target, args);
                }
            }
            throw new Exception(name + " not found");
        }

        private static Class<?> box(Class<?> c) {
            if (!c.isPrimitive()) return c;
            if (c == int.class) return Integer.class;
            if (c == boolean.class) return Boolean.class;
            if (c == long.class) return Long.class;
            if (c == float.class) return Float.class;
            if (c == double.class) return Double.class;
            if (c == short.class) return Short.class;
            if (c == byte.class) return Byte.class;
            return Character.class;
        }

        private static Field fieldOf(Class<?> c, String name) throws Exception {
            for (Class<?> k = c; k != null; k = k.getSuperclass()) {
                try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f; } catch (NoSuchFieldException ignored) {}
            }
            throw new Exception("field " + name + " not found");
        }

        private static Object field(Object o, String name) throws Exception { return fieldOf(o.getClass(), name).get(o); }

        private static void setField(Object o, String name, Object v) throws Exception { fieldOf(o.getClass(), name).set(o, v); }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static Object enumValue(Class<?> c, String name) { return Enum.valueOf((Class) c, name); }
    }
}
