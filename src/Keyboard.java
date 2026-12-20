package dev.spellmeout.ime;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Offline Russian/English input method. Only the main thread touches the editor. */
public final class Keyboard extends InputMethodService {
    private static final int LIMIT = 64;
    private static final int CAPS = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS |
            InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Predictor[] models = new Predictor[2]; // Owned by the worker.
    private volatile Prediction current;
    private Future<?> pending;
    private Prediction readingStroke;
    private final ArrayDeque<Runnable> afterStroke = new ArrayDeque<>();

    private KeyPanel panel;
    private boolean active, enabled, selected, russian = true, shift, caps;
    private int mode, action, capMode;
    private boolean shortcuts, numericField;
    private long lastShift;

    private EditGesture edit;
    private Undo undo;
    private String noCorrection;
    private String suggestedSpace;

    /** References only the latest editor snapshot. Identity is the cancellation token. */
    private static final class Prediction {
        final String text;
        final boolean ru;
        volatile boolean ready;
        String correction;
        String[] suggestions;
        boolean awaitingSpace;
        int gestureLength;

        Prediction(String text, boolean ru) {
            this.text = text;
            this.ru = ru;
        }
    }

    private static final class Undo {
        final String original, expected;
        final int remove;

        Undo(String original, String expected, int remove) {
            this.original = original;
            this.expected = expected;
            this.remove = remove;
        }
    }

    @Override public View onCreateInputView() {
        panel = new KeyPanel(this);
        render();
        return panel;
    }

    @Override public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        reset();
        selected = info.initialSelStart != info.initialSelEnd;
        enabled = canPredict(info);
        capMode = enabled ? info.inputType & CAPS : 0;
        shift = caps = false;
        lastShift = 0;
        int kind = info.inputType & InputType.TYPE_MASK_CLASS;
        numericField = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE ||
                kind == InputType.TYPE_CLASS_DATETIME;
        mode = numericField ? KeyPanel.NUMBERS : KeyPanel.LETTERS;
        action = (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 ?
                info.imeOptions & EditorInfo.IME_MASK_ACTION : EditorInfo.IME_ACTION_NONE;
        render();
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        active = true;
        render();
        refresh();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        reset();
        super.onFinishInputView(finishingInput);
    }

    @Override public void onFinishInput() {
        reset();
        super.onFinishInput();
    }

    @Override public void onDestroy() {
        reset();
        worker.shutdown();
        super.onDestroy();
    }

    private void reset() {
        active = false;
        readingStroke = null;
        afterStroke.clear();
        invalidatePrediction();
        forgetEdits();
        if (panel != null) panel.cancelTouches();
        edit = null;
        if (!worker.isShutdown()) worker.execute(() -> {
            for (Predictor model : models) if (model != null) model.clear();
        });
    }

    private void forgetEdits() {
        undo = null;
        noCorrection = null;
        suggestedSpace = null;
    }

    static boolean canPredict(EditorInfo info) {
        if ((info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT ||
                (info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 ||
                (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return false;
        switch (info.inputType & InputType.TYPE_MASK_VARIATION) {
            case InputType.TYPE_TEXT_VARIATION_NORMAL:
            case InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE:
            case InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE:
            case InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT:
            case InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT:
                return true;
            default:
                return false; // Includes password, visible password, Web password, email, URI and names.
        }
    }

    @Override public void onUpdateSelection(int oldStart, int oldEnd, int start, int end,
                                             int composingStart, int composingEnd) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, composingStart, composingEnd);
        selected = start != end;
        if (active && enabled) refresh();
    }

    private void render() {
        if (panel == null) return;
        shortcuts = false;
        panel.show(russian, mode, shift, caps, enabled, numericField, action);
        if (current != null && !current.awaitingSpace) panel.display(current.suggestions);
    }

    private void showShortcuts(boolean show) {
        if (!enabled || shortcuts == show) return;
        shortcuts = show;
        panel.changeToolbar(show);
        if (!show && current != null && !current.awaitingSpace) panel.display(current.suggestions);
    }

    private void invalidatePrediction() {
        current = null;
        if (pending != null) pending.cancel(false);
        pending = null;
        if (panel != null) panel.display(null);
    }

    private Predictor modelFor(boolean ru) throws IOException {
        int index = ru ? 0 : 1;
        if (models[index] == null) {
            String name = ru ? "ru" : "en";
            try (InputStream weights = getAssets().open(name + ".bin");
                 InputStream words = getAssets().open(name + ".lex")) {
                models[index] = new Predictor(weights, words);
            }
        }
        return models[index];
    }

    private Prediction predict(String text) {
        if (current != null && current.text.equals(text) && current.ru == russian) return current;
        invalidatePrediction();
        Prediction job = new Prediction(text, russian);
        current = job;
        pending = worker.submit(() -> {
            try {
                Predictor model = modelFor(job.ru);
                if (current != job) return;
                job.correction = model.correct(job.text);
                job.ready = true;
                main.post(() -> finishSpace(job));
                if (current != job) return;
                String[] words = showCorrectionFirst(job.correction, model.suggest(job.text));
                main.post(() -> {
                    if (current != job || job.awaitingSpace) return;
                    job.suggestions = words;
                    if (panel != null) panel.display(words);
                });
            } catch (IOException | RuntimeException error) {
                // An unavailable asset must not break plain text entry or reveal input in logs.
                job.ready = true;
                main.post(() -> finishSpace(job));
            }
        });
        return job;
    }

    // The first slot previews the edit that a press of space would apply.
    private static String[] showCorrectionFirst(String correction, String[] choices) {
        if (correction == null) return choices;
        String[] result = new String[Math.min(Predictor.MAX_SUGGESTIONS, choices.length + 1)];
        result[0] = correction;
        int n = 1;
        for (String word : choices) {
            if (n < result.length && !correction.equals(word)) result[n++] = word;
        }
        return n == result.length ? result : java.util.Arrays.copyOf(result, n);
    }

    private static String suffix(String text) {
        return text.length() <= LIMIT ? text : text.substring(text.length() - LIMIT);
    }

    /** Read no text at all in sensitive fields. Never replace part of a word or a selection. */
    private String context(InputConnection editor) {
        if (!active || !enabled || selected || editor == null) return null;
        CharSequence after = editor.getTextAfterCursor(1, 0);
        if (after == null || (after.length() > 0 && (Character.isLetterOrDigit(after.charAt(0)) ||
                "'’-_".indexOf(after.charAt(0)) >= 0))) return null;
        CharSequence before = editor.getTextBeforeCursor(LIMIT, 0);
        return before == null ? null : suffix(before.toString());
    }

    private static boolean containsAddress(String text) {
        for (int i = text.length() - 1; i >= 0 && !Character.isWhitespace(text.charAt(i)); i--) {
            if ("@_/\\".indexOf(text.charAt(i)) >= 0 || Character.isDigit(text.charAt(i))) return true;
        }
        return false;
    }

    private void refresh() {
        if (readingStroke != null || edit != null) return;
        String text = context(getCurrentInputConnection());
        if (text == null) {
            forgetEdits();
            invalidatePrediction();
            return;
        }
        if (undo != null && !text.equals(undo.expected)) undo = null;
        if (!text.equals(noCorrection)) noCorrection = null;
        if (!text.equals(suggestedSpace)) suggestedSpace = null;
        if (current != null && current.awaitingSpace && text.equals(suffix(current.text + " "))) return;
        if (mode == KeyPanel.LETTERS && capMode != 0 && !caps && lastShift == 0) {
            boolean upper = TextUtils.getCapsMode(text, text.length(), capMode) != 0;
            if (shift != upper) {
                shift = upper;
                if (panel != null) panel.changeCase(shift, caps);
            }
        }
        if (containsAddress(text)) invalidatePrediction();
        else predict(text);
    }

    private static int wordStart(String text) {
        int start = text.length();
        while (start > 0 && Character.isLetter(text.charAt(start - 1))) start--;
        return start;
    }

    private static boolean replace(InputConnection editor, int count, String value) {
        if (!TextUtils.isEmpty(editor.getSelectedText(0))) return false;
        editor.beginBatchEdit();
        try {
            if (count > 0 && !editor.deleteSurroundingText(count, 0)) return false;
            return editor.commitText(value, 1);
        } finally {
            editor.endBatchEdit();
        }
    }

    private boolean applyCorrection(InputConnection editor, Prediction job, boolean alreadySpaced) {
        if (job.correction == null || job.correction.isEmpty()) return false;
        int start = wordStart(job.text);
        String original = job.text.substring(start);
        if (original.isEmpty() || original.equals(job.correction)) return false;
        String value = job.correction + " ";
        if (!replace(editor, original.length() + (alreadySpaced ? 1 : 0), value)) return false;
        undo = new Undo(original, suffix(job.text.substring(0, start) + value), value.length());
        return true;
    }

    private void space(InputConnection editor) {
        String text = context(editor);
        if (text != null && !text.equals(noCorrection) && !containsAddress(text) &&
                text.length() - wordStart(text) >= 2 && TextUtils.isEmpty(editor.getSelectedText(0))) {
            Prediction job = predict(text);
            if (job.ready) {
                if (applyCorrection(editor, job, false)) return;
            } else {
                // The worker is still loading or evaluating. Do not block the keyboard on inference.
                job.awaitingSpace = true;
                panel.display(null);
            }
        }
        editor.commitText(" ", 1);
    }

    private void finishSpace(Prediction job) {
        if (current != job || !job.awaitingSpace) return;
        job.awaitingSpace = false;
        InputConnection editor = getCurrentInputConnection();
        if (suffix(job.text + " ").equals(context(editor))) applyCorrection(editor, job, true);
        refresh();
    }

    // Keep fast consecutive gestures and taps in input order without waiting on the UI thread.
    void swipe(float[] xs, float[] ys) {
        if (!active || !enabled || mode != KeyPanel.LETTERS) return;
        if (readingStroke != null) {
            afterStroke.add(() -> swipe(xs, ys));
            return;
        }
        InputConnection editor = getCurrentInputConnection();
        String before = context(editor);
        if (before == null || !TextUtils.isEmpty(editor.getSelectedText(0))) return;
        showShortcuts(false);
        invalidatePrediction();
        Prediction request = new Prediction(before, russian);
        readingStroke = request;
        pending = worker.submit(() -> {
            String[] matches;
            try {
                matches = modelFor(request.ru).swipe(before, xs, ys);
            } catch (IOException | RuntimeException error) {
                matches = new String[0];
            }
            String[] choices = matches;
            main.post(() -> finishStroke(request, choices));
        });
    }

    private void finishStroke(Prediction request, String[] choices) {
        if (request != readingStroke) return;
        readingStroke = null;
        pending = null;
        InputConnection editor = getCurrentInputConnection();
        String before = request.text;
        if (!before.equals(context(editor)) || !TextUtils.isEmpty(editor.getSelectedText(0))) {
            afterStroke.clear();
            refresh();
            return;
        }
        if (choices.length > 0) {
            for (int i = 0; i < choices.length; i++) {
                String w = choices[i];
                if (caps) w = w.toUpperCase(Locale.ROOT);
                else if (shift || w.equals("i") || w.startsWith("i'"))
                    w = Character.toUpperCase(w.charAt(0)) + w.substring(1);
                choices[i] = w;
            }
            // Defer the separator until the next word. Punctuation goes next to the word.
            char last = before.isEmpty() ? ' ' : before.charAt(before.length() - 1);
            boolean gap = Character.isLetterOrDigit(last) || ".,!?;:…)]}»”".indexOf(last) >= 0;
            String insert = (gap ? " " : "") + choices[0];
            if (editor.commitText(insert, 1))
                rememberSwipe(suffix(before + insert), choices, insert.length());
        }
        refresh();
        while (readingStroke == null && !afterStroke.isEmpty()) afterStroke.remove().run();
    }

    private void rememberSwipe(String expected, String[] choices, int inserted) {
        forgetEdits();
        Prediction result = new Prediction(expected, russian);
        result.ready = true;
        result.suggestions = choices;
        result.gestureLength = choices[0].length();
        current = result;
        undo = new Undo("", expected, inserted);
        clearShift();
        panel.display(choices);
    }

    void accept(int index) {
        InputConnection editor = getCurrentInputConnection();
        Prediction job = current;
        if (job == null || job.awaitingSpace || job.suggestions == null || index >= job.suggestions.length ||
                !job.text.equals(context(editor))) {
            refresh();
            return;
        }
        if (job.gestureLength > 0) {
            if (index == 0) return;
            String choice = job.suggestions[index];
            int gap = undo == null ? 0 : undo.remove - job.gestureLength;
            if (!replace(editor, job.gestureLength, choice)) return;
            String[] reordered = job.suggestions.clone();
            reordered[index] = reordered[0];
            reordered[0] = choice;
            // Read back the editor because a shorter replacement can reveal older text.
            String expected = context(editor);
            if (expected != null && expected.endsWith(choice))
                rememberSwipe(expected, reordered, choice.length() + gap);
            refresh();
            return;
        }
        int start = wordStart(job.text);
        CharSequence after = editor.getTextAfterCursor(1, 0);
        String chosen = job.suggestions[index];
        if (shift && !chosen.isEmpty()) chosen = Character.toUpperCase(chosen.charAt(0)) + chosen.substring(1);
        if (caps) chosen = chosen.toUpperCase(Locale.ROOT);
        String insert = chosen + (TextUtils.isEmpty(after) ? " " : "");
        forgetEdits();
        if (replace(editor, job.text.length() - start, insert) && insert.endsWith(" ")) {
            suggestedSpace = suffix(job.text.substring(0, start) + insert);
        }
        clearShift();
        refresh();
    }

    void drag(boolean deleting, int steps) {
        InputConnection editor = getCurrentInputConnection();
        if (!active || editor == null) return;
        if (readingStroke != null) {
            afterStroke.add(() -> drag(deleting, steps));
            return;
        }
        if (edit == null) {
            forgetEdits();
            invalidatePrediction();
            edit = new EditGesture(editor, deleting, enabled);
        }
        if (edit.belongsTo(editor)) edit.update(steps);
    }

    void endDrag(boolean commit) {
        if (readingStroke != null) {
            afterStroke.add(() -> endDrag(commit));
            return;
        }
        if (edit == null) return;
        if (edit.belongsTo(getCurrentInputConnection())) edit.finish(commit && active);
        edit = null;
        if (active) refresh();
    }

    private void delete(InputConnection editor) {
        if (undo != null && undo.expected.equals(context(editor)) && replace(editor, undo.remove, undo.original)) {
            // Undo can reveal characters previously outside the 64-character window.
            noCorrection = context(editor);
            undo = null;
        } else {
            forgetEdits();
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        }
    }

    void showPicker() {
        getSystemService(InputMethodManager.class).showInputMethodPicker();
    }

    private void clearShift() {
        lastShift = 0;
        if (shift && !caps) {
            shift = false;
            panel.changeCase(shift, caps);
        }
    }

    private int nextLayout(String key) {
        switch (key) {
            case "letters": return KeyPanel.LETTERS;
            case "emoji": return KeyPanel.EMOJI;
            case "punctuation": return KeyPanel.SYMBOLS;
            case "keypad": return KeyPanel.NUMBERS;
            case "numbers": return mode == KeyPanel.NUMBERS ? KeyPanel.SYMBOLS : KeyPanel.NUMBERS;
            case "more": return mode == KeyPanel.MORE ? KeyPanel.SYMBOLS : KeyPanel.MORE;
            default: return mode == KeyPanel.LETTERS ? KeyPanel.SYMBOLS : KeyPanel.LETTERS;
        }
    }

    void press(String key) {
        InputConnection editor = getCurrentInputConnection();
        if (!active || editor == null) return;
        if (readingStroke != null) {
            afterStroke.add(() -> press(key));
            return;
        }
        panel.collapseCandidates();
        if (key.equals("menu")) {
            showShortcuts(!shortcuts);
            return;
        }
        showShortcuts(false);
        if (current != null && current.awaitingSpace) invalidatePrediction();
        switch (key) {
            case "lang":
                russian = !russian;
                mode = KeyPanel.LETTERS;
                shift = caps = false;
                lastShift = 0;
                forgetEdits();
                invalidatePrediction();
                render();
                break;
            case "symbols": case "more": case "numbers":
            case "letters": case "punctuation": case "keypad": case "emoji":
                mode = nextLayout(key);
                shift = caps = false;
                lastShift = 0;
                render();
                break;
            case "shift":
                long now = SystemClock.uptimeMillis();
                caps = !caps && lastShift > 0 && now - lastShift < 330;
                shift = caps || !shift;
                lastShift = caps ? 0 : now;
                panel.changeCase(shift, caps);
                return;
            case "delete":
                delete(editor);
                break;
            case "enter":
                forgetEdits();
                if (action == EditorInfo.IME_ACTION_UNSPECIFIED || !sendDefaultEditorAction(true)) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
                }
                break;
            case " ":
                undo = null;
                suggestedSpace = null;
                space(editor);
                noCorrection = null;
                clearShift();
                break;
            default:
                String value = shift ? key.toUpperCase(Locale.ROOT) : key;
                if (current != null && current.gestureLength > 0 && Character.isLetterOrDigit(value.charAt(0))
                        && current.text.equals(context(editor))) value = " " + value;
                boolean trim = suggestedSpace != null && ".,!?;:…".contains(key) &&
                        suggestedSpace.equals(context(editor));
                forgetEdits();
                if (!trim || !replace(editor, 1, value)) editor.commitText(value, 1);
                clearShift();
        }
        refresh();
    }
}
