package com.lecturerecorder.app;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Chapters in MP4 files, stored as a Nero "chpl" box in moov/udta (read by VLC, MPC-HC, PotPlayer,
 * ffmpeg and the PC app). Writing never moves the video data: the old index is turned into a "free"
 * box and a new index with the chapters is appended, so it is quick even for long recordings.
 */
public final class Mp4Chapters {
    private Mp4Chapters() {}

    public static final class Chapter {
        public final long ms;
        public final String title;
        public Chapter(long ms, String title) { this.ms = Math.max(0, ms); this.title = title == null ? "" : title; }
    }

    /** Sort by time and drop near-duplicates. */
    public static List<Chapter> tidy(List<Chapter> in) {
        List<Chapter> l = new ArrayList<>(in == null ? Collections.<Chapter>emptyList() : in);
        Collections.sort(l, (a, b) -> Long.compare(a.ms, b.ms));
        List<Chapter> out = new ArrayList<>();
        for (Chapter c : l) if (out.isEmpty() || c.ms - out.get(out.size() - 1).ms >= 300 || !c.title.equals(out.get(out.size() - 1).title)) out.add(c);
        return out;
    }

    // ---------------- reading ----------------
    private static long[] findTop(FileChannel in, String type) throws Exception {
        long size = in.size(), p = 0;
        ByteBuffer h = ByteBuffer.allocate(16);
        while (p + 8 <= size) {
            h.clear();
            h.limit((int) Math.min(16, size - p));
            in.read(h, p);
            h.flip();
            long sz = h.getInt() & 0xFFFFFFFFL;
            byte[] t = new byte[4];
            h.get(t);
            int hl = 8;
            if (sz == 1) { if (h.remaining() < 8) return null; sz = h.getLong(); hl = 16; }
            else if (sz == 0) sz = size - p;
            if (sz < hl) return null;
            if (new String(t, StandardCharsets.ISO_8859_1).equals(type)) return new long[]{p, sz, hl};
            p += sz;
        }
        return null;
    }

    /** Children of a box: {type, start of contents, end} for each. */
    private static List<Object[]> kids(byte[] b, int s, int e) {
        List<Object[]> out = new ArrayList<>();
        int q = s;
        while (q + 8 <= e) {
            long sz = ((b[q] & 0xFFL) << 24) | ((b[q + 1] & 0xFF) << 16) | ((b[q + 2] & 0xFF) << 8) | (b[q + 3] & 0xFF);
            String ty = new String(b, q + 4, 4, StandardCharsets.ISO_8859_1);
            int hl = 8;
            if (sz == 1) {
                if (q + 16 > e) break;
                sz = ByteBuffer.wrap(b, q + 8, 8).getLong();
                hl = 16;
            } else if (sz == 0) sz = e - q;
            if (sz < hl || q + sz > e) break;
            out.add(new Object[]{ty, q + hl, (int) (q + sz), q});
            q += (int) sz;
        }
        return out;
    }

    private static byte[] readBox(FileChannel in, long[] box) throws Exception {
        if (box[1] > 64L * 1024 * 1024) throw new Exception("index too large");
        ByteBuffer bb = ByteBuffer.allocate((int) box[1]);
        while (bb.hasRemaining()) if (in.read(bb, box[0] + bb.position()) < 0) break;
        return bb.array();
    }

    public static List<Chapter> read(FileChannel in) {
        List<Chapter> out = new ArrayList<>();
        try {
            long[] moov = findTop(in, "moov");
            if (moov == null) return out;
            byte[] b = readBox(in, moov);
            for (Object[] u : kids(b, (int) moov[2], b.length)) {
                if (!"udta".equals(u[0])) continue;
                for (Object[] c : kids(b, (Integer) u[1], (Integer) u[2])) {
                    if (!"chpl".equals(c[0])) continue;
                    int q = (Integer) c[1], end = (Integer) c[2];
                    int ver = b[q] & 0xFF;
                    q += 4;
                    if (ver != 0) q += 4;
                    int n = b[q++] & 0xFF;
                    for (int i = 0; i < n && q + 9 <= end; i++) {
                        long t = ByteBuffer.wrap(b, q, 8).getLong();
                        q += 8;
                        int l = b[q++] & 0xFF;
                        if (q + l > end) break;
                        out.add(new Chapter(t / 10_000, new String(b, q, l, StandardCharsets.UTF_8)));
                        q += l;
                    }
                }
            }
        } catch (Exception ignored) {}
        return tidy(out);
    }

    // ---------------- writing ----------------
    private static void be32(ByteArrayOutputStream o, long v) { o.write((int) (v >>> 24)); o.write((int) (v >>> 16)); o.write((int) (v >>> 8)); o.write((int) v); }

    private static byte[] box(String type, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        be32(o, 8L + body.length);
        o.write(type.getBytes(StandardCharsets.ISO_8859_1), 0, 4);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    private static byte[] chpl(List<Chapter> list) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(1); o.write(0); o.write(0); o.write(0);   // version 1, flags
        be32(o, 0);                                      // reserved
        int n = Math.min(255, list.size());
        o.write(n);
        for (int i = 0; i < n; i++) {
            Chapter c = list.get(i);
            long t = c.ms * 10_000L;   // 100 ns units
            be32(o, t >>> 32);
            be32(o, t & 0xFFFFFFFFL);
            String title = c.title.trim().isEmpty() ? "Chapter " + (i + 1) : c.title.trim();
            if (title.length() > 120) title = title.substring(0, 120);
            byte[] s = title.getBytes(StandardCharsets.UTF_8);
            int l = Math.min(255, s.length);
            while (l > 0 && l < s.length && (s[l] & 0xC0) == 0x80) l--;   // don't cut a character in half
            o.write(l);
            o.write(s, 0, l);
        }
        return box("chpl", o.toByteArray());
    }

    /**
     * Put chapters into an MP4. {@code in} and {@code out} may be the same channel (e.g. a RandomAccessFile)
     * or two channels on the same file descriptor. Does nothing for an empty list. Returns false if the file
     * isn't a finished MP4.
     */
    public static boolean write(FileChannel in, FileChannel out, List<Chapter> chapters) throws Exception {
        List<Chapter> list = tidy(chapters);
        if (list.isEmpty()) return true;
        long[] moov = findTop(in, "moov");
        if (moov == null || moov[2] != 8) return false;
        byte[] b = readBox(in, moov);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        boolean placed = false;
        for (Object[] k : kids(b, 8, b.length)) {
            int start = (Integer) k[3], end = (Integer) k[2];
            if ("udta".equals(k[0])) {
                ByteArrayOutputStream ud = new ByteArrayOutputStream();
                for (Object[] c : kids(b, (Integer) k[1], end)) {
                    if ("chpl".equals(c[0])) continue;   // replace old chapters
                    ud.write(b, (Integer) c[3], (Integer) c[2] - (Integer) c[3]);
                }
                byte[] cp = chpl(list);
                ud.write(cp, 0, cp.length);
                byte[] nb = box("udta", ud.toByteArray());
                body.write(nb, 0, nb.length);
                placed = true;
            } else {
                body.write(b, start, end - start);
            }
        }
        if (!placed) { byte[] nb = box("udta", chpl(list)); body.write(nb, 0, nb.length); }
        byte[] newMoov = box("moov", body.toByteArray());
        long fileEnd = in.size();
        // 1) append the new index, 2) only then turn the old one into padding: the file stays valid if we stop half-way
        ByteBuffer w = ByteBuffer.wrap(newMoov);
        long pos = fileEnd;
        while (w.hasRemaining()) pos += out.write(w, pos);
        out.write(ByteBuffer.wrap("free".getBytes(StandardCharsets.ISO_8859_1)), moov[0] + 4);
        out.force(false);
        return true;
    }

    /** Move chapters through a cut: kept ranges {startMs, endMs} in source time, output is their concatenation. */
    public static List<Chapter> map(List<Chapter> src, List<long[]> ranges, long outOffsetMs, List<Chapter> into) {
        long off = outOffsetMs;
        List<long[]> rs = new ArrayList<>();
        for (long[] r : ranges) { rs.add(new long[]{r[0], r[1], off}); off += r[1] - r[0]; }
        for (Chapter c : tidy(src)) {
            Long t = null;
            for (long[] r : rs) {
                if (c.ms < r[0]) { t = r[2]; break; }
                if (c.ms < r[1]) { t = r[2] + c.ms - r[0]; break; }
            }
            if (t == null) continue;
            boolean dup = false;
            for (Chapter o : into) if (Math.abs(o.ms - t) < 500) { dup = true; break; }
            if (!dup) into.add(new Chapter(t, c.title));
        }
        return into;
    }
}
