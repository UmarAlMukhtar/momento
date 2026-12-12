package com.memento.local;

/**
 * Pure-Java deterministic endpoint tracker for foreground offline Vosk turns
 * (initial statements, single follow-ups, and spoken confirmations).
 *
 * Guarantees:
 * - Never finalizes on initial silence BEFORE speech is actually detected
 *   (requires non-empty partial or acceptWaveForm segment text first).
 * - Never discards any non-empty acceptWaveForm segment result: segments are
 *   appended cleanly until finalization, manual Stop, or the 15s fallback cap.
 * - Finalizes promptly after detected speech via:
 *     1. Vosk acceptWaveForm endpoint + short post-endpoint silence grace
 *        (300 ms, preserving brief mid-phrase pauses without clipping last syllables), OR
 *     2. Short continuous post-speech silence (900 ms of low RMS with no partial growth), OR
 *     3. 15,000 ms hard fallback cap (or explicit manual Stop).
 * - Tracks anonymous millisecond timings (zero transcript text stored in metrics).
 */
public final class ForegroundEndpointTracker {
    public static final long FALLBACK_CAP_MS = 15_000L;
    public static final long POST_ENDPOINT_GRACE_MS = 300L;
    public static final long POST_SPEECH_SILENCE_MS = 900L;
    public static final double SILENCE_RMS_THRESHOLD = 260.0;

    public enum FinalizeReason {
        NONE,
        VOSK_ENDPOINT,
        SHORT_SILENCE,
        FALLBACK_CAP,
        MANUAL_STOP
    }

    public static final class StepDecision {
        public final boolean partialChanged;
        public final String displayText;
        public final FinalizeReason finalizeReason;

        public StepDecision(boolean partialChanged, String displayText, FinalizeReason finalizeReason) {
            this.partialChanged = partialChanged;
            this.displayText = displayText;
            this.finalizeReason = finalizeReason;
        }

        public boolean shouldFinalize() {
            return finalizeReason != FinalizeReason.NONE;
        }
    }

    private final long fallbackCapMs;
    private final long postEndpointGraceMs;
    private final long postSpeechSilenceMs;
    private final double silenceRmsThreshold;

    private final StringBuilder accumulated = new StringBuilder();
    private String activePartial = "";
    private String lastEmittedDisplay = "";

    private boolean speechDetected;
    private boolean endpointPending;
    private long elapsedMs;
    private long firstPartialElapsedMs = -1L;
    private long lastSpeechActivityElapsedMs = -1L;
    private long quietSinceSpeechMs;
    private long quietSinceEndpointMs;

    public ForegroundEndpointTracker() {
        this(FALLBACK_CAP_MS, POST_ENDPOINT_GRACE_MS, POST_SPEECH_SILENCE_MS, SILENCE_RMS_THRESHOLD);
    }

    public ForegroundEndpointTracker(
            long fallbackCapMs,
            long postEndpointGraceMs,
            long postSpeechSilenceMs,
            double silenceRmsThreshold) {
        this.fallbackCapMs = fallbackCapMs;
        this.postEndpointGraceMs = postEndpointGraceMs;
        this.postSpeechSilenceMs = postSpeechSilenceMs;
        this.silenceRmsThreshold = silenceRmsThreshold;
    }

    /**
     * Advances the tracker by one PCM frame.
     *
     * @param frameDurationMs       frame duration in ms (e.g. 100 ms)
     * @param frameRms              frame RMS energy
     * @param acceptWaveFormEnded   return value of Recognizer.acceptWaveForm(frame, read)
     * @param segmentResultText     "text" from Recognizer.getResult() when acceptWaveFormEnded is true (else "")
     * @param partialText           "partial" from Recognizer.getPartialResult() when acceptWaveFormEnded is false (else "")
     */
    public StepDecision onFrame(
            long frameDurationMs,
            double frameRms,
            boolean acceptWaveFormEnded,
            String segmentResultText,
            String partialText) {
        elapsedMs += Math.max(0L, frameDurationMs);
        boolean voiced = frameRms >= silenceRmsThreshold;

        String cleanSeg = segmentResultText == null ? "" : segmentResultText.trim();
        String cleanPartial = partialText == null ? "" : partialText.trim();

        boolean textProgressed = false;

        if (acceptWaveFormEnded) {
            if (!cleanSeg.isEmpty()) {
                appendSegment(cleanSeg);
                activePartial = "";
                markSpeechDetected();
                endpointPending = true;
                quietSinceEndpointMs = 0L;
                quietSinceSpeechMs = 0L;
                textProgressed = true;
            } else {
                activePartial = "";
            }
        } else {
            if (!cleanPartial.isEmpty()) {
                if (!cleanPartial.equals(activePartial)) {
                    activePartial = cleanPartial;
                    textProgressed = true;
                    // User resumed speaking after a brief pause -> clear endpointPending, keep accumulated text!
                    endpointPending = false;
                    quietSinceEndpointMs = 0L;
                    quietSinceSpeechMs = 0L;
                }
                markSpeechDetected();
            }
        }

        if (speechDetected) {
            if (voiced || textProgressed) {
                lastSpeechActivityElapsedMs = elapsedMs;
                if (voiced && !acceptWaveFormEnded && !cleanPartial.isEmpty()) {
                    // Active speech continues after a prior endpoint -> do not cut off mid-utterance.
                    endpointPending = false;
                    quietSinceEndpointMs = 0L;
                }
                if (voiced) {
                    quietSinceSpeechMs = 0L;
                }
            } else {
                quietSinceSpeechMs += frameDurationMs;
                if (endpointPending) {
                    quietSinceEndpointMs += frameDurationMs;
                }
            }
        }

        String display = currentDisplayText();
        boolean partialChanged = !display.isEmpty() && !display.equals(lastEmittedDisplay);
        if (partialChanged) {
            lastEmittedDisplay = display;
        }

        FinalizeReason reason = FinalizeReason.NONE;
        if (elapsedMs >= fallbackCapMs) {
            reason = FinalizeReason.FALLBACK_CAP;
        } else if (speechDetected) {
            if (endpointPending && quietSinceEndpointMs >= postEndpointGraceMs) {
                reason = FinalizeReason.VOSK_ENDPOINT;
            } else if (quietSinceSpeechMs >= postSpeechSilenceMs) {
                reason = FinalizeReason.SHORT_SILENCE;
            }
        }

        return new StepDecision(partialChanged, display, reason);
    }

    /**
     * Combines all accumulated acceptWaveForm segments with the final tail from
     * Recognizer.getFinalResult() so zero recognized words are ever discarded.
     */
    public String finishWithFinalTail(String finalTailText) {
        String tail = finalTailText == null ? "" : finalTailText.trim();
        if (!tail.isEmpty()) {
            appendSegment(tail);
        } else if (accumulated.length() == 0 && !activePartial.isEmpty()) {
            appendSegment(activePartial);
        }
        activePartial = "";
        return accumulated.toString().trim();
    }

    public String currentDisplayText() {
        if (accumulated.length() == 0) return activePartial;
        if (activePartial.isEmpty()) return accumulated.toString();
        return accumulated + " " + activePartial;
    }

    public boolean isSpeechDetected() {
        return speechDetected;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public long getFirstPartialElapsedMs() {
        return firstPartialElapsedMs;
    }

    public long getSpeechEndToFinalizeMs() {
        if (lastSpeechActivityElapsedMs < 0L) return 0L;
        return Math.max(0L, elapsedMs - lastSpeechActivityElapsedMs);
    }

    private void markSpeechDetected() {
        if (!speechDetected) {
            speechDetected = true;
            firstPartialElapsedMs = elapsedMs;
        }
        lastSpeechActivityElapsedMs = elapsedMs;
    }

    private void appendSegment(String segment) {
        if (segment.isEmpty()) return;
        if (accumulated.length() > 0) {
            accumulated.append(' ');
        }
        accumulated.append(segment);
    }
}
