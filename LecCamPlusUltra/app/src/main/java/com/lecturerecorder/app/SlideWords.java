package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * Words to expect from a video's slides: each slide once (as in the Slide creator), its text read on the phone
 * (ML Kit text recognition, through Google Play services), and the slides' distinctive terms picked out.
 */
final class SlideWords {
    private SlideWords() {}

    /** The slides' terms; empty for sound files or when the text can't be read. note[0]: a short note for the result. */
    static List<String> read(Context ctx, Uri uri, IntConsumer progress, BooleanSupplier cancelled, String[] note) {
        List<String> none = new ArrayList<>();
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        TextRecognizer rec = null;
        try {
            mmr.setDataSource(ctx, uri);
            long dur = 0;
            try { dur = Long.parseLong(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); } catch (Exception ignored) {}
            if (!"yes".equals(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)) || dur <= 0) return none;
            List<byte[]> jpgs = new ArrayList<>();
            List<int[]> sizes = new ArrayList<>();
            List<Long> times = new ArrayList<>();
            if (!PictureMaker.collect(mmr, dur, 0.05f, jpgs, sizes, times, cancelled, pc -> progress.accept(pc * 70 / 100))) return none;
            if (jpgs.isEmpty()) return none;
            rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            StringBuilder all = new StringBuilder();
            int ok = 0;
            for (int i = 0; i < jpgs.size(); i++) {
                if (cancelled.getAsBoolean()) return none;
                progress.accept(70 + i * 30 / jpgs.size());
                Bitmap bm = BitmapFactory.decodeByteArray(jpgs.get(i), 0, jpgs.get(i).length);
                if (bm == null) continue;
                try {
                    Text t = Tasks.await(rec.process(InputImage.fromBitmap(bm, 0)), 30, TimeUnit.SECONDS);
                    all.append(t.getText()).append('\n');
                    ok++;
                } catch (Exception e) {
                    if (ok == 0 && i >= 1) break;   // text recognition isn't ready on this phone (e.g. still being downloaded)
                } finally {
                    bm.recycle();
                }
            }
            if (ok == 0) { note[0] = "the slides' text couldn't be read on this phone yet"; return none; }
            List<String> terms = Transcripts.pickTerms(all.toString(), 40);
            if (!terms.isEmpty()) note[0] = terms.size() + " from " + jpgs.size() + (jpgs.size() == 1 ? " slide" : " slides");
            return terms;
        } catch (Exception | OutOfMemoryError e) {
            note[0] = "the slides couldn't be read";
            return none;
        } finally {
            if (rec != null) try { rec.close(); } catch (Exception ignored) {}
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }
}
