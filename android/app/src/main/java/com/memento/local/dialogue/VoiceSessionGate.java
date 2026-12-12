package com.memento.local.dialogue;

/**
 * Pure-Java session-scoped arbitration gate for Memento's native voice controller.
 *
 * Guarantees:
 * - Every startSession(owner) gets a unique monotonically increasing generation.
 * - At most ONE owner holds the active foreground microphone at a time.
 * - A terminal result/error/cancel is accepted AT MOST ONCE per generation.
 * - Any cancel/manual-edit/reopen/rename/TTS-start immediately invalidates the
 *   prior generation so delayed or duplicate callbacks are dropped deterministically.
 */
public final class VoiceSessionGate {
    private String activeOwner = "";
    private int activeGeneration = 0;
    private boolean terminalDelivered = true;

    public synchronized int beginSession(String owner) {
        activeOwner = owner == null ? "" : owner;
        activeGeneration++;
        terminalDelivered = false;
        return activeGeneration;
    }

    public synchronized void invalidateAll() {
        activeGeneration++;
        terminalDelivered = true;
    }

    public synchronized boolean cancelSession(String owner, int generation) {
        if (generation > 0 && generation != activeGeneration) return false;
        if (owner != null && !owner.isEmpty() && !owner.equals(activeOwner)) return false;
        activeGeneration++;
        terminalDelivered = true;
        return true;
    }

    public synchronized boolean isActive(String owner, int generation) {
        return !terminalDelivered
                && generation > 0
                && generation == activeGeneration
                && activeOwner.equals(owner == null ? "" : owner);
    }

    /**
     * Checks whether an incoming partial or terminal event belongs to the exact
     * active owner & generation. For terminal events (final result, error,
     * cancelled), atomically marks the session delivered so delayed duplicates
     * are rejected.
     */
    public synchronized boolean acceptEvent(String owner, int generation, boolean terminal) {
        if (!isActive(owner, generation)) return false;
        if (terminal) {
            terminalDelivered = true;
        }
        return true;
    }

    public synchronized int currentGeneration() {
        return activeGeneration;
    }

    public synchronized String currentOwner() {
        return activeOwner;
    }
}
