package com.memento.local;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ForegroundEndpointTrackerTest {
    @Test
    public void neverFinalizesOnInitialSilenceBeforeSpeech() {
        ForegroundEndpointTracker tracker = new ForegroundEndpointTracker();
        // 3 full seconds of quiet before the user starts talking (30 * 100ms frames)
        for (int i = 0; i < 30; i++) {
            ForegroundEndpointTracker.StepDecision step = tracker.onFrame(100L, 40.0, false, "", "");
            assertFalse("Must never finalize before speech", step.shouldFinalize());
        }
        assertFalse(tracker.isSpeechDetected());
        assertEquals(3000L, tracker.getElapsedMs());
    }

    @Test
    public void finalizesPromptlyOnVoskEndpointPlusGraceAndNeverDiscardsSegments() {
        ForegroundEndpointTracker tracker = new ForegroundEndpointTracker();

        // 400ms initial silence
        for (int i = 0; i < 4; i++) {
            assertFalse(tracker.onFrame(100L, 50.0, false, "", "").shouldFinalize());
        }

        // Speech starts: partial updates
        ForegroundEndpointTracker.StepDecision p1 = tracker.onFrame(100L, 900.0, false, "", "this is");
        assertTrue(p1.partialChanged);
        assertEquals("this is", p1.displayText);
        assertFalse(p1.shouldFinalize());

        // First Vosk acceptWaveForm segment completes ("this is my")
        ForegroundEndpointTracker.StepDecision seg1 = tracker.onFrame(100L, 800.0, true, "this is my", "");
        assertTrue(seg1.partialChanged);
        assertEquals("this is my", seg1.displayText);
        assertFalse(seg1.shouldFinalize());

        // User pauses 100ms (still inside 300ms grace) then continues speaking ("study table")!
        assertFalse(tracker.onFrame(100L, 80.0, false, "", "").shouldFinalize());
        ForegroundEndpointTracker.StepDecision p2 = tracker.onFrame(100L, 950.0, false, "", "study");
        assertTrue(p2.partialChanged);
        assertEquals("this is my study", p2.displayText);
        assertFalse(p2.shouldFinalize());

        // Second Vosk acceptWaveForm segment completes ("study table")
        ForegroundEndpointTracker.StepDecision seg2 = tracker.onFrame(100L, 700.0, true, "study table", "");
        assertEquals("this is my study table", seg2.displayText);
        assertFalse(seg2.shouldFinalize());

        // 300ms post-endpoint quiet grace -> finalizes promptly via VOSK_ENDPOINT!
        assertFalse(tracker.onFrame(100L, 60.0, false, "", "").shouldFinalize());
        assertFalse(tracker.onFrame(100L, 60.0, false, "", "").shouldFinalize());
        ForegroundEndpointTracker.StepDecision end = tracker.onFrame(100L, 60.0, false, "", "");
        assertTrue(end.shouldFinalize());
        assertEquals(ForegroundEndpointTracker.FinalizeReason.VOSK_ENDPOINT, end.finalizeReason);

        // Finalization merges ALL accumulated segments cleanly without discarding earlier ones!
        assertEquals("this is my study table", tracker.finishWithFinalTail(""));
        assertTrue("Finalized well under 15s fallback cap", tracker.getElapsedMs() < 2_000L);
    }

    @Test
    public void finalizesOnShortPostSpeechSilenceWhenAcceptWaveFormDoesNotFire() {
        ForegroundEndpointTracker tracker = new ForegroundEndpointTracker();
        tracker.onFrame(100L, 1000.0, false, "", "keys here");

        ForegroundEndpointTracker.StepDecision last = null;
        for (int i = 0; i < 9; i++) {
            last = tracker.onFrame(100L, 40.0, false, "", "keys here");
            if (i < 8) assertFalse(last.shouldFinalize());
        }
        assertTrue(last.shouldFinalize());
        assertEquals(ForegroundEndpointTracker.FinalizeReason.SHORT_SILENCE, last.finalizeReason);
        assertEquals("keys here", tracker.finishWithFinalTail("keys here"));
    }

    @Test
    public void enforcesFifteenSecondFallbackCapCleanly() {
        ForegroundEndpointTracker tracker = new ForegroundEndpointTracker();
        ForegroundEndpointTracker.StepDecision last = null;
        for (int i = 0; i < 150; i++) {
            last = tracker.onFrame(100L, 50.0, false, "", "");
            if (i < 149) assertFalse(last.shouldFinalize());
        }
        assertTrue(last.shouldFinalize());
        assertEquals(ForegroundEndpointTracker.FinalizeReason.FALLBACK_CAP, last.finalizeReason);
        assertEquals(15_000L, tracker.getElapsedMs());
    }
}
