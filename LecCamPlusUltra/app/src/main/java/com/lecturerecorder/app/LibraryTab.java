package com.lecturerecorder.app;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * "Library" tab: everything LecCamPlusUltra saved (Movies, Music, Pictures, Documents › LecCamPlusUltra)
 * plus the folder chosen in the Queue tab. Open, share, send to another tab, rename or delete.
 */
public class LibraryTab {
    static final class Item {
        Uri uri, tree; String name, mime, folder, path, volume, subject = ""; long size, time; boolean doc;   // subject: its subject folder (v1.9), "" for none   // volume: MediaStore storage, e.g. "external_primary" or an SD card   // tree: the chosen folder a doc came from   // path: e.g. "Documents/LecCamPlusUltra/Videos/"   // doc: in the chosen folder (Android folder link); folder: Recordings, Videos…
        String kind() { return mime.startsWith("video/") ? "video" : mime.startsWith("audio/") ? "audio" : mime.startsWith("image/") ? "image" : "file"; }
    }

    private final MainActivity act;
    private final LinearLayout list;
    private final EditText find;
    private final TextView msg, where;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final java.util.Map<String, Integer> wordCount = new java.util.concurrent.ConcurrentHashMap<>();   // transcript → words in it
    private final java.util.concurrent.ExecutorService counter = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** "12 KB" under a megabyte, else "3.4 MB" / "1.25 GB". */
    static String sizeText(long b) { return b < 1_000_000 ? Math.max(1, Math.round(b / 1000.0)) + " KB" : Compressor.mb(b); }

    private static String wordsText(int n) { return java.text.NumberFormat.getIntegerInstance().format(n) + (n == 1 ? " word" : " words"); }
    private final List<Item> items = new ArrayList<>();
    private boolean loading;
    private String folder = null;   // null = all folders
    private int sortPos;
    private final android.content.SharedPreferences prefs;
    private static final String[] SORTS = {"Newest first", "Oldest first", "Name, A to Z", "Largest first"};

    public LibraryTab(MainActivity a) {
        act = a;
        list = a.findViewById(R.id.libList);
        find = a.findViewById(R.id.etLibFind);
        msg = a.findViewById(R.id.libMsg);
        where = a.findViewById(R.id.libWhere);
        prefs = a.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE);
        sortPos = Math.max(0, Math.min(SORTS.length - 1, prefs.getInt("libSort", 0)));
        a.findViewById(R.id.btnLibRefresh).setOnClickListener(v -> refresh());
        a.findViewById(R.id.btnLibInfo).setOnClickListener(v -> new AlertDialog.Builder(act).setTitle("Library")
                .setMessage("The videos, sound files, slides, pictures and transcripts you made, with your recordings. Tap a file to open it; "
                        + "⋮ has the rest: share, send to a tool, rename, delete.\n\n" + where.getText())
                .setPositiveButton("OK", null).show());
        a.findViewById(R.id.btnLibSay).setOnClickListener(v -> searchSaid());
        find.setOnEditorActionListener((v, id, ev) -> { if (sayMode) searchSaid(); return true; });
        a.findViewById(R.id.libModeName).setOnClickListener(v -> setMode(false));
        a.findViewById(R.id.libModeSaid).setOnClickListener(v -> setMode(true));
        a.findViewById(R.id.libFolderBtn).setOnClickListener(this::showFolders);
        a.findViewById(R.id.libSubjectBtn).setOnClickListener(this::pickSubject);
        ((TextView) a.findViewById(R.id.libSortBtn)).setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(a.getColor(R.color.mute)));
        a.findViewById(R.id.libSortBtn).setOnClickListener(v -> {
            List<Popup.Row> rows = new ArrayList<>();
            for (int i = 0; i < SORTS.length; i++) {
                final int k = i;
                rows.add(new Popup.Row(R.drawable.ic_sort, SORTS[i], () -> { sortPos = k; prefs.edit().putInt("libSort", k).apply(); render(); }).on(i == sortPos));
            }
            Popup.show(v, rows, false, null);
        });
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { if (!sayMode) render(); }
        });
        setMode(false);   // last: render() needs the views above
    }

    private boolean again;   // a refresh asked for while one was running (e.g. right after a permission was given)

    public void refresh() {
        if (loading) { again = true; return; }
        loading = true;
        Uri tree = Compressor.chosenFolder(act);
        where.setText("Everything in " + Folders.MAIN + (tree != null ? " and in the folder chosen in Settings" : "")
                + (Compressor.recordingsFolder(act) != null ? ", plus your recordings folder" : "")
                + (canSeePhoneVideos(act) ? ", plus the phone's own screen recordings" : "")
                + ". Tap a folder to show only those files.");
        new Thread(() -> {
            List<Item> found = new ArrayList<>();
            try { queryMediaStore(found); } catch (Exception ignored) {}
            if (tree != null) try { queryFolder(tree, found); } catch (Exception ignored) {}
            Uri rec = Compressor.recordingsFolder(act);   // the recordings location, when it is a different folder
            if (rec != null && !rec.equals(tree)) try {
                List<Item> r = new ArrayList<>();
                queryFolder(rec, DocumentsContract.getTreeDocumentId(rec), Folders.RECORDINGS, r);
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (Item it : found) seen.add(it.uri.toString());
                for (Item it : r) if (seen.add(it.uri.toString())) { it.tree = rec; found.add(it); }
            } catch (Exception ignored) {}
            if (canSeePhoneVideos(act)) try { queryPhoneRecordings(found); } catch (Exception ignored) {}
            ui.post(() -> {
                items.clear(); items.addAll(found); loading = false; render();
                if (again) { again = false; refresh(); }
            });
        }, "library").start();
    }

    private static boolean wanted(String mime, String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return mime != null && (mime.startsWith("video/") || mime.startsWith("audio/") || mime.startsWith("image/")
                || mime.equals("application/pdf") || mime.equals("application/zip") || mime.startsWith("text/")
                || n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".ssa") || n.endsWith(".vtt"));
    }

    private void queryMediaStore(List<Item> out) {
        ContentResolver cr = act.getContentResolver();
        String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH};
        try (Cursor c = cr.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), proj,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[]{"%" + Folders.ROOT + "%"}, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String mime = c.getString(4);
                if (c.getString(1) == null || !wanted(mime, c.getString(1))) continue;
                Item it = new Item();
                long id = c.getLong(0);
                it.name = c.getString(1);
                it.size = c.getLong(2);
                it.time = c.getLong(3) * 1000;
                it.mime = mime;
                it.path = c.getString(5);
                it.folder = Folders.subOfPath(it.path, it.name);
                it.subject = Folders.subjectOfPath(it.path);
                Uri coll = mime.startsWith("video/") ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : mime.startsWith("audio/") ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : mime.startsWith("image/") ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                it.uri = ContentUris.withAppendedId(coll, id);
                out.add(it);
            }
        }
    }

    // ---------------- the phone's own screen recordings ----------------
    static final String PHONE = "Phone recordings";

    /** The permissions that let the Library see videos other apps saved (the phone's screen recorder). */
    static String[] videoPermissions() {
        if (android.os.Build.VERSION.SDK_INT >= 34)
            return new String[]{android.Manifest.permission.READ_MEDIA_VIDEO, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        if (android.os.Build.VERSION.SDK_INT >= 33) return new String[]{android.Manifest.permission.READ_MEDIA_VIDEO};
        return new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    /** True once the Library may list the phone's screen recordings (all videos, or the ones picked on Android 14+). */
    static boolean canSeePhoneVideos(android.content.Context ctx) {
        for (String p : videoPermissions())
            if (ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true;
        return false;
    }

    /** Android 14+: only the videos picked in Android's question may be seen, not all of them. */
    static boolean onlyPicked(android.content.Context ctx) {
        return android.os.Build.VERSION.SDK_INT >= 34
                && ctx.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Videos made by the phone's built-in screen recorder: Samsung "DCIM/Screen recordings", Xiaomi "DCIM/ScreenRecorder",
     * Pixel "Movies/Screen_recording_…" and similar, on the phone and on an SD card.
     */
    private void queryPhoneRecordings(List<Item> out) {
        ContentResolver cr = act.getContentResolver();
        String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.VOLUME_NAME};
        String path = MediaStore.MediaColumns.RELATIVE_PATH, name = MediaStore.MediaColumns.DISPLAY_NAME;
        String sel = "(" + path + " LIKE ? OR " + name + " LIKE ? OR " + name + " LIKE ?) AND " + path + " NOT LIKE ?";
        String[] args = {"%screen%record%", "screen%record%", "screen-%", "%" + Folders.ROOT + "%"};
        Uri coll = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);   // every storage, SD card included
        try (Cursor c = cr.query(coll, proj, sel, args, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String mime = c.getString(4);
                if (mime == null || !mime.startsWith("video/") || c.getString(1) == null) continue;
                Item it = new Item();
                it.uri = ContentUris.withAppendedId(coll, c.getLong(0));
                it.name = c.getString(1);
                it.size = c.getLong(2);
                it.time = c.getLong(3) * 1000;
                it.mime = mime;
                it.path = c.getString(5);
                it.volume = c.getString(6);
                it.folder = PHONE;
                out.add(it);
            }
        }
    }

    private void queryFolder(Uri tree, List<Item> out) { queryFolder(tree, DocumentsContract.getTreeDocumentId(tree), null, out); }

    private void queryFolder(Uri tree, String dirId, String sub, List<Item> out) { queryFolder(tree, dirId, sub, null, out); }

    /** Files in the chosen folder and in its sub-folders (Recordings, Videos…). */
    private void queryFolder(Uri tree, String dirId, String sub, String subject, List<Item> out) {
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId);
        String[] proj = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (Cursor c = act.getContentResolver().query(kids, proj, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String mime = c.getString(4);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {   // type folders, then subject folders inside them (or in the main folder when not sorting)
                    String dn = c.getString(1), x = null;
                    if (sub == null && subject == null) for (String s : Folders.SUBS) if (s.equalsIgnoreCase(dn)) { x = s; break; }
                    if (x != null) queryFolder(tree, c.getString(0), x, null, out);
                    else if (subject == null && dn != null) queryFolder(tree, c.getString(0), sub, dn, out);
                    continue;
                }
                if (c.getString(1) == null || !wanted(mime, c.getString(1))) continue;
                Item it = new Item();
                it.uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
                it.name = c.getString(1);
                it.size = c.getLong(2);
                it.time = c.getLong(3);
                it.mime = mime;
                it.doc = true;
                it.folder = sub != null ? sub : Folders.subFor(it.name);
                it.subject = subject == null ? "" : subject;
                out.add(it);
            }
        }
    }

    private static final String[][] FOLDER_INFO = {
            {Folders.RECORDINGS, "Lectures recorded with this app"},
            {Folders.VIDEOS, "Compressed, cut and stitched videos"},
            {Folders.AUDIO, "Sound files, and sound taken from videos"},
            {Folders.PICTURES, "Slides and contact sheets"},
            {Folders.PDFS, "Slides and lecture handouts as PDF"},
            {Folders.TRANSCRIPTS, "Transcripts and subtitles"}};

    private static int folderIcon(String f) {
        if (f == null) return R.drawable.ic_folder;
        if (f.equals(Folders.RECORDINGS) || f.equals(Folders.VIDEOS)) return R.drawable.ic_video;
        if (f.equals(Folders.AUDIO)) return R.drawable.ic_file_audio;
        if (f.equals(Folders.PICTURES)) return R.drawable.ic_image;
        if (f.equals(Folders.PDFS)) return R.drawable.ic_pdf;
        if (f.equals(Folders.TRANSCRIPTS)) return R.drawable.ic_file_text;
        if (f.equals(PHONE)) return R.drawable.ic_phone_rec;
        return R.drawable.ic_folder;
    }

    private int countIn(String f) {
        int n = 0;
        for (Item it : items) if (f == null || f.equals(it.folder)) n++;
        return n;
    }

    /** The drop-down's closed row: the chosen folder, its count and a chevron. */
    private void showFolderButton() {
        ((TextView) act.findViewById(R.id.libFolderName)).setText(folder == null ? "All files" : folder);
        ((TextView) act.findViewById(R.id.libFolderCount)).setText(String.valueOf(countIn(folder)));
        ((android.widget.ImageView) act.findViewById(R.id.libFolderIcon)).setImageResource(folderIcon(folder));
        act.findViewById(R.id.libFolderBtn).setContentDescription("Folder: " + (folder == null ? "All files" : folder) + ", " + countIn(folder) + " files. Tap to choose another");
    }

    /** The folder list: each folder with what it holds and how many files. */
    private void showFolders(View anchor) {
        List<Popup.Row> rows = new ArrayList<>();
        rows.add(new Popup.Row(R.drawable.ic_folder, "All files", () -> pickFolder(null)).sub("Everything in the Library").count(items.size()).on(folder == null));
        for (String[] f : FOLDER_INFO)
            rows.add(new Popup.Row(folderIcon(f[0]), f[0], () -> pickFolder(f[0])).sub(f[1]).count(countIn(f[0])).on(f[0].equals(folder)));
        if (canSeePhoneVideos(act)) {
            Popup.Row r = new Popup.Row(R.drawable.ic_phone_rec, PHONE, () -> pickFolder(PHONE))
                    .sub(onlyPicked(act) ? "Only the videos you allowed · hold to choose others" : "Made with the phone's own screen recorder")
                    .count(countIn(PHONE)).on(PHONE.equals(folder));
            if (onlyPicked(act)) r.hold(act::askVideoAccess);
            rows.add(r);
        } else rows.add(new Popup.Row(R.drawable.ic_phone_rec, PHONE, act::askVideoAccess).sub("Tap to allow the app to see them"));
        final View chev = act.findViewById(R.id.libFolderChevron);
        anchor.setActivated(true);
        chev.animate().rotation(180).setDuration(150);
        Popup.show(anchor, rows, true, () -> { anchor.setActivated(false); chev.animate().rotation(0).setDuration(150); });
    }

    private void pickFolder(String f) { folder = f; render(); }

    private boolean isSubs(Item it) {
        String n = it.name.toLowerCase(Locale.ROOT);
        return n.endsWith(".srt") || n.endsWith(".srt.txt") || n.endsWith(".vtt");
    }

    // ---------------- the subject filter (v1.9): only when there are subjects ----------------
    private String subjectF;   // null: all subjects; "": files with none

    private List<String> allSubjects() {
        java.util.TreeSet<String> s = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        s.addAll(Folders.subjects(act));
        for (Item it : items) if (!it.subject.isEmpty()) s.add(it.subject);
        return new ArrayList<>(s);
    }

    private void showSubjectButton() {
        TextView b = act.findViewById(R.id.libSubjectBtn);
        List<String> all = allSubjects();
        if (subjectF != null && !subjectF.isEmpty() && !all.contains(subjectF)) subjectF = null;
        b.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        b.setText(subjectF == null ? "All subjects" : subjectF.isEmpty() ? "No subject" : subjectF);
    }

    private void pickSubject(View v) {
        List<Popup.Row> rows = new ArrayList<>();
        rows.add(new Popup.Row(R.drawable.ic_folder, "All subjects", () -> { subjectF = null; render(); }).on(subjectF == null));
        for (String s : allSubjects()) {
            int n = 0;
            for (Item it : items) if (s.equals(it.subject)) n++;
            final String k = s;
            rows.add(new Popup.Row(R.drawable.ic_folder, s + " (" + n + ")", () -> { subjectF = k; render(); }).on(s.equals(subjectF)));
        }
        int none = 0;
        for (Item it : items) if (it.subject.isEmpty()) none++;
        rows.add(new Popup.Row(R.drawable.ic_folder, "No subject (" + none + ")", () -> { subjectF = ""; render(); }).on("".equals(subjectF)));
        Popup.show(v, rows, false, null);
    }

    private void render() {
        list.removeAllViews();
        float dp = act.getResources().getDisplayMetrics().density;
        showFolderButton();
        ((TextView) act.findViewById(R.id.libSortBtn)).setText(SORTS[sortPos]);
        showSubjectButton();
        String q = sayMode ? "" : find.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Item> shown = new ArrayList<>();
        for (Item it : items) {
            if (folder != null && !folder.equals(it.folder)) continue;
            if (subjectF != null && !subjectF.equals(it.subject)) continue;
            if (!q.isEmpty() && !it.name.toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(it);
        }
        int inFolder = countIn(folder);
        ((TextView) act.findViewById(R.id.libShowing)).setText(loading ? "" : shown.size() == inFolder ? inFolder + (inFolder == 1 ? " file" : " files")
                : "Showing " + shown.size() + " of " + inFolder);
        switch (sortPos) {
            case 1: Collections.sort(shown, (x, y) -> Long.compare(x.time, y.time)); break;
            case 2: Collections.sort(shown, (x, y) -> x.name.compareToIgnoreCase(y.name)); break;
            case 3: Collections.sort(shown, (x, y) -> Long.compare(y.size, x.size)); break;
            default: Collections.sort(shown, (x, y) -> Long.compare(y.time, x.time));
        }
        // two cards side by side on wide screens (landscape, tablets), one on narrow ones
        int cols = act.getResources().getConfiguration().screenWidthDp >= 600 ? 2 : 1;
        LinearLayout line = null;
        for (int k = 0; k < shown.size(); k++) {
            if (k % cols == 0) {
                line = new LinearLayout(act);
                line.setOrientation(LinearLayout.HORIZONTAL);
                list.addView(line);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (k % cols > 0) lp.setMarginStart((int) (16 * dp));
            line.addView(card(shown.get(k), dp), lp);
        }
        if (line != null && shown.size() % cols != 0) line.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
        if (shown.isEmpty()) {
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(0, (int) (12 * dp), 0, (int) (12 * dp));
            TextView e = new TextView(act);
            e.setText(loading ? "Loading…" : items.isEmpty() ? "Nothing saved yet. Your recordings and everything you make in Tools will be listed here."
                    : PHONE.equals(folder) && q.isEmpty() && onlyPicked(act) ? "None of the videos you allowed are screen recordings. "
                    + "Open the folder list and hold Phone recordings to choose others."
                    : PHONE.equals(folder) && q.isEmpty() ? "No screen recordings found. Record with your phone's own screen recorder "
                    + "(Quick settings › Screen recorder), then tap Refresh."
                    : folder != null && q.isEmpty() ? "Nothing in " + folder + " yet." : "No files match your search.");
            e.setTextColor(act.getColor(R.color.mute));
            e.setTextSize(14);
            box.addView(e);
            if (!loading && items.isEmpty()) {
                Button rec = button("Record a lecture", dp, v -> act.findViewById(R.id.tab0).performClick());
                MainActivity.primary(rec, true);
                box.addView(rec);
            }
            list.addView(box);
        }
    }

    /** One file, as a rounded card: its picture or symbol, name and details, one quick button and ⋮ for the rest. Tap it to open it. */
    private View card(final Item it, float dp) {
        final String k = it.kind();
        final boolean media = "video".equals(k) || "audio".equals(k), subs = isSubs(it);
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.filecard);
        card.setMinimumHeight((int) (84 * dp));
        card.setPadding((int) (12 * dp), (int) (12 * dp), (int) (6 * dp), (int) (12 * dp));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> { if (subs) viewTranscript(it); else open(it); });

        android.widget.ImageView th = new android.widget.ImageView(act);
        th.setBackgroundResource(R.drawable.icon_tile);
        th.setClipToOutline(true);
        th.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int ph = "audio".equals(k) ? R.drawable.ic_file_audio : "video".equals(k) ? R.drawable.ic_video : "image".equals(k) ? R.drawable.ic_image
                : it.name.toLowerCase(Locale.ROOT).endsWith(".pdf") ? R.drawable.ic_pdf : R.drawable.ic_file_text;
        Thumbs.load(act, "video".equals(k) || "image".equals(k) ? it.uri : null, it.mime, th, ph);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams((int) (60 * dp), (int) (60 * dp));
        tlp.setMarginEnd((int) (14 * dp));
        card.addView(th, tlp);

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(act);
        t.setText(it.name);
        t.setTextSize(15);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(act.getColor(R.color.ink));
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        TextView m = new TextView(act);
        final String when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(it.time));
        m.setText(sizeText(it.size) + " · " + when);
        if (subs) {   // transcripts: how many words, as in "412 words · 27 Nov 2026" (counted once, in the background)
            final String wk = it.uri + "|" + it.size + "|" + it.time;
            Integer wc = wordCount.get(wk);
            if (wc != null) m.setText(wordsText(wc) + " · " + when);
            else {
                m.setTag(wk);
                counter.execute(() -> {
                    int n = 0;
                    try (java.io.InputStream in = act.getContentResolver().openInputStream(it.uri)) {
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int r;
                        while (in != null && (r = in.read(buf)) > 0) bo.write(buf, 0, r);
                        for (TranscriptActivity.Line c : TranscriptActivity.parse(new String(bo.toByteArray(), java.nio.charset.StandardCharsets.UTF_8))) {
                            String x = c.text.trim();
                            if (!x.isEmpty()) n += x.split("\\s+").length;
                        }
                    } catch (Exception e) { return; }
                    final int words = n;
                    wordCount.put(wk, words);
                    ui.post(() -> { if (wk.equals(m.getTag())) m.setText(wordsText(words) + " · " + when); });
                });
            }
        }
        m.setTextSize(13);
        m.setTextColor(act.getColor(R.color.mute));
        m.setMaxLines(1);
        m.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView f = new TextView(act);
        f.setText((it.doc ? "chosen folder › " : "") + it.folder);
        f.setTextSize(13);
        f.setTextColor(act.getColor(R.color.mute));
        f.setMaxLines(1);
        f.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(t);
        col.addView(m);
        col.addView(f);
        card.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.setContentDescription(it.name + ", " + m.getText() + ", " + f.getText() + ". Tap to open");

        // one quick button: Translate for subtitles, Send to a tool for videos and sound, otherwise Share
        if (subs) card.addView(icon(R.drawable.ic_translate, "Translate", dp, v -> act.openIn("translate", it.uri)));
        else if (media) card.addView(icon(R.drawable.ic_send_to, "Send to a tool", dp, v -> sendTo(it)));
        else card.addView(icon(R.drawable.ic_share, "Share", dp, v -> share(it)));

        android.widget.ImageButton more = new android.widget.ImageButton(act);
        more.setImageResource(R.drawable.ic_more_vert);
        more.setImageTintList(android.content.res.ColorStateList.valueOf(act.getColor(R.color.ink)));
        more.setBackgroundResource(android.R.drawable.list_selector_background);
        android.util.TypedValue tv = new android.util.TypedValue();
        if (act.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) more.setBackgroundResource(tv.resourceId);
        more.setContentDescription("More for " + it.name);
        more.setTooltipText("More");
        int mp = (int) (11 * dp);
        more.setPadding(mp, mp, mp, mp);
        more.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        more.setOnClickListener(v -> {
            List<Popup.Row> rows = new ArrayList<>();
            if (subs) rows.add(new Popup.Row(R.drawable.ic_file_text, "View and edit the transcript", () -> viewTranscript(it)));
            else rows.add(new Popup.Row(media ? R.drawable.ic_play : R.drawable.ic_open, media ? "Play" : "Open", () -> open(it)));
            if (subs || media) rows.add(new Popup.Row(R.drawable.ic_share, "Share", () -> share(it)));
            if (subs || TextViewerActivity.isText(it.name) || "video".equals(k) || "image".equals(k) || it.name.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf"))
                rows.add(new Popup.Row(R.drawable.ic_school, "Study notes (AI)", () -> act.openIn("study", it.uri)));
            if (subs) rows.add(new Popup.Row(R.drawable.ic_open, "Open in another app", () -> openElsewhere(it)));
            else if (TextViewerActivity.isText(it.name)) rows.add(new Popup.Row(R.drawable.ic_open, "Open in another app", () -> openElsewhere(it)));
            rows.add(new Popup.Row(R.drawable.ic_folder, "Open file location", () -> showLocation(it)));
            rows.add(new Popup.Row(R.drawable.ic_edit, "Rename", () -> rename(it)));
            rows.add(new Popup.Row(R.drawable.ic_delete, "Delete", () -> delete(it)).danger());
            Popup.show(v, rows, false, null);
        });
        card.addView(more, new LinearLayout.LayoutParams((int) (44 * dp), (int) (44 * dp)));

        LinearLayout wrap = new LinearLayout(act);   // space between cards
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, 0, 0, (int) (10 * dp));
        wrap.addView(card);
        return wrap;
    }

    /** A round 44 dp icon button; its name is read aloud and shown when held. */
    private View icon(int res, String label, float dp, View.OnClickListener l) {
        android.widget.ImageButton b = new android.widget.ImageButton(act);
        b.setImageResource(res);
        b.setImageTintList(android.content.res.ColorStateList.valueOf(act.getColor(R.color.ink)));
        b.setBackgroundResource(R.drawable.round_btn);
        b.setContentDescription(label);
        b.setTooltipText(label);
        b.setOnClickListener(l);
        int pad = (int) (11 * dp);
        b.setPadding(pad, pad, pad, pad);
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (44 * dp), (int) (44 * dp));
        lp.setMarginStart((int) (6 * dp));
        b.setLayoutParams(lp);
        return b;
    }

    /** Subtitles open in the transcript viewer, next to the video with the same name when there is one. */
    private void viewTranscript(Item it) { viewTranscript(it, -1, null); }

    /** Opens the transcript next to its video; at >= 0: starting at that moment, with the searched words. */
    private void viewTranscript(Item it, long at, String find) {
        String base = it.name.replaceAll("(?i)(\\.srt)?(\\.txt|\\.srt|\\.vtt)$", "").replaceAll("(?i)\\s*\\((subtitles|transcript)\\)$", "").trim();
        Uri video = null;
        for (Item o : items) {
            if (!"video".equals(o.kind())) continue;
            String ob = o.name.substring(0, o.name.length() - Compressor.extOf(o.name).length()).trim();
            if (ob.equalsIgnoreCase(base)) { video = o.uri; break; }
        }
        Intent i = new Intent(act, TranscriptActivity.class).putExtra("srt", it.uri).putExtra("title", base.isEmpty() ? it.name : base);
        if (video != null) i.putExtra("video", video);
        if (at >= 0) i.putExtra("at", at).putExtra("find", find);
        act.startActivity(i);
    }

    // ---------------- search spoken text: every transcript in the Library ----------------
    private final java.util.Map<String, List<TranscriptActivity.Line>> textCache = new java.util.HashMap<>();

    private static String plain(String t) {   // "é" finds "e", capitals don't matter
        return java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private String subBase(Item it) {
        return it.name.replaceAll("(?i)(\\.srt)?(\\.txt|\\.srt|\\.vtt)$", "").replaceAll("(?i)\\s*\\((subtitles|transcript)\\)$", "").trim();
    }

    private boolean hasVideo(Item sub) {
        String base = subBase(sub);
        for (Item o : items) if ("video".equals(o.kind()) && o.name.substring(0, o.name.length() - Compressor.extOf(o.name).length()).trim().equalsIgnoreCase(base)) return true;
        return false;
    }

    // one search box: Names filters the files as you type; Spoken text searches every transcript on Search
    private boolean sayMode;

    private void setMode(boolean said) {
        sayMode = said;
        TextView n = act.findViewById(R.id.libModeName), w = act.findViewById(R.id.libModeSaid);
        for (TextView x : new TextView[]{n, w}) {
            boolean on = (x == w) == said;
            if (on) x.setBackgroundResource(R.drawable.seg_on); else x.setBackground(null);
            x.setTextColor(act.getColor(on ? R.color.bg : R.color.mute));
            x.setSelected(on);
        }
        find.setHint(said ? "A word or phrase the speaker said" : "Search by file name");
        act.findViewById(R.id.btnLibSay).setVisibility(said ? View.VISIBLE : View.GONE);
        if (!said) { act.findViewById(R.id.libSayMsg).setVisibility(View.GONE); act.findViewById(R.id.libSayList).setVisibility(View.GONE); }
        render();
    }

    /** "Search spoken text" from the Tools screens: the Library, ready to search transcripts. */
    void searchSaidMode() {
        setMode(true);
        find.requestFocus();
    }

    private void searchSaid() {
        final EditText say = find;
        final TextView sm = act.findViewById(R.id.libSayMsg);
        final LinearLayout out = act.findViewById(R.id.libSayList);
        final String q = say.getText().toString().trim();
        out.removeAllViews();
        if (q.isEmpty()) { sm.setVisibility(View.GONE); out.setVisibility(View.GONE); return; }
        final List<Item> subs = new ArrayList<>();
        for (Item it : items) if (isSubs(it)) subs.add(it);
        sm.setVisibility(View.VISIBLE);
        out.setVisibility(View.VISIBLE);
        if (subs.isEmpty()) { sm.setText("None of your lectures has a transcript yet. Make one with Transcript and subtitles (Tools › Transcripts & translation), then search again."); return; }
        sm.setText("Searching " + subs.size() + (subs.size() == 1 ? " transcript…" : " transcripts…"));
        final String[] words = plain(q).split("\\s+");
        new Thread(() -> {
            final List<Object[]> hits = new ArrayList<>();   // {Item, List<Line>}
            for (Item it : subs) {
                String key = it.uri + "|" + it.size + "|" + it.time;
                List<TranscriptActivity.Line> cues = textCache.get(key);
                if (cues == null) {
                    cues = new ArrayList<>();
                    try (java.io.InputStream in = act.getContentResolver().openInputStream(it.uri)) {
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while (in != null && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
                        cues = TranscriptActivity.parse(new String(bo.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                    } catch (Exception ignored) {}
                    textCache.put(key, cues);
                }
                // a line matches when it has every word typed; the next line, said right after, may hold the rest
                List<TranscriptActivity.Line> found = new ArrayList<>();
                for (int i = 0; i < cues.size(); i++) {
                    TranscriptActivity.Line c = cues.get(i), nx = i + 1 < cues.size() ? cues.get(i + 1) : null;
                    String own = plain(c.text), t = nx != null && nx.start - c.end < 3000 ? own + " " + plain(nx.text) : own;
                    boolean all = own.contains(words[0]);
                    for (String w : words) if (!t.contains(w)) { all = false; break; }
                    if (all) found.add(c);
                }
                if (!found.isEmpty()) hits.add(new Object[]{it, found});
            }
            ui.post(() -> showSaid(q, words, subs.size(), hits));
        }, "search-said").start();
    }

    @SuppressWarnings("unchecked")
    private void showSaid(String q, String[] words, int searched, List<Object[]> hits) {
        TextView sm = act.findViewById(R.id.libSayMsg);
        LinearLayout out = act.findViewById(R.id.libSayList);
        out.removeAllViews();
        hits.sort((a, b) -> {   // lectures with their video first, then the most mentions
            int va = hasVideo((Item) a[0]) ? 0 : 1, vb = hasVideo((Item) b[0]) ? 0 : 1;
            if (va != vb) return va - vb;
            return ((List<?>) b[1]).size() - ((List<?>) a[1]).size();
        });
        int total = 0;
        for (Object[] h : hits) total += ((List<?>) h[1]).size();
        sm.setText(total == 0 ? "“" + q + "” wasn't found in " + searched + (searched == 1 ? " transcript." : " transcripts.")
                : "Said " + total + (total == 1 ? " time" : " times") + " in " + hits.size() + (hits.size() == 1 ? " lecture" : " lectures") + ". Tap a line to watch that moment.");
        float dp = act.getResources().getDisplayMetrics().density;
        for (Object[] h : hits) {
            final Item it = (Item) h[0];
            List<TranscriptActivity.Line> found = (List<TranscriptActivity.Line>) h[1];
            TextView head = new TextView(act);
            head.setText(subBase(it) + " · " + found.size() + (found.size() == 1 ? " time" : " times") + (hasVideo(it) ? "" : " · video not in the Library"));
            head.setTextColor(act.getColor(R.color.ink));
            head.setTypeface(null, android.graphics.Typeface.BOLD);
            head.setTextSize(15);
            head.setPadding(0, (int) (12 * dp), 0, (int) (4 * dp));
            out.addView(head);
            for (int k = 0; k < Math.min(50, found.size()); k++) {
                final TranscriptActivity.Line c = found.get(k);
                TextView row = new TextView(act);
                row.setText(marked(RecordingSession.fmt(c.start), c.text.replace('\n', ' '), words));
                row.setTextColor(act.getColor(R.color.ink));
                row.setTextSize(15);
                row.setMinHeight((int) (44 * dp));
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding((int) (8 * dp), (int) (4 * dp), (int) (8 * dp), (int) (4 * dp));
                row.setBackgroundResource(R.drawable.btn);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = (int) (4 * dp);
                row.setOnClickListener(v -> viewTranscript(it, c.start, q));
                out.addView(row, lp);
            }
            if (found.size() > 50) {
                TextView more = new TextView(act);
                more.setText("…and " + (found.size() - 50) + " more. Open the transcript to see them all.");
                more.setTextColor(act.getColor(R.color.mute));
                out.addView(more);
            }
        }
        if (!hits.isEmpty()) {
            Button close = button("Close the results", dp, v -> { find.setText(""); searchSaid(); });
            out.addView(close);
        }
    }

    /** "1:10  Remember: the dosage is…" with the time in red and the searched words highlighted. */
    private CharSequence marked(String time, String text, String[] words) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(time + "   ");
        b.setSpan(new android.text.style.ForegroundColorSpan(act.getColor(R.color.red)), 0, time.length(), 0);
        b.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, time.length(), 0);
        int at = b.length();
        b.append(text);
        // plain() can change lengths (accents), so match character by character
        StringBuilder p = new StringBuilder();
        List<Integer> map = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) { String one = plain(String.valueOf(text.charAt(i))); for (int k = 0; k < one.length(); k++) map.add(i); p.append(one); }
        String ps = p.toString();
        for (String w : words) {
            if (w.isEmpty()) continue;
            for (int f = ps.indexOf(w); f >= 0; f = ps.indexOf(w, f + w.length())) {
                int s0 = map.get(f), e0 = map.get(f + w.length() - 1) + 1;
                b.setSpan(new android.text.style.BackgroundColorSpan(0xFFFFE27A), at + s0, at + e0, 0);
                b.setSpan(new android.text.style.ForegroundColorSpan(0xFF17181A), at + s0, at + e0, 0);
            }
        }
        return b;
    }

    private Button button(String text, float dp, View.OnClickListener l) {
        Button x = new Button(act);
        x.setText(text);
        x.setAllCaps(false);
        x.setTextSize(13);
        x.setTextColor(act.getColor(R.color.ink));
        x.setBackgroundResource(R.drawable.btn);
        x.setOnClickListener(l);
        x.setPadding((int) (14 * dp), 0, (int) (14 * dp), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (int) (48 * dp));
        lp.setMarginEnd((int) (8 * dp));
        lp.topMargin = (int) (6 * dp);
        x.setLayoutParams(lp);
        return x;
    }

    private void open(Item it) {
        if (TextViewerActivity.isText(it.name)) {   // text opens in the app; a transcript .txt opens its subtitles (times, video) when they're here
            if (it.name.toLowerCase(Locale.ROOT).endsWith("(transcript).txt")) {
                String base = it.name.replaceAll("(?i)\\s*\\(transcript\\)\\.txt$", "").trim();
                for (Item o : items) {
                    if (o == it || !isSubs(o)) continue;
                    String ob = o.name.replaceAll("(?i)(\\.srt)?(\\.txt|\\.srt|\\.vtt)$", "").replaceAll("(?i)\\s*\\((subtitles|transcript)\\)$", "").trim();
                    if (ob.equalsIgnoreCase(base)) { viewTranscript(o); return; }
                }
            }
            TextViewerActivity.open(act, it.uri, it.name);
            return;
        }
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { msg.setText("No app on this phone can open " + it.name + "."); }
    }

    private void openElsewhere(Item it) {
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { msg.setText("No other app on this phone can open " + it.name + "."); }
    }

    private void share(Item it) {
        Intent s = new Intent(Intent.ACTION_SEND).setType(it.mime).putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { act.startActivity(Intent.createChooser(s, "Share " + it.name)); } catch (Exception e) { msg.setText("Sharing isn't available."); }
    }

    private void sendTo(Item it) {
        final boolean video = "video".equals(it.kind());
        final String[] labels = video
                ? new String[]{"Compress", "Cut", "Convert", "Transcript and subtitles", "Slide creator", "Merge", "Stitch with other videos"}
                : new String[]{"Convert", "Transcript and subtitles", "Make a video in Merge"};
        final String[] what = video ? new String[]{"compress", "cut", "convert", "stt", "pictures", "audio", "join"} : new String[]{"convert", "stt", "audio"};
        new AlertDialog.Builder(act).setTitle("Send " + it.name + " to").setItems(labels, (d, i) -> act.openIn(what[i], it.uri)).show();
    }

    // ---------------- open file location ----------------
    private static final String EXTERNAL = "com.android.externalstorage.documents";

    /** The folder that holds the file, as a link the Files app understands, or null. */
    private Uri folderOf(Item it) {
        try {
            if (it.doc) {
                Uri tree = it.tree != null ? it.tree : Compressor.chosenFolder(act);
                String id = DocumentsContract.getDocumentId(it.uri);
                int cut = id.lastIndexOf('/');
                if (tree == null || cut < 0) return null;
                return DocumentsContract.buildDocumentUriUsingTree(tree, id.substring(0, cut));
            }
            if (it.path == null) return null;
            String rel = it.path.endsWith("/") ? it.path.substring(0, it.path.length() - 1) : it.path;
            boolean sd = it.volume != null && !it.volume.equals(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            return DocumentsContract.buildDocumentUri(EXTERNAL, (sd ? it.volume.toUpperCase(Locale.ROOT) : "primary") + ":" + rel);
        } catch (Exception e) {
            return null;
        }
    }

    /** Readable place, e.g. "Documents › LecCamPlusUltra › Videos". */
    private static String place(Item it) {
        if (it.path != null) return it.path.replaceAll("/+$", "").replace("/", " › ");
        return (it.doc ? "Your chosen folder" : Folders.MAIN) + (it.folder != null ? " › " + it.folder : "");
    }

    private void showLocation(Item it) {
        Uri dir = folderOf(it);
        if (dir != null) {
            // the phone's Files app, opened at the folder; some file managers want another type
            for (String type : new String[]{DocumentsContract.Document.MIME_TYPE_DIR, "resource/folder"}) {
                try {
                    act.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(dir, type)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                } catch (Exception ignored) {}
            }
        }
        // no app opens folders directly: say where it is and offer the Files app
        AlertDialog.Builder b = new AlertDialog.Builder(act).setTitle(it.name)
                .setMessage("Saved in " + place(it) + ".\n\nOpen your Files app and go to this folder.")
                .setPositiveButton("OK", null);
        b.setNeutralButton("Open Files", (d, w) -> {
            try { act.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_FILES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception e) { msg.setText("No Files app was found on this phone."); }
        });
        b.show();
    }

    /** Subtitles saved by early versions got ".txt" added ("x.srt.txt"); renaming gives them back their real type. */
    private static String realExt(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : new String[]{".srt", ".vtt", ".ass", ".ssa"}) if (n.endsWith(e + ".txt")) return name.substring(name.length() - e.length() - 4, name.length() - 4);
        return Compressor.extOf(name);
    }

    private void rename(Item it) {
        final String ext = realExt(it.name);
        final boolean fixTxt = !it.name.toLowerCase(Locale.ROOT).endsWith(ext.toLowerCase(Locale.ROOT));   // "x.srt.txt" → "x.srt"
        final EditText et = new EditText(act);
        et.setSingleLine(true);
        et.setText(it.name.substring(0, it.name.length() - ext.length() - (fixTxt ? 4 : 0)));
        et.selectAll();
        new AlertDialog.Builder(act).setTitle(fixTxt ? "Rename (the extra .txt is removed)" : "Rename").setView(et)
                .setPositiveButton("Rename", (d, w) -> {
                    String nn = Compressor.cleanName(et.getText().toString(), ext);
                    if (nn == null) { msg.setText("That name can't be used."); return; }
                    if (nn.equals(it.name)) return;
                    doRename(it, nn);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void doRename(Item it, String nn) {
        try {
            if (it.doc) DocumentsContract.renameDocument(act.getContentResolver(), it.uri, nn);
            else {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, nn);
                String low = nn.toLowerCase(Locale.ROOT);   // a subtitle type, or Android adds ".txt" again
                if (low.endsWith(".srt")) v.put(MediaStore.MediaColumns.MIME_TYPE, "application/x-subrip");
                else if (low.endsWith(".vtt")) v.put(MediaStore.MediaColumns.MIME_TYPE, "text/vtt");
                else if (low.endsWith(".ass") || low.endsWith(".ssa")) v.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
                if (act.getContentResolver().update(it.uri, v, null, null) == 0) throw new Exception("not allowed");
            }
            msg.setText("Renamed to " + nn + ".");
        } catch (SecurityException e) {
            // saved by an earlier install or by another app: Android asks the user, then we try again
            if (askPermission(it, false, e, () -> doRename(it, nn))) return;
            msg.setText("Couldn't rename " + it.name + ". Rename it in the Files app.");
        } catch (Exception e) {
            msg.setText("Couldn't rename " + it.name + " (" + e.getMessage() + ").");
        }
        refresh();
    }

    private void delete(Item it) {
        new AlertDialog.Builder(act).setTitle("Delete " + it.name + "?")
                .setMessage("The file is removed from the phone and can't be brought back from here.")
                .setPositiveButton("Delete", (d, w) -> doDelete(it))
                .setNegativeButton("Cancel", null).show();
    }

    private void doDelete(Item it) {
        try {
            boolean ok = it.doc ? DocumentsContract.deleteDocument(act.getContentResolver(), it.uri)
                    : act.getContentResolver().delete(it.uri, null, null) > 0;
            msg.setText(ok ? "Deleted " + it.name + "." : "Couldn't delete " + it.name + ".");
        } catch (SecurityException e) {
            if (askPermission(it, true, e, () -> doDelete(it))) return;
            msg.setText("Couldn't delete " + it.name + ". Delete it in the Files app.");
        } catch (Exception e) {
            msg.setText("Couldn't delete " + it.name + ".");
        }
        refresh();
    }

    // ---------------- files from an earlier install: ask Android for permission ----------------
    static final int REQ_PERMISSION = 40;
    private Runnable afterPermission;

    /** Shows Android's "Allow this app to change/delete…" question. Returns false if it can't be asked. */
    private boolean askPermission(Item it, boolean deleting, SecurityException why, Runnable retry) {
        if (it.doc) return false;
        try {
            android.content.IntentSender ask;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                java.util.List<Uri> one = java.util.Collections.singletonList(it.uri);
                android.app.PendingIntent pi = deleting ? MediaStore.createDeleteRequest(act.getContentResolver(), one)
                        : MediaStore.createWriteRequest(act.getContentResolver(), one);
                ask = pi.getIntentSender();
                // Android 11+: an approved delete is done by Android itself; a write is then done by us
                afterPermission = deleting ? () -> { msg.setText("Deleted " + it.name + "."); refresh(); } : retry;
            } else if (why instanceof android.app.RecoverableSecurityException) {
                // Android 10: Android asks "Allow … to modify this video?", then we try again ourselves
                ask = ((android.app.RecoverableSecurityException) why).getUserAction().getActionIntent().getIntentSender();
                afterPermission = retry;
            } else return false;
            act.startIntentSenderForResult(ask, REQ_PERMISSION, null, 0, 0, 0);
            msg.setText(deleting ? "Allow the deletion in Android's question." : "Allow the change in Android's question.");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Android's answer to {@link #askPermission}. */
    void onPermission(boolean allowed) {
        Runnable r = afterPermission;
        afterPermission = null;
        if (allowed && r != null) r.run();
        else if (!allowed) msg.setText("Not changed: permission wasn't given.");
    }
}
