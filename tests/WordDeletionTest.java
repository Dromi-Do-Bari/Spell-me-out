package dev.spellmeout.ime;

public final class WordDeletionTest {
    private static void check(String text, String... remaining) {
        for (int count = 0; count <= remaining.length; count++) {
            int start = WordDeletion.start(text, count);
            String expected = count == 0 ? text : remaining[count - 1];
            if (!text.substring(0, start).equals(expected))
                throw new AssertionError("Delete " + count + " from [" + text + "] left ["
                        + text.substring(0, start) + "], expected [" + expected + "]");
        }
    }

    public static void main(String[] args) {
        check("", "");
        check("   ", "", "");
        check("один два три", "один два ", "один ", "", "");
        check("one, two!  ", "one, ", "");
        check("  «Привет!»  ", "  ", "  ");
        check("one,два", "one,", "");
        check("yes ?! ", "yes ", "");
        check("...", "");
        check("текст\n", "текст", "");
        check("text\r\n   ", "text", "");
        check("first\n  second", "first\n  ", "first", "");
        check("one\u00a0two\t", "one\u00a0", "");
        check("let’s don't", "let’s ", "");
        check("ну кто-нибудь?", "ну ", "");
        check("one twenty‑two", "one ", "");
        check("test 123", "test ", "");
        check("слово cafe\u0301", "слово ", "");
        check("й е\u0308лка", "й ", "");
        check("a🙂b", "a🙂", "a", "");
        check("go👍🏽!", "go", "");
        check("это👩🏾‍💻", "это", "");
        check("x👩‍👩‍👧‍👦", "x", "");
        check("y❤️", "y", "");
        check("a🇷🇺🇬🇧", "a🇷🇺", "a", "");
        check("1️⃣2️⃣", "1️⃣", "");
        System.out.println("Word deletion checks passed");
    }
}
