package com.memento.local;

import com.memento.local.dialogue.VoiceSessionGate;

/**
 * Pure-Java state tracker for Memento's native live partial transcript and
 * compact loading UX.
 *
 * Guarantees:
 * - Gated strictly by (owner, generation) via VoiceSessionGate; late partial,
 *   transcribing, final, or error events from prior/cancelled generations are
 *   dropped deterministically.
 * - Throttles & dedupes live partial updates to ~5 updates/s (min 200 ms interval,
 *   within 3–6 updates/s) without fake progress, delay, or typewriter animation.
 * - Truthful phases only:
 *     IDLE -> PREPARING ("Preparing voice…", spinner=true) -> LISTENING ("Listening…", spinner=false)
 *          -> PARTIAL (quiet single line, never executes/saves or overrides manual edit)
 *          -> TRANSCRIBING ("Transcribing…", spinner=true, at real endpoint or Stop)
 *          -> FINAL (editable final text retained; spinner/live partial cleared)
 * - Manual edit, pause, cancel, or background immediately invalidates the active
 *   generation, clears partial + spinner, and prevents any late voice event from
 *   overwriting the user's edited text.
 */
public final class VoiceUiStateTracker {
    public static final long DEFAULT_PARTIAL_THROTTLE_MS = 200L; // 5 updates/s (inside 3–6/s)

    public enum Phase {
        IDLE,
        PREPARING,
        LISTENING,
        TRANSCRIBING
    }

    public static final class UiSnapshot {
        public final Phase phase;
        public final boolean showSpinner;
        public final String phaseLabel;
        public final String livePartialLine;
        public final String editableFinalText;
        public final boolean politePhaseAnnouncement;
        public final String announcementText;

        public UiSnapshot(
                Phase phase,
                boolean showSpinner,
                String phaseLabel,
                String livePartialLine,
                String editableFinalText,
                boolean politePhaseAnnouncement,
                String announcementText) {
            this.phase = phase;
            this.showSpinner = showSpinner;
            this.phaseLabel = phaseLabel;
            this.livePartialLine = livePartialLine;
            this.editableFinalText = editableFinalText;
            this.politePhaseAnnouncement = politePhaseAnnouncement;
            this.announcementText = announcementText;
        }
    }

    private final VoiceSessionGate gate;
    private final long partialThrottleMs;

    private Phase phase = Phase.IDLE;
    private String livePartial = "";
    private String lastEmittedPartial = "";
    private long lastPartialEmitMs = Long.MIN_VALUE;
    private String editableFinalText = "";
    private boolean userManuallyEdited;

    public VoiceUiStateTracker() {
        this(new VoiceSessionGate(), DEFAULT_PARTIAL_THROTTLE_MS);
    }

    public VoiceUiStateTracker(VoiceSessionGate gate, long partialThrottleMs) {
        this.gate = gate;
        this.partialThrottleMs = Math.max(0L, partialThrottleMs);
    }

    public synchronized int startSession(String owner) {
        int gen = gate.beginSession(owner);
        userManuallyEdited = false;
        livePartial = "";
        lastEmittedPartial = "";
        lastPartialEmitMs = Long.MIN_VALUE;
        phase = Phase.LISTENING;
        return gen;
    }

    /** Real cold model setup state ("Preparing voice…"). */
    public synchronized UiSnapshot onPreparing(String owner, int generation) {
        if (!gate.isActive(owner, generation)) return null;
        phase = Phase.PREPARING;
        livePartial = "";
        return new UiSnapshot(
                Phase.PREPARING, true, "Preparing voice…", "", editableFinalText, true, "Preparing voice");
    }

    /** Real active listening state (used before partials arrive or when provider lacks partials). */
    public synchronized UiSnapshot onListening(String owner, int generation) {
        if (!gate.isActive(owner, generation)) return null;
        boolean announce = phase != Phase.LISTENING;
        phase = Phase.LISTENING;
        return new UiSnapshot(
                Phase.LISTENING, false, "Listening…", livePartial, editableFinalText, announce, announce ? "Listening" : "");
    }

    /**
     * Live partial transcript update (throttled ~3–6/s and deduped).
     * Returns null if rejected (stale generation/owner, manual edit, duplicate, or throttled).
     * Never sets politePhaseAnnouncement so TalkBack never auto-reads every token.
     */
    public synchronized UiSnapshot onPartial(String owner, int generation, String rawPartial, long nowMs) {
        if (userManuallyEdited || !gate.isActive(owner, generation)) return null;
        String clean = rawPartial == null ? "" : rawPartial.trim().replaceAll("\\s+", " ");
        if (clean.isEmpty() || clean.equals(lastEmittedPartial)) {
            return null;
        }
        if (lastPartialEmitMs != Long.MIN_VALUE && (nowMs - lastPartialEmitMs) < partialThrottleMs) {
            return null;
        }
        phase = Phase.LISTENING;
        livePartial = clean;
        lastEmittedPartial = clean;
        lastPartialEmitMs = nowMs;
        // Never announces on partial token changes (TalkBack reads status phases only).
        return new UiSnapshot(
                Phase.LISTENING, false, "Listening…", livePartial, editableFinalText, false, "");
    }

    /** Real endpoint or manual Stop -> immediate compact spinner + "Transcribing…". */
    public synchronized UiSnapshot onTranscribing(String owner, int generation) {
        if (!gate.isActive(owner, generation)) return null;
        boolean announce = phase != Phase.TRANSCRIBING;
        phase = Phase.TRANSCRIBING;
        return new UiSnapshot(
                Phase.TRANSCRIBING, true, "Transcribing…", livePartial, editableFinalText, announce, announce ? "Transcribing" : "");
    }

    /** Terminal final result: clears spinner/live partial and retains editable final text. */
    public synchronized UiSnapshot onFinal(String owner, int generation, String rawFinal) {
        if (userManuallyEdited || !gate.acceptEvent(owner, generation, true)) return null;
        String clean = rawFinal == null ? "" : rawFinal.trim().replaceAll("\\s+", " ");
        phase = Phase.IDLE;
        livePartial = "";
        lastEmittedPartial = "";
        editableFinalText = clean;
        return new UiSnapshot(Phase.IDLE, false, "Ready", "", editableFinalText, true, "Ready");
    }

    /** Terminal error: clears spinner/live partial without clobbering manual text. */
    public synchronized UiSnapshot onError(String owner, int generation) {
        if (!gate.acceptEvent(owner, generation, true)) return null;
        phase = Phase.IDLE;
        livePartial = "";
        lastEmittedPartial = "";
        return new UiSnapshot(Phase.IDLE, false, "Stopped", "", editableFinalText, true, "Voice stopped");
    }

    /** Explicit pause, cancel, Stop, or background clear. */
    public synchronized UiSnapshot onPauseOrCancel() {
        gate.invalidateAll();
        phase = Phase.IDLE;
        livePartial = "";
        lastEmittedPartial = "";
        lastPartialEmitMs = Long.MIN_VALUE;
        return new UiSnapshot(Phase.IDLE, false, "Stopped", "", editableFinalText, true, "Voice stopped");
    }

    /** Manual user edit immediately cancels active voice generation and locks out late events. */
    public synchronized UiSnapshot onManualEdit(String userTypedText) {
        gate.invalidateAll();
        userManuallyEdited = true;
        phase = Phase.IDLE;
        livePartial = "";
        lastEmittedPartial = "";
        lastPartialEmitMs = Long.MIN_VALUE;
        editableFinalText = userTypedText == null ? "" : userTypedText;
        return new UiSnapshot(Phase.IDLE, false, "Typing", "", editableFinalText, false, "");
    }

    public synchronized Phase currentPhase() {
        return phase;
    }

    public synchronized String currentLivePartial() {
        return livePartial;
    }

    public synchronized String currentEditableText() {
        return editableFinalText;
    }
}
