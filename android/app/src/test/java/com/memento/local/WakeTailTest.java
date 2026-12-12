package com.memento.local;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WakeTailTest {
    @Test
    public void skipsDigitalSilenceAndLowNonzeroRoomTone() {
        short[] tail = new short[16013];
        assertTrue(WakeTail.canSkipDecode(tail, true, false));
        for (int i = 0; i < tail.length; i++) {
            tail[i] = (short) ((i * 17 % 83) - 41);
        }
        assertTrue(WakeTail.canSkipDecode(tail, true, false));
    }

    @Test
    public void preservesQuietSpeechBelowTheWakeVadThreshold() {
        short[] tail = new short[16000];
        for (int i = 15360; i < 15680; i++) {
            tail[i] = (short) (i % 2 == 0 ? 90 : -90);
        }
        assertFalse(WakeTail.canSkipDecode(tail, true, false));
    }

    @Test
    public void checksBriefTransientsAndTheLastPartialWindow() {
        short[] tail = new short[16007];
        tail[15999] = -320;
        assertFalse(WakeTail.canSkipDecode(tail, true, false));
        tail[15999] = 0;
        Arrays.fill(tail, 16000, tail.length, (short) 65);
        assertFalse(WakeTail.canSkipDecode(tail, true, false));
    }

    @Test
    public void skipsOnlyWhenTimestampAndGrammarPermitIt() {
        short[] silence = new short[4000];
        assertFalse(WakeTail.canSkipDecode(silence, false, false));
        assertFalse(WakeTail.canSkipDecode(silence, true, true));
        assertFalse(WakeTail.canSkipDecode(null, true, false));
        assertFalse(WakeTail.canSkipDecode(new short[0], true, false));
    }
}
