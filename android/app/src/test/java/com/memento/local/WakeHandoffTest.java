package com.memento.local;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WakeHandoffTest {
    private final Queue<Runnable> callbacks = new ArrayDeque<>();
    private final List<String> delivered = new ArrayList<>();
    private final WakeHandoff handoff = new WakeHandoff(callbacks::add);

    @Test
    public void completionAfterClaimDeliversOnceAndRetiresToken() {
        handoff.begin(10);
        assertTrue(handoff.claim(10, delivered::add));
        assertFalse(handoff.claim(10, delivered::add));
        handoff.complete(10, "command");
        handoff.complete(10, "duplicate");
        assertTrue(delivered.isEmpty());
        assertTrue(handoff.isPending(10));
        drain();
        assertEquals(Collections.singletonList("command"), delivered);
        assertFalse(handoff.isPending(10));
        handoff.begin(10);
        assertFalse(handoff.claim(10, delivered::add));
        handoff.complete(10, "late");
        assertTrue(callbacks.isEmpty());
    }

    @Test
    public void completionBeforeClaimRetainsEmptyResult() {
        handoff.begin(10);
        handoff.complete(10, "");
        assertTrue(callbacks.isEmpty());
        assertTrue(handoff.claim(10, delivered::add));
        drain();
        assertEquals(Collections.singletonList(""), delivered);
        assertFalse(handoff.isPending(10));
    }

    @Test
    public void cancelBetweenPostingAndDeliveryReleasesOnlyCancellation() {
        handoff.begin(10);
        handoff.complete(10, "private command");
        assertTrue(handoff.claim(10, delivered::add));
        handoff.cancel(10);
        handoff.cancel(10);
        handoff.clear();
        assertTrue(delivered.isEmpty());
        drain();
        assertEquals(Collections.singletonList(null), delivered);
        assertFalse(handoff.isPending(10));
    }

    @Test
    public void newHandoffCancelsPendingDeliveryAndRejectsStaleCalls() {
        handoff.begin(10);
        assertTrue(handoff.claim(10, delivered::add));
        handoff.complete(10, "old command");
        handoff.begin(11);
        handoff.begin(10);
        handoff.begin(0);
        handoff.begin(-1);
        handoff.complete(10, "stale");
        handoff.cancel(10);
        assertFalse(handoff.claim(10, delivered::add));
        assertFalse(handoff.isPending(0));
        assertFalse(handoff.isPending(-1));
        handoff.complete(11, "new command");
        assertTrue(handoff.claim(11, delivered::add));
        drain();
        assertEquals(Arrays.asList(null, "new command"), delivered);
        assertFalse(handoff.isPending(11));
    }

    @Test
    public void clearDropsUnclaimedResult() {
        handoff.begin(10);
        handoff.complete(10, "private command");
        handoff.clear();
        assertFalse(handoff.claim(10, delivered::add));
        assertTrue(callbacks.isEmpty());
    }

    private void drain() {
        while (!callbacks.isEmpty()) callbacks.remove().run();
    }
}
