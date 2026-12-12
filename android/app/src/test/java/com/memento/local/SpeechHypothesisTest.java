package com.memento.local;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public final class SpeechHypothesisTest {
    @Test public void offersMatchingKeysAlternateForEditing() {
        assertEquals("keys here", choose("kiss here", "cheese here", "keys here"));
        assertEquals("My keys are here!", choose("  MY  KISS are HERE. ", "My keys are here!"));
    }

    @Test public void offersNoSuggestionWithoutMatchingAlternate() {
        assertEquals("", choose("kiss here"));
        assertEquals("", choose("i left my kiss here", "keys here"));
    }

    @Test public void handlesMissingHypotheses() {
        assertEquals("", NativeVoiceController.chooseEditableSuggestion(null));
        assertEquals("", NativeVoiceController.chooseEditableSuggestion(Collections.emptyList()));
        assertEquals("", choose(null, "keys here"));
        assertEquals("keys here", choose("kiss here", null, "keys here"));
    }

    @Test public void offersNoSuggestionForUnrelatedAndDestructiveCommands() {
        assertEquals("", choose("wallet here", "keys here"));
        assertEquals("", choose("cheese here", "keys here"));
        assertEquals("", choose("forget kiss", "forget keys"));
    }

    private static String choose(String... candidates) {
        return NativeVoiceController.chooseEditableSuggestion(Arrays.asList(candidates));
    }
}
