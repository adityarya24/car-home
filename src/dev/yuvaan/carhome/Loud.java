package dev.yuvaan.carhome;

// Was anything said besides the words from first to last (seconds, 16 kHz)?
// Counts 20 ms frames at least 0.6 times as loud as those words.
final class Loud {
    private static final int FRAME = 320;
    private static final double SHARE = 0.6, EDGE = 0.06;
    private static final int ENOUGH = 13; // 0.26 s: real commands stayed at 0.20 or less in tests, extra words from 0.28

    static boolean outside(short[] pcm, int n, double first, double last) {
        int frames = n / FRAME;
        int a = Math.max(0, (int) (first * 50)), b = Math.min(frames, (int) (last * 50));
        if (b <= a) return false;
        double[] power = new double[frames];
        double inside = 0;
        for (int f = 0; f < frames; f++) {
            double sum = 0, sq = 0;
            for (int i = f * FRAME; i < (f + 1) * FRAME; i++) {
                sum += pcm[i];
                sq += (double) pcm[i] * pcm[i];
            }
            power[f] = sq / FRAME - (sum / FRAME) * (sum / FRAME);
            if (f >= a && f < b) inside += power[f];
        }
        double limit = inside / (b - a) * SHARE * SHARE;
        int edge = (int) (EDGE * 50), before = 0, after = 0;
        for (int f = 0; f < a - edge; f++) if (power[f] > limit) before++;
        for (int f = b + edge; f < frames; f++) if (power[f] > limit) after++;
        return before >= ENOUGH || after >= ENOUGH;
    }

    // At least 0.3 s well above the quietest moment, then 0.8 s of nothing.
    static boolean spokeAndStopped(short[] pcm, int n) {
        int size = 5 * FRAME, parts = n / size, voiced = 0, last = -1;
        double[] level = new double[parts];
        double floor = Double.MAX_VALUE;
        for (int p = 0; p < parts; p++) {
            double sum = 0, sq = 0;
            for (int i = p * size; i < (p + 1) * size; i++) {
                sum += pcm[i];
                sq += (double) pcm[i] * pcm[i];
            }
            level[p] = Math.sqrt(Math.max(0, sq / size - (sum / size) * (sum / size)));
            floor = Math.min(floor, level[p]);
        }
        for (int p = 0; p < parts; p++) {
            if (level[p] < Math.max(200, 2.5 * floor)) continue;
            voiced++;
            last = p;
        }
        return voiced >= 3 && parts - 1 - last >= 8;
    }
}
