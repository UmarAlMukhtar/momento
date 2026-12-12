package com.memento.local;

import org.json.JSONArray;
import org.json.JSONException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ReplyInterruptGateTest {
    @Test
    public void acceptsAnExactFinalOnce() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "Your keys are on the desk.");
        assertTrue(gate.isEnabled());
        assertTrue(gate.accept(finalWake("nova", "nova", "0.96"), true, 100));
        assertFalse(gate.accept(finalWake("nova", "nova", "0.96"), true, 200));
    }

    @Test
    public void requiresFourHundredEightyMillisecondsForHeyAtTheSameInsertion() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "You last left your wallet by the door.");
        assertFalse(partial(gate, "nova", 50));
        assertFalse(partial(gate, "hey nova", 349));
        assertFalse(partial(gate, "you last hey nova", 649));
        assertFalse(partial(gate, "you last hey nova by the", 1128));
        assertTrue(partial(gate, "you last hey nova by the door", 1129));
        assertFalse(partial(gate, "you last hey nova by the door", 1179));
    }

    @Test
    public void requiresThreeHundredMillisecondsForBareName() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "Your keys are on the desk.");
        assertFalse(partial(gate, "nova", 100));
        assertFalse(partial(gate, "nova", 399));
        assertTrue(partial(gate, "nova", 400));
    }

    @Test
    public void invalidResultsClearPartialEvidence() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "Your keys are on the desk.");
        assertFalse(partial(gate, "nova", 100));
        assertFalse(gate.accept("not JSON", false, 399));
        assertFalse(partial(gate, "nova", 400));
        assertFalse(partial(gate, "[unk]", 699));
        assertFalse(partial(gate, "nova", 700));
        assertFalse(partial(gate, "nova", 680));
        assertFalse(partial(gate, "nova", 1000));
        assertFalse(gate.accept(null, false, 1299));
        assertFalse(partial(gate, "nova", 1300));
        assertFalse(gate.accept("{\"text\":\"nova\"}", true, 1599));
        assertFalse(partial(gate, "nova", 1600));
        assertTrue(partial(gate, "nova", 1900));
    }

    @Test
    public void rejectsUnrelatedSpeechAndRepeatedNames() {
        for (String phrase : new String[]{"supernova", "no", "[unk] nova", "nova [unk]",
                "[nova]", "nova where are my keys", "bye nova", "nova nova",
                "last left nova", "you last nova wallet door", "you last nova you last"}) {
            ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "You last left your wallet by the door.");
            assertFalse(phrase, partial(gate, phrase, 100));
            assertFalse(phrase, partial(gate, phrase, 400));
        }
    }

    @Test
    public void acceptsAFinalOnlyWithMatchingConfidentWordMetadata() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "Your keys are on the desk.");
        assertFalse(gate.accept("{\"text\":\"nova\",\"result\":[]}", true, 100));
        assertFalse(gate.accept("{\"text\":\"nova\",\"result\":[{\"word\":\"nova\"}]}", true, 200));
        assertFalse(gate.accept(finalWake("nova", "no", "0.99"), true, 300));
        assertFalse(gate.accept(finalWake("nova", "nova", "0.84"), true, 400));
        assertFalse(gate.accept(finalWake("nova", "nova", "1.5"), true, 500));
        assertFalse(gate.accept(finalWake("nova", "nova", "\"Infinity\""), true, 600));
        assertTrue(gate.accept(finalWake("nova", "nova", "0.85"), true, 700));
    }

    @Test
    public void rejectsEchoAloneAndAllowsKnownEchoAroundAConfidentWake() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Nova", "Your keys are on the desk.");
        assertFalse(partial(gate, "your keys", 100));
        assertFalse(partial(gate, "your keys are on the desk", 400));
        assertTrue(gate.accept("{\"text\":\"your nova desk\",\"result\":["
                + "{\"word\":\"your\",\"conf\":0.7},"
                + "{\"word\":\"nova\",\"conf\":0.95},"
                + "{\"word\":\"desk\",\"conf\":0.7}]}", true, 700));
    }

    @Test
    public void disablesCaptureWhenTheReplyContainsTheCurrentWakeName() {
        ReplyInterruptGate echo = new ReplyInterruptGate("Nova", "Hello, NOVA!");
        assertFalse(echo.isEnabled());
        assertFalse(echo.accept(finalWake("nova", "nova", "0.98"), true, 100));
        assertTrue(new ReplyInterruptGate("Nova", "Your project is named Supernova.").isEnabled());
    }

    @Test
    public void renamedMultiwordWakeIsMatchedAsACompletePhrase() {
        ReplyInterruptGate gate = new ReplyInterruptGate("Blue Moon", "Nova remembered that.");
        assertFalse(partial(gate, "nova", 100));
        assertFalse(partial(gate, "moon", 200));
        assertFalse(partial(gate, "hey blue moon", 300));
        assertTrue(partial(gate, "hey blue moon", 780));
        assertFalse(new ReplyInterruptGate("Blue Moon", "Your keys are at Blue Moon.").isEnabled());
    }

    @Test
    public void grammarUsesStaticScaffoldingAndExcludesTheSpokenReply() throws JSONException {
        ReplyInterruptGate gate = new ReplyInterruptGate("Blue Moon", "The xylophone is in Orchid House.");
        String grammar = gate.grammarJson();
        JSONArray entries = new JSONArray(grammar);
        assertEquals("blue moon", entries.getString(0));
        assertEquals("hey blue moon", entries.getString(1));
        assertEquals("[unk]", entries.getString(2));
        assertFalse(grammar.contains("orchid"));
        assertFalse(grammar.contains("xylophone"));
    }

    private static String finalWake(String text, String word, String confidence) {
        return "{\"text\":\"" + text + "\",\"result\":[{\"word\":\"" + word
                + "\",\"conf\":" + confidence + "}]}";
    }

    private static boolean partial(ReplyInterruptGate gate, String words, long audioMs) {
        return gate.accept("{\"partial\":\"" + words + "\"}", false, audioMs);
    }
}
