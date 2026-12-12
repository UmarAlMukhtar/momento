package com.memento.local.dialogue;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VoiceSessionGateTest {
    @Test
    public void singleOwnerAndAcceptFinalOnceDropDelayedDuplicates() {
        VoiceSessionGate gate = new VoiceSessionGate();
        int g1 = gate.beginSession("assistant");
        assertTrue(gate.isActive("assistant", g1));

        // Partial accepted while active
        assertTrue(gate.acceptEvent("assistant", g1, false));
        // First terminal result accepted
        assertTrue(gate.acceptEvent("assistant", g1, true));
        // Delayed duplicate terminal result MUST be rejected
        assertFalse(gate.acceptEvent("assistant", g1, true));
        assertFalse(gate.acceptEvent("assistant", g1, false));
    }

    @Test
    public void manualEditOrCancelImmediatelyInvalidatesPriorGeneration() {
        VoiceSessionGate gate = new VoiceSessionGate();
        int g1 = gate.beginSession("assistant");
        assertTrue(gate.isActive("assistant", g1));

        // Simulate user typing into manual field -> immediate invalidation
        gate.invalidateAll();
        assertFalse(gate.isActive("assistant", g1));
        assertFalse(gate.acceptEvent("assistant", g1, true));

        // Reopen new session -> strictly newer generation, old generation still rejected
        int g2 = gate.beginSession("assistant");
        assertTrue(g2 > g1);
        assertFalse(gate.acceptEvent("assistant", g1, true));
        assertTrue(gate.acceptEvent("assistant", g2, false));

        // Different owner cannot cancel active owner's session
        assertFalse(gate.cancelSession("other", g2));
        assertTrue(gate.isActive("assistant", g2));

        // Matching owner cancels cleanly
        assertTrue(gate.cancelSession("assistant", g2));
        assertFalse(gate.acceptEvent("assistant", g2, true));
        assertEquals("assistant", gate.currentOwner());
    }
}
