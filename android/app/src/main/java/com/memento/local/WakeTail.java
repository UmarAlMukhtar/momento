package com.memento.local;

/** Detects consistently quiet PCM after a timestamped wake in 16 kHz mono audio. */
final class WakeTail {
    private static final int WINDOW_SAMPLES = 320; // 20 ms at 16 kHz
    private static final int QUIET_RMS = 65;
    private static final int PEAK_LIMIT = 320;

    private WakeTail() {}

    static boolean canSkipDecode(short[] samples, boolean slicedAfterWake, boolean hasTrailingAudio) {
        if (!slicedAfterWake || hasTrailingAudio || samples == null || samples.length == 0) {
            return false;
        }

        // Check short windows to keep brief speech that would be averaged away across the tail.
        for (int start = 0; start < samples.length; ) {
            int count = Math.min(WINDOW_SAMPLES, samples.length - start);
            int end = start + count;
            long squaredAmplitude = 0;
            for (int i = start; i < end; i++) {
                int sample = samples[i];
                if (Math.abs(sample) >= PEAK_LIMIT) return false;
                squaredAmplitude += sample * sample;
            }
            if (squaredAmplitude >= (long) QUIET_RMS * QUIET_RMS * count) return false;
            start = end;
        }
        return true;
    }
}
