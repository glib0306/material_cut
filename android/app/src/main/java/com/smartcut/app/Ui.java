package com.smartcut.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;

/** Small programmatic UI toolkit: touch-friendly fields, buttons, cards, tables and dialogs. */
public final class Ui {
    // Desktop "Modern (blue)" theme (desktop/src/renderer/styles.css)
    public static final int NAVY_900 = 0xFF071D42;
    public static final int NAVY_800 = 0xFF0B2A5B;
    public static final int NAVY_700 = 0xFF12408A;
    public static final int PRIMARY = 0xFF1565C0;
    public static final int BLUE_500 = 0xFF1E88E5;
    public static final int BLUE_100 = 0xFFE3EFFF;
    public static final int BLUE_50 = 0xFFF1F6FD;
    public static final int GREEN = 0xFF16A34A;
    public static final int GREEN_700 = 0xFF15803D;
    public static final int ERROR = 0xFFDC2626;
    public static final int WARN = 0xFFB45309;
    public static final int INK = 0xFF0F1C2E;
    public static final int INK_2 = 0xFF334155;
    public static final int MUTED = 0xFF64748B;
    public static final int LINE = 0xFFD9E2EE;
    /** Tag on views made by {@link #title}, used by the page grouping in BaseFragment. */
    public static final String TITLE_TAG = "smartcut.title";

    public static final int NUMBER = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    public static final int INTEGER = InputType.TYPE_CLASS_NUMBER;
    public static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;

    private Ui() {}

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static LinearLayout vbox(Context c, int padDp) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, padDp);
        l.setPadding(p, p, p, p);
        return l;
    }

    public static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    public static TextView text(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(INK);
        t.setPadding(0, dp(c, 2), 0, dp(c, 2));
        return t;
    }

    public static TextView small(Context c, String s) {
        TextView t = text(c, s);
        t.setTextSize(13);
        t.setTextColor(MUTED);
        return t;
    }

    public static TextView title(Context c, String s) {
        TextView t = text(c, s);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(NAVY_800);
        t.setPadding(0, dp(c, 4), 0, dp(c, 6));
        t.setTag(TITLE_TAG);
        return t;
    }

    public static TextView colored(Context c, String s, int color) {
        TextView t = text(c, s);
        t.setTextColor(color);
        return t;
    }

    private static ColorStateList tint(int enabled, int disabled) {
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{disabled, enabled});
    }

    private static void shape(Context c, MaterialButton b) {
        b.setCornerRadius(dp(c, 10));
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setLetterSpacing(0f);
        b.setMinHeight(dp(c, 48));
    }

    /** Primary (blue) button, as the desktop's primary actions. */
    public static MaterialButton button(Context c, String label, View.OnClickListener l) {
        MaterialButton b = new MaterialButton(c);
        b.setText(label);
        shape(c, b);
        b.setBackgroundTintList(tint(PRIMARY, 0xFFB8C7DB));
        b.setTextColor(Color.WHITE);
        b.setOnClickListener(l);
        return b;
    }

    /** Success (green) button: Optimize, Approve, Confirm production. */
    public static MaterialButton green(Context c, String label, View.OnClickListener l) {
        MaterialButton b = button(c, label, l);
        b.setBackgroundTintList(tint(GREEN, 0xFFB7D9C2));
        return b;
    }

    /** Secondary button: white with a light border and dark text. */
    public static MaterialButton outlined(Context c, String label, View.OnClickListener l) {
        MaterialButton b = new MaterialButton(c, null, R.attr.smartcutOutlinedButton);
        b.setText(label);
        shape(c, b);
        b.setBackgroundTintList(ColorStateList.valueOf(Color.WHITE));
        b.setStrokeColor(ColorStateList.valueOf(0xFFC8D4E4));
        b.setStrokeWidth(dp(c, 1));
        b.setTextColor(tint(INK_2, 0xFFA0AEC0));
        b.setRippleColor(ColorStateList.valueOf(BLUE_100));
        b.setOnClickListener(l);
        return b;
    }

    /** A wrapping row of buttons. */
    public static LinearLayout buttonRow(Context c, View... buttons) {
        LinearLayout row = hbox(c);
        for (View b : buttons) {
            LinearLayout.LayoutParams lp = weight(1);
            lp.setMargins(dp(c, 2), 0, dp(c, 2), 0);
            row.addView(b, lp);
        }
        return row;
    }

    public static EditText field(LinearLayout parent, String hint, String value, int inputType) {
        Context c = parent.getContext();
        TextInputLayout til = new TextInputLayout(c);
        til.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        float r = dp(c, 8);
        til.setBoxCornerRadii(r, r, r, r);
        til.setBoxStrokeColor(PRIMARY);
        til.setHintTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Caption);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 4), 0, dp(c, 4));
        til.setLayoutParams(lp);
        TextInputEditText e = new TextInputEditText(til.getContext());
        e.setTextColor(INK);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setSingleLine(inputType != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        if (value != null) e.setText(value);
        til.addView(e);
        parent.addView(til);
        return e;
    }

    /** The outlined box (TextInputLayout) around a field made by {@link #field}, to show or hide it with its label. */
    public static View fieldBox(EditText e) {
        android.view.ViewParent p = e.getParent();
        while (p != null && !(p instanceof TextInputLayout)) p = p.getParent();
        return p != null ? (View) p : e;
    }

    public static CheckBox check(LinearLayout parent, String label, boolean checked) {
        CheckBox cb = new CheckBox(parent.getContext());
        cb.setText(label);
        cb.setChecked(checked);
        cb.setMinHeight(dp(parent.getContext(), 44));
        parent.addView(cb);
        return cb;
    }

    public static Spinner spinner(Context c, List<String> labels, int selected) {
        Spinner s = new Spinner(c);
        ArrayAdapter<String> a = new ArrayAdapter<>(c, android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        if (selected >= 0 && selected < labels.size()) s.setSelection(selected);
        s.setMinimumHeight(dp(c, 48));
        return s;
    }

    public static Spinner labeledSpinner(LinearLayout parent, String label, List<String> labels, int selected) {
        parent.addView(small(parent.getContext(), label));
        Spinner s = spinner(parent.getContext(), labels, selected);
        parent.addView(s);
        return s;
    }

    /** White rounded card on the navy background (desktop .card). */
    public static MaterialCardView card(Context c, View content) {
        MaterialCardView card = new MaterialCardView(c);
        card.setRadius(dp(c, 14));
        card.setCardElevation(dp(c, 3));
        card.setCardBackgroundColor(Color.WHITE);
        card.setUseCompatPadding(true);
        card.addView(content);
        return card;
    }

    /** Card with a title strip and divider, like the desktop side panels ("Sheet details"). */
    public static MaterialCardView titledCard(Context c, String title, View content) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView t = title(c, title);
        t.setTag(null);
        t.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 10));
        t.setBackgroundColor(BLUE_50);
        box.addView(t);
        box.addView(divider(c));
        box.addView(content);
        return card(c, box);
    }

    /** Label left, value right (bold), separated by a hairline: desktop key/value rows. */
    public static LinearLayout statRow(Context c, String label, String value, int valueColor) {
        LinearLayout row = hbox(c);
        row.setPadding(0, dp(c, 7), 0, dp(c, 7));
        TextView l = text(c, label);
        l.setTextColor(INK_2);
        row.addView(l, weight(1));
        TextView v = text(c, value);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(valueColor);
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Small rounded label (DRAFT, APPROVED, valid…). */
    public static TextView badge(Context c, String s, int bg, int fg) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(11);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(fg);
        t.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(c, 6));
        t.setBackground(d);
        return t;
    }

    public static android.graphics.drawable.GradientDrawable rounded(Context c, int fill, int stroke, float radiusDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) d.setStroke(dp(c, 1), stroke);
        return d;
    }

    /** Desktop top-bar tab pill; the active one uses the blue gradient. */
    public static TextView tabPill(Context c, String label, boolean active, View.OnClickListener l) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        t.setMinHeight(dp(c, 40));
        android.graphics.drawable.GradientDrawable d;
        if (active) {
            d = new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF2B8AF0, PRIMARY});
            d.setCornerRadius(dp(c, 10));
            d.setStroke(dp(c, 1), 0xFF7CC0FF);
            t.setTextColor(Color.WHITE);
        } else {
            d = rounded(c, 0x14FFFFFF, 0x1FFFFFFF, 10);
            t.setTextColor(0xFFDBE7FF);
        }
        t.setBackground(d);
        t.setOnClickListener(l);
        return t;
    }

    /** Dark app header with the SmartCut brand (desktop .topbar). Returns the header; {@code right} may be null. */
    public static LinearLayout brandHeader(Context c, View right) {
        LinearLayout bar = hbox(c);
        bar.setPadding(dp(c, 14), dp(c, 10), dp(c, 10), dp(c, 6));
        android.widget.ImageView logo = new android.widget.ImageView(c);
        logo.setImageResource(R.drawable.ic_logo);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));
        LinearLayout brand = new LinearLayout(c);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(c, 10), 0, 0, 0);
        TextView name = new TextView(c);
        name.setText("SmartCut®");
        name.setTextSize(21);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Color.WHITE);
        brand.addView(name);
        TextView sub = new TextView(c);
        sub.setText("Material Cutting Optimizer (Offline)");
        sub.setTextSize(11);
        sub.setTextColor(0xD9FFFFFF);
        brand.addView(sub);
        bar.addView(brand, weight(1));
        if (right != null) bar.addView(right);
        return bar;
    }

    /** Header for secondary screens: back arrow and title on navy. */
    public static LinearLayout backHeader(final Activity a, String title) {
        LinearLayout bar = hbox(a);
        bar.setPadding(dp(a, 6), dp(a, 8), dp(a, 12), dp(a, 8));
        TextView back = new TextView(a);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Color.WHITE);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> a.onBackPressed());
        bar.addView(back, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
        android.widget.ImageView logo = new android.widget.ImageView(a);
        logo.setImageResource(R.drawable.ic_logo);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(a, 28), dp(a, 28)));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(19);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(a, 10), 0, 0, 0);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(t, weight(1));
        return bar;
    }

    /** Heading placed directly on the navy background. */
    public static TextView onDark(TextView t) {
        t.setTextColor(Color.WHITE);
        return t;
    }

    public static String str(EditText e) {
        return e.getText() == null ? "" : e.getText().toString().trim();
    }

    /** Parses a number; empty gives null; invalid input throws a user-readable error naming the field. */
    public static Double num(EditText e, String what) {
        String s = str(e).replace(',', '.');
        if (s.isEmpty()) return null;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException ex) {
            throw new com.smartcut.data.UserError(what + ": \"" + s + "\" is not a number.");
        }
    }

    public static double req(EditText e, String what) {
        Double d = num(e, what);
        if (d == null) throw new com.smartcut.data.UserError(what + " is required.");
        return d;
    }

    /** Horizontally scrollable table with a header row. */
    public static View table(Context c, List<String> headers, List<List<String>> rows) {
        HorizontalScrollView hs = new HorizontalScrollView(c);
        TableLayout t = new TableLayout(c);
        t.setStretchAllColumns(false);
        t.addView(tableRow(c, headers, true));
        for (int i = 0; i < rows.size(); i++) {
            TableRow r = tableRow(c, rows.get(i), false);
            if (i % 2 == 1) r.setBackgroundColor(0xFFF8FAFD);
            t.addView(r);
        }
        hs.addView(t);
        return hs;
    }

    private static TableRow tableRow(Context c, List<String> cells, boolean header) {
        TableRow r = new TableRow(c);
        if (header) r.setBackgroundColor(BLUE_50);
        for (String s : cells) {
            TextView tv = new TextView(c);
            tv.setText(s);
            tv.setTextSize(13);
            tv.setTextColor(header ? INK_2 : INK);
            if (header) tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
            r.addView(tv);
        }
        return r;
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
    }

    public static void message(Context c, String title, String msg) {
        new AlertDialog.Builder(c).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }

    public static void error(Context c, Throwable e) {
        String msg = e.getMessage() != null ? e.getMessage() : e.toString();
        message(c, e instanceof com.smartcut.data.UserError ? "Please check" : "Error", msg);
    }

    public static void confirm(Context c, String title, String msg, String yes, final Runnable onYes) {
        new AlertDialog.Builder(c).setTitle(title).setMessage(msg).setNegativeButton("Cancel", null)
                .setPositiveButton(yes, (d, w) -> onYes.run()).show();
    }

    public interface FormSubmit {
        /** Return true to close the dialog; throw UserError to show a message and keep it open. */
        boolean submit();
    }

    /** A form dialog whose OK button validates before closing. */
    public static AlertDialog form(final Activity a, String title, View content, String ok, final FormSubmit onOk) {
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.addView(content);
        final AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setView(sv).setNegativeButton("Cancel", null).setPositiveButton(ok, null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                if (onOk.submit()) d.dismiss();
            } catch (RuntimeException e) {
                error(a, e);
            }
        }));
        d.show();
        return d;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 1)));
        return v;
    }
}
