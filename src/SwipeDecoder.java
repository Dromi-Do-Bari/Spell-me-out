package dev.spellmeout.ime;

import java.util.Arrays;
import java.util.Map;

import dev.spellmeout.ime.Predictor.Word;

/** Offline gesture search. Coordinates are in key widths and row heights. */
final class SwipeDecoder {
    private static final int SAMPLES = 40, BAND = 5;
    private static final float END_RADIUS_SQ = 1.15f * 1.15f;
    private final float[] x = new float['ё' + 1], y = new float['ё' + 1];

    SwipeDecoder(boolean ru) {
        row(ru ? "йцукенгшщзх" : "qwertyuiop", .5f, 0);
        row(ru ? "фывапролджэ" : "asdfghjkl", ru ? .5f : 1, 1);
        row(ru ? "ячсмитьбю" : "zxcvbnm", ru ? 1.5f : 2, 2);
        x['ё'] = x['е'];
        y['ё'] = y['е'];
        x['ъ'] = x['ь'];
        y['ъ'] = y['ь'];
    }

    private void row(String letters, float first, int height) {
        for (int i = 0; i < letters.length(); i++) {
            x[letters.charAt(i)] = first + i;
            y[letters.charAt(i)] = height;
        }
    }

    private static float square(float v) { return v * v; }

    /** Parameterize a polyline by distance so speed and event rate do not matter. */
    private static final class Path {
        final float[] vx, vy, distance;
        final float[] sx = new float[SAMPLES], sy = new float[SAMPLES];
        int size;
        float length;

        Path(int capacity) {
            vx = new float[capacity];
            vy = new float[capacity];
            distance = new float[capacity];
        }

        void add(float px, float py, float minStep) {
            if (size == 0) length = 0;
            else {
                float d = square(px - vx[size-1]) + square(py - vy[size-1]);
                if (d <= minStep * minStep) return;
                length += (float) Math.sqrt(d);
            }
            vx[size] = px;
            vy[size] = py;
            distance[size++] = length;
        }

        void sample() {
            int end = 1;
            for (int i = 0; i < SAMPLES; i++) {
                float pos = length * i / (SAMPLES - 1);
                while (end < size - 1 && distance[end] < pos) end++;
                int start = end - 1;
                float t = (pos - distance[start]) / (distance[end] - distance[start]);
                sx[i] = vx[start] + t * (vx[end] - vx[start]);
                sy[i] = vy[start] + t * (vy[end] - vy[start]);
            }
        }
    }

    // Banded dynamic time warping allows fingers to cut corners. Reuse a
    // single row and abandon candidates that cannot reach the best three.
    private static float distance(Path a, Path b, float[] cost, float limit) {
        Arrays.fill(cost, Float.POSITIVE_INFINITY);
        cost[0] = 0;
        for (int i = 0; i < SAMPLES; i++) {
            int start = Math.max(0, i - BAND), end = Math.min(SAMPLES - 1, i + BAND);
            float diagonal = cost[start], best = Float.POSITIVE_INFINITY;
            cost[start] = Float.POSITIVE_INFINITY;
            for (int j = start; j <= end; j++) {
                float above = cost[j+1];
                float prior = Math.min(diagonal, Math.min(above, cost[j]) + .035f);
                diagonal = above;
                float d = square(a.sx[i] - b.sx[j]) + square(a.sy[i] - b.sy[j]);
                cost[j+1] = prior + d;
                best = Math.min(best, cost[j+1]);
            }
            if (best > limit * SAMPLES) return Float.POSITIVE_INFINITY;
        }
        return cost[SAMPLES] / SAMPLES;
    }

    private float offset(char key, float px, float py) {
        return square(px - x[key]) + square(py - y[key]);
    }

    String[] match(float[] xs, float[] ys, String alphabet, Word[][] initials, Map<Word, Double> context) {
        if (xs == null || ys == null || xs.length < 2 || xs.length != ys.length) return new String[0];
        int last = xs.length - 1;
        Path trace = new Path(xs.length);
        for (int i = 0; i <= last; i++) {
            if (!Float.isFinite(xs[i]) || !Float.isFinite(ys[i])) return new String[0];
            trace.add(xs[i], ys[i], i == last ? 0 : .10f);
        }
        if (trace.length < .55f || trace.length > 200) return new String[0];
        trace.sample();

        Path ideal = new Path(24); // Lexicon builder caps tokens at 24 characters.
        float[] cost = new float[SAMPLES+1];
        float[] scores = {.58f, .58f, .58f};
        String[] result = new String[scores.length];
        int count = 0;
        for (int bucket = 0; bucket < initials.length; bucket++) {
            float start = offset(alphabet.charAt(bucket), xs[0], ys[0]);
            if (start > END_RADIUS_SQ) continue;
            for (Word w : initials[bucket]) {
                String s = w.text;
                if (s.length() < 2 || s.length() > ideal.vx.length) continue;
                float end = offset(s.charAt(s.length() - 1), xs[last], ys[last]);
                if (end > END_RADIUS_SQ) continue;
                ideal.size = 0;
                for (int i = 0; i < s.length(); i++) {
                    char key = s.charAt(i);
                    // Repeated letters and apostrophes don't require extra turns.
                    if (key != '\'') ideal.add(x[key], y[key], 0);
                }
                if (ideal.size < 2 || ideal.length < .66f * trace.length - 1
                        || ideal.length > 1.6f * trace.length + 1) continue;
                // Endpoints are deliberate. Frequency and local phrase counts
                // mainly break ties between similar or identical word paths.
                float prior = .18f * (start + end) - .010f * (float) Math.log(w.count)
                        - .014f * context.getOrDefault(w, 0.0).floatValue();
                if (prior >= scores[2]) continue;
                ideal.sample();
                float score = prior + distance(trace, ideal, cost, scores[2] - prior);
                if (score >= scores[2]) continue;
                int at = 2;
                while (at > 0 && score < scores[at-1]) {
                    scores[at] = scores[at-1];
                    result[at] = result[at-1];
                    at--;
                }
                scores[at] = score;
                result[at] = s;
                if (count < 3) count++;
            }
        }
        return Arrays.copyOf(result, count);
    }
}
