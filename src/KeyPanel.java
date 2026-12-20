package dev.spellmeout.ime;

import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

/** The visible key faces are inset, but adjacent touch targets meet at their edges. */
final class KeyPanel extends LinearLayout {
    static final int LETTERS = 0, SYMBOLS = 1, MORE = 2, NUMBERS = 3, EMOJI = 4;
    private static final int BASE = 0xff36393f, BAR = 0xff292c31, PILL = 0xff565a60;
    private static final int INK = 0xfffdfdfd, MUTED = 0xffc7c9cd, HINT = 0xffafb1b6;
    private static final int ACCENT = 0xff6199f5;
    private static final int MATCH = LayoutParams.MATCH_PARENT;
    private final Keyboard keyboard;
    private final int keyHeight, barHeight, margin;
    private final float scale;
    private static final int VISIBLE_WORDS = 3;
    private final TextView[] candidates = new TextView[Predictor.MAX_SUGGESTIONS];
    private String[] offered;
    private ImageView expand;
    private LinearLayout grid;
    private final ArrayList<TextView> letters = new ArrayList<>();
    private ImageView shiftKey;
    private boolean ru;
    private String enterIcon, enterLabel;
    private final KeyTouches touches;
    private boolean upper, glideEnabled;

    KeyPanel(Keyboard keyboard) {
        super(keyboard);
        this.keyboard = keyboard;
        Configuration config = getResources().getConfiguration();
        // Scale the portrait layout with the width of the phone. Cap the height
        // in landscape or split screen so the editor still has room above it.
        scale = Math.max(.90f, Math.min(1.05f, config.screenWidthDp / 410f));
        keyHeight = Math.min(px(55.5f), dp(Math.max(34, config.screenHeightDp * .102f)));
        barHeight = Math.min(px(41.8f), keyHeight);
        margin = px(2.2f);
        touches = new KeyTouches(this, keyboard, keyHeight, margin);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setOrientation(VERTICAL);
        setBackgroundColor(BASE);
        setPadding(0, 0, 0, px(8));
        setMotionEventSplittingEnabled(true);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int px(float value) {
        return dp(value * scale);
    }

    void show(boolean russian, int mode, boolean shift, boolean caps, boolean predictions,
              boolean numericField, int action) {
        cancelTouches();
        removeAllViews();
        grid = null;
        expand = null;
        offered = null;
        glideEnabled = predictions && mode == LETTERS;
        upper = shift;
        letters.clear();
        Arrays.fill(candidates, null);
        shiftKey = null;
        ru = russian;
        enterIcon = action == EditorInfo.IME_ACTION_SEARCH ? "search" :
                action == EditorInfo.IME_ACTION_DONE ? "done" :
                action == EditorInfo.IME_ACTION_NEXT || action == EditorInfo.IME_ACTION_GO ||
                action == EditorInfo.IME_ACTION_SEND ? "arrow_forward" : "keyboard_return";
        enterLabel = ru ? "Ввод" : "Enter";
        if (predictions) suggestionBar(false);
        switch (mode) {
            case LETTERS: letterRows(shift, caps); break;
            case EMOJI: emojiRows(); break;
            case NUMBERS: numberRows(numericField); return;
            default: symbolRows(mode == MORE);
        }
        bottomRow(mode);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(keyboard);
        row.setMotionEventSplittingEnabled(true);
        row.setPadding(margin, 0, margin, 0);
        addView(row, MATCH, keyHeight);
        return row;
    }

    private void letterRows(boolean shift, boolean caps) {
        LinearLayout first = row();
        LinearLayout second = row();
        LinearLayout third = row();
        float side = ru ? 1f : 1.5f;
        shiftKey = icon(third, "shift", "shift", ru ? "Регистр" : "Shift", side, 26);
        if (ru) {
            characters(first, "йцукенгшщзх", "1234ё67890/");
            characters(second, "фывапролджэ", "@#₽_&-+()\\=");
            characters(third, "ячсмитьбю", "*\"':;!ъ?%");
        } else {
            characters(first, "qwertyuiop", "1234567890");
            gap(second, .5f);
            characters(second, "asdfghjkl", "@#$_&-+()");
            gap(second, .5f);
            characters(third, "zxcvbnm", "*\"':;!?");
        }
        delete(third, side);
        changeCase(shift, caps);
    }

    private void symbolRows(boolean more) {
        characters(row(), more ? "~`|•√π÷×§∆" : "1234567890", null);
        characters(row(), more ? (ru ? "£€$¢^°={}\\" : "£€₽¢^°={}\\")
                : (ru ? "@#₽_&-+()/" : "@#$_&-+()/"), null);
        LinearLayout third = row();
        label(third, "more", more ? "?123" : "=\\<", 1.5f, 14, MUTED);
        characters(third, more ? "%©®<>[]" : "*\"':;!?", null);
        delete(third, 1.5f);
    }

    private void emojiRows() {
        // A small fixed palette. No recent-items store or clipboard.
        for (String line : new String[]{"🙂😀😄😂🤣😊😉😍", "😎🤔🙃😅😭😢😮😡", "👍👎👌🙏👏🔥🎉💙"}) {
            LinearLayout row = row();
            for (int i = 0; i < line.length();) {
                int next = line.offsetByCodePoints(i, 1);
                String emoji = line.substring(i, next);
                label(row, emoji, emoji, 1, 21, INK);
                i = next;
            }
        }
    }

    private void bottomRow(int mode) {
        LinearLayout row = row();
        switchKey(row, mode == LETTERS);
        if (mode == LETTERS) {
            Letter comma = new Letter(",", null);
            comma.smile = drawable("sentiment_satisfied", MUTED);
            addKey(row, comma, ",", 1);
            icon(row, "lang", "language", ru ? "English" : "Русский", 1, 19.5f)
                    .setOnLongClickListener(v -> { keyboard.showPicker(); return true; });
        } else {
            label(row, ",", ",", 1, 21, INK);
            if (mode == EMOJI) {
                delete(row, 1);
            } else {
                TextView pad = label(row, "numbers", "1 2\n3 4", 1, 10.5f, MUTED);
                pad.setSingleLine(false);
                pad.setLines(2);
                pad.setLineSpacing(0, .90f);
                pad.setContentDescription(ru ? "Цифровая панель" : "Number pad");
            }
        }
        TextView space = label(row, " ", ru ? "Русский" : "QWERTY", 4, 10.5f, INK);
        space.setContentDescription(ru ? "Пробел" : "Space");
        space.setBackground(pill(PILL));
        label(row, ".", ".", 1, 21, INK);
        enter(row);
    }

    private void switchKey(LinearLayout row, boolean letters) {
        TextView mode = label(row, "symbols", letters ? "?123" : ru ? "АБВ" : "ABC", 1.5f, 14, MUTED);
        mode.setBackground(pill(PILL));
    }

    private void numberRows(boolean numericField) {
        LinearLayout pad = new LinearLayout(keyboard);
        pad.setPadding(margin, 0, margin, 0);
        addView(pad, MATCH, keyHeight * 3);
        LinearLayout left = column(pad, 1.5f);
        String ops = "+-*/";
        for (int i = 0; i < ops.length(); i++) {
            String op = ops.substring(i, i + 1);
            label(left, op, op, 1, 14, MUTED).setPadding(0, px(10), 0, 0);
        }
        divider(pad, keyHeight * 3 - px(16));
        LinearLayout digits = column(pad, 7);
        for (String group : new String[]{"123", "456", "789"}) {
            LinearLayout row = new LinearLayout(keyboard);
            digits.addView(row, MATCH, keyHeight);
            for (int i = 0; i < 3; i++) {
                String n = group.substring(i, i + 1);
                label(row, n, n, 1, 23.5f, INK).setPadding(0, px(12), 0, 0);
            }
        }
        divider(pad, keyHeight * 3 - px(16));
        LinearLayout right = column(pad, 1.5f);
        label(right, "%", "%", 1, 17, MUTED).setPadding(0, px(12), 0, 0);
        icon(right, " ", "space_bar", ru ? "Пробел" : "Space", 1, 19);
        delete(right, 1);
        LinearLayout bottom = row();
        if (numericField) label(bottom, "#", "#", 1.5f, 18, MUTED);
        else switchKey(bottom, false);
        label(bottom, ",", ",", 1, 21, INK);
        if (numericField) label(bottom, ":", ":", 1.15f, 18, MUTED);
        else label(bottom, "numbers", "!?#", 1.15f, 14, MUTED);
        label(bottom, "0", "0", 2.7f, 23.5f, INK);
        label(bottom, "=", "=", 1.15f, 17, MUTED);
        label(bottom, ".", ".", 1, 21, INK);
        enter(bottom);
    }

    private LinearLayout column(LinearLayout parent, float weight) {
        LinearLayout column = new LinearLayout(keyboard);
        column.setOrientation(VERTICAL);
        parent.addView(column, new LayoutParams(0, MATCH, weight));
        return column;
    }

    private void divider(LinearLayout parent, int height) {
        View line = new View(keyboard);
        line.setBackgroundColor(0x20ffffff);
        LayoutParams size = new LayoutParams(dp(.8f), height);
        size.gravity = Gravity.CENTER_VERTICAL;
        parent.addView(line, size);
    }

    // Replace just the toolbar so fingers on other keys keep their touch targets.
    void changeToolbar(boolean shortcuts) {
        collapseCandidates();
        expand = null;
        LinearLayout bar = (LinearLayout) getChildAt(0);
        for (int i = 0; i < bar.getChildCount(); i++) touches.cancel(bar.getChildAt(i));
        removeViewAt(0);
        Arrays.fill(candidates, null);
        suggestionBar(shortcuts);
    }

    private void suggestionBar(boolean shortcuts) {
        LinearLayout bar = new LinearLayout(keyboard);
        bar.setBackgroundColor(BAR);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        addView(bar, 0, new LayoutParams(MATCH, barHeight));
        icon(bar, "menu", "grid_view_filled", ru ? "Раскладки" : "Layouts", 1.06f, 20)
                .setColorFilter(shortcuts ? ACCENT : HINT);
        if (shortcuts) {
            label(bar, "letters", ru ? "АБВ" : "ABC", 2, 14, MUTED);
            label(bar, "punctuation", "?123", 2, 14, MUTED);
            label(bar, "keypad", "123", 2, 14, MUTED);
            icon(bar, "emoji", "sentiment_satisfied", ru ? "Эмодзи" : "Emoji", 2, 20);
            gap(bar, 1.06f);
            return;
        }
        for (int i = 0; i < VISIBLE_WORDS; i++) {
            if (i > 0) divider(bar, px(22));
            candidates[i] = candidate(bar, i, i == 1 ? 2.86f : 2.5f);
        }
        expand = icon(bar, "expandCandidates", "expand", "", 1.06f, 22);
        expand.setOnClickListener(v -> {
            if (v != expand || !v.isEnabled()) return;
            if (grid == null) expandCandidates();
            else collapseCandidates();
        });
        updateToggle();
    }

    private TextView candidate(LinearLayout row, int index, float weight) {
        boolean top = index < VISIBLE_WORDS;
        TextView word = label(row, "candidate" + index, "", weight, 15, top ? 0xffd0d2d5 : INK);
        word.setTypeface(Typeface.DEFAULT);
        word.setEllipsize(TextUtils.TruncateAt.END);
        word.setPadding(px(4), 0, px(4), 0);
        word.setAutoSizeTextTypeUniformWithConfiguration(10, top ? 15 : 16, 1, TypedValue.COMPLEX_UNIT_DIP);
        word.setOnClickListener(v -> {
            if (candidates[index] == v && v.isEnabled()) keyboard.accept(index);
        });
        word.setEnabled(false);
        return word;
    }

    private void updateToggle() {
        if (expand == null) return;
        boolean more = offered != null && offered.length > VISIBLE_WORDS;
        if (!more) touches.cancel(expand);
        expand.setEnabled(more);
        expand.setVisibility(more ? VISIBLE : INVISIBLE);
        expand.setRotation(grid == null ? 0 : 180);
        expand.setColorFilter(grid == null ? MUTED : ACCENT);
        expand.setContentDescription(grid == null ? (ru ? "Ещё подсказки" : "More suggestions")
                : (ru ? "Свернуть подсказки" : "Collapse suggestions"));
    }

    private void expandCandidates() {
        if (offered == null || offered.length <= VISIBLE_WORDS) return;
        cancelTouches();
        // Keep the suggestion strip and bottom controls fixed, with no resize of the IME window.
        for (int i = 1; i < getChildCount() - 1; i++) getChildAt(i).setVisibility(GONE);
        grid = new LinearLayout(keyboard);
        grid.setOrientation(VERTICAL);
        addView(grid, 1, new LayoutParams(MATCH, keyHeight * 3));
        int extra = offered.length - VISIBLE_WORDS;
        int rows = Math.min(3, extra);
        int index = VISIBLE_WORDS;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(keyboard);
            grid.addView(row, new LayoutParams(MATCH, 0, 1));
            int columns = (offered.length - index + rows - r - 1) / (rows - r);
            for (int c = 0; c < columns; c++) {
                if (c > 0) divider(row, Math.min(px(24), keyHeight / 2));
                TextView word = candidate(row, index, 1);
                word.setText(offered[index]);
                word.setEnabled(true);
                candidates[index++] = word;
            }
        }
        updateToggle();
    }

    void collapseCandidates() {
        if (grid == null) return;
        for (int i = VISIBLE_WORDS; i < candidates.length; i++) {
            if (candidates[i] != null) touches.cancel(candidates[i]);
            candidates[i] = null;
        }
        removeView(grid);
        grid = null;
        for (int i = 1; i < getChildCount() - 1; i++) getChildAt(i).setVisibility(VISIBLE);
        updateToggle();
    }

    void display(String[] words) {
        if (words != offered) collapseCandidates();
        offered = words;
        for (int i = 0; i < VISIBLE_WORDS; i++) {
            if (candidates[i] == null) continue;
            boolean available = words != null && i < words.length;
            String next = available ? words[i] : "";
            if (!TextUtils.equals(next, candidates[i].getText())) touches.cancel(candidates[i]);
            candidates[i].setText(next);
            candidates[i].setEnabled(available);
        }
        updateToggle();
    }

    private void gap(LinearLayout parent, float weight) {
        parent.addView(new View(keyboard), new LayoutParams(0, MATCH, weight));
    }

    private void characters(LinearLayout row, String line, String hints) {
        for (int i = 0; i < line.length(); ++i) {
            String key = line.substring(i, i + 1);
            String alt = hints == null ? null : hints.substring(i, i + 1);
            Letter view = new Letter(key, alt);
            if (alt != null) letters.add(view);
            addKey(row, view, key, 1);
        }
    }

    private final class Letter extends TextView {
        final String hint;
        final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        Drawable smile;

        Letter(String key, String hint) {
            super(keyboard);
            this.hint = hint;
            setText(key);
            setGravity(Gravity.CENTER);
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(21.5f));
            setIncludeFontPadding(false);
            setTextColor(INK);
            small.setColor(HINT);
            small.setTextAlign(Paint.Align.CENTER);
            small.setTextSize(px(10));
            small.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override protected void onDraw(Canvas canvas) {
            if (smile != null) {
                int r = px(6), x = getWidth() / 2, y = getHeight() / 2 - px(8);
                smile.setBounds(x - r, y - r, x + r, y + r);
                smile.draw(canvas);
                canvas.translate(0, -px(1));
            }
            super.onDraw(canvas);
            if (hint != null) canvas.drawText(hint, getWidth() * .81f,
                    getHeight() * .25f - (small.ascent() + small.descent()) / 2, small);
        }
    }

    // Keep active touches on other keys alive when switching case.
    void changeCase(boolean shift, boolean caps) {
        if (shiftKey == null) return;
        upper = shift;
        for (TextView view : letters) {
            String key = (String) view.getTag();
            view.setText(shift ? key.toUpperCase(Locale.ROOT) : key);
        }
        shiftKey.setImageDrawable(drawable(caps ? "keyboard_capslock" : shift ? "shift_filled" : "shift",
                shift ? ACCENT : MUTED));
    }

    private TextView label(LinearLayout parent, String tag, String label, float width, float size, int color) {
        TextView view = new TextView(keyboard);
        view.setText(label);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine();
        view.setIncludeFontPadding(false);
        view.setHorizontallyScrolling(false);
        view.setTextColor(color);
        if (label.length() > 1 && !tag.equals(" ")) {
            view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        addKey(parent, view, tag, width);
        return view;
    }

    private Drawable drawable(String name, int color) {
        int id = getResources().getIdentifier("ic_" + name, "drawable", keyboard.getPackageName());
        Drawable drawable = keyboard.getDrawable(id).mutate();
        drawable.setTint(color);
        return drawable;
    }

    private ImageView icon(LinearLayout parent, String tag, String shape, String description,
                           float weight, float size) {
        ImageView view = new ImageView(keyboard);
        view.setContentDescription(description);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageDrawable(drawable(shape, MUTED));
        addKey(parent, view, tag, weight);
        // Preserve the full touch area while sizing just the icon.
        int height = parent.getLayoutParams().height;
        int inset = Math.max(0, ((height > 0 ? height : keyHeight) - px(size)) / 2);
        int offset = parent.getOrientation() == VERTICAL ? Math.min(px(6), inset) : 0;
        view.setPadding(0, inset + offset, 0, inset - offset);
        return view;
    }

    private void delete(LinearLayout parent, float width) {
        icon(parent, "delete", "backspace", ru ? "Удалить" : "Delete", width, 24);
    }

    private void enter(LinearLayout parent) {
        ImageView enter = icon(parent, "enter", enterIcon, enterLabel, 1.5f, 24);
        enter.setColorFilter(INK);
        int inset = enter.getPaddingTop();
        enter.setBackground(pill(ACCENT));
        enter.setPadding(0, inset, 0, inset);
    }

    private Drawable pill(int fill) {
        return keyFace(fill, px(3), Math.max(0, (keyHeight - px(34)) / 2));
    }

    private Drawable keyFace(int fill, int horizontal, int vertical) {
        StateListDrawable states = new StateListDrawable();
        int held = fill == ACCENT ? 0xff4076cf : fill == PILL ? 0xff41454c : 0xff505965;
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(held));
        states.addState(new int[0], rounded(fill));
        return new InsetDrawable(states, horizontal, vertical, horizontal, vertical);
    }

    private Drawable rounded(int color) {
        GradientDrawable face = new GradientDrawable();
        face.setCornerRadius(keyHeight);
        face.setColor(color);
        return face;
    }

    private void addKey(LinearLayout parent, View view, String tag, float weight) {
        view.setTag(tag);
        view.setBackground(keyFace(Color.TRANSPARENT, px(1), px(2)));
        view.setPadding(0, 0, 0, 0);
        view.setOnClickListener(v -> keyboard.press(tag));
        view.setOnTouchListener(touches);
        // Keep a useful default for accessibility services invoking long-click directly.
        if (alternatives(view).length > 0) {
            view.setOnLongClickListener(v -> {
                keyboard.press(alternatives(v)[0]);
                return true;
            });
        }
        parent.addView(view, parent.getOrientation() == VERTICAL ?
                new LayoutParams(MATCH, 0, weight) : new LayoutParams(0, MATCH, weight));
    }

    String[] alternatives(View key) {
        Letter letter = key instanceof Letter ? (Letter) key : null;
        String hint = letter == null ? null : letter.smile != null ? "emoji" : letter.hint;
        return Glyphs.options((String) key.getTag(), hint, ru, upper);
    }

    boolean canGlide(View key) {
        return glideEnabled && key instanceof Letter && ((Letter) key).hint != null;
    }

    int columns() { return ru ? 11 : 10; }

    // Hide obscured labels as a whole, including their corner hints. Otherwise a popup
    // over a staggered row can leave half a letter visible on either side.
    void clearUnderPopup(Canvas canvas, Paint paint, float left, float y, float right) {
        for (int i = 0; i < getChildCount(); i++) {
            LinearLayout row = (LinearLayout) getChildAt(i);
            if (row.getVisibility() != VISIBLE || y < row.getTop() || y >= row.getBottom()) continue;
            if (row == grid) {
                // Only bottom-row punctuation can open a popup while suggestions are expanded.
                View last = grid.getChildAt(grid.getChildCount() - 1);
                paint.setColor(BASE);
                canvas.drawRect(0, grid.getTop() + last.getTop(), getWidth(), grid.getBottom(), paint);
                return;
            }
            if (row.getHeight() > keyHeight) continue;
            if (row.getBackground() != null) {
                paint.setColor(BAR);
                canvas.drawRect(0, row.getTop(), getWidth(), row.getBottom(), paint);
                return;
            }
            paint.setColor(BASE);
            for (int j = 0; j < row.getChildCount(); j++) {
                View key = row.getChildAt(j);
                if (key.getRight() - px(2) > left && key.getLeft() + px(2) < right)
                    canvas.drawRect(key.getLeft(), row.getTop(), key.getRight(), row.getBottom(), paint);
            }
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        touches.draw(canvas);
    }

    void cancelTouches() {
        touches.cancel();
    }

    @Override protected void onDetachedFromWindow() {
        cancelTouches();
        super.onDetachedFromWindow();
    }
}
