package com.memento.local;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WakeMatcherTest {
    @Test
    public void sanitizesEditableWakeNames() {
        assertEquals("Nova", WakeMatcher.sanitizeWakeName("  nova  "));
        assertEquals("Mira", WakeMatcher.sanitizeWakeName("Mira!"));
        assertEquals("", WakeMatcher.sanitizeWakeName("a"));
        assertEquals("", WakeMatcher.sanitizeWakeName("123"));
    }

    @Test
    public void buildsConstrainedVoskGrammarWithoutFuzzyNo() {
        String novaGrammar = WakeMatcher.buildConstrainedVoskGrammarJson("Nova");
        assertEquals("[\"nova\",\"hey nova\",\"[unk]\"]", novaGrammar);
        assertFalse(novaGrammar.contains("\"no\""));
        assertFalse(novaGrammar.contains("no met"));
        assertFalse(novaGrammar.contains("no but"));

        String miraGrammar = WakeMatcher.buildConstrainedVoskGrammarJson("Mira");
        assertEquals("[\"mira\",\"hey mira\",\"[unk]\"]", miraGrammar);

        String hyphenated = WakeMatcher.buildConstrainedVoskGrammarJson("Nova-One");
        assertEquals("[\"nova one\",\"hey nova one\",\"[unk]\"]", hyphenated);

        assertEquals("", WakeMatcher.buildConstrainedVoskGrammarJson("a"));
    }

    @Test
    public void parsesConstrainedVoskWakeResultsAndTrailingAudio() {
        // Wake-only "Nova"
        String wakeOnlyJson = "{\"result\":[{\"conf\":1.0,\"end\":0.72,\"start\":0.21,\"word\":\"nova\"}],\"text\":\"nova\"}";
        WakeMatcher.ConstrainedWakeMatch wakeOnly = WakeMatcher.parseConstrainedVoskResult(wakeOnlyJson, "Nova");
        assertTrue(wakeOnly.matched);
        assertFalse(wakeOnly.hasTrailingAudio);
        assertEquals(0.72, wakeOnly.wakeEndSeconds, 0.001);

        // Single utterance "Nova, where did I leave my keys?" -> constrained grammar hears "nova [unk] [unk]"
        String singleUtteranceJson = "{\"result\":["
                + "{\"conf\":1.0,\"end\":0.69,\"start\":0.18,\"word\":\"nova\"},"
                + "{\"conf\":1.0,\"end\":1.35,\"start\":0.72,\"word\":\"[unk]\"},"
                + "{\"conf\":1.0,\"end\":2.40,\"start\":1.38,\"word\":\"[unk]\"}"
                + "],\"text\":\"nova [unk] [unk]\"}";
        WakeMatcher.ConstrainedWakeMatch withTrailing =
                WakeMatcher.parseConstrainedVoskResult(singleUtteranceJson, "Nova");
        assertTrue(withTrailing.matched);
        assertTrue(withTrailing.hasTrailingAudio);
        assertEquals(0.69, withTrailing.wakeEndSeconds, 0.001);

        // "Hey Nova, I left my keys on the study table"
        String heyUtteranceJson = "{\"result\":["
                + "{\"conf\":1.0,\"end\":0.38,\"start\":0.12,\"word\":\"hey\"},"
                + "{\"conf\":0.96,\"end\":0.88,\"start\":0.38,\"word\":\"nova\"},"
                + "{\"conf\":1.0,\"end\":2.60,\"start\":0.92,\"word\":\"[unk]\"}"
                + "],\"text\":\"hey nova [unk]\"}";
        WakeMatcher.ConstrainedWakeMatch heyTrailing =
                WakeMatcher.parseConstrainedVoskResult(heyUtteranceJson, "Nova");
        assertTrue(heyTrailing.matched);
        assertTrue(heyTrailing.hasTrailingAudio);
        assertEquals(0.88, heyTrailing.wakeEndSeconds, 0.001);
        assertEquals(0.96, heyTrailing.minConfidence, 0.001);
    }

    @Test
    public void rejectsUnkFuzzyNoMidSentenceAndRenamedTokensInConstrainedGrammar() {
        // Negative incidental audio mapped to [unk] or fuzzy "no" / "no met" / "no but"
        assertFalse(WakeMatcher.parseConstrainedVoskResult("{\"text\":\"[unk]\"}", "Nova").matched);
        assertFalse(WakeMatcher.parseConstrainedVoskResult("{\"text\":\"no\"}", "Nova").matched);
        assertFalse(WakeMatcher.parseConstrainedVoskResult("{\"text\":\"no met\"}", "Nova").matched);
        assertFalse(WakeMatcher.parseConstrainedVoskResult("{\"text\":\"no but\"}", "Nova").matched);
        assertFalse(WakeMatcher.parseConstrainedVoskResult(
                "{\"result\":[{\"conf\":1.0,\"end\":0.8,\"start\":0.1,\"word\":\"[unk]\"}],\"text\":\"[unk]\"}",
                "Nova").matched);

        // Mid-sentence mention: "I saw Nova on the shelf" -> starts with [unk], MUST be rejected!
        String midSentenceJson = "{\"result\":["
                + "{\"conf\":1.0,\"end\":0.65,\"start\":0.10,\"word\":\"[unk]\"},"
                + "{\"conf\":1.0,\"end\":1.12,\"start\":0.68,\"word\":\"nova\"},"
                + "{\"conf\":1.0,\"end\":2.00,\"start\":1.15,\"word\":\"[unk]\"}"
                + "],\"text\":\"[unk] nova [unk]\"}";
        assertFalse(WakeMatcher.parseConstrainedVoskResult(midSentenceJson, "Nova").matched);

        // Old wake name "Nova" rejected after rename to "Mira"
        String novaJson = "{\"result\":[{\"conf\":1.0,\"end\":0.70,\"start\":0.20,\"word\":\"nova\"}],\"text\":\"nova\"}";
        assertFalse(WakeMatcher.parseConstrainedVoskResult(novaJson, "Mira").matched);

        // Renamed "Hey Mira" accepted when wake name is "Mira"
        String miraJson = "{\"result\":["
                + "{\"conf\":1.0,\"end\":0.35,\"start\":0.10,\"word\":\"hey\"},"
                + "{\"conf\":1.0,\"end\":0.82,\"start\":0.36,\"word\":\"mira\"}"
                + "],\"text\":\"hey mira\"}";
        assertTrue(WakeMatcher.parseConstrainedVoskResult(miraJson, "Mira").matched);
    }

    @Test
    public void formatsWakeHandoffUtterancePreservingTrailingCommand() {
        assertEquals(
                "Nova, where did i leave my keys",
                WakeMatcher.formatWakeHandoffUtterance("Nova", "where did i leave my keys"));
        // Strips accidental repeated wake prefix from unconstrained decoder
        assertEquals(
                "Nova, where did i leave my keys",
                WakeMatcher.formatWakeHandoffUtterance("Nova", "Nova where did i leave my keys"));
        // Wake-only returns empty string
        assertEquals("", WakeMatcher.formatWakeHandoffUtterance("Nova", ""));
        assertEquals("", WakeMatcher.formatWakeHandoffUtterance("Nova", "[unk]"));
    }

    @Test
    public void matchesLeadingWholeTokenAndHeyPrefix() {
        WakeMatcher.MatchResult direct = WakeMatcher.matchLeadingWake(
                "Nova, I left my keys on the study table", "Nova");
        assertTrue(direct.matched);
        assertFalse(direct.wakeOnly);
        assertEquals("I left my keys on the study table", direct.remainder);

        WakeMatcher.MatchResult hey = WakeMatcher.matchLeadingWake(
                "Hey Nova, where did I leave my keys?", "Nova");
        assertTrue(hey.matched);
        assertFalse(hey.wakeOnly);
        assertEquals("where did I leave my keys?", hey.remainder);

        WakeMatcher.MatchResult wakeOnly = WakeMatcher.matchLeadingWake("Hey Nova", "Nova");
        assertTrue(wakeOnly.matched);
        assertTrue(wakeOnly.wakeOnly);
        assertEquals("", wakeOnly.remainder);
    }

    @Test
    public void ignoresMidSentenceSubstringsAndOldRenamedToken() {
        assertFalse(WakeMatcher.matchLeadingWake("I saw Nova on the shelf", "Nova").matched);
        assertFalse(WakeMatcher.matchLeadingWake("Supernova is bright", "Nova").matched);
        assertFalse(WakeMatcher.matchLeadingWake("Nova, where are my keys?", "Mira").matched);

        WakeMatcher.MatchResult renamed = WakeMatcher.matchLeadingWake(
                "Hey Mira, where did I leave my keys?", "Mira");
        assertTrue(renamed.matched);
        assertEquals("where did I leave my keys?", renamed.remainder);
    }

    @Test
    public void recognizesWakeScopedFarewellAndRejectsUnrelatedOrOldName() {
        assertTrue(WakeMatcher.isFarewellUtterance("OK, bye Nova", "Nova"));
        assertTrue(WakeMatcher.isFarewellUtterance("okay bye Nova", "Nova"));
        assertTrue(WakeMatcher.isFarewellUtterance("bye Nova", "Nova"));
        assertTrue(WakeMatcher.isFarewellUtterance("goodbye Nova.", "Nova"));
        assertTrue(WakeMatcher.isFarewellUtterance("ok goodbye Nova!", "Nova"));
        assertTrue(WakeMatcher.isFarewellUtterance("bye bye Nova", "Nova"));

        // Renamed wake name: old name farewell MUST NOT match; new name matches!
        assertFalse(WakeMatcher.isFarewellUtterance("OK, bye Nova", "Mira"));
        assertTrue(WakeMatcher.isFarewellUtterance("OK, bye Mira", "Mira"));

        // Never matches bare "bye", unrelated "by", or farewell followed by commands
        assertFalse(WakeMatcher.isFarewellUtterance("bye", "Nova"));
        assertFalse(WakeMatcher.isFarewellUtterance("I left my keys by the door", "Nova"));
        assertFalse(WakeMatcher.isFarewellUtterance("bye Nova where are my keys", "Nova"));
        assertFalse(WakeMatcher.isFarewellUtterance("keys here", "Nova"));
    }
}
