package com.brahmadeo.supertonic.tts.utils;

/**
 * Changes the speed of finished 16-bit mono speech without changing its pitch.
 *
 * <p>The Supertonic duration predictor drops words when it is asked to talk fast, so the system
 * engine synthesizes at 1.0x and speeds the audio up here instead. This is pitch-synchronous
 * overlap-add: find the local pitch period, then cross-fade whole periods out (or in).
 */
public final class SpeechTimeStretcher {
    private static final int MIN_PITCH_HZ = 65;
    private static final int MAX_PITCH_HZ = 400;
    /** Pitch search runs on a coarse grid at about this rate, then is refined at full rate. */
    private static final int SEARCH_RATE_HZ = 4000;

    private SpeechTimeStretcher() {}

    /** @param pcm little-endian 16-bit mono PCM. @param speed 2.0 means half the duration. */
    public static byte[] stretch(byte[] pcm, int sampleRate, float speed) {
        if (Float.isNaN(speed) || speed <= 0f) throw new IllegalArgumentException("speed=" + speed);
        if (Math.abs(speed - 1f) < 0.01f || pcm.length < 4) return pcm;

        int n = pcm.length / 2;
        short[] in = new short[n];
        for (int i = 0; i < n; i++) {
            in[i] = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
        }
        Buffer out = new Buffer((int) (n / speed) + sampleRate / 10);
        if (speed > 1f) speedUp(in, sampleRate, speed, out); else slowDown(in, sampleRate, speed, out);
        return out.toBytes();
    }

    private static void speedUp(short[] in, int rate, float speed, Buffer out) {
        int maxPeriod = rate / MIN_PITCH_HZ;
        int pos = 0;
        double carry = 0; // fractional samples, so long clips do not drift
        while (pos + 2 * maxPeriod <= in.length) {
            int period = findPeriod(in, pos, rate);
            int fade;
            double copyExact;
            if (speed >= 2f) {
                double fadeExact = period / (speed - 1.0) + carry;
                fade = Math.max(1, (int) fadeExact);
                carry = fadeExact - fade;
                copyExact = 0;
            } else {
                fade = period;
                copyExact = period * (2.0 - speed) / (speed - 1.0) + carry;
            }
            // Cross-fade from the current period into the one after it, skipping one period.
            for (int i = 0; i < fade; i++) {
                out.add((in[pos + i] * (fade - i) + in[pos + period + i] * i) / fade);
            }
            pos += period + fade;
            if (speed < 2f) {
                int copy = Math.max(0, (int) copyExact);
                carry = copyExact - copy;
                copy = Math.min(copy, in.length - pos);
                out.add(in, pos, copy);
                pos += copy;
            }
        }
        out.add(in, pos, in.length - pos); // Keep the tail whole: never lose a final consonant.
    }

    private static void slowDown(short[] in, int rate, float speed, Buffer out) {
        int maxPeriod = rate / MIN_PITCH_HZ;
        int pos = 0;
        double carry = 0;
        while (pos + 2 * maxPeriod <= in.length) {
            int period = findPeriod(in, pos, rate);
            // Emit one period, then repeat it cross-faded, so each step adds one extra period.
            double advanceExact = period * speed / (1.0 - speed) + carry;
            int advance = Math.max(1, (int) advanceExact);
            carry = advanceExact - advance;
            out.add(in, pos, period);
            if (advance < period) {
                for (int i = 0; i < advance; i++) {
                    out.add((in[pos + period + i] * (advance - i) + in[pos + i] * i) / advance);
                }
                pos += advance;
            } else {
                for (int i = 0; i < period; i++) {
                    out.add((in[pos + period + i] * (period - i) + in[pos + i] * i) / period);
                }
                int copy = Math.min(advance - period, in.length - pos - period);
                out.add(in, pos + period, copy);
                pos += period + copy;
            }
        }
        out.add(in, pos, in.length - pos);
    }

    /** Period with the lowest average magnitude difference between neighbouring periods. */
    private static int findPeriod(short[] in, int pos, int rate) {
        int min = rate / MAX_PITCH_HZ;
        int max = rate / MIN_PITCH_HZ;
        int step = Math.max(1, rate / SEARCH_RATE_HZ);
        int coarse = search(in, pos, min, max, step, step);
        return search(in, pos, Math.max(min, coarse - step), Math.min(max, coarse + step), 1, 1);
    }

    private static int search(short[] in, int pos, int min, int max, int lagStep, int sampleStep) {
        int best = min;
        double bestScore = Double.MAX_VALUE;
        for (int lag = min; lag <= max; lag += lagStep) {
            long diff = 0;
            int count = 0;
            for (int i = 0; i < lag; i += sampleStep) {
                diff += Math.abs(in[pos + i] - in[pos + lag + i]);
                count++;
            }
            double score = (double) diff / count;
            if (score < bestScore) {
                bestScore = score;
                best = lag;
            }
        }
        return best;
    }

    private static final class Buffer {
        private byte[] data;
        private int size;

        Buffer(int samples) { data = new byte[Math.max(16, samples * 2)]; }

        private void ensure(int extraSamples) {
            int need = size + extraSamples * 2;
            if (need > data.length) data = java.util.Arrays.copyOf(data, Math.max(need, data.length * 2));
        }

        void add(int sample) {
            ensure(1);
            data[size++] = (byte) sample;
            data[size++] = (byte) (sample >> 8);
        }

        void add(short[] src, int from, int count) {
            if (count <= 0) return;
            ensure(count);
            for (int i = 0; i < count; i++) add(src[from + i]);
        }

        byte[] toBytes() { return java.util.Arrays.copyOf(data, size); }
    }
}
