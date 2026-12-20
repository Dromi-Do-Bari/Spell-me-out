package dev.spellmeout.ime;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** One instance per layout. Called only on the keyboard's prediction worker. */
final class Predictor {
    static final int MAX_SUGGESTIONS = 12;
    private static final String[] NONE = new String[0];
    private final TinyLlama model;
    private final SwipeDecoder decoder;
    private final Spelling spelling;
    private final String alphabet;
    private final Word[] byFrequency;
    private final Word[][] initials;
    private final Map<String, Word> dictionary;
    private final Map<String, int[]> contexts;

    static final class Word {
        final String text;
        final int count;
        Word(String text, int count) {
            this.text = text;
            this.count = count;
        }
    }

    Predictor(InputStream weights, InputStream lexicon) throws IOException {
        model = new TinyLlama(weights);
        alphabet = model.token('ё') != model.token(' ') ? "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
                : "abcdefghijklmnopqrstuvwxyz";
        decoder = new SwipeDecoder(alphabet.indexOf('ё') >= 0);
        DataInputStream in = new DataInputStream(new BufferedInputStream(lexicon));
        if (in.readInt() != 0x4c455831) throw new IOException("Invalid lexicon");
        int size = in.readInt();
        byFrequency = new Word[size];
        dictionary = new HashMap<>(size * 4 / 3 + 1);
        for (int i = 0; i < size; i++) {
            Word w = new Word(in.readUTF(), in.readInt());
            byFrequency[i] = w;
            dictionary.put(w.text, w);
        }
        spelling = new Spelling(byFrequency);
        // Keep frequency order. Swiping can match rare words by shape;
        // ordinary completions still stop at the first singleton.
        initials = new Word[alphabet.length()][];
        int[] counts = new int[initials.length];
        for (Word w : byFrequency) {
            int index = alphabet.indexOf(w.text.charAt(0));
            if (index >= 0) counts[index]++;
        }
        for (int i = 0; i < counts.length; i++) initials[i] = new Word[counts[i]];
        Arrays.fill(counts, 0);
        for (Word w : byFrequency) {
            int index = alphabet.indexOf(w.text.charAt(0));
            if (index >= 0) initials[index][counts[index]++] = w;
        }
        size = in.readInt();
        contexts = new HashMap<>(size * 4 / 3 + 1);
        for (int i = 0; i < size; i++) {
            String key = in.readUTF();
            int[] pairs = new int[in.readUnsignedByte() * 2];
            for (int j = 0; j < pairs.length; j++) pairs[j] = in.readInt();
            contexts.put(key, pairs);
        }
    }

    void clear() {
        model.reset("");
    }

    private final class Input {
        final String stem, original, history;
        final boolean valid;
        final int[] one, two;

        Input(String before) {
            int end = before.length(), begin = end;
            while (begin > 0 && Character.isLetter(before.charAt(begin - 1))) begin--;
            original = before.substring(begin);
            stem = original.toLowerCase(Locale.ROOT);
            history = before.substring(Math.max(0, begin - 32), begin).toLowerCase(Locale.ROOT);
            int start = begin;
            while (start > 0 && !Character.isWhitespace(before.charAt(start - 1))) start--;
            boolean safe = true;
            for (int i = start; i < begin; i++) {
                if ("(«“\"[".indexOf(before.charAt(i)) < 0) safe = false;
            }
            for (int i = 0; i < stem.length(); i++) {
                if (alphabet.indexOf(stem.charAt(i)) < 0) safe = false;
            }
            valid = safe && stem.length() <= 22 && (begin == 0 || !stem.isEmpty()
                    || Character.isWhitespace(before.charAt(begin - 1)));
            int boundary = Math.max(Math.max(history.lastIndexOf('.'), history.lastIndexOf('?')),
                    Math.max(history.lastIndexOf('!'), history.lastIndexOf('\n')));
            String h = history.substring(boundary + 1).trim();
            int prev = h.lastIndexOf(' ');
            one = contexts.get(h.isEmpty() ? "^" : h.substring(prev + 1));
            two = contexts.get(prev < 0 ? "^ " + h : h.substring(h.lastIndexOf(' ', prev - 1) + 1));
        }

        String cased(String text) {
            if (original.length() > 1 && original.equals(original.toUpperCase(Locale.ROOT)))
                return text.toUpperCase(Locale.ROOT);
            if ((!original.isEmpty() && Character.isUpperCase(original.charAt(0)))
                    || text.equals("i") || text.startsWith("i'"))
                return Character.toUpperCase(text.charAt(0)) + text.substring(1);
            return text;
        }
    }

    private static final class Choice {
        final Word word;
        double score;
        Choice(Word word, double score) {
            this.word = word;
            this.score = score;
        }
    }

    private static final Comparator<Choice> BEST = (a, b) -> {
        int order = Double.compare(b.score, a.score);
        return order == 0 ? a.word.text.compareTo(b.word.text) : order;
    };

    // Score the proposed continuation (including a word boundary) under the
    // character Transformer. Branches share the already computed left context.
    private double likelihood(String text, int offset, int limit) {
        int position = model.position();
        double result = 0;
        int n = Math.min(text.length() + 1 - offset, limit);
        for (int j = 0; j < n; j++) {
            char c = offset + j == text.length() ? ' ' : text.charAt(offset + j);
            result += Math.log(1e-9 + model.probabilities()[model.token(c)]);
            if (j + 1 < n) model.push(c);
        }
        model.rewind(position);
        return result;
    }

    private void addContext(Map<Word, Double> pool, int[] pairs, String prefix, double weight) {
        if (pairs == null) return;
        for (int i = 0; i < pairs.length; i += 2) {
            Word w = byFrequency[pairs[i]];
            if (w.text.startsWith(prefix) && w.text.length() > prefix.length())
                pool.put(w, pool.getOrDefault(w, 0.0) + weight * Math.log1p(pairs[i+1]));
        }
    }

    String[] swipe(String before, float[] xs, float[] ys) {
        // The gesture starts a new word even if the editor hasn't inserted
        // a separator yet. Reuse the same context counts as tap suggestions.
        Input input = new Input(before + " ");
        Map<Word, Double> context = new HashMap<>();
        addContext(context, input.one, "", 1);
        addContext(context, input.two, "", 1.5);
        return decoder.match(xs, ys, alphabet, initials, context);
    }

    String[] suggest(String before) {
        Input input = new Input(before);
        if (!input.valid || before.trim().isEmpty()) return NONE;
        String prefix = input.stem;
        int length = prefix.length();
        Map<Word, Double> pool = new HashMap<>();
        addContext(pool, input.one, prefix, 1.45);
        addContext(pool, input.two, prefix, 2.1);
        // Keep the search small, even for an empty prefix after a space.
        int remaining = length == 0 ? 80 : 36;
        Word[] bucket = length == 0 ? byFrequency : initials[alphabet.indexOf(prefix.charAt(0))];
        for (Word w : bucket) {
            if (w.count < 2) break;
            if (w.text.length() > length && w.text.startsWith(prefix)) {
                pool.putIfAbsent(w, 0.0);
                if (--remaining == 0) break;
            }
        }
        if (!pool.isEmpty() && length >= 3 && !dictionary.containsKey(prefix)) {
            for (Choice fix : edits(input)) {
                if (!fix.word.text.startsWith(prefix))
                    pool.putIfAbsent(fix.word, fix.score - 0.45 * Math.log(fix.word.count) - 1.8);
            }
        }
        float[] p = pool.isEmpty() ? null : model.predict(input.history + prefix);
        ArrayList<Choice> best = new ArrayList<>();
        for (Map.Entry<Word, Double> entry : pool.entrySet()) {
            Word w = entry.getKey();
            double score = entry.getValue() + (length == 0 ? 0.20 : 0.45) * Math.log(w.count);
            if (w.text.startsWith(prefix))
                score += 0.36 * Math.log(1e-8 + p[model.token(w.text.charAt(length))]);
            best.add(new Choice(w, score));
        }
        best.sort(BEST);
        if (best.size() > MAX_SUGGESTIONS) best.subList(MAX_SUGGESTIONS, best.size()).clear();
        for (Choice candidate : best) {
            String word = candidate.word.text;
            if (word.startsWith(prefix)) {
                int n = Math.min(6, word.length() - length + 1);
                candidate.score += 0.65 * likelihood(word, length, n) / Math.sqrt(n);
            } else {
                candidate.score -= length <= 3 ? 3.2 : 2.0;
            }
        }
        best.sort(BEST);
        // Preserve the model's completion ranking and fill empty slots with close spellings.
        if (length >= 2 && best.size() < MAX_SUGGESTIONS)
            addSimilar(input, pool, best);
        String[] result = new String[length == 0 ? Math.min(3, best.size()) : best.size()];
        for (int i = 0; i < result.length; i++) result[i] = input.cased(best.get(i).word.text);
        return result;
    }

    private void addSimilar(Input input, Map<Word, Double> existing, ArrayList<Choice> best) {
        int room = MAX_SUGGESTIONS - best.size();
        ArrayList<Choice> near = new ArrayList<>(room + 1);
        spelling.begin(input.stem);
        try {
            for (int i = 0; i < byFrequency.length; i++) {
                Word w = byFrequency[i];
                double cost = spelling.cost(i, w.text);
                if (!Double.isFinite(cost) || existing.containsKey(w)) continue;
                double score = -cost + .084 * Math.log(w.count) +
                        .09 * support(input.one, w) + .13 * support(input.two, w);
                if (near.size() == room && score <= near.get(room - 1).score) continue;
                int at = near.size();
                while (at > 0 && score > near.get(at - 1).score) at--;
                near.add(at, new Choice(w, score));
                if (near.size() > room) near.remove(room);
            }
        } finally {
            spelling.clear();
        }
        best.addAll(near);
    }

    private void consider(Map<Word, Double> options, String text, double bonus) {
        Word w = dictionary.get(text);
        if (w == null || w.count < 4 || text.length() < 3) return;
        options.put(w, Math.max(options.getOrDefault(w, -10.0), bonus));
    }

    private double support(int[] pairs, Word w) {
        if (pairs != null)
            for (int i = 0; i < pairs.length; i += 2)
                if (byFrequency[pairs[i]] == w) return Math.log1p(pairs[i + 1]);
        return 0;
    }

    private ArrayList<Choice> edits(Input input) {
        Map<Word, Double> options = new HashMap<>();
        String s = input.stem;
        int n = s.length();
        for (int i = 0; i <= n; i++) {
            String left = s.substring(0, i), right = s.substring(i);
            String rest = i < n ? s.substring(i + 1) : "";
            if (i < n)
                consider(options, left + rest, i > 0 && s.charAt(i - 1) == s.charAt(i) ? 2 : 0);
            if (i + 1 < n)
                consider(options, left + s.charAt(i+1) + s.charAt(i) + s.substring(i+2), 2.6);
            for (int j = 0; j < alphabet.length(); j++) {
                char c = alphabet.charAt(j);
                if (i < n) consider(options, left + c + rest, -0.5);
                consider(options, left + c + right, i > 0 && s.charAt(i-1) == c ? 3.1 : 0);
            }
        }
        ArrayList<Choice> list = new ArrayList<>();
        for (Map.Entry<Word, Double> entry : options.entrySet()) {
            Word w = entry.getKey();
            double prior = Math.log(w.count) * 0.65 + entry.getValue()
                    + 0.6 * support(input.one, w) + support(input.two, w);
            list.add(new Choice(w, prior));
        }
        list.sort(BEST);
        if (list.size() > 8) list.subList(8, list.size()).clear();
        return list;
    }

    private static boolean swapped(String a, String b) {
        if (a.length() != b.length()) return false;
        int i = 0;
        while (i < a.length() && a.charAt(i) == b.charAt(i)) i++;
        return i + 1 < a.length() && a.charAt(i) == b.charAt(i+1)
                && a.charAt(i+1) == b.charAt(i) && a.substring(i+2).equals(b.substring(i+2));
    }

    String correct(String before) {
        Input input = new Input(before);
        String s = input.stem;
        if (!input.valid || s.length() < 3 || dictionary.containsKey(s)
                || !input.original.substring(1).equals(s.substring(1))) return null;
        ArrayList<Choice> candidates = edits(input);
        if (candidates.isEmpty()) return null;
        model.reset(input.history);
        double original = likelihood(s, 0, 24);
        for (Choice choice : candidates) {
            String target = choice.word.text;
            double change = likelihood(target, 0, 24) - original + 1.7 * (target.length() - s.length());
            choice.score += 0.5 * Math.max(-8, Math.min(10, change));
        }
        candidates.sort(BEST);
        Choice top = candidates.get(0);
        boolean ambiguous = candidates.size() > 1 && top.score - candidates.get(1).score < 1;
        if (ambiguous || top.score < 5.2 || top.word.count < 8) return null;
        // A rare near-match should not override a much more frequent alternative.
        if (candidates.size() > 1 && candidates.get(1).word.count > 10 * top.word.count
                && top.score - candidates.get(1).score < 2) return null;
        String target = top.word.text;
        if (s.length() <= 4 && target.length() < s.length()) return null;
        if (s.length() == 3 && (top.score < 9 || !swapped(s, target))) return null;
        if (Character.isUpperCase(input.original.charAt(0)) && top.score < 7
                && !swapped(s, target)) return null;
        return input.cased(top.word.text);
    }
}
