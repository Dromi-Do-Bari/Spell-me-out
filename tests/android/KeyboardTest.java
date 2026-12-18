package dev.spellmeout.ime;

import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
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
        InputConnection connection = new InputConnectionWrapper(editor.onCreateInputConnection(info), false) {
            @Override public CharSequence getTextBeforeCursor(int length, int flags) {
                contextReads++;
                return super.getTextBeforeCursor(length, flags);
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

    private void tap(String key) {
        View view = panel.findViewWithTag(key);
        assertNotNull("Missing key: " + key, view);
        assertTrue("Disabled key: " + key, view.isEnabled());
        assertTrue("No click handler for " + key, view.performClick());
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void type(String text) {
        for (int i = 0; i < text.length(); i++) tap(text.substring(i, i + 1));
    }

    private String text() {
        return editor.getText().toString();
    }

    // Worker callbacks arrive via Handler; pump the paused looper up to a deadline.
    private TextView awaitCandidate(String expected) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        StringBuilder seen = new StringBuilder();
        do {
            shadowOf(Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS);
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
        awaitCandidate(corrected);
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

    @Test public void shiftReturnsToLowercaseAndSymbolsRoundTrip() {
        start(InputType.TYPE_CLASS_TEXT);
        tap("shift");
        type("ёж");
        tap("symbols");
        type("!?");
        tap("symbols");
        tap("lang");
        tap("shift");
        type("hi");
        assertEquals("Ёж!?Hi", text());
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
        start(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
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
