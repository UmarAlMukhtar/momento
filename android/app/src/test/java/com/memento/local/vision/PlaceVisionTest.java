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

    @Test
    public void anOffCenterCropCanProvideTheBestScoreForAPlace() {
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("chair", new float[] {1f, 0f, 0f});
        known.put("workspace", new float[] {0f, 0f, 1f});
        float[][] crops = {new float[] {0f, 1f, 0f}, new float[] {0.77f, 0.64f, 0f},
                new float[] {0.74f, 0.67f, 0f}};
        assertEquals("chair", PlaceVision.suggestFromEmbeddings(crops, known));
    }

    @Test
    public void cropsThatStronglyMatchDifferentPlacesAbstain() {
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("chair", new float[] {1f, 0f, 0f});
        known.put("workspace", new float[] {0f, 1f, 0f});
        float[][] crops = {null, new float[] {1f, 0.01f, 0f}, new float[] {0.02f, 1f, 0f}};
        assertNull(PlaceVision.suggestFromEmbeddings(crops, known));
    }

    @Test
    public void onlyOneValidPlaceRequiresTheHigherThreshold() {
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("chair", new float[] {1f, 0f, 0f});
        known.put("corrupt", new float[] {0f, Float.NaN, 0f});
        assertNull(PlaceVision.suggestFromEmbeddings(
                new float[][] {null, new float[] {0.77f, 0.64f, 0f}}, known));
        assertEquals("chair", PlaceVision.suggestFromEmbeddings(
                new float[][] {null, new float[] {0.91f, 0.41f, 0f}}, known));
    }
    @Test
    public void scoresLegacyAndPackedReferencesForDistinctPlaces() {
        float[] frame = {1f, 0f, 0f};
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("chair", new float[] {0f, 1f, 0f, 1f, 0f, 0f, 1f, 0f, 0f});
        known.put("workspace", new float[] {0.72f, 0.70f, 0f});
        assertEquals("chair", PlaceVision.suggest(frame, known));
        known.put("workspace", new float[] {0.72f, 0.70f, 0f, 1f, 0f, 0f});
        assertNull(PlaceVision.suggest(frame, known));
    }

    @Test
    public void packedCorruptionCannotSupplyEitherAReferenceOrComparisonPlace() {
        float[] frame = {1f, 0f, 0f};
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("chair", new float[] {0.77f, 0.64f, 0f});
        known.put("incomplete", new float[] {0f, 1f, 0f, 1f});
        known.put("nonfinite", new float[] {0f, 1f, 0f, Float.NaN, 0f, 0f});
        known.put("zero", new float[] {0f, 1f, 0f, 0f, 0f, 0f});
        known.put("tooMany", new float[] {
                0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f});
        assertNull(PlaceVision.suggest(frame, known));
    }

    @Test
    public void suggestsUsingExisting1024FloatSignature() {
        float[] legacySignature = new float[1024];
        legacySignature[256] = 1f;
        float[] packed = new float[4 * 1024];
        for (int i = 0; i < 4; ++i) packed[i * 1024 + 12] = 1f;
        Map<String, float[]> known = new LinkedHashMap<>();
        known.put("known legacy", legacySignature);
        known.put("new enrollment", packed);
        assertEquals("known legacy", PlaceVision.suggest(legacySignature, known));
    }

    @Test
    public void usesTwentyFiftyAndEightyPercentOfTravel() {
        assertEquals(20, PlaceVision.cropOffset(100, 20));
        assertEquals(50, PlaceVision.cropOffset(100, 50));
        assertEquals(80, PlaceVision.cropOffset(100, 80));
        assertEquals(0, PlaceVision.cropOffset(0, 80));
        assertEquals(0, PlaceVision.cropOffset(1, 50));
    }

}
