package com.memento.local;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RamUtteranceBufferTest {
    @Test
    public void preRollIsBoundedAndFlushesIntoUtteranceInOrder() {
        RamUtteranceBuffer buf = new RamUtteranceBuffer(2, 100);
        buf.pushPreRoll(new short[]{1, 2, 3}, 3);
        buf.pushPreRoll(new short[]{4, 5, 6}, 3);
        buf.pushPreRoll(new short[]{7, 8, 9}, 3); // Evicts {1, 2, 3}

        assertEquals(2, buf.preRollFrameCount());
        short[] drained = buf.flushPreRollIntoUtterance();
        assertEquals(0, buf.preRollFrameCount());
        assertEquals(6, drained.length);
        assertEquals(4, drained[0]);
        assertEquals(9, drained[5]);
        assertEquals(6, buf.utteranceSampleCount());
    }

    @Test
    public void utteranceBufferRespectsHardRamCapAndSlicesPostWakeCommand() {
        int sampleRate = 16_000;
        int maxSamples = sampleRate * 4; // 4 seconds cap
        RamUtteranceBuffer buf = new RamUtteranceBuffer(2, maxSamples);

        // Simulate 1.0s of wake audio (value 100) + 1.5s of trailing command audio (value 250)
        short[] wakeChunk = new short[sampleRate];
        Arrays.fill(wakeChunk, (short) 100);
        short[] cmdChunk = new short[(int) (sampleRate * 1.5)];
        Arrays.fill(cmdChunk, (short) 250);

        buf.appendUtterance(wakeChunk, wakeChunk.length);
        buf.appendUtterance(cmdChunk, cmdChunk.length);
        assertEquals(40_000, buf.utteranceSampleCount());
        assertFalse(buf.isUtteranceFull());

        // Slice strictly after wakeEndSeconds = 1.0s
        short[] trailing = buf.copySliceFromSeconds(1.0, sampleRate);
        assertEquals(24_000, trailing.length);
        assertEquals(250, trailing[0]);
        assertEquals(250, trailing[trailing.length - 1]);

        // Attempt to append beyond hard RAM cap -> truncated cleanly, never throws or grows
        short[] huge = new short[sampleRate * 5];
        Arrays.fill(huge, (short) 77);
        int accepted = buf.appendUtterance(huge, huge.length);
        assertEquals(maxSamples - 40_000, accepted);
        assertEquals(maxSamples, buf.utteranceSampleCount());
        assertTrue(buf.isUtteranceFull());

        // Clear and zero immediately discards all RAM audio
        buf.clearAllAndZero();
        assertEquals(0, buf.utteranceSampleCount());
        assertEquals(0, buf.copySliceFromSeconds(0.0, sampleRate).length);
    }
}
