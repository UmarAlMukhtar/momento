package com.memento.local;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Shared native Caro palette (warm charcoal, smoked brown, off-white, sparing ember). */
public final class UiKit {
    public static final int BG = Color.rgb(23, 19, 16);            // #171310
    public static final int CARD = Color.rgb(34, 28, 24);          // #221C18
    public static final int CARD_SUNKEN = Color.rgb(27, 22, 19);   // #1B1613
    public static final int BORDER = Color.rgb(62, 52, 45);        // #3E342D
    public static final int INK = Color.rgb(245, 240, 234);        // #F5F0EA
    public static final int INK_SOFT = Color.rgb(212, 203, 194);   // #D4CBC2
    public static final int INK_MUTED = Color.rgb(159, 149, 139);  // #9F958B
    public static final int EMBER = Color.rgb(212, 116, 67);       // #D47443
    public static final int EMBER_DARK = Color.rgb(46, 31, 23);    // #2E1F17
    public static final int EMBER_TEXT = Color.rgb(23, 19, 16);
    public static final int DANGER = Color.rgb(200, 90, 74);
    public static final int DANGER_BG = Color.rgb(52, 28, 25);
    public static final int READY_GREEN = Color.rgb(112, 178, 126);

    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter
            .ofPattern("d MMM yyyy, HH:mm", Locale.UK)
            .withZone(ZoneId.systemDefault());

    private UiKit() {
    }

    public static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable rounded(int fillColor, int strokeColor, int radiusDp, Context ctx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            d.setStroke(dp(ctx, 1), strokeColor);
        }
        return d;
    }

    public static LinearLayout card(Context ctx) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(rounded(CARD, BORDER, 16, ctx));
        int p = dp(ctx, 16);
        box.setPadding(p, p, p, p);
        return box;
    }

    public static TextView eyebrow(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text.toUpperCase(Locale.ROOT));
        tv.setTextColor(EMBER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.1f);
        return tv;
    }

    public static TextView title(Context ctx, String text, int sp) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(INK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    public static TextView body(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(INK_SOFT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setLineSpacing(dp(ctx, 3), 1f);
        return tv;
    }

    public static TextView muted(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(INK_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setLineSpacing(dp(ctx, 2), 1f);
        return tv;
    }

    public static Button primaryButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(EMBER_TEXT);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setMinHeight(dp(ctx, 48));
        b.setMinimumHeight(dp(ctx, 48));
        b.setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10));
        b.setBackground(rounded(EMBER, 0, 24, ctx));
        return b;
    }

    public static Button secondaryButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(INK);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setMinHeight(dp(ctx, 48));
        b.setMinimumHeight(dp(ctx, 48));
        b.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        b.setBackground(rounded(CARD_SUNKEN, BORDER, 24, ctx));
        return b;
    }

    public static Button dangerButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.rgb(255, 224, 218));
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setMinHeight(dp(ctx, 48));
        b.setMinimumHeight(dp(ctx, 48));
        b.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        b.setBackground(rounded(DANGER_BG, DANGER, 24, ctx));
        return b;
    }

    public static Button chipButton(Context ctx, String label, boolean selected) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(selected ? EMBER : INK_SOFT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setMinHeight(dp(ctx, 44));
        b.setMinimumHeight(dp(ctx, 44));
        b.setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8));
        b.setBackground(rounded(selected ? EMBER_DARK : CARD_SUNKEN, selected ? EMBER : BORDER, 20, ctx));
        return b;
    }

    public static EditText input(Context ctx, String hint) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setHintTextColor(INK_MUTED);
        et.setTextColor(INK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        et.setMinHeight(dp(ctx, 48));
        et.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        et.setBackground(rounded(CARD_SUNKEN, BORDER, 12, ctx));
        return et;
    }

    public static TextView badge(Context ctx, String text, int textColor, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        tv.setBackground(rounded(bgColor, 0, 14, ctx));
        return tv;
    }

    public static LinearLayout.LayoutParams matchWrap(int topMarginDp, Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, topMarginDp);
        return lp;
    }

    public static String friendlyTime(String iso) {
        if (iso == null || iso.trim().isEmpty()) return "";
        ZoneId zone = ZoneId.systemDefault();
        try {
            ZonedDateTime saved = Instant.parse(iso.trim()).atZone(zone);
            LocalDate date = saved.toLocalDate();
            LocalDate today = LocalDate.now(zone);
            String day = date.equals(today) ? "Today"
                    : date.equals(today.minusDays(1)) ? "Yesterday"
                    : saved.format(DateTimeFormatter.ofPattern(
                            today.getYear() == date.getYear() ? "d MMM" : "d MMM yyyy", Locale.ENGLISH));
            return day + " at " + saved.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH));
        } catch (java.time.DateTimeException invalidSavedDate) {
            return "";
        }
    }

    public static String formatTimestamp(String iso) {
        if (iso == null || iso.trim().isEmpty()) return "Unknown time";
        try {
            return DISPLAY_TIME.format(Instant.parse(iso.trim()));
        } catch (Exception ignored) {
            return iso;
        }
    }
}
