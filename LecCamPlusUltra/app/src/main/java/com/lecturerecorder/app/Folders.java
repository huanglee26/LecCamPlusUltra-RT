package com.lecturerecorder.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.util.Locale;

/**
 * One main folder for everything the app saves, with a sub-folder per kind of file:
 * Documents › LecCamPlusUltra › Recordings, Videos, Audio, Pictures, PDFs, Transcripts.
 * (Android only lets apps put every kind of file together under Documents or Download.)
 */
final class Folders {
    static final String ROOT = "LecCamPlusUltra";
    static final String RECORDINGS = "Recordings", VIDEOS = "Videos", AUDIO = "Audio", PICTURES = "Pictures", PDFS = "PDFs", TRANSCRIPTS = "Transcripts";
    static final String[] SUBS = {RECORDINGS, VIDEOS, AUDIO, PICTURES, PDFS, TRANSCRIPTS};
    static final String MAIN = "Documents › " + ROOT;

    private Folders() {}

    /** Sort into sub-folders (setting in the Queue tab, on unless turned off). */
    static boolean sorted(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("sortFolders", true);
    }

    // ---------------- subjects (v1.9): new files go in a folder for the subject chosen now, inside each type folder ----------------
    /** A subject's folder name: no characters folders can't have, at most 40 long; "" for none. */
    static String cleanSubject(String s) {
        String t = (s == null ? "" : s).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim().replaceAll("\\.+$", "");
        return t.length() > 40 ? t.substring(0, 40).trim() : t;
    }

    /** The subjects in the list, in order. */
    static java.util.List<String> subjects(Context ctx) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String s : prefs(ctx).getString("subjects", "").split("\n")) { String t = cleanSubject(s); if (!t.isEmpty() && !out.contains(t)) out.add(t); }
        return out;
    }

    /** The subject chosen now ("" for none). */
    static String subject(Context ctx) {
        String s = prefs(ctx).getString("subjectNow", "");
        return subjects(ctx).contains(s) ? s : "";
    }

    /** Chooses the subject for new files (adding it to the list if it's new); "" for none. */
    static void setSubject(Context ctx, String name) {
        String s = cleanSubject(name);
        java.util.List<String> l = subjects(ctx);
        if (!s.isEmpty() && !l.contains(s)) { l.add(s); java.util.Collections.sort(l, String.CASE_INSENSITIVE_ORDER); }
        prefs(ctx).edit().putString("subjects", android.text.TextUtils.join("\n", l)).putString("subjectNow", s).apply();
    }

    /** Takes a subject off the list (its folders and files stay). */
    static void removeSubject(Context ctx, String name) {
        java.util.List<String> l = subjects(ctx);
        l.remove(name);
        android.content.SharedPreferences.Editor e = prefs(ctx).edit().putString("subjects", android.text.TextUtils.join("\n", l));
        if (name.equals(prefs(ctx).getString("subjectNow", ""))) e.putString("subjectNow", "");
        e.apply();
    }

    /** The subject folder in a MediaStore RELATIVE_PATH, e.g. "Documents/LecCamPlusUltra/Videos/Pharmacology/" → "Pharmacology" ("" if none). */
    static String subjectOfPath(String rel) {
        if (rel == null) return "";
        int i = rel.indexOf(ROOT + "/");
        if (i < 0) return "";
        String[] parts = rel.substring(i + ROOT.length() + 1).split("/");
        int k = 0;
        if (parts.length > 0) for (String x : SUBS) if (x.equalsIgnoreCase(parts[0])) { k = 1; break; }
        return parts.length > k ? parts[k].trim() : "";
    }

    /** A folder inside another (in a chosen folder), made if missing. */
    static Uri childDir(Context ctx, Uri tree, Uri parent, String name) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        String pid = DocumentsContract.getDocumentId(parent);
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, pid);
        try (Cursor c = cr.query(kids, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c != null) while (c.moveToNext())
                if (name.equalsIgnoreCase(c.getString(1)) && DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2)))
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
        }
        Uri made = DocumentsContract.createDocument(cr, parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
        if (made == null) throw new Exception("couldn't make the " + name + " folder");
        return made;
    }

    /** Which sub-folder a finished file belongs in, from its name. */
    static String subFor(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".pdf")) return PDFS;
        if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".zip")) return PICTURES;
        if (n.endsWith(".txt") || n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".vtt")) return TRANSCRIPTS;
        if (n.endsWith(".m4a") || n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".ogg") || n.endsWith(".opus") || n.endsWith(".aac")) return AUDIO;
        return VIDEOS;
    }

    /** "Documents › LecCamPlusUltra › Videos" (or just the main folder when sorting is off). */
    static String place(Context ctx, String sub) {
        String s = subject(ctx);
        return (sorted(ctx) ? MAIN + " › " + sub : MAIN) + (s.isEmpty() ? "" : " › " + s);
    }

    /**
     * A new, empty file in the main folder (its sub-folder). If this phone refuses that place,
     * it goes where earlier versions saved: Movies, Music, Pictures or Documents › LecCamPlusUltra.
     */
    static Uri insert(Context ctx, String name, String mime, String sub, boolean pending) {
        ContentResolver cr = ctx.getContentResolver();
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            String subj = subject(ctx);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/" + ROOT + (sorted(ctx) ? "/" + sub : "") + (subj.isEmpty() ? "" : "/" + subj) + "/");
            if (pending) v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri u = cr.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (u != null) return u;
        } catch (Exception ignored) {}
        boolean audio = mime.startsWith("audio/"), image = mime.startsWith("image/"), doc = mime.startsWith("application/") || mime.startsWith("text/");
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, (audio ? Environment.DIRECTORY_MUSIC : image ? Environment.DIRECTORY_PICTURES
                : doc ? Environment.DIRECTORY_DOCUMENTS : Environment.DIRECTORY_MOVIES) + "/" + ROOT + (subject(ctx).isEmpty() ? "" : "/" + subject(ctx)));
        if (pending) v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        return cr.insert(audio ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : image ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : doc ? MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
    }

    /** The sub-folder inside a chosen folder (SD card, USB drive…), made if missing. The chosen folder itself when sorting is off. */
    static Uri dirIn(Context ctx, Uri tree, String sub) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
        String subj = subject(ctx);
        if (!sorted(ctx)) return subj.isEmpty() ? root : childDir(ctx, tree, root, subj);
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId);
        try (Cursor c = cr.query(kids, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c != null) while (c.moveToNext())
                if (sub.equalsIgnoreCase(c.getString(1)) && DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                    Uri d = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
                    return subj.isEmpty() ? d : childDir(ctx, tree, d, subj);
                }
        }
        Uri made = DocumentsContract.createDocument(cr, root, DocumentsContract.Document.MIME_TYPE_DIR, sub);
        if (made == null) throw new Exception("couldn't make the " + sub + " folder");
        return subj.isEmpty() ? made : childDir(ctx, tree, made, subj);
    }

    /** The sub-folder name from a MediaStore RELATIVE_PATH such as "Documents/LecCamPlusUltra/Videos/" (old places map by file kind). */
    static String subOfPath(String rel, String name) {
        if (rel != null) {
            int i = rel.indexOf(ROOT + "/");
            if (i >= 0) {
                String rest = rel.substring(i + ROOT.length() + 1);
                int s = rest.indexOf('/');
                String first = s >= 0 ? rest.substring(0, s) : rest;
                for (String x : SUBS) if (x.equalsIgnoreCase(first)) return x;
            }
        }
        return subFor(name);
    }

    // ---------------- files being written to a chosen folder (SD card, USB drive…) ----------------
    // They are written under a "(saving…)" name and get their real name only when complete, so a removed card never
    // leaves a broken file that looks finished. Unfinished ones are listed here and removed when the folder is back.
    private static final String PENDING = "pendingDocs";

    /** "Week 3 class (saving…).mp4" for "Week 3 class.mp4". */
    static String savingName(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) + " (saving…)" + name.substring(dot) : name + " (saving…)";
    }

    /** Creates the file under its "(saving…)" name and remembers it until {@link #finished}. */
    static synchronized Uri createSaving(Context ctx, Uri dir, String mime, String name) throws Exception {
        Uri u = DocumentsContract.createDocument(ctx.getContentResolver(), dir, mime, savingName(name));
        if (u == null) return null;
        if ((flags(ctx, u) & DocumentsContract.Document.FLAG_SUPPORTS_RENAME) == 0) {
            // this storage can't rename files (e.g. some cloud folders or drives): write under the real name instead
            try { DocumentsContract.deleteDocument(ctx.getContentResolver(), u); } catch (Exception ignored) {}
            return DocumentsContract.createDocument(ctx.getContentResolver(), dir, mime, name);
        }
        java.util.Set<String> set = new java.util.HashSet<>(prefs(ctx).getStringSet(PENDING, new java.util.HashSet<>()));
        set.add(u.toString());
        prefs(ctx).edit().putStringSet(PENDING, set).apply();
        return u;
    }

    /** The file is complete: give it its real name (or a free variant of it) and stop tracking it. Returns its link. */
    static synchronized Uri finished(Context ctx, Uri u, String name) {
        if (!prefs(ctx).getStringSet(PENDING, new java.util.HashSet<>()).contains(u.toString())) return u;   // already has its real name
        Uri out = u;
        try {
            Uri r = DocumentsContract.renameDocument(ctx.getContentResolver(), u, name);   // adds " (1)" if the name is taken
            if (r != null) out = r;
        } catch (Exception e) {
            int dot = name.lastIndexOf('.');
            try {
                Uri r = DocumentsContract.renameDocument(ctx.getContentResolver(), u,
                        dot > 0 ? name.substring(0, dot) + " (2)" + name.substring(dot) : name + " (2)");
                if (r != null) out = r;
            } catch (Exception ignored) {}   // still complete; it just keeps the longer name
        }
        forget(ctx, u);
        return out;
    }

    /** Writing failed: remove the unfinished file now if possible, otherwise later ({@link #cleanUp}). */
    static synchronized void abandon(Context ctx, Uri u) {
        try { if (DocumentsContract.deleteDocument(ctx.getContentResolver(), u)) forget(ctx, u); } catch (Exception ignored) {}
    }

    private static void forget(Context ctx, Uri u) {
        java.util.Set<String> set = new java.util.HashSet<>(prefs(ctx).getStringSet(PENDING, new java.util.HashSet<>()));
        if (set.remove(u.toString())) prefs(ctx).edit().putStringSet(PENDING, set).apply();
    }

    /** At start: removes unfinished files left behind when a card or drive was removed, once it is back. Call off the main thread. */
    static synchronized void cleanUp(Context ctx) {
        java.util.Set<String> set = new java.util.HashSet<>(prefs(ctx).getStringSet(PENDING, new java.util.HashSet<>()));
        if (set.isEmpty()) return;
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (String s : set) {
            Uri u = Uri.parse(s);
            try {
                if (exists(ctx, u)) { if (!DocumentsContract.deleteDocument(ctx.getContentResolver(), u)) keep.add(s); }
                else if (!exists(ctx, DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u))))
                    keep.add(s);   // the card or drive isn't there: try next time
                // otherwise the folder is there and the file is already gone (e.g. deleted by hand)
            } catch (Exception e) {
                keep.add(s);
            }
        }
        prefs(ctx).edit().putStringSet(PENDING, keep).apply();
    }

    private static int flags(Context ctx, Uri doc) {
        try (Cursor c = ctx.getContentResolver().query(doc, new String[]{DocumentsContract.Document.COLUMN_FLAGS}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

        private static boolean exists(Context ctx, Uri doc) {
        try (Cursor c = ctx.getContentResolver().query(doc, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            return c != null && c.moveToFirst();
        } catch (Exception e) {
            return false;
        }
    }

    private static android.content.SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE); }
}
