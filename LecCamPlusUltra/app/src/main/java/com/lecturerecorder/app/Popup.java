package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * A rounded drop-down menu (the Library's folder list, sort order and each file's ⋮ menu): rows with an icon,
 * a name, an optional line under it, an optional count and a check on the chosen one. Same look in light and dark.
 */
final class Popup {
    private Popup() {}

    static final class Row {
        final int icon;
        final String title;
        String sub, count;
        boolean on, danger;
        Runnable run;
        Runnable hold;   // long press, optional

        Row(int icon, String title, Runnable run) { this.icon = icon; this.title = title; this.run = run; }
        Row sub(String s) { sub = s; return this; }
        Row count(int n) { count = String.valueOf(n); return this; }
        Row on(boolean b) { on = b; return this; }
        Row danger() { danger = true; return this; }
        Row hold(Runnable r) { hold = r; return this; }
    }

    private static int dp(Context c, float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()); }

    /**
     * Shows the menu under anchor. fullWidth: as wide as the anchor (the folder list); otherwise 260 dp at the
     * anchor's right edge (a ⋮ menu). onClose runs when it closes, however that happens.
     */
    static PopupWindow show(View anchor, List<Row> rows, boolean fullWidth, Runnable onClose) {
        Context c = anchor.getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 6), 0, dp(c, 6));
        final PopupWindow[] pw = new PopupWindow[1];
        for (Row r : rows) box.addView(row(c, r, pw));
        ScrollView sv = new ScrollView(c);
        sv.setBackgroundResource(R.drawable.menu_bg);
        sv.setClipToOutline(true);
        sv.addView(box);
        int w = fullWidth ? anchor.getWidth() : dp(c, 260);
        PopupWindow p = new PopupWindow(sv, w, LinearLayout.LayoutParams.WRAP_CONTENT, true);
        pw[0] = p;
        p.setElevation(dp(c, 16));
        p.setOutsideTouchable(true);
        p.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));   // so a tap outside closes it
        p.setOnDismissListener(() -> { if (onClose != null) onClose.run(); });
        if (fullWidth) p.showAsDropDown(anchor, 0, dp(c, 6));
        else p.showAsDropDown(anchor, 0, dp(c, 2), Gravity.END);
        return p;
    }

    private static View row(Context c, Row r, PopupWindow[] pw) {
        int ink = c.getColor(R.color.ink), mute = c.getColor(R.color.mute), red = c.getColor(R.color.red);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(c, r.sub != null ? 60 : 48));
        row.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        row.setBackgroundResource(R.drawable.menu_row);
        row.setActivated(r.on);
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(r.title + (r.count != null ? ", " + r.count : "") + (r.sub != null ? ". " + r.sub : "") + (r.on ? ", chosen" : ""));
        row.setOnClickListener(v -> { pw[0].dismiss(); if (r.run != null) r.run.run(); });
        if (r.hold != null) row.setOnLongClickListener(v -> { pw[0].dismiss(); r.hold.run(); return true; });

        ImageView ic = new ImageView(c);
        ic.setImageResource(r.icon);
        ic.setImageTintList(android.content.res.ColorStateList.valueOf(r.on || r.danger ? red : mute));
        ic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
        ilp.setMarginEnd(dp(c, 14));
        row.addView(ic, ilp);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(r.title);
        t.setTextSize(15);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(r.danger ? red : ink);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        if (r.sub != null) {
            TextView s = new TextView(c);
            s.setText(r.sub);
            s.setTextSize(12.5f);
            s.setTextColor(mute);
            s.setMaxLines(1);
            s.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(s);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (r.count != null) {
            TextView n = new TextView(c);
            n.setText(r.count);
            n.setTextSize(12);
            n.setTypeface(null, Typeface.BOLD);
            n.setFontFeatureSettings("tnum");
            n.setTextColor(r.on ? red : ink);
            n.setBackgroundResource(r.on ? R.drawable.badge_red : R.drawable.badge);
            n.setPadding(dp(c, 9), dp(c, 2), dp(c, 9), dp(c, 2));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.setMarginStart(dp(c, 10));
            row.addView(n, nlp);
        }
        ImageView ck = new ImageView(c);   // the check keeps its space, so the counts line up
        ck.setImageResource(R.drawable.ic_check);
        ck.setImageTintList(android.content.res.ColorStateList.valueOf(red));
        ck.setVisibility(r.on ? View.VISIBLE : (r.count != null ? View.INVISIBLE : View.GONE));
        ck.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 18), dp(c, 18));
        clp.setMarginStart(dp(c, 10));
        row.addView(ck, clp);
        return row;
    }
}
