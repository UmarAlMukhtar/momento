package com.memento.local.dialogue;

import com.memento.local.AssistantPrefs;
import com.memento.local.WakeMatcher;
import com.memento.local.data.MemoryModels;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Pure-Java deterministic offline v3 assistant conversation reducer.
 *
 * Hands-free demo & safety guarantees:
 * - Whole-token leading wake prefix ("Nova, ...", "Hey Nova, ..."); ignores
 *   incidental mid-sentence mentions, substrings, and old renamed wake tokens.
 * - Explicit farewell ("OK, bye Nova", "okay bye Nova", "bye Nova" using chosen
 *   wake name) works in EVERY phase, discards pending unconfirmed questions,
 *   preserves prior saved data + bounded active-place context, and emits
 *   EffectKind.FAREWELL_CLOSE to release Camera2 + foreground mic immediately.
 *   A farewell is NEVER parsed as a command, object, or place.
 * - Clear deliberate explicit Teach ("This is my study table", "This is my study
 *   table in my bedroom" with real & unique parent) directly authorizes one save
 *   (or selects an existing exact place) + short spoken readback without redundant
 *   taps or confirmation.
 * - Clear deliberate explicit Remember ("keys here", "my keys are here", "I left
 *   my keys here", "I left my keys on the study table") at a uniquely resolved or
 *   explicitly confirmed (non-expired 10-min) active place directly authorizes one
 *   save + short spoken readback without redundant taps.
 * - Never guesses from camera visuals; if active place is absent/expired/deleted
 *   or a location/parent is ambiguous, asks ONE focused follow-up question, then
 *   commits on unique answer or abandons cleanly on "I don't know"/Skip/Stop/bye.
 * - Recall speaks latest confirmed location with timestamp, provenance, and
 *   possible-moved caveat.
 * - Bounded foreground conversation re-arm after every spoken answer/readback so
 *   farewell ("OK, bye Nova") can always be heard; strictly pauses during TTS.
 * - Rejects destructive voice deletes, stale turnId, TTS-active, and pre-rename captures.
 */
public final class DialogueEngine {
    public static final int MAX_TURNS_PER_SESSION = 8;
    public static final long DEFAULT_TTS_SETTLE_MS = 450L;
    public static final long ACTIVE_PLACE_TTL_MS = AssistantPrefs.ACTIVE_PLACE_TTL_MS;

    public enum Phase {
        IDLE, AWAITING_COMMAND, FOLLOWUP, CONFIRMING, ANSWERED
    }

    public enum Source {
        VOICE, TYPED, BUTTON
    }

    public enum ProposalKind {
        TEACH, REMEMBER
    }

    public enum FollowUpKind {
        CLARIFY_LOCATION, CLARIFY_PARENT, CLARIFY_RECALL_OBJECT, CLARIFY_PLACEMENT_ITEM,
        CONFIRM_KEYS_PLACEMENT
    }

    public enum EffectKind {
        NONE, SPEAK, COMMIT_TEACH, COMMIT_REMEMBER, FAREWELL_CLOSE
    }

    public static final class Option {
        public final String id;
        public final String label;
        public final String fullPath;

        public Option(String id, String label, String fullPath) {
            this.id = id;
            this.label = label;
            this.fullPath = fullPath;
        }
    }

    public static final class Proposal {
        public final ProposalKind kind;
        public final String confirmationId;
        public final String placeName;
        public final MemoryModels.LocationKind locationKind;
        public final String parentId;
        public final String parentPath;
        public final String existingLocationId; // non-null if exact place already exists
        public final String objectName;
        public final String existingObjectId;
        public final String locationId;
        public final String locationPath;
        public final String note;
        public final MemoryModels.PhotoContext photo;

        public static Proposal teach(
                String placeName,
                MemoryModels.LocationKind kind,
                String parentId,
                String parentPath,
                String existingLocationId,
                MemoryModels.PhotoContext photo) {
            return new Proposal(
                    ProposalKind.TEACH, UUID.randomUUID().toString(),
                    placeName, kind, parentId, parentPath, existingLocationId,
                    null, null, null, null, "", photo);
        }

        public static Proposal remember(
                String objectName,
                String existingObjectId,
                String locationId,
                String locationPath,
                String note,
                MemoryModels.PhotoContext photo) {
            return new Proposal(
                    ProposalKind.REMEMBER, UUID.randomUUID().toString(),
                    null, null, null, null, null,
                    objectName, existingObjectId, locationId, locationPath, note, photo);
        }

        private Proposal(
                ProposalKind kind,
                String confirmationId,
                String placeName,
                MemoryModels.LocationKind locationKind,
                String parentId,
                String parentPath,
                String existingLocationId,
                String objectName,
                String existingObjectId,
                String locationId,
                String locationPath,
                String note,
                MemoryModels.PhotoContext photo) {
            this.kind = kind;
            this.confirmationId = confirmationId;
            this.placeName = placeName;
            this.locationKind = locationKind;
            this.parentId = parentId;
            this.parentPath = parentPath;
            this.existingLocationId = existingLocationId;
            this.objectName = objectName;
            this.existingObjectId = existingObjectId;
            this.locationId = locationId;
            this.locationPath = locationPath;
            this.note = note == null ? "" : note;
            this.photo = photo;
        }

        public Proposal withPhoto(MemoryModels.PhotoContext newPhoto) {
            return new Proposal(
                    kind, confirmationId, placeName, locationKind, parentId, parentPath, existingLocationId,
                    objectName, existingObjectId, locationId, locationPath, note, newPhoto);
        }
    }

    /** A camera turn needs visual resolution even when there is no confident suggestion. */
    public static final class VisualPlacement {
        public final String suggestedLocationId;

        public VisualPlacement(String suggestedLocationId) {
            this.suggestedLocationId = suggestedLocationId;
        }
    }

    public static final class FollowUp {
        public final FollowUpKind kind;
        public final String question;
        public final List<Option> options;
        public final String pendingObjectName;
        public final String pendingExistingObjectId;
        public final String pendingPlaceName;
        public final MemoryModels.LocationKind pendingLocationKind;
        public final boolean allowTopLevel;
        private final VisualPlacement visualPlacement;

        public String suggestedLocationId() {
            return kind == FollowUpKind.CLARIFY_LOCATION && visualPlacement != null
                    ? visualPlacement.suggestedLocationId : null;
        }

        public FollowUp(
                FollowUpKind kind,
                String question,
                List<Option> options,
                String pendingObjectName,
                String pendingExistingObjectId,
                String pendingPlaceName,
                MemoryModels.LocationKind pendingLocationKind,
                boolean allowTopLevel) {
            this(kind, question, options, pendingObjectName, pendingExistingObjectId,
                    pendingPlaceName, pendingLocationKind, allowTopLevel, null);
        }

        private FollowUp(
                FollowUpKind kind,
                String question,
                List<Option> options,
                String pendingObjectName,
                String pendingExistingObjectId,
                String pendingPlaceName,
                MemoryModels.LocationKind pendingLocationKind,
                boolean allowTopLevel,
                VisualPlacement visualPlacement) {
            this.visualPlacement = visualPlacement;
            this.kind = kind;
            this.question = question;
            this.options = options == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(options));
            this.pendingObjectName = pendingObjectName;
            this.pendingExistingObjectId = pendingExistingObjectId;
            this.pendingPlaceName = pendingPlaceName;
            this.pendingLocationKind = pendingLocationKind;
            this.allowTopLevel = allowTopLevel;
        }
    }

    public static final class State {
        public final Phase phase;
        public final String wakeName;
        public final String activePlaceId; // explicitly confirmed ONLY
        public final long activePlaceConfirmedAtMs;
        public final int turnId;
        public final long readyForResponseAt;
        public final int turnsUsed;
        public final boolean rearmAfterConversation;
        public final String lastUtterance;
        public final String message;
        public final String spokenMessage;
        public final FollowUp followUp;
        public final Proposal proposal;
        public final MemoryModels.RecallResult recallResult;
        public final String ignoredReason;
        public final boolean rearmEligible;

        public State(
                Phase phase,
                String wakeName,
                String activePlaceId,
                long activePlaceConfirmedAtMs,
                int turnId,
                long readyForResponseAt,
                int turnsUsed,
                boolean rearmAfterConversation,
                String lastUtterance,
                String message,
                String spokenMessage,
                FollowUp followUp,
                Proposal proposal,
                MemoryModels.RecallResult recallResult,
                String ignoredReason,
                boolean rearmEligible) {
            this.phase = phase;
            this.wakeName = wakeName;
            this.activePlaceId = activePlaceId;
            this.activePlaceConfirmedAtMs = activePlaceConfirmedAtMs;
            this.turnId = turnId;
            this.readyForResponseAt = readyForResponseAt;
            this.turnsUsed = turnsUsed;
            this.rearmAfterConversation = rearmAfterConversation;
            this.lastUtterance = lastUtterance;
            this.message = message;
            this.spokenMessage = spokenMessage;
            this.followUp = followUp;
            this.proposal = proposal;
            this.recallResult = recallResult;
            this.ignoredReason = ignoredReason;
            this.rearmEligible = rearmEligible;
        }
    }

    public static final class Effect {
        public final EffectKind kind;
        public final String speakText;
        public final boolean listenAfter;
        public final Proposal proposal;
        public final int turnId;

        public static Effect none() {
            return new Effect(EffectKind.NONE, "", false, null, 0);
        }

        public static Effect speak(String text, boolean listenAfter, int turnId) {
            return new Effect(EffectKind.SPEAK, text, listenAfter, null, turnId);
        }

        public static Effect commitTeach(Proposal p, int turnId) {
            return new Effect(EffectKind.COMMIT_TEACH, "", false, p, turnId);
        }

        public static Effect commitRemember(Proposal p, int turnId) {
            return new Effect(EffectKind.COMMIT_REMEMBER, "", false, p, turnId);
        }

        public static Effect farewellClose(int turnId) {
            return new Effect(EffectKind.FAREWELL_CLOSE, "", false, null, turnId);
        }

        private Effect(EffectKind kind, String speakText, boolean listenAfter, Proposal proposal, int turnId) {
            this.kind = kind;
            this.speakText = speakText;
            this.listenAfter = listenAfter;
            this.proposal = proposal;
            this.turnId = turnId;
        }
    }

    public static final class Transition {
        public final State state;
        public final Effect effect;

        public Transition(State state, Effect effect) {
            this.state = state;
            this.effect = effect;
        }
    }

    private static final Pattern ABANDON_PATTERN = Pattern.compile(
            "^(?:(?:i\\s+)?don'?t\\s+know|dont\\s+know|idk|not\\s+sure|skip(?:\\s+(?:it|this))?|stop(?:\\s+(?:it|listening|now))?|cancel(?:\\s+(?:it|this))?|never\\s*mind|forget\\s+it|abort|discard(?:\\s+it)?|nothing|leave\\s+it)[.!?,;:]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CONFIRM_YES_PATTERN = Pattern.compile(
            "^(?:yes|yeah|yep|confirm|save(?:\\s+it)?|save\\s+(?:the\\s+)?(?:place|placement|memory)|confirm\\s+and\\s+save|yes\\s+(?:please|save|confirm|save\\s+it|confirm\\s+it)|please\\s+save(?:\\s+it)?|correct|that'?s\\s+right|do\\s+it)[.!?,;:]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CONFIRM_NO_PATTERN = Pattern.compile(
            "^(?:no|nope|nah|no\\s+thanks|don'?t\\s+save(?:\\s+it)?|do\\s+not\\s+save(?:\\s+it)?)[.!?,;:]*$",
            Pattern.CASE_INSENSITIVE);

    private DialogueEngine() {
    }

    public static State createInitialState(String wakeName, String activePlaceId, boolean rearmAfterConversation) {
        return createInitialState(wakeName, activePlaceId, activePlaceId == null ? 0L : System.currentTimeMillis(), rearmAfterConversation);
    }

    public static State createInitialState(
            String wakeName,
            String activePlaceId,
            long activePlaceConfirmedAtMs,
            boolean rearmAfterConversation) {
        String validWake = WakeMatcher.sanitizeWakeName(wakeName);
        if (validWake.isEmpty()) validWake = WakeMatcher.DEFAULT_WAKE_NAME;
        return new State(
                Phase.IDLE,
                validWake,
                activePlaceId,
                activePlaceId == null ? 0L : activePlaceConfirmedAtMs,
                1,
                0L,
                0,
                rearmAfterConversation,
                "",
                "Say a place, \"keys here\", \"where keys?\", or \"OK, bye " + validWake + "\".",
                "",
                null,
                null,
                null,
                null,
                false);
    }

    public static boolean isAbandonUtterance(String text) {
        String cleaned = TextNorm.cleanName(text);
        return !cleaned.isEmpty() && ABANDON_PATTERN.matcher(cleaned).matches();
    }

    public static boolean isYesConfirmation(String text) {
        String cleaned = TextNorm.cleanName(text);
        return !cleaned.isEmpty() && CONFIRM_YES_PATTERN.matcher(cleaned).matches();
    }

    public static boolean isNoConfirmation(String text) {
        String cleaned = TextNorm.cleanName(text);
        return !cleaned.isEmpty() && (CONFIRM_NO_PATTERN.matcher(cleaned).matches() || isAbandonUtterance(cleaned));
    }

    public static boolean isActivePlaceValid(State state, MemoryModels.MemorySnapshot data, long nowEpochMs) {
        if (state == null || state.activePlaceId == null || state.activePlaceId.isEmpty()) return false;
        if (state.activePlaceConfirmedAtMs <= 0L) return false;
        if (nowEpochMs < state.activePlaceConfirmedAtMs) return false;
        if ((nowEpochMs - state.activePlaceConfirmedAtMs) > ACTIVE_PLACE_TTL_MS) return false;
        return data != null && data.findLocation(state.activePlaceId) != null;
    }

    public static State markTtsFinished(State state, long finishedAt, long settleMs) {
        long delay = settleMs <= 0 ? DEFAULT_TTS_SETTLE_MS : settleMs;
        return new State(
                state.phase, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                state.turnId, Math.max(state.readyForResponseAt, finishedAt + delay),
                state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, state.message, state.spokenMessage,
                state.followUp, state.proposal, state.recallResult, state.ignoredReason,
                state.rearmEligible);
    }

    public static State setWakeName(State state, String newWakeName) {
        String valid = WakeMatcher.sanitizeWakeName(newWakeName);
        if (valid.isEmpty()) return state;
        return new State(
                Phase.IDLE, valid, state.activePlaceId, state.activePlaceConfirmedAtMs,
                state.turnId + 1, state.readyForResponseAt,
                0, state.rearmAfterConversation,
                "", "Wake name set to " + valid + ".", "",
                null, null, null, null, false);
    }

    public static State setActivePlace(State state, String locationId) {
        return setActivePlace(state, locationId, locationId == null ? 0L : System.currentTimeMillis());
    }

    public static State setActivePlace(State state, String locationId, long confirmedAtMs) {
        return new State(
                state.phase, state.wakeName, locationId, locationId == null ? 0L : confirmedAtMs,
                state.turnId, state.readyForResponseAt,
                state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, state.message, state.spokenMessage,
                state.followUp, state.proposal, state.recallResult, state.ignoredReason,
                state.rearmEligible);
    }

    public static State setRearm(State state, boolean enabled) {
        return new State(
                state.phase, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                state.turnId, state.readyForResponseAt,
                state.turnsUsed, enabled,
                state.lastUtterance, state.message, state.spokenMessage,
                state.followUp, state.proposal, state.recallResult, state.ignoredReason,
                state.rearmEligible && enabled);
    }

    public static State attachPhoto(State state, MemoryModels.PhotoContext photo) {
        if (state.proposal == null) return state;
        return new State(
                state.phase, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                state.turnId, state.readyForResponseAt,
                state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, state.message, state.spokenMessage,
                state.followUp, state.proposal.withPhoto(photo), state.recallResult,
                state.ignoredReason, state.rearmEligible);
    }

    public static Transition abandon(State state, String reason) {
        int nextTurn = state.turnId + 1;
        String msg = (reason == null || reason.trim().isEmpty())
                ? "Cancelled. Nothing was saved."
                : reason.trim();
        boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;
        State next = new State(
                Phase.IDLE, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, msg, "",
                null, null, null, null, canRearm);
        return new Transition(next, Effect.none());
    }

    public static Transition commitSucceeded(
            State state,
            String message,
            String spokenMessage,
            String newActivePlaceId) {
        return commitSucceeded(state, message, spokenMessage, newActivePlaceId, System.currentTimeMillis());
    }

    public static Transition commitSucceeded(
            State state,
            String message,
            String spokenMessage,
            String newActivePlaceId,
            long nowEpochMs) {
        int nextTurn = state.turnId + 1;
        String activePlace = newActivePlaceId != null ? newActivePlaceId : state.activePlaceId;
        long activeAt = newActivePlaceId != null ? nowEpochMs : state.activePlaceConfirmedAtMs;
        boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;
        State next = new State(
                Phase.ANSWERED, state.wakeName, activePlace, activeAt,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, message, spokenMessage,
                null, null, null, null, canRearm);
        return new Transition(next, Effect.speak(spokenMessage, canRearm, nextTurn));
    }

    public static Transition selectOption(
            State state,
            MemoryModels.MemorySnapshot data,
            String optionId) {
        if (state.phase != Phase.FOLLOWUP || state.followUp == null) {
            return new Transition(state, Effect.none());
        }
        FollowUp fu = state.followUp;
        if (fu.kind == FollowUpKind.CLARIFY_LOCATION) {
            MemoryModels.LocationRecord loc = data.findLocation(optionId);
            if (loc == null) return abandon(state, "Place no longer exists. Nothing was saved.");
            return authorizeRemember(state, data, fu.pendingObjectName, fu.pendingExistingObjectId, loc);
        }
        if (fu.kind == FollowUpKind.CLARIFY_PARENT) {
            if ("__TOP_LEVEL__".equals(optionId)) {
                return authorizeTeach(state, data, fu.pendingPlaceName, fu.pendingLocationKind, null);
            }
            MemoryModels.LocationRecord parent = data.findLocation(optionId);
            if (parent == null) return abandon(state, "Parent place no longer exists. Nothing was saved.");
            return authorizeTeach(state, data, fu.pendingPlaceName, fu.pendingLocationKind, parent);
        }
        if (fu.kind == FollowUpKind.CLARIFY_RECALL_OBJECT) {
            MemoryModels.ObjectRecord obj = data.findObject(optionId);
            if (obj == null) return abandon(state, "Object no longer exists.");
            return answerRecallForObject(state, data, obj);
        }
        return new Transition(state, Effect.none());
    }

    public static Transition confirmProposalButton(State state, String confirmationId) {
        if (state.phase != Phase.CONFIRMING || state.proposal == null) {
            return new Transition(state, Effect.none());
        }
        if (!state.proposal.confirmationId.equals(confirmationId)) {
            return ignore(state, "Stale confirmation button ignored.");
        }
        int nextTurn = state.turnId + 1;
        Proposal p = state.proposal;
        Effect effect = p.kind == ProposalKind.TEACH
                ? Effect.commitTeach(p, nextTurn)
                : Effect.commitRemember(p, nextTurn);
        return new Transition(advanceTurnClearingProposal(state, nextTurn), effect);
    }

    public static Transition handleUtterance(
            State state,
            MemoryModels.MemorySnapshot data,
            String rawText,
            Source source,
            boolean requireWake,
            boolean teachOnlyMode,
            int eventTurnId,
            long emittedAt,
            boolean ttsWasActive,
            String wakeNameAtCapture) {
        return handleUtterance(state, data, rawText, source, requireWake, teachOnlyMode,
                eventTurnId, emittedAt, ttsWasActive, wakeNameAtCapture, null);
    }

    public static Transition handleUtterance(
            State state,
            MemoryModels.MemorySnapshot data,
            String rawText,
            Source source,
            boolean requireWake,
            boolean teachOnlyMode,
            int eventTurnId,
            long emittedAt,
            boolean ttsWasActive,
            String wakeNameAtCapture,
            VisualPlacement visualPlacement) {
        String text = TextNorm.cleanName(rawText);
        if (text.isEmpty()) return ignore(state, "Empty utterance ignored.");

        // 1. Voice anti-stale / anti-self-listening / rename guards.
        if (source == Source.VOICE) {
            if (ttsWasActive) {
                return ignore(state, "Ignored voice captured while Memento was speaking.");
            }
            if (eventTurnId != state.turnId) {
                return ignore(state, "Ignored stale voice event from an older turn.");
            }
            if (wakeNameAtCapture != null && !wakeNameAtCapture.trim().isEmpty()
                    && !wakeNameAtCapture.trim().equalsIgnoreCase(state.wakeName)) {
                return ignore(state, "Ignored voice captured under previous wake name.");
            }
            if (emittedAt < state.readyForResponseAt) {
                return ignore(state, "Ignored pre-settle voice event during TTS echo tail.");
            }
        }

        // 2. Explicit farewell ("OK, bye Nova" / "okay bye Nova" / "bye Nova") works in ANY active phase.
        // Never treated as a command or data; discards pending follow-up without mutating saved data.
        if (isFarewell(text, state.wakeName, source)) {
            int nextTurn = state.turnId + 1;
            State closed = new State(
                    Phase.IDLE, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    text, "Closing " + state.wakeName + ".", "",
                    null, null, null, null, false);
            return new Transition(closed, Effect.farewellClose(nextTurn));
        }

        // 3. Abandon check works in every phase.
        if (isAbandonUtterance(text)) {
            boolean explicitStop = text.toLowerCase(Locale.ROOT).startsWith("stop");
            if (explicitStop) {
                return abandon(state, "Stopped. Nothing was saved.");
            }
            int nextTurn = state.turnId + 1;
            String msg = "Okay, skipped. Nothing was saved.";
            boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;
            State next = new State(
                    Phase.IDLE, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    text, msg, msg, null, null, null, null, canRearm);
            return new Transition(next, Effect.speak(msg, canRearm, nextTurn));
        }

        // 4. Guard against destructive voice intents: NEVER delete by voice!
        if (CommandParser.looksDestructive(text)) {
            int nextTurn = state.turnId + 1;
            String msg = "Deleting memories is never done by voice. Open Library to remove an item explicitly.";
            boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;
            State next = new State(
                    Phase.ANSWERED, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    text, msg, msg, null, null, null, null, canRearm);
            return new Transition(next, Effect.speak(msg, canRearm, nextTurn));
        }

        // 5. Legacy/explicit confirmation phase (if still reached by manual UI).
        if (state.phase == Phase.CONFIRMING && state.proposal != null) {
            if (isYesConfirmation(text)) {
                int nextTurn = state.turnId + 1;
                Proposal p = state.proposal;
                Effect effect = p.kind == ProposalKind.TEACH
                        ? Effect.commitTeach(p, nextTurn)
                        : Effect.commitRemember(p, nextTurn);
                return new Transition(advanceTurnClearingProposal(state, nextTurn), effect);
            }
            if (isNoConfirmation(text)) {
                return abandon(state, "Not saved. Cancelled.");
            }
            return ignore(state, "Say \"Yes\" to save, \"Cancel\", or \"OK, bye " + state.wakeName + "\".");
        }

        // 6. Bounded single follow-up phase (MAX 1 follow-up; never loops!).
        if (state.phase == Phase.FOLLOWUP && state.followUp != null) {
            return resolveFollowUp(state, data, text, emittedAt, visualPlacement);
        }

        // 7. Enforce bounded turns per foreground session.
        if (state.turnsUsed >= MAX_TURNS_PER_SESSION) {
            int nextTurn = state.turnId + 1;
            String msg = "Session turn limit reached. Tap the microphone again or say \"OK, bye " + state.wakeName + "\".";
            State next = new State(
                    Phase.IDLE, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    text, msg, "", null, null, null, null, false);
            return new Transition(next, Effect.none());
        }

        // 8. Leading wake prefix handling.
        WakeMatcher.MatchResult wake = WakeMatcher.matchLeadingWake(text, state.wakeName);
        if (requireWake && !wake.matched) {
            return ignore(state, "Ignored utterance without leading wake name \"" + state.wakeName + "\".");
        }
        if (wake.matched && wake.wakeOnly) {
            int nextTurn = state.turnId + 1;
            String prompt = state.wakeName + " is listening.";
            State next = new State(
                    Phase.AWAITING_COMMAND, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed + 1, state.rearmAfterConversation,
                    text, prompt, "Listening.", null, null, null, null, true);
            return new Transition(next, Effect.speak("Listening.", true, nextTurn));
        }

        String commandText = wake.matched ? wake.remainder : text;
        if (isFarewell(commandText, state.wakeName, source)) {
            int nextTurn = state.turnId + 1;
            State closed = new State(
                    Phase.IDLE, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    text, "Closing " + state.wakeName + ".", "",
                    null, null, null, null, false);
            return new Transition(closed, Effect.farewellClose(nextTurn));
        }

        State bumped = new State(
                state.phase, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                state.turnId, state.readyForResponseAt,
                state.turnsUsed + 1, state.rearmAfterConversation,
                text, state.message, state.spokenMessage,
                null, null, null, null, false);

        if (teachOnlyMode) {
            CommandParser.ParsedCommand teachCmd = CommandParser.parsePlaceTeachUtterance(commandText);
            if (teachCmd.kind == CommandParser.IntentKind.TEACH) {
                return handleTeachCommand(bumped, data, teachCmd);
            }
            int nextTurn = bumped.turnId + 1;
            String msg = "Say a place name such as \"This is my study table\" or \"Study Table in Bedroom\".";
            State next = new State(
                    Phase.AWAITING_COMMAND, bumped.wakeName, bumped.activePlaceId, bumped.activePlaceConfirmedAtMs,
                    nextTurn, 0L, bumped.turnsUsed, bumped.rearmAfterConversation,
                    text, msg, msg, null, null, null, null, true);
            return new Transition(next, Effect.speak(msg, true, nextTurn));
        }

        CommandParser.ParsedCommand parsed = CommandParser.parse(commandText);
        if (source == Source.VOICE && TextNorm.normalize(parsed.objectPhrase).equals("kiss")) {
            if (parsed.kind == CommandParser.IntentKind.REMEMBER && parsed.deicticHere
                    && ("here".equals(parsed.locationPhrase) || "right here".equals(parsed.locationPhrase))) {
                return askPlacementItem(bumped, data, emittedAt, true, visualPlacement);
            }
            if (parsed.kind == CommandParser.IntentKind.RECALL) {
                List<MemoryModels.ObjectRecord> literal = objectsNamedOrAliased(data, "kiss");
                List<MemoryModels.ObjectRecord> keys = objectsNamed(data, "keys");
                List<MemoryModels.ObjectRecord> candidates = new ArrayList<>(literal);
                for (MemoryModels.ObjectRecord key : keys) {
                    if (data.latestPlacement(key.id) != null && !candidates.contains(key)) candidates.add(key);
                }
                if (!candidates.isEmpty()) {
                    return handleRecallMatches(bumped, data, parsed.objectPhrase, candidates);
                }
            }
        }
        if (parsed.kind == CommandParser.IntentKind.TEACH) {
            return handleTeachCommand(bumped, data, parsed);
        }
        if (parsed.kind == CommandParser.IntentKind.REMEMBER) {
            return handleRememberCommand(bumped, data, parsed, emittedAt, false, visualPlacement);
        }
        if (parsed.kind == CommandParser.IntentKind.RECALL) {
            return handleRecallCommand(bumped, data, parsed);
        }

        // Generic / ambiguous utterance: NEVER writes! Speaks concise hint and rearms bounded mic.
        int nextTurn = bumped.turnId + 1;
        boolean canRearm = bumped.rearmAfterConversation && bumped.turnsUsed < MAX_TURNS_PER_SESSION;
        String help = "Try \"This is my study table\", \"keys here\", \"where keys?\", or \"OK, bye " + bumped.wakeName + "\".";
        State next = new State(
                Phase.ANSWERED, bumped.wakeName, bumped.activePlaceId, bumped.activePlaceConfirmedAtMs,
                nextTurn, 0L, bumped.turnsUsed, bumped.rearmAfterConversation,
                text, help, help, null, null, null, null, canRearm);
        return new Transition(next, Effect.speak(help, canRearm, nextTurn));
    }

    private static boolean isFarewell(String text, String wakeName, Source source) {
        if (WakeMatcher.isFarewellUtterance(text, wakeName)) return true;
        if (source != Source.VOICE) return false;
        String normalized = TextNorm.normalize(text);
        String signOff = "by " + TextNorm.normalize(wakeName);
        return normalized.equals(signOff) || normalized.equals("ok " + signOff)
                || normalized.equals("okay " + signOff);
    }

    private static Transition handleTeachCommand(
            State state,
            MemoryModels.MemorySnapshot data,
            CommandParser.ParsedCommand cmd) {
        if (cmd.parentPhrase == null || cmd.parentPhrase.isEmpty()) {
            return authorizeTeach(state, data, cmd.placeName, cmd.locationKind, null);
        }

        // Parent MUST be real and unique before saving!
        List<MemoryModels.LocationRecord> matches = findMatchingLocations(data, cmd.parentPhrase);
        if (matches.size() == 1) {
            return authorizeTeach(state, data, cmd.placeName, cmd.locationKind, matches.get(0));
        }

        List<Option> options = new ArrayList<>();
        List<MemoryModels.LocationRecord> candidates = matches.isEmpty() ? data.locations : matches;
        for (MemoryModels.LocationRecord loc : candidates) {
            options.add(new Option(loc.id, loc.name, data.locationPath(loc.id)));
        }
        options.add(new Option("__TOP_LEVEL__", "Top-level place (no parent)", "Top-level place"));

        String question = matches.isEmpty()
                ? "I don't have a saved place called \"" + cmd.parentPhrase + "\" yet. Which saved place is \""
                        + cmd.placeName + "\" inside, or save it at top level?"
                : "More than one place matches \"" + cmd.parentPhrase + "\". Which one is \"" + cmd.placeName + "\" inside?";

        int nextTurn = state.turnId + 1;
        FollowUp fu = new FollowUp(
                FollowUpKind.CLARIFY_PARENT,
                question,
                options,
                null,
                null,
                cmd.placeName,
                cmd.locationKind,
                true);
        State next = new State(
                Phase.FOLLOWUP, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, question, question, fu, null, null, null, false);
        return new Transition(next, Effect.speak(question, true, nextTurn));
    }

    private static Transition handleRememberCommand(
            State state,
            MemoryModels.MemorySnapshot data,
            CommandParser.ParsedCommand cmd,
            long nowEpochMs,
            boolean exactNameOnly,
            VisualPlacement visualPlacement) {
        if (cmd.objectPhrase == null) {
            return askPlacementItem(state, data, nowEpochMs, false, visualPlacement);
        }
        List<MemoryModels.ObjectRecord> objMatches = exactNameOnly
                ? objectsNamed(data, TextNorm.normalize(cmd.objectPhrase))
                : findMatchingObjects(data, cmd.objectPhrase);
        String existingObjId = objMatches.size() == 1 ? objMatches.get(0).id : null;
        String displayObjName = objMatches.size() == 1 ? objMatches.get(0).name : cmd.objectPhrase;

        // Unscoped "here" / "there" -> ONLY explicitly confirmed, non-expired activePlaceId; NEVER guesses!
        if (cmd.deicticHere) {
            if (visualPlacement != null) {
                return askVisualLocation(state, data, displayObjName, existingObjId, visualPlacement);
            }
            if (isActivePlaceValid(state, data, nowEpochMs)) {
                MemoryModels.LocationRecord active = data.findLocation(state.activePlaceId);
                if (active != null) {
                    return authorizeRemember(state, data, displayObjName, existingObjId, active);
                }
            }
            // Active place missing, expired (>10 min), or deleted: clear activePlaceId and ask ONE focused question.
            State cleared = new State(
                    state.phase, state.wakeName, null, 0L,
                    state.turnId, state.readyForResponseAt,
                    state.turnsUsed, state.rearmAfterConversation,
                    state.lastUtterance, state.message, state.spokenMessage,
                    null, null, null, null, false);
            return askClarifyLocation(
                    cleared,
                    data,
                    displayObjName,
                    existingObjId,
                    data.locations,
                    "No confirmed place is active right now — Memento does not guess from the camera. Which place did you leave "
                            + displayObjName + " in?");
        }

        if (cmd.missingLocation || cmd.locationPhrase == null || cmd.locationPhrase.isEmpty()) {
            return askClarifyLocation(
                    state,
                    data,
                    displayObjName,
                    existingObjId,
                    data.locations,
                    "Where did you leave " + displayObjName + "?");
        }

        List<MemoryModels.LocationRecord> locMatches = findMatchingLocations(data, cmd.locationPhrase);
        if (locMatches.size() == 1) {
            return authorizeRemember(state, data, displayObjName, existingObjId, locMatches.get(0));
        }

        String question = locMatches.isEmpty()
                ? "I don't have a saved place called \"" + cmd.locationPhrase + "\". Which saved place did you mean?"
                : "More than one place matches \"" + cmd.locationPhrase + "\". Say the full path or tap one.";
        return askClarifyLocation(
                state,
                data,
                displayObjName,
                existingObjId,
                locMatches.isEmpty() ? data.locations : locMatches,
                question);
    }

    private static Transition askPlacementItem(
            State state, MemoryModels.MemorySnapshot data, long nowEpochMs, boolean confirmKeys,
            VisualPlacement visualPlacement) {
        boolean placeKnown = isActivePlaceValid(state, data, nowEpochMs);
        if (!placeKnown && !confirmKeys && visualPlacement == null) {
            return abandon(state, "Choose an active place, then say which item you put there.");
        }
        String question = confirmKeys ? "Did you mean keys here?" : "Which item did you put here?";
        int nextTurn = state.turnId + 1;
        FollowUpKind kind = confirmKeys ? FollowUpKind.CONFIRM_KEYS_PLACEMENT : FollowUpKind.CLARIFY_PLACEMENT_ITEM;
        FollowUp followUp = new FollowUp(kind, question,
                Collections.emptyList(), null, null, null, null, false, visualPlacement);
        State next = new State(Phase.FOLLOWUP, state.wakeName, state.activePlaceId,
                state.activePlaceConfirmedAtMs, nextTurn, 0L, state.turnsUsed,
                state.rearmAfterConversation, state.lastUtterance, question, question,
                followUp, null, null, null, false);
        return new Transition(next, Effect.speak(question, true, nextTurn));
    }

    private static Transition askVisualLocation(
            State state,
            MemoryModels.MemorySnapshot data,
            String objectName,
            String existingObjectId,
            VisualPlacement visualPlacement) {
        MemoryModels.LocationRecord match = data.findLocation(visualPlacement.suggestedLocationId);
        String question = match == null
                ? "Where should I remember your " + recallLabel(objectName) + "?"
                : "Save your " + recallLabel(objectName) + " " + recallPlace(match, data.locationPath(match.id)) + "?";
        return askClarifyLocation(state, data, objectName, existingObjectId, data.locations,
                question, visualPlacement);
    }

    private static Transition askClarifyLocation(
            State state,
            MemoryModels.MemorySnapshot data,
            String objectName,
            String existingObjId,
            List<MemoryModels.LocationRecord> candidates,
            String question) {
        return askClarifyLocation(state, data, objectName, existingObjId, candidates, question, null);
    }

    private static Transition askClarifyLocation(
            State state,
            MemoryModels.MemorySnapshot data,
            String objectName,
            String existingObjId,
            List<MemoryModels.LocationRecord> candidates,
            String question,
            VisualPlacement visualPlacement) {
        if (candidates.isEmpty()) {
            int nextTurn = state.turnId + 1;
            boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;
            String msg = "You haven't taught any places yet. Say \"This is my study table\" first.";
            State next = new State(
                    Phase.ANSWERED, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    state.lastUtterance, msg, msg, null, null, null, null, canRearm);
            return new Transition(next, Effect.speak(msg, canRearm, nextTurn));
        }
        List<Option> options = new ArrayList<>();
        for (MemoryModels.LocationRecord loc : candidates) {
            options.add(new Option(loc.id, loc.name, data.locationPath(loc.id)));
        }
        int nextTurn = state.turnId + 1;
        FollowUp fu = new FollowUp(
                FollowUpKind.CLARIFY_LOCATION,
                question,
                options,
                objectName,
                existingObjId,
                null,
                null,
                false,
                visualPlacement);
        State next = new State(
                Phase.FOLLOWUP, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, question, question, fu, null, null, null, false);
        return new Transition(next, Effect.speak(question, true, nextTurn));
    }

    private static Transition handleRecallCommand(
            State state,
            MemoryModels.MemorySnapshot data,
            CommandParser.ParsedCommand cmd) {
        return handleRecallMatches(state, data, cmd.objectPhrase, findMatchingObjects(data, cmd.objectPhrase));
    }

    private static Transition handleRecallMatches(
            State state, MemoryModels.MemorySnapshot data, String item, List<MemoryModels.ObjectRecord> matches) {
        if (matches.isEmpty()) {
            int nextTurn = state.turnId + 1;
            MemoryModels.RecallResult res = new MemoryModels.RecallResult(
                    MemoryModels.RecallStatus.UNKNOWN,
                    null, null, null, null, null, item, 0);
            String msg = "I don’t have a saved spot for your " + recallLabel(item) + " yet.";
            boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;
            State next = new State(
                    Phase.ANSWERED, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    state.lastUtterance, msg, msg, null, null, res, null, canRearm);
            return new Transition(next, Effect.speak(msg, canRearm, nextTurn));
        }

        if (matches.size() == 1) {
            return answerRecallForObject(state, data, matches.get(0));
        }

        List<Option> options = new ArrayList<>();
        for (MemoryModels.ObjectRecord obj : matches) {
            MemoryModels.PlacementRecord latest = data.latestPlacement(obj.id);
            String hint = latest == null ? obj.name : obj.name + " (" + data.locationPath(latest.locationId) + ")";
            options.add(new Option(obj.id, obj.name, hint));
        }
        String question = matches.size() == 2
                ? "Did you mean " + recallLabel(matches.get(0).name) + " or " + recallLabel(matches.get(1).name) + "?"
                : "Which saved item did you mean?";
        int nextTurn = state.turnId + 1;
        FollowUp fu = new FollowUp(
                FollowUpKind.CLARIFY_RECALL_OBJECT,
                question,
                options,
                null,
                null,
                null,
                null,
                false);
        State next = new State(
                Phase.FOLLOWUP, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, question, question, fu, null, null, null, false);
        return new Transition(next, Effect.speak(question, true, nextTurn));
    }

    private static Transition answerRecallForObject(
            State state,
            MemoryModels.MemorySnapshot data,
            MemoryModels.ObjectRecord obj) {
        List<MemoryModels.PlacementRecord> history = data.objectPlacements(obj.id);
        int nextTurn = state.turnId + 1;
        boolean canRearm = state.rearmAfterConversation && state.turnsUsed < MAX_TURNS_PER_SESSION;

        if (history.isEmpty()) {
            MemoryModels.RecallResult res = new MemoryModels.RecallResult(
                    MemoryModels.RecallStatus.UNKNOWN,
                    obj, null, null, null, null, obj.name, 0);
            String msg = "I don’t have a saved spot for your " + recallLabel(obj.name) + " yet.";
            State next = new State(
                    Phase.ANSWERED, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                    nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                    state.lastUtterance, msg, msg, null, null, res, null, canRearm);
            return new Transition(next, Effect.speak(msg, canRearm, nextTurn));
        }

        MemoryModels.PlacementRecord latest = history.get(0);
        MemoryModels.LocationRecord loc = data.findLocation(latest.locationId);
        String path = data.locationPath(latest.locationId);
        MemoryModels.RecallResult res = new MemoryModels.RecallResult(
                MemoryModels.RecallStatus.FOUND,
                obj, latest, loc, path, null, obj.name, history.size());

        String msg = "You last left your " + recallLabel(obj.name) + " " + recallPlace(loc, path) + ".";

        State next = new State(
                Phase.ANSWERED, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, msg, msg, null, null, res, null, canRearm);
        return new Transition(next, Effect.speak(msg, canRearm, nextTurn));
    }

    private static String recallPlace(MemoryModels.LocationRecord location, String path) {
        if (location == null) return "at " + recallLabel(path);
        String preposition = location.kind == MemoryModels.LocationKind.FURNITURE ? "on"
                : location.kind == MemoryModels.LocationKind.LANDMARK ? "at" : "in";
        String[] parts = path.split(" → ");
        String place = preposition + " " + recallPlaceLabel(parts[parts.length - 1]);
        for (int index = parts.length - 2; index >= 0; index--) {
            place += " in " + recallPlaceLabel(parts[index]);
        }
        return place;
    }

    private static String recallPlaceLabel(String name) {
        String label = recallLabel(name);
        return label.equals(label.toLowerCase(Locale.ROOT))
                && !label.matches("^(?:the|my|our|a|an) .+")
                ? "the " + label : label;
    }

    private static String recallLabel(String name) {
        String value = TextNorm.cleanName(name);
        // Teach and remember title-case ordinary input. Keep explicitly mixed-case,
        // uppercase and possessive names intact when putting them into a sentence.
        if (value.matches(".*['’]s(?: |$).*")) return value;
        if (value.isEmpty() || !value.equals(TextNorm.capitalize(value.toLowerCase(Locale.ROOT)))) return value;
        return value.toLowerCase(Locale.ROOT);
    }

    private static Transition resolveFollowUp(
            State state,
            MemoryModels.MemorySnapshot data,
            String answer,
            long nowEpochMs,
            VisualPlacement visualPlacement) {
        FollowUp fu = state.followUp;
        VisualPlacement placement = fu.visualPlacement != null ? fu.visualPlacement : visualPlacement;
        String cleanAnswer = TextNorm.cleanName(answer);

        if (fu.kind == FollowUpKind.CONFIRM_KEYS_PLACEMENT) {
            if (isYesConfirmation(cleanAnswer)
                    || "keys".equals(TextNorm.normalize(CommandParser.placementItemAnswer(cleanAnswer)))) {
                return handleRememberCommand(state, data,
                        CommandParser.ParsedCommand.remember("Keys", "here", true, false),
                        nowEpochMs, true, placement);
            }
            return abandon(state, "No item was saved.");
        }

        if (fu.kind == FollowUpKind.CLARIFY_PLACEMENT_ITEM) {
            String item = CommandParser.placementItemAnswer(cleanAnswer);
            if (item.isEmpty() || (placement == null && !isActivePlaceValid(state, data, nowEpochMs))) {
                return abandon(state, "No item was saved. Say the item and its place to try again.");
            }
            return handleRememberCommand(state, data, CommandParser.ParsedCommand.remember(item, "here", true, false),
                    nowEpochMs, false, placement);
        }

        if (fu.kind == FollowUpKind.CLARIFY_PARENT) {
            String lower = cleanAnswer.toLowerCase(Locale.ROOT);
            if (lower.contains("top level") || lower.contains("no parent") || lower.equals("none")) {
                return authorizeTeach(state, data, fu.pendingPlaceName, fu.pendingLocationKind, null);
            }
            MemoryModels.LocationRecord matched = matchUniqueLocationFromOptions(data, fu.options, cleanAnswer);
            if (matched != null) {
                return authorizeTeach(state, data, fu.pendingPlaceName, fu.pendingLocationKind, matched);
            }
            return abandon(state, "Could not uniquely match that parent place. Nothing was saved.");
        }

        if (fu.kind == FollowUpKind.CLARIFY_LOCATION) {
            MemoryModels.LocationRecord matched;
            if (fu.visualPlacement == null) {
                matched = matchUniqueLocationFromOptions(data, fu.options, cleanAnswer);
            } else if (isNoConfirmation(cleanAnswer)) {
                return abandon(state, "No item was saved.");
            } else if (isYesConfirmation(cleanAnswer)) {
                matched = data.findLocation(fu.visualPlacement.suggestedLocationId);
            } else {
                matched = matchExplicitVisualLocation(data, cleanAnswer);
            }
            if (matched != null) {
                return authorizeRemember(state, data, fu.pendingObjectName, fu.pendingExistingObjectId, matched);
            }
            return abandon(state, "Could not uniquely match that place. Nothing was saved.");
        }

        if (fu.kind == FollowUpKind.CLARIFY_RECALL_OBJECT) {
            MemoryModels.ObjectRecord matched = matchUniqueObjectFromOptions(data, fu.options, cleanAnswer);
            if (matched != null) {
                return answerRecallForObject(state, data, matched);
            }
            return abandon(state, "Could not uniquely match that item.");
        }

        return abandon(state, "Cancelled.");
    }

    /**
     * An explicit deliberate Teach statement directly authorizes saving ONCE
     * (or selecting an existing exact place with the same name & parent).
     * Advances turnId immediately so duplicate/stale callbacks cannot repeat the write.
     */
    private static Transition authorizeTeach(
            State state,
            MemoryModels.MemorySnapshot data,
            String placeName,
            MemoryModels.LocationKind kind,
            MemoryModels.LocationRecord parent) {
        String parentId = parent == null ? null : parent.id;
        String parentPath = parent == null ? null : data.locationPath(parent.id);
        MemoryModels.LocationRecord exactExisting = findExactLocation(data, placeName, parentId);
        Proposal proposal = Proposal.teach(
                exactExisting != null ? exactExisting.name : placeName,
                exactExisting != null ? exactExisting.kind : (kind == null ? MemoryModels.LocationKind.OTHER : kind),
                parentId,
                parentPath,
                exactExisting == null ? null : exactExisting.id,
                null);
        int nextTurn = state.turnId + 1;
        return new Transition(advanceTurnClearingProposal(state, nextTurn), Effect.commitTeach(proposal, nextTurn));
    }

    /**
     * An explicit deliberate Remember statement at a uniquely resolved or confirmed
     * active place directly authorizes saving ONCE. Advances turnId immediately so
     * stale/duplicate callbacks can NEVER create a duplicate placement.
     */
    private static Transition authorizeRemember(
            State state,
            MemoryModels.MemorySnapshot data,
            String objectName,
            String existingObjId,
            MemoryModels.LocationRecord location) {
        String path = data.locationPath(location.id);
        Proposal proposal = Proposal.remember(objectName, existingObjId, location.id, path, "", null);
        int nextTurn = state.turnId + 1;
        return new Transition(advanceTurnClearingProposal(state, nextTurn), Effect.commitRemember(proposal, nextTurn));
    }

    private static State advanceTurnClearingProposal(State state, int nextTurn) {
        return new State(
                Phase.ANSWERED, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                nextTurn, 0L, state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, state.message, state.spokenMessage,
                null, null, null, null, false);
    }

    private static Transition ignore(State state, String reason) {
        State next = new State(
                state.phase, state.wakeName, state.activePlaceId, state.activePlaceConfirmedAtMs,
                state.turnId, state.readyForResponseAt,
                state.turnsUsed, state.rearmAfterConversation,
                state.lastUtterance, state.message, state.spokenMessage,
                state.followUp, state.proposal, state.recallResult, reason,
                state.rearmEligible);
        return new Transition(next, Effect.none());
    }

    public static MemoryModels.LocationRecord findExactLocation(
            MemoryModels.MemorySnapshot data,
            String name,
            String parentId) {
        String normName = TextNorm.normalize(name);
        if (normName.isEmpty() || data == null) return null;
        for (MemoryModels.LocationRecord loc : data.locations) {
            boolean sameParent = (parentId == null && loc.parentId == null)
                    || (parentId != null && parentId.equals(loc.parentId));
            if (sameParent && TextNorm.normalize(loc.name).equals(normName)) {
                return loc;
            }
        }
        return null;
    }

    public static List<MemoryModels.LocationRecord> findMatchingLocations(
            MemoryModels.MemorySnapshot data,
            String phrase) {
        String norm = TextNorm.normalize(TextNorm.stripPossessive(phrase));
        if (norm.isEmpty()) return Collections.emptyList();

        List<MemoryModels.LocationRecord> exactPath = new ArrayList<>();
        List<MemoryModels.LocationRecord> exactLeaf = new ArrayList<>();
        List<MemoryModels.LocationRecord> fuzzy = new ArrayList<>();

        for (MemoryModels.LocationRecord loc : data.locations) {
            String fullPathNorm = TextNorm.normalize(data.locationPath(loc.id));
            String leafNorm = TextNorm.normalize(loc.name);
            if (fullPathNorm.equals(norm)) {
                exactPath.add(loc);
            } else if (leafNorm.equals(norm)) {
                exactLeaf.add(loc);
            } else if (TextNorm.phraseSimilarity(norm, leafNorm) >= 0.78
                    || TextNorm.phraseSimilarity(norm, fullPathNorm) >= 0.78) {
                fuzzy.add(loc);
            }
        }
        if (!exactPath.isEmpty()) return exactPath;
        if (!exactLeaf.isEmpty()) return exactLeaf;
        return fuzzy;
    }

    private static List<MemoryModels.ObjectRecord> objectsNamed(MemoryModels.MemorySnapshot data, String normalizedName) {
        List<MemoryModels.ObjectRecord> result = new ArrayList<>();
        for (MemoryModels.ObjectRecord object : data.objects) {
            if (TextNorm.normalize(object.name).equals(normalizedName)) result.add(object);
        }
        return result;
    }

    private static List<MemoryModels.ObjectRecord> objectsNamedOrAliased(
            MemoryModels.MemorySnapshot data, String normalizedName) {
        List<MemoryModels.ObjectRecord> result = new ArrayList<>();
        for (MemoryModels.ObjectRecord object : data.objects) {
            if (TextNorm.normalize(object.name).equals(normalizedName)
                    || object.aliases.stream().anyMatch(alias -> TextNorm.normalize(alias).equals(normalizedName))) {
                result.add(object);
            }
        }
        return result;
    }

    public static List<MemoryModels.ObjectRecord> findMatchingObjects(
            MemoryModels.MemorySnapshot data,
            String phrase) {
        String norm = TextNorm.normalize(TextNorm.stripPossessive(phrase));
        if (norm.isEmpty()) return Collections.emptyList();

        List<MemoryModels.ObjectRecord> exact = new ArrayList<>();
        List<MemoryModels.ObjectRecord> fuzzy = new ArrayList<>();
        for (MemoryModels.ObjectRecord obj : data.objects) {
            if (TextNorm.normalize(obj.name).equals(norm)) {
                exact.add(obj);
                continue;
            }
            boolean aliasExact = false;
            double best = TextNorm.phraseSimilarity(norm, obj.name);
            for (String alias : obj.aliases) {
                if (TextNorm.normalize(alias).equals(norm)) {
                    aliasExact = true;
                    break;
                }
                best = Math.max(best, TextNorm.phraseSimilarity(norm, alias));
            }
            if (aliasExact) {
                exact.add(obj);
            } else if (best >= 0.76) {
                fuzzy.add(obj);
            }
        }
        return !exact.isEmpty() ? exact : fuzzy;
    }

    private static MemoryModels.LocationRecord matchExplicitVisualLocation(
            MemoryModels.MemorySnapshot data, String answer) {
        String phrase = answer.replaceFirst("(?i)^(?:on|in|at|by)\\s+", "")
                .replaceFirst("(?i)^your\\s+", "");
        String name = foldVisualLocation(TextNorm.stripPossessive(phrase));
        if (name.isEmpty() || "other".equals(name)) return null;
        MemoryModels.LocationRecord match = null;
        for (MemoryModels.LocationRecord location : data.locations) {
            if (name.equals(foldVisualLocation(location.name))
                    || name.equals(foldVisualLocation(data.locationPath(location.id)))) {
                if (match != null) return null;
                match = location;
            }
        }
        return match;
    }

    private static String foldVisualLocation(String phrase) {
        return TextNorm.normalize(phrase).replace(" ", "");
    }

    private static MemoryModels.LocationRecord matchUniqueLocationFromOptions(
            MemoryModels.MemorySnapshot data,
            List<Option> options,
            String answer) {
        String cleaned = answer.replaceAll("[→>/\\\\]+", " ")
                .replaceFirst("(?i)^the\\s+", "")
                .replaceFirst("(?i)\\s+one$", "")
                .trim();
        String norm = TextNorm.normalize(cleaned);
        if (norm.isEmpty()) return null;

        List<MemoryModels.LocationRecord> exactPath = new ArrayList<>();
        List<MemoryModels.LocationRecord> tokenContains = new ArrayList<>();

        for (Option opt : options) {
            if ("__TOP_LEVEL__".equals(opt.id)) continue;
            MemoryModels.LocationRecord loc = data.findLocation(opt.id);
            if (loc == null) continue;
            String pathNorm = TextNorm.normalize(opt.fullPath);
            String labelNorm = TextNorm.normalize(opt.label);
            if (pathNorm.equals(norm) || labelNorm.equals(norm)) {
                exactPath.add(loc);
            } else if (pathNorm.contains(norm) || norm.contains(pathNorm)) {
                tokenContains.add(loc);
            }
        }
        if (exactPath.size() == 1) return exactPath.get(0);
        if (tokenContains.size() == 1) return tokenContains.get(0);

        List<MemoryModels.LocationRecord> global = findMatchingLocations(data, cleaned);
        return global.size() == 1 ? global.get(0) : null;
    }

    private static MemoryModels.ObjectRecord matchUniqueObjectFromOptions(
            MemoryModels.MemorySnapshot data,
            List<Option> options,
            String answer) {
        String norm = TextNorm.normalize(answer);
        if (norm.isEmpty()) return null;
        List<MemoryModels.ObjectRecord> hits = new ArrayList<>();
        for (Option opt : options) {
            MemoryModels.ObjectRecord obj = data.findObject(opt.id);
            if (obj == null) continue;
            if (TextNorm.normalize(opt.label).equals(norm)
                    || obj.aliases.stream().anyMatch(alias -> TextNorm.normalize(alias).equals(norm))
                    || TextNorm.normalize(opt.fullPath).contains(norm)) {
                hits.add(obj);
            }
        }
        return hits.size() == 1 ? hits.get(0) : null;
    }
}
