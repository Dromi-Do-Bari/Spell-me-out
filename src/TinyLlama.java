package dev.spellmeout.ime;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Single-threaded incremental decoder for makes-sense/keyboard-36kb (S0).
 * One UTF-16 letter is one token. The key/value cache and work arrays are
 * allocated once so a candidate search can branch without copying the model.
 */
public final class TinyLlama {
    private static final int LIMIT = 64, WIDTH = 24, FFN = 64, HEAD = 6;
    private static final float SCALE = (float) (1.0 / Math.sqrt(HEAD));
    private final char[] alphabet;
    private final int space;
    private final float[] embedding, finalNorm;
    private final Layer[] layers = new Layer[5];
    private final float[][] cosine = new float[LIMIT][HEAD / 2];
    private final float[][] sine = new float[LIMIT][HEAD / 2];

    private final int[] prefix = new int[LIMIT];
    private final float[][] distributions;
    private final float[] x = new float[WIDTH], norm = new float[WIDTH];
    private final float[] q = new float[WIDTH], attention = new float[WIDTH];
    private final float[] scores = new float[LIMIT], projected = new float[WIDTH];
    private final float[] gate = new float[FFN], up = new float[FFN];
    private int length;

    private static final class Layer {
        final float[] pre, wq, wk, wv, wo, post, wGate, wUp, wDown;
        final float[] keys = new float[LIMIT * WIDTH], values = new float[LIMIT * WIDTH];

        Layer(DataInputStream in) throws IOException {
            pre = read(in, WIDTH);
            wq = read(in, WIDTH * WIDTH);
            wk = read(in, WIDTH * WIDTH);
            wv = read(in, WIDTH * WIDTH);
            wo = read(in, WIDTH * WIDTH);
            post = read(in, WIDTH);
            wGate = read(in, FFN * WIDTH);
            wUp = read(in, FFN * WIDTH);
            wDown = read(in, WIDTH * FFN);
        }
    }

    private static float[] read(DataInputStream in, int count) throws IOException {
        float[] result = new float[count];
        for (int i = 0; i < count; i++) result[i] = in.readFloat();
        return result;
    }

    /** Reads one SMO1 model. The caller owns the stream. */
    public TinyLlama(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(stream));
        if (in.readInt() != 0x534d4f31) throw new IOException("Incorrect SMO1 header");
        int size = in.readInt();
        if (size < 2 || size > 256) throw new IOException("Invalid vocabulary size");
        alphabet = new char[size];
        int separator = -1;
        for (int i = 0; i < size; i++) {
            alphabet[i] = in.readChar();
            if (alphabet[i] == ' ') separator = i;
        }
        if (separator < 0) throw new IOException("No space token");
        space = separator;
        embedding = read(in, size * WIDTH);
        for (int i = 0; i < layers.length; i++) layers[i] = new Layer(in);
        finalNorm = read(in, WIDTH);
        if (in.read() != -1) throw new IOException("Trailing model data");
        distributions = new float[LIMIT + 1][size];
        Arrays.fill(distributions[0], 1f / size);
        for (int pos = 0; pos < LIMIT; pos++) {
            for (int i = 0; i < HEAD / 2; i++) {
                double angle = pos / Math.pow(100.0, 2.0 * i / HEAD);
                cosine[pos][i] = (float) Math.cos(angle);
                sine[pos][i] = (float) Math.sin(angle);
            }
        }
    }

    public int token(char c) {
        if (c == 0) return space;
        c = c >= '0' && c <= '9' ? '0' : Character.toLowerCase(c);
        for (int i = 0; i < alphabet.length; i++) if (alphabet[i] == c) return i;
        return space;
    }

    public char symbol(int id) { return alphabet[id]; }

    public int position() { return length; }

    /** Read-only view until this cache position is overwritten or cleared. */
    public float[] probabilities() { return distributions[length]; }

    public float[] predict(String context) {
        reset(context);
        return probabilities();
    }

    /** Reuse the common prefix. An empty context clears the in-memory cache. */
    public void reset(String context) {
        if (context.isEmpty()) {
            length = 0;
            Arrays.fill(prefix, 0);
            for (int i = 1; i < distributions.length; i++) Arrays.fill(distributions[i], 0);
            for (Layer layer : layers) {
                Arrays.fill(layer.keys, 0);
                Arrays.fill(layer.values, 0);
            }
            return;
        }
        int start = Math.max(0, context.length() - LIMIT);
        int same = 0;
        while (same < length && start + same < context.length()
                && prefix[same] == token(context.charAt(start + same))) same++;
        length = same;
        for (int i = start + same; i < context.length(); i++) push(context.charAt(i));
    }

    /** Restore a previously visited prefix of the current branch. */
    public void rewind(int position) {
        if (position < 0 || position > length) throw new IllegalArgumentException("Invalid prefix");
        length = position;
    }

    public void push(char c) {
        if (length == LIMIT) throw new IllegalStateException("Context is full");
        int id = token(c);
        prefix[length] = id;
        System.arraycopy(embedding, id * WIDTH, x, 0, WIDTH);
        int base = length * WIDTH;
        for (Layer layer : layers) {
            normalize(layer.pre);
            multiply(layer.wq, norm, q, 0, WIDTH);
            multiply(layer.wk, norm, layer.keys, base, WIDTH);
            multiply(layer.wv, norm, layer.values, base, WIDTH);
            rotate(q, 0);
            rotate(layer.keys, base);
            attend(layer);
            multiply(layer.wo, attention, projected, 0, WIDTH);
            for (int i = 0; i < WIDTH; i++) x[i] += projected[i];

            normalize(layer.post);
            multiply(layer.wGate, norm, gate, 0, FFN);
            multiply(layer.wUp, norm, up, 0, FFN);
            for (int i = 0; i < FFN; i++) {
                gate[i] = gate[i] * up[i] / (1f + (float) Math.exp(-gate[i]));
            }
            multiply(layer.wDown, gate, projected, 0, WIDTH);
            for (int i = 0; i < WIDTH; i++) x[i] += projected[i];
        }
        normalize(finalNorm);
        float[] next = distributions[++length];
        multiply(embedding, norm, next, 0, alphabet.length);
        softmax(next, alphabet.length);
    }

    private void normalize(float[] weights) {
        float squares = 0;
        for (float v : x) squares += v * v;
        float scale = (float) (1.0 / Math.sqrt(squares / WIDTH + 1e-6f));
        for (int i = 0; i < WIDTH; i++) norm[i] = x[i] * scale * weights[i];
    }

    private static void multiply(float[] matrix, float[] vector, float[] out, int offset, int rows) {
        int index = 0;
        for (int r = 0; r < rows; r++) {
            float sum = 0;
            for (float value : vector) sum += matrix[index++] * value;
            out[offset + r] = sum;
        }
    }

    // Hugging Face Llama pairs the first half of each head with the second.
    private void rotate(float[] vector, int offset) {
        for (int head = offset; head < offset + WIDTH; head += HEAD) {
            for (int j = 0; j < HEAD / 2; j++) {
                int first = head + j, second = first + HEAD / 2;
                float a = vector[first], b = vector[second];
                float cos = cosine[length][j], sin = sine[length][j];
                vector[first] = cos * a - sin * b;
                vector[second] = sin * a + cos * b;
            }
        }
    }

    private void attend(Layer layer) {
        Arrays.fill(attention, 0);
        for (int head = 0; head < WIDTH; head += HEAD) {
            for (int t = 0; t <= length; t++) {
                float dot = 0;
                for (int i = head; i < head + HEAD; i++) dot += q[i] * layer.keys[t * WIDTH + i];
                scores[t] = dot * SCALE;
            }
            softmax(scores, length + 1);
            for (int t = 0; t <= length; t++) {
                for (int i = head; i < head + HEAD; i++) {
                    attention[i] += scores[t] * layer.values[t * WIDTH + i];
                }
            }
        }
    }

    private static void softmax(float[] vector, int count) {
        float max = vector[0];
        for (int i = 1; i < count; i++) max = Math.max(max, vector[i]);
        float sum = 0;
        for (int i = 0; i < count; i++) {
            vector[i] = (float) Math.exp(vector[i] - max);
            sum += vector[i];
        }
        for (int i = 0; i < count; i++) vector[i] /= sum;
    }
}
