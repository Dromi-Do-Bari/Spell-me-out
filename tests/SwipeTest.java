package dev.spellmeout.ime;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;

/** Regression gestures in key-width and row-height units, independent of screen density. */
public class SwipeTest {
    private static int cases;

    private static Predictor load(String name) throws IOException {
        try (FileInputStream weights = new FileInputStream("assets/" + name + ".bin");
             FileInputStream lex = new FileInputStream("assets/" + name + ".lex")) {
            return new Predictor(weights, lex);
        }
    }

    private static void check(Predictor model, String before, String expected, String alternate,
                              float[] xs, float[] ys) {
        String[] result = model.swipe(before, xs, ys);
        if (result.length > 3 || new HashSet<>(Arrays.asList(result)).size() != result.length
                || (expected == null ? result.length != 0 : result.length == 0 || !result[0].equals(expected))
                || (alternate != null && !Arrays.asList(result).contains(alternate)))
            throw new AssertionError("Expected first " + expected + ", alternate " + alternate
                    + ", got " + Arrays.toString(result));
        cases++;
    }

    private static void centers(Predictor model, String rows, int width, String words) {
        for (String word : words.split(" ")) {
            String letters = word.replace("'", "").replace('ё', 'е').replace('ъ', 'ь');
            float[] x = new float[letters.length()], y = new float[letters.length()];
            for (int i = 0; i < letters.length(); i++) {
                int row = 0;
                for (String keys : rows.split(" ")) {
                    int at = keys.indexOf(letters.charAt(i));
                    if (at >= 0) {
                        x[i] = at + .5f + (width - keys.length()) * .5f;
                        y[i] = row;
                    }
                    row++;
                }
            }
            check(model, "", word, null, x, y);
        }
    }

    public static void main(String[] args) throws IOException {
        Predictor ru = load("ru"), en = load("en");
        centers(ru, "йцукенгшщзх фывапролджэ ячсмитьбю", 11,
                "привет мир как дела спасибо пока русский клавиатура пожалуйста приветствую "
                + "здравствуйте съесть ёжик объём язык сегодня телефон завтра погода");
        centers(en, "qwertyuiop asdfghjkl zxcvbnm", 10,
                "hello world how are you thank thanks morning keyboard book swipe don't "
                + "please tomorrow letter phone english test typing android");

        // Rounded corners and unevenly spaced samples along h-e-l-o and п-р-и-в-е-т.
        check(en, "", "hello", null,
                new float[]{6.2f, 5.7f, 4.7f, 4, 3.2f, 2.8f, 2.7f, 3, 5, 6, 8, 8.7f, 8.8f, 8.5f},
                new float[]{.9f, .8f, .6f, .5f, .2f, .1f, 0, .1f, .4f, .6f, 1, .9f, .6f, .1f});
        check(ru, "", "привет", null,
                new float[]{4.4f, 4.9f, 5.3f, 5.5f, 5.4f, 5, 4.2f, 3.1f, 2.7f, 3.5f, 4.5f, 5, 5.8f, 6.7f},
                new float[]{1, 1, 1.1f, 1.6f, 1.9f, 1.8f, 1.5f, 1.2f, 1, .5f, .2f, .4f, 1.3f, 1.9f});

        // Same physical path, different phrase. The other reading remains selectable.
        float[] toX = {4.5f, 8.5f}, toY = {0, 0};
        check(en, "want ", "to", "too", toX, toY);
        check(en, "it's ", "too", "to", toX, toY);
        float[] allX = {2.5f, 3.5f, 4.5f}, allY = {1, 2, 0};
        check(ru, "мы ", "все", "всё", allX, allY);
        check(ru, "у меня ", "всё", "все", allX, allY);

        check(en, "", null, null, new float[0], new float[0]);
        check(en, "", null, null, new float[]{3}, new float[]{1});
        check(ru, "", null, null, new float[]{3, 3, 3.1f}, new float[]{1, 1, 1});
        check(ru, "", null, null, new float[]{2, 4}, new float[]{0});
        check(en, "", null, null, new float[]{Float.NaN, 4}, new float[]{0, 1});
        check(ru, "", null, null, new float[]{-8, -9}, new float[]{1, 1});
        System.out.println("Swipe: " + cases + " cases passed");
    }
}
