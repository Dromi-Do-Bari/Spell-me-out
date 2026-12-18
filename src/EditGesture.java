package dev.spellmeout.ime;

import android.icu.text.BreakIterator;
import android.os.Build;
import android.view.KeyEvent;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.SurroundingText;

import java.util.Locale;

/** One transient edit. The editor owns the preview selection; no text is removed until release. */
final class EditGesture {
    private static final int RANGE = 512;
    private final InputConnection editor;
    private final boolean deleting;
    private final Window original;
    private final BreakIterator characters;
    private int position, steps;

    EditGesture(InputConnection editor, boolean deleting, boolean readable) {
        this.editor = editor;
        this.deleting = deleting;
        original = readable ? Window.read(editor) : null;
        if (original != null && !deleting) {
            characters = BreakIterator.getCharacterInstance(Locale.ROOT);
            characters.setText(original.text);
        } else {
            characters = null;
        }
        if (original != null) position = original.start;
    }

    boolean belongsTo(InputConnection connection) {
        return editor == connection;
    }

    void update(int target) {
        int delta = target - steps;
        steps = target;
        if (delta == 0) return;
        if (original == null || original.start != original.end) {
            // Arrow events work even in protected fields and editors without selection offsets.
            // Never guess a destructive range when a preview isn't possible.
            if (!deleting) {
                for (int i = 0; i < Math.abs(delta); i++)
                    arrow(delta < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
            }
            return;
        }
        int next = position;
        if (deleting) {
            String before = original.text.substring(0, original.start);
            next = WordDeletion.start(before, target);
            // A truncated left edge could be the middle of a word or a joined emoji.
            while (next == 0 && original.offset > 0 && target > 0)
                next = WordDeletion.start(before, --target);
        } else {
            for (int i = 0; i < Math.abs(delta); i++) {
                int boundary = delta < 0 ? characters.preceding(next) : characters.following(next);
                if (boundary == BreakIterator.DONE) break;
                next = boundary;
            }
        }
        if (next != position && editor.setSelection(original.offset + next,
                original.offset + (deleting ? original.start : next))) position = next;
    }

    private void arrow(int key) {
        editor.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        editor.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
    }

    void finish(boolean commit) {
        if (original == null || position == original.start || (!deleting && commit)) return;
        Window now = Window.read(editor);
        if (now == null || now.offset + now.start != original.offset + position
                || now.offset + now.end != original.offset + (deleting ? original.start : position)) return;
        if (!commit) {
            int caret = original.offset + original.start;
            editor.setSelection(caret, caret);
        } else if (original.text.substring(position, original.start).equals(now.text.substring(now.start, now.end))) {
            editor.commitText("", 1);
        }
    }

    /** Normalize relative selection offsets to a small window. Never retain the editor's full buffer. */
    private static final class Window {
        final String text;
        final int offset, start, end;

        Window(CharSequence source, int base, int a, int b) {
            int from = Math.max(0, a - RANGE), to = Math.min(source.length(), b + RANGE);
            text = source.subSequence(from, to).toString();
            offset = base + from;
            start = a - from;
            end = b - from;
        }

        static Window read(InputConnection editor) {
            if (Build.VERSION.SDK_INT >= 31) {
                SurroundingText s = editor.getSurroundingText(RANGE, RANGE, 0);
                if (s != null && s.getOffset() >= 0)
                    return create(s.getText(), s.getOffset(), s.getSelectionStart(), s.getSelectionEnd());
            }
            ExtractedTextRequest request = new ExtractedTextRequest();
            request.hintMaxChars = RANGE * 2;
            ExtractedText s = editor.getExtractedText(request, 0);
            return s == null ? null : create(s.text, s.startOffset, s.selectionStart, s.selectionEnd);
        }

        private static Window create(CharSequence text, int base, int a, int b) {
            if (text == null || base < 0 || a < 0 || b < a || b > text.length() || b - a > RANGE)
                return null;
            return new Window(text, base, a, b);
        }
    }
}
