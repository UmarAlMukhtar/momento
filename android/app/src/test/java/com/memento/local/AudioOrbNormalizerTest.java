package com.memento.local;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AudioOrbNormalizerTest {
    @Test
    public void normalizesPcmRmsStrictlyFromRealAudioEnergy() {
        assertEquals(0f, AudioOrbView.normalizePcmRms(0.0), 0.0001f);
        assertEquals(0f, AudioOrbView.normalizePcmRms(100.0), 0.0001f);
        float mid = AudioOrbView.normalizePcmRms(1520.0);
        assertTrue(mid > 0.45f && mid < 0.55f);
        assertEquals(1f, AudioOrbView.normalizePcmRms(8000.0), 0.0001f);
    }

    @Test
    public void normalizesAndroidRecognitionRmsDbStrictly() {
        assertEquals(0f, AudioOrbView.normalizeRmsDb(Float.NaN), 0.0001f);
        assertEquals(0f, AudioOrbView.normalizeRmsDb(-2f), 0.0001f);
        assertEquals(0.5f, AudioOrbView.normalizeRmsDb(4f), 0.0001f);
        assertEquals(1f, AudioOrbView.normalizeRmsDb(12f), 0.0001f);
    }
}
