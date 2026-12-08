package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * What study notes are made from (v1.9): a transcript, typed notes (.txt), slide pictures, a PDF of slides, or a
 * lecture video (its slides are found and read). Slides are read on the phone (ML Kit text recognition), as for
 * "Read the slides for words to expect". Same steps as the PC app's studyInput.
 */
final class StudyInput {
    private StudyInput() {}

    /** {text, kind ("transcript", "notes" or "slides"), a note for the result or null}. parts: several slide pictures (one set of notes). */
    static String[] read(Context ctx, Uri uri, List<Uri> parts, String name, IntConsumer progress, BooleanSupplier cancelled) throws Exception {
        String low = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (low.endsWith(".srt") || low.endsWith(".vtt") || low.endsWith(".txt")) {
            String text = Compressor.readText(ctx, uri);
            if (text == null) throw new Exception("This file couldn't be opened.");
            String t = text.replace(String.valueOf((char) 0xFEFF), "");
            boolean transcript = !low.endsWith(".txt") || t.startsWith("Transcript of ") || java.util.regex.Pattern.compile("(?m)^\\[\\d{1,2}:\\d{2}(:\\d{2})?\\]").matcher(t).find();
            return new String[]{StudyNotes.source(text, name), transcript ? "transcript" : "notes", null};
        }
        List<String> texts = new ArrayList<>();
        int total;
        TextRecognizer rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            String mime = ctx.getContentResolver().getType(uri);
            if (low.endsWith(".pdf") || "application/pdf".equals(mime)) {
                try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
                    if (pfd == null) throw new Exception("This PDF couldn't be opened.");
                    PdfRenderer pr;
                    try { pr = new PdfRenderer(pfd); }
                    catch (SecurityException e) { throw new Exception("This PDF is password-protected, so its pages can't be read. Save a copy without the password, then try again."); }
                    catch (java.io.IOException e) { throw new Exception("This PDF couldn't be opened; it may be damaged."); }
                    try {
                        total = pr.getPageCount();
                        for (int i = 0; i < total; i++) {
                            if (cancelled.getAsBoolean()) throw new Exception("cancelled");
                            progress.accept(i * 25 / Math.max(1, total));
                            PdfRenderer.Page page = pr.openPage(i);
                            Bitmap bm;
                            try {
                                float sc = Math.min(2000f / Math.max(page.getWidth(), page.getHeight()), Math.max(1f, 1400f / Math.max(1, Math.min(page.getWidth(), page.getHeight()))));
                                bm = Bitmap.createBitmap(Math.max(1, Math.round(page.getWidth() * sc)), Math.max(1, Math.round(page.getHeight() * sc)), Bitmap.Config.ARGB_8888);
                                bm.eraseColor(Color.WHITE);   // pages are drawn on white, as on paper
                                page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            } finally { page.close(); }
                            add(rec, bm, texts);
                        }
                    } finally { pr.close(); }
                }
            } else if (isPicture(low, mime)) {
                List<Uri> pics = parts != null && parts.size() > 1 ? parts : java.util.Collections.singletonList(uri);
                total = pics.size();
                for (int i = 0; i < pics.size(); i++) {
                    if (cancelled.getAsBoolean()) throw new Exception("cancelled");
                    progress.accept(i * 25 / Math.max(1, total));
                    add(rec, picture(ctx, pics.get(i)), texts);
                }
            } else {   // a video: its slides, each once (as in the Slide creator)
                MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                List<byte[]> jpgs = new ArrayList<>();
                try {
                    mmr.setDataSource(ctx, uri);
                    long dur = 0;
                    try { dur = Long.parseLong(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); } catch (Exception ignored) {}
                    if (!"yes".equals(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)) || dur <= 0)
                        throw new Exception(name + " has no picture, so it has no slides to read. Make a transcript of it first (Transcripts & translation).");
                    if (!PictureMaker.collect(mmr, dur, 0.05f, jpgs, new ArrayList<>(), new ArrayList<>(), cancelled, pc -> progress.accept(pc * 15 / 100)))
                        throw new Exception("cancelled");
                } finally { try { mmr.release(); } catch (Exception ignored) {} }
                total = jpgs.size();
                for (int i = 0; i < jpgs.size(); i++) {
                    if (cancelled.getAsBoolean()) throw new Exception("cancelled");
                    progress.accept(15 + i * 10 / Math.max(1, total));
                    add(rec, BitmapFactory.decodeByteArray(jpgs.get(i), 0, jpgs.get(i).length), texts);
                }
            }
        } finally {
            try { rec.close(); } catch (Exception ignored) {}
        }
        if (texts.isEmpty()) throw new Exception(total > 0 ? "No text could be read on the slides. Text recognition may still be getting ready on this phone (it needs Google Play services); try again in a few minutes."
                : "No slides were found.");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i).replaceAll("\\s+", " ").trim();
            sb.append("[Slide ").append(i + 1).append("] ").append(t).append(t.matches(".*[.!?:]$") ? "" : ".").append(' ');
        }
        return new String[]{sb.toString().trim(), "slides", "text read from " + texts.size() + (texts.size() == 1 ? " slide" : " slides")};
    }

    static boolean isPicture(String low, String mime) {
        return (mime != null && mime.startsWith("image/")) || low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp");
    }

    /** A picture, made smaller if it's very big (text recognition doesn't need more than about 2000 pixels). */
    private static Bitmap picture(Context ctx, Uri u) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = ctx.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= 2000) s *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = s;
        try (InputStream in = ctx.getContentResolver().openInputStream(u)) { return BitmapFactory.decodeStream(in, null, d); }
    }

    /** Reads the text on one picture (and lets the picture go). */
    private static void add(TextRecognizer rec, Bitmap bm, List<String> texts) {
        if (bm == null) return;
        try {
            Text t = Tasks.await(rec.process(InputImage.fromBitmap(bm, 0)), 60, TimeUnit.SECONDS);
            if (t != null && !t.getText().trim().isEmpty()) texts.add(t.getText());
        } catch (Exception ignored) {
        } finally { bm.recycle(); }
    }
}
