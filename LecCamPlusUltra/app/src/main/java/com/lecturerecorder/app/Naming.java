package com.lecturerecorder.app;

import android.content.Context;

import java.util.Calendar;
import java.util.Locale;

/** File-name pattern from the Queue tab: {name} {what} {date} {time}. Empty = the usual names. */
final class Naming {
    private Naming() {}

    static String pattern(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("nameTpl", "").trim();
    }

    static String apply(String tpl, String base, String what, String ext) {
        Calendar c = Calendar.getInstance();
        String date = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        String time = String.format(Locale.US, "%02d-%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
        String r = tpl.replaceAll("(?i)\\{name\\}", java.util.regex.Matcher.quoteReplacement(base == null ? "" : base))
                .replaceAll("(?i)\\{what\\}", java.util.regex.Matcher.quoteReplacement(what == null ? "" : what))
                .replaceAll("(?i)\\{date\\}", date).replaceAll("(?i)\\{time\\}", time);
        r = r.replaceAll("\\(\\s*\\)|\\[\\s*\\]", "").replaceAll("\\s+", " ").trim().replaceAll("^[-_.,; ]+|[-_.,; ]+$", "");
        String out = Compressor.cleanName(r.isEmpty() ? (base == null || base.isEmpty() ? "File" : base) : r, ext);
        return out != null ? out : (base == null || base.isEmpty() ? "File" : base) + ext;
    }

    /** "Week 3 (compressed).mp4" with base "Week 3" → pattern with {what} = compressed. */
    static String outName(Context ctx, String outName, String base) {
        String tpl = pattern(ctx);
        if (tpl.isEmpty() || outName == null) return outName;
        String ext = Compressor.extOf(outName), rest = outName.substring(0, outName.length() - ext.length()), what = "";
        if (base != null && !base.isEmpty() && rest.startsWith(base)) {
            what = rest.substring(base.length()).trim();
            if (what.startsWith("(") && what.endsWith(")")) what = what.substring(1, what.length() - 1);
        } else base = rest;
        return apply(tpl, base, what, ext);
    }
}
