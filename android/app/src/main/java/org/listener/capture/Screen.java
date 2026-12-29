package org.listener.capture;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.*;
import android.widget.*;

/** Shared look for Listener's screens. */
abstract class Screen extends Activity {
    static final int PAPER = 0xfff6f6ef, PINE = 0xff123e36, MINT = 0xffb7f2ce,
            GRAY = 0xff546962, INK = 0xff142f28, CLOUD = 0xffdcebe2;

    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    GradientDrawable shape(int color, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(r));
        return d;
    }
    LinearLayout box(LinearLayout parent, boolean row, int top) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        if (parent != null) add(parent, layout, top);
        return layout;
    }
    void add(LinearLayout parent, View child, int top) {
        boolean row = parent.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(row ? 0 : -1, -2, row ? 1 : 0);
        lp.topMargin = dp(top);
        if (row && parent.getChildCount() > 0) lp.leftMargin = dp(8);
        parent.addView(child, lp);
    }
    TextView text(LinearLayout parent, String label, int size, int color, int top) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLineSpacing(dp(2), 1);
        add(parent, t, top);
        return t;
    }
    void strong(TextView v) { v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); }
    Button button(LinearLayout parent, String title, int fill, int ink, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setTextColor(ink);
        b.setBackground(shape(fill, 27));
        b.setMinHeight(dp(52));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(action);
        add(parent, b, 0);
        return b;
    }
    TextView stat(LinearLayout row, String title) {
        LinearLayout col = box(row, false, 0);
        TextView t = text(col, "", 20, INK, 0);
        strong(t);
        text(col, title, 12, GRAY, 2);
        return t;
    }

    /** A scrolling page that stays clear of the system bars. */
    LinearLayout page() {
        getWindow().setDecorFitsSystemWindows(false);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return insets;
        });
        LinearLayout page = box(null, false, 0);
        page.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(page);
        setContentView(scroll);
        return page;
    }

    void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    EditText field(LinearLayout box, String hint, int flags) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setSingleLine();
        edit.setInputType(InputType.TYPE_CLASS_TEXT | flags);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        edit.setSaveEnabled(false);
        add(box, edit, 10);
        return edit;
    }
}
