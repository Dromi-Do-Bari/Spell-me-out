package dev.spellmeout.ime;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;

/** Regression cases for the shipped dictionaries, neural ranking and editing policy. */
public class PredictorTest {
    private static int cases;
    private static Predictor load(String name) throws IOException {
        try (FileInputStream weights = new FileInputStream("assets/" + name + ".bin");
             FileInputStream lex = new FileInputStream("assets/" + name + ".lex")) {
            return new Predictor(weights, lex);
        }
    }

    private static void fixes(Predictor model, String before, String expected) {
        String actual = model.correct(before);
        if (!Objects.equals(actual, expected))
            throw new AssertionError(before + ": expected " + expected + ", got " + actual);
        cases++;
    }

    private static void suggests(Predictor model, String before, String expected) {
        String[] result = model.suggest(before);
        if (result.length > 3 || !Arrays.asList(result).contains(expected))
            throw new AssertionError(before + ": expected " + expected + " in " + Arrays.toString(result));
        cases++;
    }

    public static void main(String[] args) throws IOException {
        Predictor ru = load("ru"), en = load("en");
        fixes(ru, "првиет", "привет");
        fixes(ru, "Превет", "Привет");
        fixes(ru, "спасбо", "спасибо");
        fixes(ru, "пожалуста", "пожалуйста");
        fixes(ru, "сегодян", "сегодня");
        fixes(ru, "клваиатура", "клавиатура");
        fixes(en, "teh", "the");
        fixes(en, "helo", "hello");
        fixes(en, "wrold", "world");
        fixes(en, "tomorow", "tomorrow");
        fixes(en, "recieve", "receive");
        fixes(en, "freind", "friend");
        suggests(ru, "прив", "привет");
        suggests(ru, "Прив", "Привет");
        suggests(ru, "как ", "дела");
        suggests(ru, "доброе ", "утро");
        suggests(ru, "спокойной ", "ночи");
        suggests(ru, "я тебя ", "люблю");
        suggests(en, "see you tomo", "tomorrow");
        suggests(en, "thank ", "you");
        suggests(en, "how are ", "you");
        suggests(en, "hello ", "world");
        suggests(en, "good ", "morning");
        suggests(en, "hel", "hello");
        for (String word : new String[]{"", "123", "привет", "прив", "Егор", "ПРВИЕТ",
                "ПрВиЕт", "кто-првиет", "1првиет", "aпрвиет", "hello", "тест@првиет"})
            fixes(ru, word, null);
        for (String word : new String[]{"", "a", "foo", "openAI", "GitHub", "hello", "tomo",
                "WROLD", "demo_hlelo", "name@wrold", "3wrold", "https://wrold", "првиет"})
            fixes(en, word, null);
        en.clear();
        ru.clear();
        suggests(ru, "длинный контекст длинный контекст длинный контекст длинный контекст " + "доброе ", "утро");
        System.out.println("Predictor: " + cases + " cases passed");
    }
}
