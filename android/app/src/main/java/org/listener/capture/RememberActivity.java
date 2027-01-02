package org.listener.capture;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.*;
import org.json.JSONObject;

/** Write something down before it is gone. Saved here first, then sent when Saturday is in reach. */
public final class RememberActivity extends Screen {
    private static final String[][] KINDS = {{"thought", "Thought"}, {"moment", "Moment"}, {"task", "Task"},
            {"preference", "Preference"}, {"prayer", "Prayer"}};
    private static final String[] HELP = {"Goes to your private notebook.", "Goes to Little moments, with no reminders.",
            "Goes on today’s list.", "Waits in your notebook. It reaches Commonplace only if you approve it there.",
            "Goes to your prayer notes."};
    private EditText text, person;
    private TextView help, waiting;
    private Button notebook;
    private final Button[] chips = new Button[KINDS.length];
    private int kind;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = page();
        title(page, "Remember");
        kind = saved == null ? 0 : saved.getInt("kind");
        text = new EditText(this);
        text.setId(android.R.id.edit);            // keeps an unfinished note through a rotation
        text.setHint("What do you want to remember?");
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        text.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        text.setMinLines(4);
        text.setGravity(Gravity.TOP);
        text.setTextSize(18);
        text.setPadding(dp(16), dp(14), dp(16), dp(14));
        text.setBackground(shape(0xffffffff, 20));
        add(page, text, 14);
        LinearLayout row = box(page, true, 12);
        for (int i = 0; i < KINDS.length; i++) {
            if (i == 3) row = box(page, true, 8);
            int at = i;
            chips[i] = button(row, KINDS[i][1], 0xffe7eee6, PINE, v -> choose(at));
        }
        help = text(page, "", 14, GRAY, 10);
        person = field(page, "Who is it about? (optional)", InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        person.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        button(box(page, true, 16), "Save", PINE, PAPER, v -> save());
        waiting = text(page, "", 13, GRAY, 12);
        notebook = button(box(page, true, 12), "Open full notebook", 0xffe7eee6, PINE, v -> {
            String saturday = PlaceStore.load(this).saturday;
            if (!saturday.isEmpty()) web(saturday + "/notebook");
        });
        choose(kind);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("kind", kind);
    }
    @Override protected void onResume() { super.onResume(); count(); }

    private void choose(int at) {
        kind = at;
        for (int i = 0; i < chips.length; i++) {
            chips[i].setBackground(shape(i == at ? PINE : 0xffe7eee6, 27));
            chips[i].setTextColor(i == at ? PAPER : PINE);
            chips[i].setSelected(i == at);
        }
        help.setText(HELP[at]);
        if (person != null) person.setVisibility(KINDS[at][0].equals("task") ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    private void save() {
        String words = text.getText().toString().trim();
        if (words.isEmpty()) { toast("Write something first"); return; }
        boolean task = KINDS[kind][0].equals("task");
        if (task && words.length() > 180) { toast("Keep a task under 180 characters"); return; }
        try {
            DayStore.edit(this, s -> s.note(KINDS[kind][0], task ? "" : person.getText().toString().trim(), words));
            CompanionJob.soon(this);
            text.getText().clear();
            person.getText().clear();
            toast("Saved");
        } catch (IllegalStateException e) { toast("Not saved. Sync the notes already waiting, then try again."); }
        count();
    }

    private void count() {
        try {
            int n = DayStore.load(this).notes.size();
            boolean linked = !PlaceStore.load(this).saturday.isEmpty();
            notebook.setVisibility(linked ? android.view.View.VISIBLE : android.view.View.GONE);
            waiting.setText(n == 0 ? linked ? "" : "Notes stay encrypted on this phone until you connect Saturday in Settings."
                    : n + (n == 1 ? " note" : " notes") + " encrypted here, waiting for Saturday.");
        } catch (IllegalStateException e) { notebook.setVisibility(android.view.View.GONE); waiting.setText("Notes could not be opened on this phone."); }
    }
}
