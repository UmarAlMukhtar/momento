package com.memento.local;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FastWakeTest {
    private static final String EXACT_NOVA = "{\"text\":\"hey nova\",\"result\":["
            + "{\"word\":\"hey\",\"start\":0.10,\"end\":0.25,\"conf\":0.95},"
            + "{\"word\":\"nova\",\"start\":0.25,\"end\":0.53,\"conf\":0.90}]}";

    @Test
    public void requiresCompleteExactPhraseAndWordEvidence() {
        assertTrue(FastWake.verifies(EXACT_NOVA, "hey nova"));
        assertFalse(FastWake.verifies("{\"partial\":\"hey nova\"}", "hey nova"));
        assertFalse(FastWake.verifies("{\"text\":\"hey nova\"}", "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("\"hey nova\"", "\"nova\""), "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("\"hey nova\"", "\"hey nova [unk]\""), "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("\"word\":\"nova\"", "\"word\":\"nora\""), "hey nova"));
    }

    @Test
    public void requiresConfidenceAndOrderedFiniteTimestampsForEveryWord() {
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("0.90", "0.89"), "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace(",\"conf\":0.90", ""), "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("0.53", "\"Infinity\""), "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("\"start\":0.25", "\"start\":0.24"), "hey nova"));
        assertFalse(FastWake.verifies(EXACT_NOVA.replace("0.53", "0.25"), "hey nova"));
    }

    @Test
    public void keepsCustomNamesAndLimitsRivalsToNova() {
        assertEquals("hey mira two", FastWake.exactPhrase("Mira-Two"));
        assertEquals("hey nova", FastWake.exactPhrase("Hey Nova"));
        assertEquals(WakeMatcher.buildConstrainedVoskGrammarJson("Mira-Two"),
                FastWake.verificationGrammar("Mira-Two"));
        assertTrue(FastWake.verificationGrammar("Nova").contains("\"hey nora\""));
        assertTrue(FastWake.verificationGrammar("Nova").contains("\"nova\""));
    }
}
