package com.memento.local;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Pure-Java bounded in-RAM PCM buffer for MementoWakeService.
 *
 * Guarantees:
 * - Zero disk I/O; all audio lives exclusively in fixed-capacity short[] RAM arrays.
 * - Rolling pre-roll retains at most maxPreRollFrames frames during silence and
 *   immediately zeroes evicted frames.
 * - Active utterance buffer caps total retained audio at maxUtteranceSamples
 *   (default 8 seconds @ 16 kHz = 128,000 samples = 256 KiB).
 * - Supports slicing trailing command PCM starting at the constrained wake
 *   recognizer's exact wakeEndSeconds timestamp so single utterances like
 *   "Nova, where did I leave my keys?" preserve the trailing command for the
 *   separate unconstrained command decoder.
 * - clearAndZero() overwrites every retained sample with 0 immediately on
 *   non-wake discard, TTS suppression, stop, or handoff.
 */
public final class RamUtteranceBuffer {
    private final int maxPreRollFrames;
    private final int maxUtteranceSamples;
    private final ArrayDeque<short[]> preRoll;
    private final short[] utteranceSamples;
    private int utteranceLength;

    public RamUtteranceBuffer(int maxPreRollFrames, int maxUtteranceSamples) {
        if (maxPreRollFrames < 0) throw new IllegalArgumentException("maxPreRollFrames < 0");
        if (maxUtteranceSamples <= 0) throw new IllegalArgumentException("maxUtteranceSamples <= 0");
        this.maxPreRollFrames = maxPreRollFrames;
        this.maxUtteranceSamples = maxUtteranceSamples;
        this.preRoll = new ArrayDeque<>(maxPreRollFrames + 1);
        this.utteranceSamples = new short[maxUtteranceSamples];
        this.utteranceLength = 0;
    }

    public void pushPreRoll(short[] frame, int count) {
        if (maxPreRollFrames == 0 || frame == null || count <= 0) return;
        int len = Math.min(count, frame.length);
        while (preRoll.size() >= maxPreRollFrames) {
            short[] evicted = preRoll.pollFirst();
            if (evicted != null) {
                Arrays.fill(evicted, (short) 0);
            }
        }
        preRoll.addLast(Arrays.copyOf(frame, len));
    }

    public int preRollFrameCount() {
        return preRoll.size();
    }

    /**
     * Drains all buffered pre-roll frames into the active utterance buffer and
     * returns a flattened copy (only for feeding into the Stage 1 wake recognizer)
     * while zeroing the pre-roll queue entries.
     */
    public short[] flushPreRollIntoUtterance() {
        int total = 0;
        for (short[] chunk : preRoll) {
            total += chunk.length;
        }
        short[] drained = new short[total];
        int offset = 0;
        while (!preRoll.isEmpty()) {
            short[] chunk = preRoll.pollFirst();
            if (chunk != null) {
                System.arraycopy(chunk, 0, drained, offset, chunk.length);
                offset += chunk.length;
                appendUtterance(chunk, chunk.length);
                Arrays.fill(chunk, (short) 0);
            }
        }
        return drained;
    }

    /**
     * Appends PCM samples to the bounded active utterance buffer. Samples beyond
     * maxUtteranceSamples are dropped (never grows unbounded).
     */
    public int appendUtterance(short[] frame, int count) {
        if (frame == null || count <= 0 || utteranceLength >= maxUtteranceSamples) return 0;
        int toCopy = Math.min(Math.min(count, frame.length), maxUtteranceSamples - utteranceLength);
        System.arraycopy(frame, 0, utteranceSamples, utteranceLength, toCopy);
        utteranceLength += toCopy;
        return toCopy;
    }

    public int utteranceSampleCount() {
        return utteranceLength;
    }

    public int maxUtteranceSamples() {
        return maxUtteranceSamples;
    }

    public boolean isUtteranceFull() {
        return utteranceLength >= maxUtteranceSamples;
    }

    /**
     * Copies trailing PCM starting at startSeconds (e.g. wake word end timestamp)
     * up to the end of the captured utterance. Returns an empty array if nothing
     * remains after startSeconds.
     */
    public short[] copySliceFromSeconds(double startSeconds, int sampleRate) {
        if (utteranceLength == 0 || sampleRate <= 0) return new short[0];
        int startSample = startSeconds <= 0.0
                ? 0
                : (int) Math.round(startSeconds * sampleRate);
        if (startSample >= utteranceLength) {
            return new short[0];
        }
        int sliceLen = utteranceLength - startSample;
        short[] slice = new short[sliceLen];
        System.arraycopy(utteranceSamples, startSample, slice, 0, sliceLen);
        return slice;
    }

    /** Zeroes all active utterance samples in RAM and resets length to 0. */
    public void clearUtteranceAndZero() {
        if (utteranceLength > 0) {
            Arrays.fill(utteranceSamples, 0, utteranceLength, (short) 0);
            utteranceLength = 0;
        }
    }

    /** Zeroes both pre-roll and active utterance buffers immediately in RAM. */
    public void clearAllAndZero() {
        while (!preRoll.isEmpty()) {
            short[] chunk = preRoll.pollFirst();
            if (chunk != null) {
                Arrays.fill(chunk, (short) 0);
            }
        }
        clearUtteranceAndZero();
    }
}
