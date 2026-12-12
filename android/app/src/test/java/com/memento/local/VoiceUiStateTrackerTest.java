package com.memento.local;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class VoiceUiStateTrackerTest {
    @Test
    public void transitionsPreparingListeningPartialsTranscribingFinalCleanly() {
        VoiceUiStateTracker tracker = new VoiceUiStateTracker();
        int gen = tracker.startSession("assistant");

        // 1. Cold model setup shows truthful "Preparing voice…" with spinner
        VoiceUiStateTracker.UiSnapshot prep = tracker.onPreparing("assistant", gen);
        assertNotNull(prep);
        assertEquals(VoiceUiStateTracker.Phase.PREPARING, prep.phase);
        assertTrue(prep.showSpinner);
        assertEquals("Preparing voice…", prep.phaseLabel);
        assertTrue(prep.politePhaseAnnouncement);

        // 2. Listening begins (spinner off)
        VoiceUiStateTracker.UiSnapshot listen = tracker.onListening("assistant", gen);
        assertNotNull(listen);
        assertEquals(VoiceUiStateTracker.Phase.LISTENING, listen.phase);
        assertFalse(listen.showSpinner);
        assertTrue(listen.politePhaseAnnouncement);

        // 3. First live partial emits quietly (NO TalkBack token announcement!)
        VoiceUiStateTracker.UiSnapshot p1 = tracker.onPartial("assistant", gen, "keys", 1_000L);
        assertNotNull(p1);
        assertEquals("keys", p1.livePartialLine);
        assertFalse(p1.politePhaseAnnouncement);

        // 4. Rapid update inside 200ms throttle window is dropped
        assertNull(tracker.onPartial("assistant", gen, "keys h", 1_100L));

        // 5. Duplicate partial after throttle window is deduped
        assertNull(tracker.onPartial("assistant", gen, "  keys  ", 1_300L));

        // 6. Revised partial after throttle window updates cleanly
        VoiceUiStateTracker.UiSnapshot p2 = tracker.onPartial("assistant", gen, "keys here", 1_250L);
        assertNotNull(p2);
        assertEquals("keys here", p2.livePartialLine);

        // 7. Real endpoint / Stop immediately shows spinner + "Transcribing…"
        VoiceUiStateTracker.UiSnapshot trans = tracker.onTranscribing("assistant", gen);
        assertNotNull(trans);
        assertEquals(VoiceUiStateTracker.Phase.TRANSCRIBING, trans.phase);
        assertTrue(trans.showSpinner);
        assertEquals("Transcribing…", trans.phaseLabel);
        assertTrue(trans.politePhaseAnnouncement);

        // 8. Final result clears spinner/partial and retains editable final text
        VoiceUiStateTracker.UiSnapshot fin = tracker.onFinal("assistant", gen, "keys here");
        assertNotNull(fin);
        assertEquals(VoiceUiStateTracker.Phase.IDLE, fin.phase);
        assertFalse(fin.showSpinner);
        assertEquals("", fin.livePartialLine);
        assertEquals("keys here", fin.editableFinalText);

        // 9. Late duplicate event on closed generation is strictly rejected
        assertNull(tracker.onFinal("assistant", gen, "late duplicate"));
    }

    @Test
    public void manualEditAndCancelClearImmediatelyAndLockOutLateVoiceEvents() {
        VoiceUiStateTracker tracker = new VoiceUiStateTracker();
        int gen = tracker.startSession("assistant");
        assertNotNull(tracker.onPartial("assistant", gen, "keys", 1_000L));

        // Manual edit invalidates active generation immediately
        VoiceUiStateTracker.UiSnapshot edited = tracker.onManualEdit("wallet on desk");
        assertEquals(VoiceUiStateTracker.Phase.IDLE, edited.phase);
        assertFalse(edited.showSpinner);
        assertEquals("", edited.livePartialLine);
        assertEquals("wallet on desk", edited.editableFinalText);

        // Late partial, transcribing, and final from old generation MUST be ignored
        assertNull(tracker.onPartial("assistant", gen, "keys here", 2_000L));
        assertNull(tracker.onTranscribing("assistant", gen));
        assertNull(tracker.onFinal("assistant", gen, "keys here"));
        assertEquals("wallet on desk", tracker.currentEditableText());

        // New session cancelled via Pause/Stop clears immediately and rejects late events
        int gen2 = tracker.startSession("assistant");
        assertNotNull(tracker.onPartial("assistant", gen2, "this is my", 3_000L));
        VoiceUiStateTracker.UiSnapshot stopped = tracker.onPauseOrCancel();
        assertEquals(VoiceUiStateTracker.Phase.IDLE, stopped.phase);
        assertEquals("", stopped.livePartialLine);
        assertNull(tracker.onFinal("assistant", gen2, "this is my desk"));
    }
}
