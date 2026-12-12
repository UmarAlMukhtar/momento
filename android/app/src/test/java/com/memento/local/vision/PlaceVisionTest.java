package com.memento.local.vision;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class PlaceVisionTest {
    @Test
    public void suggestsOnlyTheClearMatchAndIgnoresVectorScale() {
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("workspace", new float[] {0.5f, 0.85f, 0f});
        known.put("chair", new float[] {2.5f, 0.2f, 0f});
        assertEquals("chair", PlaceVision.suggest(new float[] {5f, 0f, 0f}, known));
    }

    @Test
    public void rejectsCloseMatchesAndUnfamiliarFrames() {
        float[] current = {1f, 0f, 0f};
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("chair", new float[] {1f, 0f, 0f});
        known.put("workspace", new float[] {0.97f, 0.24f, 0f});
        assertNull(PlaceVision.suggest(current, known));
        assertNull(PlaceVision.suggest(new float[] {0f, 0f, 1f}, known));
    }

    @Test
    public void handlesMissingAndCorruptSignatures() {
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put(null, new float[] {1f, 0f});
        known.put("undefined", null);
        known.put("wrongShape", new float[] {1f});
        known.put("zero", new float[] {0f, 0f});
        known.put("nonFinite", new float[] {1f, Float.POSITIVE_INFINITY});
        assertNull(PlaceVision.suggest(null, known));
        assertNull(PlaceVision.suggest(new float[] {Float.NaN, 0f}, known));
        assertNull(PlaceVision.suggest(new float[] {1f, 0f}, known));
        assertNull(PlaceVision.suggest(new float[] {1f, 0f}, Collections.emptyMap()));
    }
}
