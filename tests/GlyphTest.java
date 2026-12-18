package dev.spellmeout.ime;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;

public class GlyphTest {
    private static void row(String keys, String hints, boolean ru) {
        for (int i = 0; i < keys.length(); i++) {
            String key = keys.substring(i, i + 1);
            String hint = hints == null ? null : hints.substring(i, i + 1);
            for (boolean shift : new boolean[]{false, true}) {
                String[] choices = Glyphs.options(key, hint, ru, shift);
                if (choices.length < 2 || choices.length > 6 ||
                        new HashSet<>(Arrays.asList(choices)).size() != choices.length)
                    throw new AssertionError(key + " has invalid choices " + Arrays.toString(choices));
                if (hint != null && !choices[0].equals(shift ? hint.toUpperCase(Locale.ROOT) : hint))
                    throw new AssertionError(key + " lost its default " + hint);
            }
        }
    }

    private static void starts(String[] choices, String... expected) {
        if (!Arrays.equals(expected, Arrays.copyOf(choices, expected.length)))
            throw new AssertionError(Arrays.toString(choices) + " should start with " + Arrays.toString(expected));
    }

    public static void main(String[] args) {
        row("йцукенгшщзх", "1234ё67890/", true);
        row("фывапролджэ", "@#₽_&-+()\\=", true);
        row("ячсмитьбю", "*\"':;!ъ?%", true);
        row("qwertyuiop", "1234567890", false);
        row("asdfghjkl", "@#$_&-+()", false);
        row("zxcvbnm", "*\"':;!?", false);
        row("1234567890@#₽$_&-+()/*\"':;!?,.~`|•√π÷×§∆£€¢^°={}\\%©®<>[]", null, true);
        starts(Glyphs.options("е", "ё", true, true), "Ё", "5");
        starts(Glyphs.options("ь", "ъ", true, false), "ъ");
        starts(Glyphs.options("e", "3", false, true), "3", "É");
        starts(Glyphs.options("s", "#", false, true), "#", "ẞ");
        starts(Glyphs.options(",", "emoji", true, true), "emoji", ";");
        starts(Glyphs.options(".", null, false, false), "…");
        starts(Glyphs.options("\"", null, true, false), "«", "»");
        starts(Glyphs.options("\"", null, false, false), "“", "”");
        starts(Glyphs.options("-", null, false, false), "—", "–");
        for (String action : new String[]{" ", "🙂", "menu", "emoji", "lang", "delete", "enter", "shift"})
            if (Glyphs.options(action, null, false, false).length != 0)
                throw new AssertionError("Unexpected alternatives for " + action);
        System.out.println("Glyphs: Latin, Cyrillic, signs and shift checks passed");
    }
}
