package dev.spellmeout.ime;

/** Bounded spelling search for manual choices. One instance is used on the prediction worker. */
final class Spelling {
    private final long[] letters;
    private final int[][] rows = new int[3][25]; // lexicon words have at most 24 letters
    private String input;
    private int limit;
    private long mask;

    Spelling(Predictor.Word[] dictionary) {
        letters = new long[dictionary.length];
        for (int i = 0; i < dictionary.length; i++) letters[i] = mask(dictionary[i].text);
    }

    private static long mask(String word) {
        // Collisions in this cheap prefilter only cause an extra distance check.
        long bits = 0;
        for (int i = 0; i < word.length(); i++) bits |= 1L << (word.charAt(i) & 63);
        return bits;
    }

    void begin(String stem) {
        input = stem;
        mask = mask(stem);
        limit = stem.length() < 4 ? 1 : stem.length() < 7 ? 2 : 3;
    }

    void clear() {
        input = null;
        mask = 0;
    }

    /** Lower cost means a closer word. Accept a short unfinished suffix after a small typo. */
    double cost(int index, String word) {
        int n = input.length(), m = word.length();
        if (m < Math.max(2, n - limit) || m > n + (n < 4 ? limit : 5) || input.equals(word))
            return Double.POSITIVE_INFINITY;
        if (Long.bitCount(mask & ~letters[index]) > limit ||
                Long.bitCount(letters[index] & ~mask) > Math.max(limit, m - n + 1))
            return Double.POSITIVE_INFINITY;

        // Optimal string alignment distance. Only cells within the edit budget of the
        // diagonal are reachable. The third row handles adjacent transpositions.
        int[] older = rows[0], prev = rows[1], cur = rows[2];
        int stop = Math.min(m, n + limit);
        for (int j = 0; j <= stop; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            int from = Math.max(1, i - limit), to = Math.min(stop, i + limit);
            cur[from - 1] = from == 1 ? i : limit + 1;
            if (to < stop) cur[to + 1] = limit + 1;
            int min = limit + 1;
            char c = input.charAt(i - 1);
            for (int j = from; j <= to; j++) {
                int d = Math.min(cur[j - 1], prev[j]) + 1;
                d = Math.min(d, prev[j - 1] + (c == word.charAt(j - 1) ? 0 : 1));
                if (i > 1 && j > 1 && c == word.charAt(j - 2)
                        && input.charAt(i - 2) == word.charAt(j - 1))
                    d = Math.min(d, older[j - 2] + 1);
                cur[j] = d;
                min = Math.min(min, d);
            }
            if (min > limit) return Double.POSITIVE_INFINITY;
            int[] tmp = older;
            older = prev;
            prev = cur;
            cur = tmp;
        }
        double cost = m <= stop && prev[m] <= limit ? prev[m] : Double.POSITIVE_INFINITY;
        if (n >= 4) {
            for (int j = n - 1; j <= Math.min(n + 1, m - 1); j++) {
                if (prev[j] <= 1) cost = Math.min(cost, prev[j] + .55 + .22 * (m - j));
            }
        }
        if (!Double.isFinite(cost)) return cost;
        int prefix = 0, suffix = 0;
        int shorter = Math.min(n, m);
        while (prefix < shorter && input.charAt(prefix) == word.charAt(prefix)) prefix++;
        while (suffix < shorter - prefix &&
                input.charAt(n - 1 - suffix) == word.charAt(m - 1 - suffix)) suffix++;
        // Prefer a missing letter or a near-identical ending over an unrelated frequent word.
        return cost - .04 * prefix - .035 * suffix;
    }
}
