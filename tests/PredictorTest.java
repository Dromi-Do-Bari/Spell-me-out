package dev.spellmeout.ime;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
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
        if (result.length > 12 || !Arrays.asList(result).subList(0, Math.min(3, result.length)).contains(expected))
            throw new AssertionError(before + ": expected " + expected + " in " + Arrays.toString(result));
        cases++;
    }

    private static void choices(Predictor model, String before, int expectedSize) {
        String[] result = model.suggest(before);
        HashSet<String> unique = new HashSet<>(Arrays.asList(result));
        if (result.length != expectedSize || unique.size() != expectedSize || unique.contains("")
                || unique.contains(null) || unique.contains(before))
            throw new AssertionError(before + ": unexpected choices " + Arrays.toString(result));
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
        choices(ru, "пр", 12);
        choices(en, "th", 12);
        choices(ru, "подскази", 12);
        choices(ru, "доброе ", 3);
        choices(en, "hello ", 3);
        suggests(ru, "подскази", "подсказки");
        suggests(ru, "Отлтично", "Отлично");
        suggests(ru, "приветтт", "привет");
        suggests(ru, "клавитруа", "клавиатура");
        suggests(ru, "клавиатура", "клавиатуре");
        suggests(ru, "здраствуите", "здравствуйте");
        suggests(ru, "зраствуте", "здравствуйте");
        suggests(ru, "ёжк", "ёжик");
        suggests(en, "hlloo", "hello");
        suggests(en, "sugestons", "suggestions");
        suggests(en, "beatifull", "beautiful");
        fixes(ru, "подскази", null);
        fixes(ru, "клавитруа", null);
        fixes(en, "sugestons", null);
        for (String word : new String[]{"", "123", "шщщшццъъь", "aпрвиет", "тест@првиет"})
            choices(ru, word, 0);
        for (String word : new String[]{"name@wrold", "https://wrold", "3wrold", "првиет",
                "thiswordislongerthantwentytwoletters"})
            choices(en, word, 0);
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
