package org.listener.capture;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.view.*;
import android.widget.*;

/** Shared look for the app's screens. */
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

    /** The app reopens on whichever screen was used last, so each one catches up. */
    @Override protected void onResume() {
        super.onResume();
        try {
            Arrival.recover(this);
            CompanionJob.hourly(this);
            CompanionJob.soon(this);
            Alerts.run(this);
        } catch (IllegalStateException e) { /* Each screen explains a store it cannot open. */ }
    }

    private static final Object[][] TABS = {{"Today", MainActivity.class, R.drawable.today},
            {"Remember", RememberActivity.class, R.drawable.remember}, {"Places", PlacesActivity.class, R.drawable.place},
            {"Listener", ListenerActivity.class, R.drawable.wave}, {"Settings", SettingsActivity.class, R.drawable.settings}};

    /** The five screens, always one tap apart. */
    private LinearLayout tabs() {
        LinearLayout bar = box(null, true, 0);
        bar.setBackgroundColor(0xfffcfcf8);
        for (Object[] tab : TABS) {
            boolean here = tab[1] == getClass();
            LinearLayout one = new LinearLayout(this);
            one.setOrientation(LinearLayout.VERTICAL);
            one.setGravity(Gravity.CENTER);
            one.setMinimumHeight(dp(60));
            ImageView icon = new ImageView(this);
            icon.setImageResource((Integer) tab[2]);
            icon.setColorFilter(here ? PINE : GRAY);
            icon.setBackground(here ? shape(MINT, 16) : null);
            icon.setPadding(dp(16), dp(4), dp(16), dp(4));
            one.addView(icon, new LinearLayout.LayoutParams(-2, dp(30)));
            TextView label = new TextView(this);
            label.setText((String) tab[0]);
            label.setTextSize(12);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(1);
            label.setTextColor(here ? PINE : GRAY);
            if (here) strong(label);
            one.addView(label);
            one.setContentDescription((String) tab[0]);
            one.setSelected(here);
            one.setOnClickListener(v -> {
                if (here) return;
                startActivity(new Intent(this, (Class<?>) tab[1]).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            });
            bar.addView(one, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return bar;
    }

    LinearLayout card(LinearLayout page) {
        LinearLayout card = box(page, false, 16);
        card.setPadding(dp(18), dp(16), dp(18), dp(14));
        card.setBackground(shape(0xffffffff, 22));
        return card;
    }
    TextView title(LinearLayout page, String name) {
        TextView t = text(page, name, 30, PINE, 0);
        t.setTypeface(Typeface.SERIF);
        t.setAccessibilityHeading(true);
        return t;
    }
    Switch toggle(LinearLayout page, String name, boolean on, int top, CompoundButton.OnCheckedChangeListener action) {
        Switch s = new Switch(this);
        s.setText(name);
        s.setTextSize(17);
        s.setTextColor(INK);
        s.setMinHeight(dp(48));
        s.setChecked(on);
        s.setOnCheckedChangeListener(action);
        add(page, s, top);
        return s;
    }

    /** A scrolling page above the tabs that stays clear of the system bars and the keyboard. */
    LinearLayout page() {
        getWindow().setDecorFitsSystemWindows(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        ScrollView scroll = new ScrollView(this);
        LinearLayout tabs = tabs();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int keys = insets.getInsets(WindowInsets.Type.ime()).bottom;
            v.setPadding(i.left, i.top, i.right, keys);
            tabs.setPadding(0, dp(2), 0, i.bottom);
            tabs.setVisibility(keys > 0 ? View.GONE : View.VISIBLE);
            return insets;
        });
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(tabs, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout page = box(null, false, 0);
        page.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(page);
        setContentView(root);
        return page;
    }

    /** The full page opens in the browser, which does its own sign-in. */
    void web(String address) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address))); }
        catch (ActivityNotFoundException e) { toast("No browser is installed"); }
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
