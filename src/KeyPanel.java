package dev.spellmeout.ime;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Locale;

/** Four rows of keys with full-width hit targets, including the visual gaps. */
final class KeyPanel extends LinearLayout {
    static final int LETTERS = 0, SYMBOLS = 1, MORE = 2, NUMBERS = 3;
    private static final int BASE = 0xff16191f, KEY = 0xff353942, SPECIAL = 0xff262b34;
    private static final int INK = 0xfff4f6fb, MUTED = 0xffc7cfdf, ACCENT = 0xffa9ceff;
    private final Keyboard keyboard;
    private final int keyHeight;
    private final TextView[] candidates = new TextView[3];
    private final ArrayList<TextView> letters = new ArrayList<>();
    private Icon shiftKey;
    private LinearLayout row;
    private boolean ru;
    private String enterIcon, enterLabel;
    private View repeating;

    KeyPanel(Keyboard keyboard) {
        super(keyboard);
        this.keyboard = keyboard;
        int height = getResources().getConfiguration().screenHeightDp;
        keyHeight = dp(Math.min(56, Math.max(34, height / 8)));
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setOrientation(VERTICAL);
        setBackgroundColor(BASE);
        setPadding(dp(3), dp(3), dp(3), dp(5));
        setMotionEventSplittingEnabled(true);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    void show(boolean russian, int mode, boolean shift, boolean caps, boolean predictions, int action) {
        cancelRepeat();
        removeAllViews();
        letters.clear();
        shiftKey = null;
        ru = russian;
        enterIcon = action == EditorInfo.IME_ACTION_SEARCH ? "search" :
                action == EditorInfo.IME_ACTION_DONE ? "done" :
                action == EditorInfo.IME_ACTION_NEXT || action == EditorInfo.IME_ACTION_GO ||
                action == EditorInfo.IME_ACTION_SEND ? "forward" : "return";
        enterLabel = ru ? "Ввод" : "Enter";
        if (predictions) suggestionBar();
        if (mode == NUMBERS) {
            numberRows();
            return;
        }
        if (mode == LETTERS) {
            String[] lines = ru ? new String[]{"йцукенгшщзхъ", "фывапролджэ", "ячсмитьбюё"}
                                : new String[]{"qwertyuiop", "asdfghjkl", "zxcvbnm"};
            startRow();
            characters(lines[0], shift);
            startRow();
            gap(.5f);
            characters(lines[1], shift);
            gap(.5f);
            startRow();
            shiftKey = icon("shift", "shift", ru ? "Регистр" : "Shift", ru ? 1.15f : 1.5f, shift);
            shiftKey.locked = caps;
            characters(lines[2], shift);
        } else {
            startRow();
            characters(mode == SYMBOLS ? "1234567890" : "~`|•√π÷×§∆", false);
            startRow();
            characters(mode == SYMBOLS ? "@#₽%&-+()" : "£€¥¢^°={}\\", false);
            startRow();
            text("more", mode == SYMBOLS ? "=\\<" : "123", 1.6f, SPECIAL);
            characters(mode == SYMBOLS ? "!?/'\":;" : "_$<>[]*", false);
        }
        icon("delete", "delete", ru ? "Удалить" : "Delete", ru && mode == LETTERS ? 1.15f : 1.5f, false);
        startRow();
        text("symbols", mode == LETTERS ? "?123" : ru ? "АБВ" : "ABC", 1.65f, SPECIAL);
        text("lang", ru ? "EN" : "RU", 1.25f, SPECIAL).setOnLongClickListener(v -> {
            keyboard.showPicker();
            return true;
        });
        text(",", ",", 1, KEY).setOnLongClickListener(v -> {
            keyboard.press("'");
            return true;
        });
        TextView space = text(" ", ru ? "Русский" : "English", 3.9f, KEY);
        space.setContentDescription(ru ? "Пробел" : "Space");
        text(".", ".", 1, KEY);
        icon("enter", enterIcon, enterLabel, 1.65f, true);
    }

    private void numberRows() {
        for (String line : new String[]{"123-", "456+", "789/", ",0."}) {
            startRow();
            characters(line, false);
            switch (line.charAt(0)) {
                case '1': icon("delete", "delete", ru ? "Удалить" : "Delete", 1.3f, false); break;
                case '4': text(":", ":", 1.3f, SPECIAL); break;
                case '7': text("#", "#", 1.3f, SPECIAL); break;
                default:
                    text("*", "*", 1, KEY);
                    icon("enter", enterIcon, enterLabel, 1.3f, true);
            }
        }
    }

    private void startRow() {
        row = new LinearLayout(keyboard);
        row.setMotionEventSplittingEnabled(true);
        addView(row, LayoutParams.MATCH_PARENT, keyHeight);
    }

    private void gap(float width) {
        row.addView(new View(keyboard), new LayoutParams(0, LayoutParams.MATCH_PARENT, width));
    }

    private void suggestionBar() {
        row = new LinearLayout(keyboard);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row, LayoutParams.MATCH_PARENT, Math.min(dp(44), keyHeight));
        for (int i = 0; i < candidates.length; i++) {
            if (i > 0) {
                View line = new View(keyboard);
                line.setBackgroundColor(0xff3d414b);
                row.addView(line, dp(1), dp(18));
            }
            final int index = i;
            TextView word = candidates[i] = new TextView(keyboard);
            word.setTag("candidate" + i);
            word.setGravity(Gravity.CENTER);
            word.setSingleLine(true);
            word.setHorizontallyScrolling(false);
            word.setEllipsize(TextUtils.TruncateAt.END);
            word.setPadding(dp(5), 0, dp(5), 0);
            word.setTextColor(i == 0 ? ACCENT : INK);
            word.setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, TypedValue.COMPLEX_UNIT_DIP);
            word.setOnClickListener(v -> keyboard.accept(index));
            word.setBackground(background(BASE));
            word.setEnabled(false);
            row.addView(word, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        }
    }

    void display(String[] words) {
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i] == null) continue;
            boolean available = words != null && i < words.length;
            candidates[i].setText(available ? words[i] : "");
            candidates[i].setEnabled(available);
        }
    }

    private void characters(String line, boolean capital) {
        for (int i = 0; i < line.length(); ++i) {
            String key = line.substring(i, i + 1);
            TextView view = text(key, capital ? key.toUpperCase(Locale.ROOT) : key, 1f, KEY);
            if (Character.isLetter(line.charAt(i))) letters.add(view);
        }
    }

    // Keep active touches on other keys alive when switching case.
    void changeCase(boolean shift, boolean caps) {
        if (shiftKey == null) return;
        for (TextView view : letters) {
            String key = (String) view.getTag();
            view.setText(shift ? key.toUpperCase(Locale.ROOT) : key);
        }
        shiftKey.locked = caps;
        shiftKey.stroke.setColor(shift ? BASE : INK);
        shiftKey.setBackground(background(shift ? ACCENT : SPECIAL));
    }

    private TextView text(String tag, String label, float width, int color) {
        TextView view = new TextView(keyboard);
        view.setText(label);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine();
        view.setHorizontallyScrolling(false);
        view.setTextColor(color == SPECIAL || tag.equals(" ") ? MUTED : INK);
        if (label.length() > 1) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int size = label.length() > 1 ? 14 : 22;
        view.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_DIP);
        addKey(view, tag, width, color);
        return view;
    }

    private Icon icon(String tag, String shape, String description, float width, boolean accent) {
        Icon view = new Icon(shape, accent ? BASE : INK);
        view.setContentDescription(description);
        addKey(view, tag, width, accent ? ACCENT : SPECIAL);
        if (tag.equals("delete")) view.setOnTouchListener(this::handleDelete);
        return view;
    }

    private InsetDrawable background(int color) {
        GradientDrawable face = new GradientDrawable();
        face.setCornerRadius(dp(7));
        face.setColor(color);
        RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x55ffffff), face, null);
        return new InsetDrawable(ripple, dp(2), dp(3), dp(2), dp(3));
    }

    private void addKey(View view, String tag, float width, int color) {
        view.setTag(tag);
        view.setBackground(background(color));
        view.setPadding(0, 0, 0, 0);
        view.setOnClickListener(v -> keyboard.press(tag));
        row.addView(view, new LayoutParams(0, LayoutParams.MATCH_PARENT, width));
    }

    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (repeating == null) return;
            keyboard.press("delete");
            if (repeating != null) postDelayed(this, 65);
        }
    };

    private boolean handleDelete(View key, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelRepeat();
                repeating = key;
                key.setPressed(true);
                key.performClick();
                if (repeating != null) postDelayed(repeat, 385);
                break;
            case MotionEvent.ACTION_MOVE:
                if (event.getX() < 0 || event.getX() > key.getWidth() ||
                        event.getY() < 0 || event.getY() > key.getHeight()) cancelRepeat();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                cancelRepeat();
                break;
        }
        return true;
    }

    void cancelRepeat() {
        removeCallbacks(repeat);
        if (repeating != null) repeating.setPressed(false);
        repeating = null;
    }

    @Override protected void onDetachedFromWindow() {
        cancelRepeat();
        super.onDetachedFromWindow();
    }

    /** Draw controls ourselves so even fonts without keyboard symbols work. */
    private final class Icon extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean locked;

        Icon(String shape, int color) {
            super(keyboard);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.8f);
            stroke.setColor(color);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            switch (shape) {
                case "delete":
                    path.moveTo(2, 12); path.lineTo(8, 4.5f); path.lineTo(22, 4.5f);
                    path.lineTo(22, 19.5f); path.lineTo(8, 19.5f); path.close();
                    path.moveTo(12, 9.5f); path.lineTo(17, 14.5f);
                    path.moveTo(17, 9.5f); path.lineTo(12, 14.5f);
                    break;
                case "shift":
                    path.moveTo(12, 3); path.lineTo(3, 13); path.lineTo(8, 13);
                    path.lineTo(8, 18); path.lineTo(16, 18); path.lineTo(16, 13);
                    path.lineTo(21, 13); path.close();
                    break;
                case "search":
                    path.addCircle(10, 10, 6.5f, Path.Direction.CW);
                    path.moveTo(15, 15); path.lineTo(21, 21);
                    break;
                case "done":
                    path.moveTo(4, 12); path.lineTo(10, 18); path.lineTo(20, 6);
                    break;
                case "forward":
                    path.moveTo(4, 12); path.lineTo(20, 12);
                    path.moveTo(14, 6); path.lineTo(20, 12); path.lineTo(14, 18);
                    break;
                default:
                    path.moveTo(20, 5); path.lineTo(20, 14); path.lineTo(4, 14);
                    path.moveTo(9, 9); path.lineTo(4, 14); path.lineTo(9, 19);
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            float scale = Math.min(dp(24), Math.min(getWidth(), getHeight()) * .8f) / 24f;
            canvas.translate(getWidth() / 2f - 12 * scale, getHeight() / 2f - 12 * scale);
            canvas.scale(scale, scale);
            canvas.drawPath(path, stroke);
            if (locked) canvas.drawLine(8, 21, 16, 21, stroke);
        }
    }
}
