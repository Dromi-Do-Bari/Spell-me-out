package dev.spellmeout.ime;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;

/** Run on the JVM against the same binary assets included in the APK. */
public final class ModelTest {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static TinyLlama load(String path) throws IOException {
        try (FileInputStream in = new FileInputStream(path)) {
            return new TinyLlama(in);
        }
    }

    private static String greedy(TinyLlama model, int steps) {
        StringBuilder text = new StringBuilder();
        for (int step = 0; step < steps; step++) {
            float[] p = model.probabilities();
            int best = 0;
            double total = 0;
            for (int i = 0; i < p.length; i++) {
                total += p[i];
                if (p[i] > p[best]) best = i;
            }
            check(Math.abs(total - 1) < 1e-5, "invalid probabilities");
            char c = model.symbol(best);
            if (c == 0) break;
            text.append(c);
            model.push(c);
        }
        return text.toString();
    }

    private static void branches(TinyLlama model, String prefix, String extension) {
        model.reset(prefix);
        int split = model.position();
        float[] initial = model.probabilities().clone();
        greedy(model, 5);
        model.rewind(split);
        check(Arrays.equals(initial, model.probabilities()), "wrong prefix after rewind");
        for (int i = 0; i < extension.length(); i++) model.push(extension.charAt(i));
        float[] branched = model.probabilities().clone();
        model.reset("");
        check(model.position() == 0, "cache not cleared");
        check(Arrays.equals(branched, model.predict(prefix + extension)), "stale branch state");
        check(!Arrays.equals(initial, branched), "ignored new context");
        StringBuilder longText = new StringBuilder(prefix);
        while (longText.length() < 70) longText.append(extension);
        float[] truncated = model.predict(longText.toString()).clone();
        model.reset("");
        check(Arrays.equals(truncated, model.predict(longText.substring(longText.length() - 64))),
                "expected most recent 64 tokens");
    }

    public static void main(String[] args) throws IOException {
        TinyLlama en = load(args.length > 0 ? args[0] : "assets/en.bin");
        check(en.token('9') == en.token('0') && en.token('Й') == en.token(' '), "tokenization");
        float[] p = en.predict("see you tomo");
        // Independent, full-sequence float reference for the upstream S0 checkpoint.
        check(Math.abs(p[en.token('r')] - 0.74243569) < 1e-4, "wrong next-token probability");
        String next = greedy(en, 8);
        check(next.equals("rrow the"), "unexpected English completion: " + next);
        branches(en, "see you ", "today");
        System.out.println("English model: see you tomo" + next + " (cache and probability checks passed)");
        if (args.length == 1) return;
        TinyLlama ru = load(args.length > 1 ? args[1] : "assets/ru.bin");
        for (char c : "абвгдеёжзийклмнопрстуфхцчшщъыьэюя".toCharArray()) {
            check(ru.symbol(ru.token(Character.toUpperCase(c))) == c, "missing Russian token " + c);
        }
        branches(ru, "привет ", "как");
        ru.reset("доброе ут");
        check(greedy(ru, 2).equals("ро"), "did not generate the stem of утро");
        ru.reset("спасиб");
        check(greedy(ru, 1).equals("о"), "did not complete спасибо");
        System.out.println("Russian model: alphabet, cache and completion checks passed");
    }
}
