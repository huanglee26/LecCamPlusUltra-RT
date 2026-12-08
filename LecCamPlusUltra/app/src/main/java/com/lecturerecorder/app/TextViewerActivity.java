package com.lecturerecorder.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Text files (study notes, transcripts as text, flashcards for Anki) open in the app instead of another app:
 * read, find, copy, share. Extras: "uri" (Uri), "title".
 */
public class TextViewerActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Uri uri;
    private String title, text = "";
    private TextView body, count;
    private ScrollView scroll;

    /** Opens a text file in the app. */
    static void open(Activity a, Uri u, String name) {
        a.startActivity(new Intent(a, TextViewerActivity.class).putExtra("uri", u).putExtra("title", name)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    static boolean isText(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return n.endsWith(".txt") && !n.endsWith(".srt.txt") && !n.endsWith(".vtt.txt");
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        uri = getIntent().getParcelableExtra("uri");
        title = getIntent().getStringExtra("title");
        if (title == null) title = "Text";
        float dp = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg));
        root.setPadding((int) (16 * dp), (int) (12 * dp), (int) (16 * dp), (int) (12 * dp));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(19);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(getColor(R.color.ink));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button close = button("Close", false, dp);
        close.setOnClickListener(v -> finish());
        head.addView(close);
        root.addView(head);

        LinearLayout findRow = new LinearLayout(this);
        findRow.setGravity(Gravity.CENTER_VERTICAL);
        findRow.setPadding(0, (int) (8 * dp), 0, (int) (8 * dp));
        EditText find = new EditText(this);
        find.setHint("Find in this file");
        find.setSingleLine(true);
        find.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        findRow.addView(find, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        count = new TextView(this);
        count.setTextColor(getColor(R.color.mute));
        count.setPadding((int) (8 * dp), 0, 0, 0);
        findRow.addView(count);
        root.addView(findRow);

        scroll = new ScrollView(this);
        body = new TextView(this);
        body.setTextSize(15);
        body.setLineSpacing(0, 1.2f);
        body.setTextColor(getColor(R.color.ink));
        body.setTextIsSelectable(true);
        body.setText("Opening…");
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(0, (int) (8 * dp), 0, 0);
        Button copy = button("Copy all", false, dp);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) { cm.setPrimaryClip(ClipData.newPlainText(title, text)); Toast.makeText(this, "Copied.", Toast.LENGTH_SHORT).show(); }
        });
        Button share = button("Share", false, dp);
        share.setOnClickListener(v -> {
            Intent s = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivity(Intent.createChooser(s, "Share " + title)); } catch (Exception ignored) {}
        });
        Button other = button("Other app", false, dp);
        other.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
            catch (Exception e) { Toast.makeText(this, "No other app on this phone can open it.", Toast.LENGTH_LONG).show(); }
        });
        bar.addView(copy, new LinearLayout.LayoutParams(0, (int) (52 * dp), 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (52 * dp), 1f);
        lp.setMarginStart((int) (8 * dp));
        bar.addView(share, lp);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, (int) (52 * dp), 1f);
        lp2.setMarginStart((int) (8 * dp));
        bar.addView(other, lp2);
        root.addView(bar);
        setContentView(root);

        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable e) { mark(e.toString().trim()); }
        });
        load();
    }

    private Button button(String label, boolean red, float dp) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setBackgroundResource(red ? R.drawable.btn_red : R.drawable.btn);
        b.setTextColor(red ? 0xFFFFFFFF : getColor(R.color.ink));
        b.setMinHeight((int) (48 * dp));
        b.setPadding((int) (14 * dp), 0, (int) (14 * dp), 0);
        return b;
    }

    private void load() {
        new Thread(() -> {
            String got = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < (8 << 20)) bo.write(buf, 0, n);
                got = new String(bo.toByteArray(), StandardCharsets.UTF_8).replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n');
            } catch (Exception ignored) {}
            final String t = got;
            ui.post(() -> {
                if (t == null) { body.setText("This file couldn't be opened."); return; }
                text = t;
                body.setText(t);
                String[] w = t.trim().split("\\s+");
                count.setText(t.trim().isEmpty() ? "" : w.length + " words");
            });
        }, "text-load").start();
    }

    /** Marks every match and scrolls to the first. */
    private void mark(String q) {
        if (q.isEmpty()) { body.setText(text); String[] w = text.trim().split("\\s+"); count.setText(text.trim().isEmpty() ? "" : w.length + " words"); return; }
        SpannableString sp = new SpannableString(text);
        String low = text.toLowerCase(Locale.ROOT), lq = q.toLowerCase(Locale.ROOT);
        int n = 0, first = -1;
        for (int i = low.indexOf(lq); i >= 0; i = low.indexOf(lq, i + lq.length())) {
            sp.setSpan(new BackgroundColorSpan(0xFFFFD54A), i, i + lq.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new ForegroundColorSpan(0xFF111111), i, i + lq.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (first < 0) first = i;
            n++;
        }
        body.setText(sp);
        count.setText(n == 0 ? "Not found" : n + " found");
        final int at = first;
        if (at >= 0) body.post(() -> {
            if (body.getLayout() == null) return;
            int line = body.getLayout().getLineForOffset(at);
            scroll.smoothScrollTo(0, Math.max(0, body.getLayout().getLineTop(line) - scroll.getHeight() / 3));
        });
    }
}
