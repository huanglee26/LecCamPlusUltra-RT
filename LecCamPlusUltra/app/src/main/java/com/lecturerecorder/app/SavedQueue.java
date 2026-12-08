package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.RectF;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Unfinished Queue jobs survive closing the app (or the phone killing it): waiting and running jobs are
 * written to a small file after every change, and offered again the next time the app opens.
 * "Merge" jobs are not kept (their settings live in memory only).
 */
final class SavedQueue {
    private SavedQueue() {}
    private static final String FILE = "queue.json";

    /** Writes the waiting/running jobs (off the main thread). */
    static void save(Context ctx) {
        final Context app = ctx.getApplicationContext();
        final List<CompressService.Job> open = new ArrayList<>();
        synchronized (CompressService.jobs) {
            for (CompressService.Job j : CompressService.jobs)
                if (j.state == CompressService.QUEUED || j.state == CompressService.RUNNING) open.add(j);
        }
        new Thread(() -> {
            try {
                JSONArray a = new JSONArray();
                int skipped = 0;
                for (CompressService.Job j : open) { JSONObject o = pack(j); if (o != null) a.put(o); else skipped++; }
                JSONObject root = new JSONObject().put("jobs", a).put("skipped", skipped);
                java.io.File f = new java.io.File(app.getFilesDir(), FILE);
                if (a.length() == 0 && skipped == 0) { f.delete(); return; }
                java.io.File tmp = new java.io.File(app.getFilesDir(), FILE + ".tmp");
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) { out.write(root.toString().getBytes("UTF-8")); }
                tmp.renameTo(f);
            } catch (Exception ignored) {}
        }, "save-queue").start();
    }

    /** Jobs saved last time (empty if none); [0] of skipped is set to how many couldn't be kept. */
    static List<CompressService.Job> load(Context ctx, int[] skipped) {
        List<CompressService.Job> out = new ArrayList<>();
        try {
            java.io.File f = new java.io.File(ctx.getFilesDir(), FILE);
            if (!f.exists()) return out;
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            JSONObject root = new JSONObject(new String(b, "UTF-8"));
            JSONArray a = root.getJSONArray("jobs");
            for (int i = 0; i < a.length(); i++) { try { out.add(unpack(a.getJSONObject(i))); } catch (Exception e) { skipped[0]++; } }
            skipped[0] += root.optInt("skipped", 0);
        } catch (Exception ignored) {}
        return out;
    }

    static void clear(Context ctx) { new java.io.File(ctx.getFilesDir(), FILE).delete(); }

    private static JSONObject pack(CompressService.Job j) throws Exception {
        if (j.kind == CompressService.KIND_OVERLAY) return null;
        JSONObject o = new JSONObject();
        o.put("kind", j.kind).put("name", j.name).put("detail", j.detail).put("inBytes", j.inBytes).put("outName", j.outName)
         .put("quality", j.quality).put("fmt", j.fmt).put("kbps", j.kbps).put("shortSide", j.shortSide)
         .put("picSheet", j.picSheet).put("handout", j.handout).put("picChapters", j.picChapters).put("words", j.words == null ? "" : j.words).put("readSlides", j.readSlides).put("subject", j.subject == null ? "" : j.subject).put("aiPack", j.aiPack == null ? "" : j.aiPack).put("aiLang", j.aiLang == null ? "" : j.aiLang).put("aiAnki", j.aiAnki).put("trFrom", j.trFrom == null ? "" : j.trFrom).put("trTo", j.trTo == null ? "" : j.trTo).put("picZip", j.picZip).put("picSens", (double) j.picSens).put("picGrid", j.picGrid).put("named", true).put("midi", j.midi).put("lang", j.lang == null ? "" : j.lang).put("langName", j.langName == null ? "" : j.langName).put("burn", j.burn);
        if (j.uri != null) o.put("uri", j.uri.toString());
        JSONArray src = new JSONArray();
        for (Uri u : j.sources) if (u != null) src.put(u.toString());
        o.put("sources", src);
        if (j.deleteAfter != null) o.put("delParts", true);
        if (j.sub != null) o.put("sub", j.sub);
        if (j.toRecordings) o.put("toRec", true);
        if (j.opt != null) {
            Compressor.Options p = j.opt;
            o.put("opt", new JSONObject().put("quality", p.quality).put("targetMb", p.targetMb).put("shortSide", p.shortSide).put("fps", p.fps)
                    .put("removeAudio", p.removeAudio).put("speed", (double) p.speed).put("denoise", p.denoise).put("level", p.level));
        }
        if (j.segments != null) {
            JSONArray s = new JSONArray();
            for (Compressor.Segment g : j.segments) s.put(new JSONObject().put("uri", g.uri.toString()).put("s", g.startMs).put("e", g.endMs).put("sp", (double) g.speed));
            o.put("segments", s);
        }
        if (j.extras != null) {
            Compressor.EditExtras x = j.extras;
            JSONObject e = new JSONObject().put("title", x.title).put("subtitle", x.subtitle).put("secs", x.titleSeconds).put("over", x.titleOver);
            if (x.crop != null) e.put("crop", new JSONArray().put(x.crop.left).put(x.crop.top).put(x.crop.right).put(x.crop.bottom));
            if (x.frameW > 0) e.put("fw", x.frameW).put("fh", x.frameH);
            if (!x.blur.isEmpty()) { JSONArray bl = new JSONArray(); for (RectF b : x.blur) bl.put(new JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom)); e.put("blur", bl); }
            o.put("extras", e);
        }
        return o;
    }

    private static CompressService.Job unpack(JSONObject o) throws Exception {
        CompressService.Job j = new CompressService.Job();
        j.kind = o.getInt("kind");
        j.name = o.optString("name", "");
        j.detail = o.optString("detail", "");
        j.inBytes = o.optLong("inBytes", 0);
        j.outName = o.getString("outName");
        j.quality = o.optString("quality", "balanced");
        j.fmt = o.optString("fmt", "mp4");
        j.kbps = o.optInt("kbps", 192);
        j.shortSide = o.optInt("shortSide", 0);
        j.picSheet = o.optBoolean("picSheet");
        j.handout = o.optBoolean("handout");
        j.picChapters = o.optBoolean("picChapters");
        j.words = o.optString("words", "");
        j.readSlides = o.optBoolean("readSlides");
        j.subject = o.optString("subject", "");
        j.aiPack = o.optString("aiPack", "e2b");
        j.aiLang = o.optString("aiLang", "en");
        j.aiAnki = o.optBoolean("aiAnki", true);
        j.trFrom = o.optString("trFrom", null);
        j.trTo = o.optString("trTo", null);
        j.picZip = o.optBoolean("picZip");
        j.picSens = (float) o.optDouble("picSens", 0.05);
        j.picGrid = o.optInt("picGrid", 4);
        j.named = o.optBoolean("named", true);
        j.midi = o.optBoolean("midi");
        j.lang = o.optString("lang", "");
        j.langName = o.optString("langName", "");
        j.burn = o.optBoolean("burn", false);
        if (o.has("uri")) j.uri = Uri.parse(o.getString("uri"));
        JSONArray src = o.optJSONArray("sources");
        if (src != null) for (int i = 0; i < src.length(); i++) j.sources.add(Uri.parse(src.getString(i)));
        if (o.optBoolean("delParts")) j.deleteAfter = new ArrayList<>(j.sources);
        if (o.has("sub")) j.sub = o.optString("sub");
        j.toRecordings = o.optBoolean("toRec");
        JSONObject p = o.optJSONObject("opt");
        if (p != null) {
            Compressor.Options x = new Compressor.Options();
            x.quality = p.optString("quality", "balanced"); x.targetMb = p.optInt("targetMb", 100); x.shortSide = p.optInt("shortSide", 0);
            x.fps = p.optInt("fps", 0); x.removeAudio = p.optBoolean("removeAudio"); x.speed = (float) p.optDouble("speed", 1);
            x.denoise = p.optBoolean("denoise"); x.level = p.optBoolean("level");
            j.opt = x;
        }
        JSONArray s = o.optJSONArray("segments");
        if (s != null) {
            j.segments = new ArrayList<>();
            for (int i = 0; i < s.length(); i++) { JSONObject g = s.getJSONObject(i); j.segments.add(new Compressor.Segment(Uri.parse(g.getString("uri")), g.getLong("s"), g.getLong("e"), (float) g.optDouble("sp", 1))); }
        }
        JSONObject e = o.optJSONObject("extras");
        if (e != null) {
            Compressor.EditExtras x = new Compressor.EditExtras();
            x.title = e.optString("title", ""); x.subtitle = e.optString("subtitle", ""); x.titleSeconds = e.optInt("secs", 4); x.titleOver = e.optBoolean("over");
            JSONArray c = e.optJSONArray("crop");
            if (c != null) x.crop = new RectF((float) c.getDouble(0), (float) c.getDouble(1), (float) c.getDouble(2), (float) c.getDouble(3));
            x.frameW = e.optInt("fw", 0);
            JSONArray bl = e.optJSONArray("blur");
            if (bl != null) for (int k = 0; k < bl.length(); k++) { JSONArray b = bl.getJSONArray(k); x.blur.add(new RectF((float) b.getDouble(0), (float) b.getDouble(1), (float) b.getDouble(2), (float) b.getDouble(3))); }
            x.frameH = e.optInt("fh", 0);
            j.extras = x;
        }
        if (j.kind == CompressService.KIND_COMPRESS && j.opt == null) throw new Exception("incomplete");
        if (j.kind == CompressService.KIND_EDIT && (j.segments == null || j.segments.isEmpty())) throw new Exception("incomplete");
        if ((j.kind == CompressService.KIND_CONVERT || j.kind == CompressService.KIND_PICS || j.kind == CompressService.KIND_STT || j.kind == CompressService.KIND_TRANSLATE || j.kind == CompressService.KIND_STUDY || j.kind == CompressService.KIND_COMPRESS) && j.uri == null) throw new Exception("incomplete");
        return j;
    }
}
