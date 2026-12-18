package dev.spellmeout.ime;

/** UTF-16 offsets for a leftward deletion gesture in the text before the cursor. */
final class WordDeletion {
    private WordDeletion() {}

    static int start(String before, int count) {
        int end = before.length();
        for (int step = 0; step < count && end > 0; step++) {
            int i = end;
            while (i > 0 && space(before.charAt(i - 1)) && !lineBreak(before.charAt(i - 1))) i--;
            if (i == 0) return step == 0 ? 0 : end;
            // Stopping at each newline prevents a short drag from erasing the preceding line.
            if (lineBreak(before.charAt(i - 1))) {
                end = i - (i >= 2 && before.startsWith("\r\n", i - 2) ? 2 : 1);
                continue;
            }
            // Attach trailing punctuation to its word, but keep a standalone run as one step.
            while (i > 0 && punctuation(before.codePointBefore(i)))
                i -= Character.charCount(before.codePointBefore(i));
            if (i > 0 && !space(before.charAt(i - 1))) i = tokenStart(before, i);
            end = i;
        }
        return end;
    }

    private static boolean lineBreak(char c) {
        return c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085';
    }

    private static boolean punctuation(int c) {
        int type = Character.getType(c);
        return type >= Character.DASH_PUNCTUATION && type <= Character.OTHER_PUNCTUATION
                || type == Character.INITIAL_QUOTE_PUNCTUATION || type == Character.FINAL_QUOTE_PUNCTUATION;
    }

    private static int tokenStart(String s, int end) {
        int i = clusterStart(s, end);
        if (wordPart(s, i, end)) {
            while (i > 0) {
                int j = i;
                if ("'’ʼ-_‐‑".indexOf(s.charAt(j - 1)) >= 0) j--;
                if (j == 0) break;
                int previous = clusterStart(s, j);
                if (!wordPart(s, previous, j)) break;
                i = previous;
            }
        }
        while (i > 0 && "«“‘„\"'([{".indexOf(s.charAt(i - 1)) >= 0) i--;
        return i;
    }

    private static boolean wordPart(String s, int start, int end) {
        return Character.isLetterOrDigit(s.codePointAt(start)) && s.charAt(end - 1) != '\u20e3';
    }

    // Keep accented letters, skin tones, keycaps and joined emoji intact.
    private static int clusterStart(String s, int end) {
        int i = end;
        do {
            int c = s.codePointBefore(i);
            i -= Character.charCount(c);
            if (i == 0 || space(s.charAt(i - 1))) break;
            int type = Character.getType(c);
            if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK || c >= 0x1f3fb && c <= 0x1f3ff
                    || c >= 0xe0020 && c <= 0xe007f) continue;
            if (regional(c)) {
                // Regional indicators pair from the left, even for adjacent flags.
                int j = i;
                while (j > 0 && regional(s.codePointBefore(j))) j -= 2;
                return (i - j) % 4 == 2 ? i - 2 : i;
            }
            if (s.charAt(i - 1) != '\u200d' || i > 1 && space(s.charAt(i - 2))) break;
            i--;
        } while (i > 0);
        return i;
    }

    private static boolean regional(int c) {
        return c >= 0x1f1e6 && c <= 0x1f1ff;
    }
}
