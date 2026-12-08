package com.lecturerecorder.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.IntConsumer;

/** A simple colour picker: ready-made colours, or hue / colour strength / brightness sliders, or a #code. */
final class ColorPicker {
    private ColorPicker() {}

    private static final int[] SWATCHES = {
            0xFF000000, 0xFF111214, 0xFF3A3D44, 0xFF8A8F98, 0xFFFFFFFF, 0xFFFFD000,
            0xFFFF6B6B, 0xFFE11D2E, 0xFF4A0E1A, 0xFFFF9F1C, 0xFF8BC34A, 0xFF0E3B2A,
            0xFF4CC9F0, 0xFF1E6FD9, 0xFF0F1F3D, 0xFFB388FF, 0xFF2E1A47, 0xFFF06292};

    static void show(Activity act, String title, int initial, IntConsumer onPick) {
        final float dp = act.getResources().getDisplayMetrics().density;
        final int[] cur = {initial | 0xFF000000};
        final boolean[] busy = {false};
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * dp);
        box.setPadding(pad, pad / 2, pad, 0);

        final View preview = new View(act);
        final GradientDrawable pd = new GradientDrawable();
        pd.setCornerRadius(10 * dp);
        pd.setStroke((int) dp, 0x55888888);
        preview.setBackground(pd);
        box.addView(preview, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) (44 * dp)));

        GridLayout grid = new GridLayout(act);
        grid.setColumnCount(6);
        box.addView(grid);

        final SeekBar hue = new SeekBar(act), sat = new SeekBar(act), val = new SeekBar(act);
        hue.setMax(360); sat.setMax(100); val.setMax(100);
        final EditText hex = new EditText(act);
        hex.setSingleLine(true);
        hex.setHint("#RRGGBB");

        final Runnable showColor = () -> {
            pd.setColor(cur[0]);
            preview.invalidate();
            busy[0] = true;
            float[] hsv = new float[3];
            Color.colorToHSV(cur[0], hsv);
            hue.setProgress(Math.round(hsv[0]));
            sat.setProgress(Math.round(hsv[1] * 100));
            val.setProgress(Math.round(hsv[2] * 100));
            String h = String.format(Locale.US, "#%06X", cur[0] & 0xFFFFFF);
            if (!hex.getText().toString().equalsIgnoreCase(h)) hex.setText(h);
            busy[0] = false;
        };

        for (final int c : SWATCHES) {
            View sw = new View(act);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(c);
            g.setStroke((int) dp, 0x55888888);
            sw.setBackground(g);
            sw.setContentDescription(String.format(Locale.US, "Colour #%06X", c & 0xFFFFFF));
            sw.setOnClickListener(v -> { cur[0] = c; showColor.run(); });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = (int) (36 * dp);
            lp.height = (int) (36 * dp);
            lp.setMargins((int) (5 * dp), (int) (8 * dp), (int) (5 * dp), 0);
            grid.addView(sw, lp);
        }

        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (busy[0] || !user) return;
                cur[0] = Color.HSVToColor(new float[]{hue.getProgress(), sat.getProgress() / 100f, val.getProgress() / 100f});
                showColor.run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        String[] names = {"Colour", "Strength", "Brightness"};
        SeekBar[] bars = {hue, sat, val};
        for (int i = 0; i < 3; i++) {
            TextView t = new TextView(act);
            t.setText(names[i]);
            t.setPadding(0, (int) (10 * dp), 0, 0);
            box.addView(t);
            bars[i].setOnSeekBarChangeListener(l);
            box.addView(bars[i]);
        }
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                if (busy[0]) return;
                String t = e.toString().trim();
                if (!t.startsWith("#")) t = "#" + t;
                if (t.length() != 7) return;
                try { cur[0] = Color.parseColor(t); pd.setColor(cur[0]); preview.invalidate(); } catch (Exception ignored) {}
            }
        });
        box.addView(hex);
        showColor.run();
        new AlertDialog.Builder(act).setTitle(title).setView(box)
                .setPositiveButton("Use this colour", (d, w) -> onPick.accept(cur[0]))
                .setNegativeButton("Cancel", null).show();
    }

    /** Shows a colour on a button: a coloured dot drawn before its text. */
    static void paintButton(android.widget.Button b, int color, String label) {
        float dp = b.getResources().getDisplayMetrics().density;
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        dot.setStroke((int) dp, 0x88888888);
        dot.setSize((int) (20 * dp), (int) (20 * dp));
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        b.setCompoundDrawablePadding((int) (10 * dp));
        b.setText(label);
    }
}
