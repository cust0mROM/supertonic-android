package com.brahmadeo.supertonic.tts.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpeechTimeStretcherTest {
    private static final int RATE = 44100;

    /** A buzzy, voice-like tone with the given pitch. */
    private static byte[] voice(double hz, double seconds) {
        int n = (int) (seconds * RATE);
        byte[] pcm = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double t = 2 * Math.PI * hz * i / RATE;
            int v = (int) (9000 * Math.sin(t) + 5000 * Math.sin(2 * t) + 3000 * Math.sin(3 * t));
            pcm[2 * i] = (byte) v;
            pcm[2 * i + 1] = (byte) (v >> 8);
        }
        return pcm;
    }

    /** Pitch from the strongest autocorrelation lag. */
    private static double pitch(byte[] pcm) {
        int n = 8192, start = pcm.length / 4;
        double best = -Double.MAX_VALUE;
        int bestLag = 0;
        for (int lag = RATE / 400; lag <= RATE / 65; lag++) {
            double sum = 0;
            for (int i = 0; i < n; i++) sum += (double) at(pcm, start + i) * at(pcm, start + i + lag);
            if (sum > best * 1.001) { best = sum; bestLag = lag; }
        }
        return (double) RATE / bestLag;
    }

    private static int at(byte[] pcm, int i) {
        return (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
    }

    @Test
    public void durationFollowsSpeedAndPitchStays() {
        for (double hz : new double[] {90, 130, 220, 330}) {
            for (float speed : new float[] {0.5f, 0.8f, 1.1f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f}) {
                byte[] in = voice(hz, 5);
                byte[] out = SpeechTimeStretcher.stretch(in, RATE, speed);
                String label = hz + " Hz at " + speed + "x";
                assertEquals(label, 5.0 / speed, out.length / 2.0 / RATE, 0.06);
                assertEquals(label, hz, pitch(out), hz * 0.03);
            }
        }
    }

    @Test
    public void everyShortWordSurvives() {
        // Ten 120 ms "words" split by 80 ms of silence. All ten must still be there at 2x.
        byte[] word = voice(150, 0.12);
        int gap = (int) (0.08 * RATE) * 2;
        byte[] in = new byte[10 * (word.length + gap)];
        for (int w = 0; w < 10; w++) System.arraycopy(word, 0, in, w * (word.length + gap), word.length);
        for (float speed : new float[] {1.5f, 2.0f}) {
            byte[] out = SpeechTimeStretcher.stretch(in, RATE, speed);
            int words = 0, quiet = RATE;
            for (int i = 0; i < out.length / 2; i++) {
                if (Math.abs(at(out, i)) > 1500) {
                    if (quiet > RATE / 100) words++;
                    quiet = 0;
                } else quiet++;
            }
            assertEquals("words at " + speed + "x", 10, words);
        }
    }

    @Test
    public void edgeCases() {
        byte[] in = voice(150, 0.5);
        assertSame(in, SpeechTimeStretcher.stretch(in, RATE, 1.0f));
        assertEquals(0, SpeechTimeStretcher.stretch(new byte[0], RATE, 2f).length);
        byte[] tiny = voice(150, 0.01); // Too short to find a pitch in: passes through whole.
        assertArrayEquals(tiny, SpeechTimeStretcher.stretch(tiny, RATE, 2f));
        assertTrue(SpeechTimeStretcher.stretch(new byte[RATE * 2], RATE, 2f).length > 0); // silence
    }
}
