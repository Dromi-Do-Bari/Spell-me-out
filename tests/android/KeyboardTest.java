package dev.spellmeout.ime;

import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.HashSet;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Real key views, editor and background predictor. Robolectric supplies the OS. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
public class KeyboardTest {
    private ServiceController<Keyboard> controller;
    private Keyboard ime;
    private View panel;
    private EditText editor;
    private int contextReads;
    private int deleteKeyDowns;

    @Before public void create() {
        controller = Robolectric.buildService(Keyboard.class).create();
        ime = controller.get();
        panel = ime.onCreateInputView();
    }

    private void start(int type) {
        if (editor != null) finish();
        editor = new EditText(ime);
        editor.setInputType(type);
        EditorInfo info = new EditorInfo();
        contextReads = 0;
        deleteKeyDowns = 0;
        InputConnection connection = new InputConnectionWrapper(editor.onCreateInputConnection(info), false) {
            @Override public CharSequence getTextBeforeCursor(int length, int flags) {
                contextReads++;
                return super.getTextBeforeCursor(length, flags);
            }
            @Override public CharSequence getTextAfterCursor(int length, int flags) {
                contextReads++;
                return super.getTextAfterCursor(length, flags);
            }
            @Override public CharSequence getSelectedText(int flags) {
                contextReads++;
                return super.getSelectedText(flags);
            }
            @Override public ExtractedText getExtractedText(ExtractedTextRequest request, int flags) {
                contextReads++;
                return super.getExtractedText(request, flags);
            }
            @Override public boolean sendKeyEvent(KeyEvent event) {
                // This EditText has no attached window to dispatch raw key events to.
                if (event.getKeyCode() == KeyEvent.KEYCODE_DEL && event.getAction() == KeyEvent.ACTION_DOWN)
                    deleteKeyDowns++;
                return super.sendKeyEvent(event);
            }
        };
        // Stand in for the InputMethodManager Binder setup, not the editor or predictor.
        ReflectionHelpers.setField(ime, "mStartedInputConnection", connection);
        ReflectionHelpers.setField(ime, "mInputEditorInfo", info);
        ReflectionHelpers.setField(ime, "mInputStarted", true);
        ime.onStartInput(info, false);
        ime.onStartInputView(info, false);
    }

    private void finish() {
        ime.onFinishInputView(true);
        ime.onFinishInput();
    }

    @After public void destroy() {
        if (editor != null) finish();
        controller.destroy();
    }

    private View key(String key) {
        View view = panel.findViewWithTag(key);
        assertNotNull("Missing key: " + key, view);
        assertTrue("Disabled key: " + key, view.isEnabled());
        return view;
    }

    private void tap(String key) {
        assertTrue("No click handler for " + key, key(key).performClick());
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void hold(String key) {
        assertTrue("No long click handler for " + key, key(key).performLongClick());
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void type(String text) {
        for (int i = 0; i < text.length(); i++) tap(text.substring(i, i + 1));
    }

    private String text() {
        return editor.getText().toString();
    }

    private void setTextAtEnd(String text) {
        editor.setText(text);
        editor.setSelection(text.length());
    }

    private void assertCaret(int position) {
        assertEquals(position, editor.getSelectionStart());
        assertEquals(position, editor.getSelectionEnd());
    }

    private String selectedText() {
        int a = editor.getSelectionStart(), b = editor.getSelectionEnd();
        return text().substring(Math.min(a, b), Math.max(a, b));
    }

    private Rect bounds(String tag) {
        View target = key(tag);
        Rect rect = new Rect();
        target.getDrawingRect(rect);
        ((ViewGroup) panel).offsetDescendantRectToMyCoords(target, rect);
        return rect;
    }

    // Send events through the whole panel so the tests exercise actual hit-testing.
    // Robolectric's main looper clock also drives the long-press timer.
    private final class Finger {
        final Rect start;
        final long down;
        float x, y;

        Finger(String tag) {
            int width = Math.round(410 * panel.getResources().getDisplayMetrics().density);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            panel.layout(0, 0, width, panel.getMeasuredHeight());
            start = bounds(tag);
            x = start.exactCenterX();
            y = start.exactCenterY();
            down = SystemClock.uptimeMillis();
            send(MotionEvent.ACTION_DOWN);
        }

        private void send(int action) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
            try {
                assertTrue("Unhandled touch " + action, panel.dispatchTouchEvent(event));
            } finally {
                event.recycle();
            }
        }

        void move(float toX, float toY) {
            shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS);
            x = toX;
            y = toY;
            send(MotionEvent.ACTION_MOVE);
        }

        void dragFromStart(float dp) {
            move(start.exactCenterX() + dp * panel.getResources().getDisplayMetrics().density,
                    start.exactCenterY());
        }

        void lift() {
            shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS);
            send(MotionEvent.ACTION_UP);
        }
    }

    private void swipe(String word) {
        Finger finger = new Finger(word.substring(0, 1));
        for (int i = 1; i < word.length(); i++) {
            Rect to = bounds(word.substring(i, i + 1));
            float x = finger.x, y = finger.y;
            for (int j = 1; j <= 4; j++) {
                finger.move(x + (to.exactCenterX() - x) * j / 4, y + (to.exactCenterY() - y) * j / 4);
            }
        }
        finger.lift();
    }

    private void awaitText(String expected) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!expected.equals(text()) && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertEquals(expected, text());
    }

    // Worker callbacks arrive via Handler; pump the paused looper up to a deadline.
    private TextView awaitCandidate(String expected) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        StringBuilder seen = new StringBuilder();
        do {
            shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS);
            seen.setLength(0);
            for (int i = 0; i < 3; i++) {
                TextView view = panel.findViewWithTag("candidate" + i);
                assertNotNull(view);
                if (!view.isEnabled()) continue;
                String value = view.getText().toString();
                if (!value.isEmpty() && (expected == null || value.equals(expected))) return view;
                seen.append(value).append(' ');
            }
            Thread.sleep(10);
        } while (System.nanoTime() < end);
        throw new AssertionError("Expected candidate " + expected + " after [" + text() + "], got " + seen);
    }

    private void checkCorrection(String original, String corrected) throws Exception {
        type(original);
        assertEquals("candidate0", awaitCandidate(corrected).getTag());
        tap(" ");
        assertEquals(corrected + " ", text());
        tap("delete");
        assertEquals(original, text());
        tap(" ");
        assertEquals(original + " ", text());
    }

    @Test public void russianCorrectionThenUndo() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        checkCorrection("првиет", "привет");
    }

    @Test public void englishCorrectionThenUndo() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        tap("lang");
        checkCorrection("hlelo", "hello");
    }

    private void checkCompletion(String prefix, String completion, String alphabet) throws Exception {
        type(prefix);
        tap((String) awaitCandidate(completion).getTag());
        assertEquals(completion + " ", text());
        TextView next = awaitCandidate(null);
        String word = next.getText().toString();
        assertTrue(word, word.matches(alphabet));
        tap((String) next.getTag());
        assertEquals(completion + " " + word + " ", text());
        tap(".");
        assertEquals(completion + " " + word + ".", text());
    }

    @Test public void completesAndPredictsInBothLanguages() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        checkCompletion("прив", "привет", "[а-яёА-ЯЁ-]+");
        tap("lang");
        start(InputType.TYPE_CLASS_TEXT);
        checkCompletion("tomorr", "tomorrow", "[a-zA-Z'-]+");
    }

    // The test panel is laid out but not attached to a window, so isShown() is always false.
    private boolean available(String tag) {
        View view = panel.findViewWithTag(tag);
        if (view == null || !view.isEnabled()) return false;
        while (view != panel) {
            if (view.getVisibility() != View.VISIBLE) return false;
            view = (View) view.getParent();
        }
        return true;
    }

    private void checkExpandedChoices(String prefix, String letter) throws Exception {
        tap("shift");
        type(prefix);
        awaitCandidate(null);
        String first = ((TextView) key("candidate0")).getText().toString();
        assertFalse(available("candidate3"));
        new Finger("expandCandidates").lift();
        int height = panel.getHeight();
        assertEquals(first, ((TextView) key("candidate0")).getText().toString());
        assertTrue(available(" "));
        assertFalse(available(letter));
        HashSet<String> choices = new HashSet<>();
        for (int i = 0; i < 12; i++) {
            String tag = "candidate" + i;
            assertTrue("Missing visible choice " + i, available(tag));
            String word = ((TextView) key(tag)).getText().toString();
            assertFalse(word.isEmpty());
            assertTrue(word, Character.isUpperCase(word.charAt(0)));
            assertTrue("Duplicate choice " + word, choices.add(word));
        }
        assertFalse(available("candidate12"));
        String last = ((TextView) key("candidate11")).getText().toString();
        Finger choice = new Finger("candidate11");
        assertEquals(height, panel.getHeight());
        choice.lift();
        assertEquals(last + " ", text());
        assertTrue(available(letter));
        assertFalse(available("candidate11"));
        tap(".");
        assertEquals(last + ".", text());
    }

    @Test public void twelfthChoiceReplacesCapitalizedStemOnBothLayouts() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        checkExpandedChoices("пр", "я");
        tap("lang");
        start(InputType.TYPE_CLASS_TEXT);
        checkExpandedChoices("th", "q");
    }

    @Test public void nearMatchesAreManualEvenWhenTheListIsExpanded() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        type("подскази");
        assertEquals("candidate0", awaitCandidate("подсказки").getTag());
        tap("expandCandidates");
        assertTrue(available("candidate11"));
        tap("candidate0");
        assertEquals("подсказки ", text());
        assertTrue(available("я"));

        start(InputType.TYPE_CLASS_TEXT);
        type("здраствуите");
        awaitCandidate("здравствуйте");
        assertFalse(available("expandCandidates"));
        tap(" ");
        assertEquals("здраствуите ", text());
    }

    @Test public void collapsingAndMovingCursorDismissExpandedSuggestions() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        type("пр");
        awaitCandidate(null);
        tap("expandCandidates");
        assertTrue(available("candidate11"));
        tap("expandCandidates");
        assertTrue(available("я"));
        assertFalse(available("candidate3"));
        assertEquals("пр", text());
        tap("expandCandidates");
        View stale = key("candidate11");
        editor.setSelection(1);
        ime.onUpdateSelection(2, 2, 1, 1, -1, -1);
        stale.performClick();
        assertEquals("пр", text());
        assertCaret(1);
        assertTrue(available("я"));
        assertFalse(available("candidate3"));
    }

    @Test public void expandedChoicesCannotFollowUserIntoPasswordField() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        type("пр");
        awaitCandidate(null);
        tap("expandCandidates");
        View stale = key("candidate11");
        start(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        stale.performClick();
        type("пароль");
        assertEquals("пароль", text());
        assertFalse(available("expandCandidates"));
        assertFalse(available("candidate11"));
        assertEquals(0, contextReads);
    }

    @Test public void shiftReturnsToLowercaseAndSymbolsRoundTrip() {
        start(InputType.TYPE_CLASS_TEXT);
        tap("shift");
        hold("е");
        tap("ж");
        tap("symbols");
        type("!?");
        tap("symbols");
        tap("lang");
        tap("shift");
        type("hi");
        assertEquals("Ёж!?Hi", text());
    }

    @Test public void russianLettersAndLongPressAlternates() {
        start(InputType.TYPE_CLASS_TEXT);
        assertNull(panel.findViewWithTag("ё"));
        assertNull(panel.findViewWithTag("ъ"));
        tap("с");
        hold("ь");
        type("ел орех и м");
        hold("е");
        tap("д");
        assertEquals("съел орех и мёд", text());
    }

    @Test public void longPressTypesOnlyTheAlternateOnBothLayouts() {
        start(InputType.TYPE_CLASS_TEXT);
        for (char letter : "йцукенгшщз".toCharArray()) hold(String.valueOf(letter));
        assertEquals("1234ё67890", text());
        tap("lang");
        for (char letter : "qwertyuiop".toCharArray()) hold(String.valueOf(letter));
        hold("a");
        hold("z");
        assertEquals("1234ё678901234567890@*", text());
    }

    @Test public void tapHasNoFlashAndHoldCommitsOnlyOnRelease() {
        start(InputType.TYPE_CLASS_TEXT);
        for (String tag : new String[]{"е", " ", "enter", "shift", "delete"}) {
            Drawable face = key(tag).getBackground();
            if (face instanceof InsetDrawable) face = ((InsetDrawable) face).getDrawable();
            assertFalse(tag, face instanceof RippleDrawable);
        }
        Finger tap = new Finger("е");
        assertFalse(key("е").isPressed());
        tap.lift();
        assertEquals("е", text());
        Finger hold = new Finger("е");
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        assertTrue(key("е").isPressed());
        assertEquals("е", text());
        hold.lift();
        assertFalse(key("е").isPressed());
        assertEquals("её", text());
    }

    @Test public void holdSlidesAcrossAlternatesAndCanBeCancelled() {
        start(InputType.TYPE_CLASS_TEXT);
        Finger choose = new Finger("е");
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        choose.move(choose.x + choose.start.width(), choose.y);
        assertEquals("", text());
        choose.lift();
        assertEquals("5", text());
        Finger cancel = new Finger("е");
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        cancel.move(cancel.x, cancel.y + 2 * cancel.start.height());
        cancel.lift();
        assertEquals("5", text());
        Finger interrupted = new Finger("ь");
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        interrupted.send(MotionEvent.ACTION_CANCEL);
        assertFalse(key("ь").isPressed());
        new Finger("ь").lift();
        assertEquals("5ь", text());
    }

    @Test public void consecutiveRussianSwipesInsertSpaceAndUndoAsAWord() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        swipe("привет");
        swipe("мир");
        awaitText("привет мир");
        assertEquals("мир", ((TextView) key("candidate0")).getText().toString());
        tap("delete");
        assertEquals("привет", text());
        tap(".");
        assertEquals("привет.", text());
    }

    @Test public void englishSwipeHonorsShiftAndJoinsPunctuation() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        tap("lang");
        tap("shift");
        swipe("hello");
        awaitText("Hello");
        swipe("world");
        awaitText("Hello world");
        tap(".");
        assertEquals("Hello world.", text());
    }

    @Test public void swipeAlternativesReplaceOnlyThatWordAndKeepSpacing() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        tap("lang");
        type("want ");
        swipe("to");
        awaitText("want to");
        tap((String) awaitCandidate("too").getTag());
        assertEquals("want too", text());
        tap("m");
        assertEquals("want too m", text());
        swipe("hello");
        awaitText("want too m hello");
        tap("delete");
        assertEquals("want too m", text());
    }

    @Test public void cancelledGestureAndInterruptedHoldsLeaveNoTextOrTimers() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        Finger f = new Finger("п");
        Rect end = bounds("и");
        f.move(end.exactCenterX(), end.exactCenterY());
        f.send(MotionEvent.ACTION_CANCEL);
        new Finger("е");
        shadowOf(Looper.getMainLooper()).idleFor(160, TimeUnit.MILLISECONDS);
        start(InputType.TYPE_CLASS_TEXT);
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        assertEquals("", text());
        tap("shift");
        Finger upper = new Finger("ь");
        shadowOf(Looper.getMainLooper()).idleFor(420, TimeUnit.MILLISECONDS);
        upper.lift();
        assertEquals("Ъ", text());
        tap("symbols");
        Finger dash = new Finger("-");
        shadowOf(Looper.getMainLooper()).idleFor(420, TimeUnit.MILLISECONDS);
        dash.lift();
        assertEquals("Ъ—", text());
    }

    @Test public void cancelledSwipePreservesTypingAndFastTapFollowsAWord() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        Finger f = new Finger("к");
        Rect end = bounds("а");
        f.move(end.exactCenterX(), end.exactCenterY());
        f.send(MotionEvent.ACTION_CANCEL);
        new Finger("я").lift();
        assertEquals("я", text());
        swipe("здесь");
        key(".").performClick();
        awaitText("я здесь.");
    }

    @Test public void swipeCannotCommitInAnotherEditorOrReadPasswords() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        swipe("привет");
        // Change editors before the main looper can deliver the previous swipe.
        start(InputType.TYPE_CLASS_TEXT);
        type("прив");
        awaitCandidate("привет");
        assertEquals("прив", text());
        start(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        swipe("привет");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, contextReads);
        assertNull(panel.findViewWithTag("candidate0"));
        assertNotEquals("привет", text());
    }

    @Test public void spaceDragMovesImmediatelyByWholeCharactersAndReverses() {
        start(InputType.TYPE_CLASS_TEXT);
        setTextAtEnd("я🙂z");
        Finger f = new Finger(" ");
        f.dragFromStart(-24);
        assertCaret(1);
        f.dragFromStart(0);
        assertCaret(4);
        f.lift();
        assertEquals("я🙂z", text());

        tap("lang");
        editor.setSelection(1);
        Finger held = new Finger(" ");
        shadowOf(Looper.getMainLooper()).idleFor(420, TimeUnit.MILLISECONDS);
        held.dragFromStart(24);
        held.lift();
        assertCaret(4);
        assertEquals("я🙂z", text());
        new Finger(" ").lift();
        assertEquals("я🙂z ", text());
    }

    @Test public void deleteDragPreviewsWholeWordsAndCommitsOnlyOnLift() {
        start(InputType.TYPE_CLASS_TEXT);
        setTextAtEnd("один два три");
        Finger f = new Finger("delete");
        assertEquals(0, deleteKeyDowns);
        f.dragFromStart(-30);
        assertEquals("три", selectedText());
        f.dragFromStart(-66);
        assertEquals("два три", selectedText());
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS);
        assertEquals("один два три", text());
        f.dragFromStart(-30);
        assertEquals("три", selectedText());
        f.lift();
        assertEquals("один два ", text());
        assertCaret(text().length());
        assertEquals(0, deleteKeyDowns);

        tap("lang");
        setTextAtEnd("one two three  ");
        Finger held = new Finger("delete");
        shadowOf(Looper.getMainLooper()).idleFor(160, TimeUnit.MILLISECONDS);
        held.dragFromStart(-66);
        assertEquals("two three  ", selectedText());
        held.lift();
        assertEquals("one ", text());
        assertCaret(4);
    }

    @Test public void deleteDragUndoBySlidingBackOrCancellingRestoresCaret() {
        start(InputType.TYPE_CLASS_TEXT);
        setTextAtEnd("до слова после");
        int caret = "до слова".length();
        editor.setSelection(caret);
        for (boolean cancel : new boolean[]{true, false}) {
            Finger f = new Finger("delete");
            f.dragFromStart(-30);
            assertEquals("слова", selectedText());
            if (cancel) f.send(MotionEvent.ACTION_CANCEL);
            else {
                f.dragFromStart(0);
                f.lift();
            }
            assertEquals("до слова после", text());
            assertCaret(caret);
            assertEquals(0, deleteKeyDowns);
        }
    }

    @Test public void deleteTapAndHoldStillSendBackspacesWithoutExtraRelease() {
        start(InputType.TYPE_CLASS_TEXT);
        new Finger("delete").lift();
        assertEquals(1, deleteKeyDowns);
        Finger held = new Finger("delete");
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS);
        int repeats = deleteKeyDowns;
        assertTrue(repeats > 2);
        held.lift();
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        assertEquals(repeats, deleteKeyDowns);
    }

    @Test public void deleteGestureChecksRangeEvenWhenSelectedWordsAreIdentical() {
        start(InputType.TYPE_CLASS_TEXT);
        setTextAtEnd("two two");
        Finger f = new Finger("delete");
        f.dragFromStart(-30);
        assertEquals("two", selectedText());
        editor.setSelection(0, 3);
        f.lift();
        assertEquals("two two", text());
        assertEquals(0, editor.getSelectionStart());
        assertEquals(3, editor.getSelectionEnd());
    }

    @Test public void dragUsesAbsolutePositionsInLongDocumentsAndAvoidsPartialWords() {
        start(InputType.TYPE_CLASS_TEXT);
        StringBuilder block = new StringBuilder();
        for (int i = 0; i < 700; i++) block.append('а');
        setTextAtEnd(block + " текст!");
        Finger back = new Finger("delete");
        back.dragFromStart(-66);
        assertEquals("текст!", selectedText());
        back.lift();
        assertEquals(block + " ", text());
        assertCaret(701);
        Finger space = new Finger(" ");
        space.dragFromStart(-24);
        assertCaret(699);
        space.send(MotionEvent.ACTION_CANCEL);
        assertCaret(701);
    }

    @Test public void spaceAtEdgesClampsAndDoesNotSplitAccents() {
        start(InputType.TYPE_CLASS_TEXT);
        setTextAtEnd("е\u0308a");
        Finger f = new Finger(" ");
        f.dragFromStart(-72);
        assertCaret(0);
        f.dragFromStart(-60);
        assertCaret(2);
        f.dragFromStart(48);
        f.lift();
        assertCaret(3);
        assertEquals("е\u0308a", text());
    }

    @Test public void editingGesturesCannotLeakIntoOtherEditorsOrReadPasswords() {
        start(InputType.TYPE_CLASS_TEXT);
        setTextAtEnd("привет мир");
        EditText first = editor;
        new Finger("delete").dragFromStart(-30);
        assertEquals("мир", selectedText());
        start(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        setTextAtEnd("secret");
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        assertEquals("привет мир", first.getText().toString());
        assertEquals("secret", text());
        assertCaret(6);
        for (String tag : new String[]{" ", "delete"}) {
            Finger f = new Finger(tag);
            f.dragFromStart(-66);
            f.lift();
        }
        assertEquals(0, contextReads);
    }

    @Test public void bothSymbolPagesAndManualKeypadPreserveLanguage() {
        start(InputType.TYPE_CLASS_TEXT);
        tap("lang");
        type("ok");
        tap("symbols");
        tap("1");
        tap("more");
        tap("~");
        tap("more");
        tap("numbers");
        assertNull(panel.findViewWithTag("more"));
        type("230");
        tap("numbers");
        key("more");
        tap("symbols");
        type("go");
        assertEquals("ok1~230go", text());
    }

    @Test public void menuAndEmojiPickerReturnToLetters() {
        start(InputType.TYPE_CLASS_TEXT);
        tap("menu");
        tap("menu");
        type("да,");
        hold(",");
        tap("🙂");
        tap("symbols");
        type("нет");
        assertEquals("да,🙂нет", text());
    }

    @Test public void shortcutsSwitchLayoutsAndGetOutOfTheWayWhenTyping() {
        start(InputType.TYPE_CLASS_TEXT);
        tap("menu");
        tap("keypad");
        tap("9");
        tap("menu");
        tap("punctuation");
        tap("!");
        tap("menu");
        tap("letters");
        View letter = key("я");
        tap("menu");
        assertNull(panel.findViewWithTag("candidate0"));
        tap("я");
        assertNotNull(panel.findViewWithTag("candidate0"));
        assertSame(letter, key("я"));
        assertEquals("9!я", text());
    }

    @Test public void earlySpaceWhileModelLoads() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        type("првиет ");
        awaitCandidate(null);
        assertEquals("привет ", text());
    }

    @Test public void sensitiveEditorsNeverSendTextToPredictor() {
        start(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        assertNull(panel.findViewWithTag("candidate0"));
        type("првиет ");
        assertEquals("првиет ", text());
        assertEquals(0, contextReads);
        tap("lang");
        type("hlelo ");
        assertEquals("првиет hlelo ", text());
        assertEquals(0, contextReads);
        start(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        type("hlelo ");
        assertEquals("hlelo ", text());
        assertEquals(0, contextReads);
        start(InputType.TYPE_CLASS_NUMBER);
        assertNull(panel.findViewWithTag("candidate0"));
        type("2048");
        assertEquals("2048", text());
        assertEquals(0, contextReads);
        start(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        assertNull(panel.findViewWithTag("candidate0"));
        type("1307");
        assertEquals("1307", text());
        assertEquals(0, contextReads);
    }

    @Test public void staleSuggestionsDoNotOverwriteMovedCursor() throws Exception {
        start(InputType.TYPE_CLASS_TEXT);
        type("прив");
        TextView old = awaitCandidate("привет");
        editor.setSelection(1);
        old.performClick();
        assertEquals("прив", text());
    }
}
