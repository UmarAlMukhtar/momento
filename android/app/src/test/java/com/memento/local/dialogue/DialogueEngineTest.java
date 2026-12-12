package com.memento.local.dialogue;

import com.memento.local.AssistantPrefs;
import com.memento.local.data.MemoryModels;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DialogueEngineTest {
    private static MemoryModels.MemorySnapshot sampleSnapshot() {
        MemoryModels.LocationRecord bedroom = new MemoryModels.LocationRecord(
                "loc-bedroom", "Bedroom", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.LocationRecord office = new MemoryModels.LocationRecord(
                "loc-office", "Office", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.LocationRecord bedroomDesk = new MemoryModels.LocationRecord(
                "loc-bed-table", "Study Table", MemoryModels.LocationKind.FURNITURE, "loc-bedroom",
                "2026-10-01T10:05:00Z", "2026-10-01T10:05:00Z", null);
        MemoryModels.LocationRecord officeDesk = new MemoryModels.LocationRecord(
                "loc-off-table", "Study Table", MemoryModels.LocationKind.FURNITURE, "loc-office",
                "2026-10-01T10:06:00Z", "2026-10-01T10:06:00Z", null);

        MemoryModels.ObjectRecord keys = new MemoryModels.ObjectRecord(
                "obj-keys", "Keys", Arrays.asList("House Keys", "Silver Keys"),
                "2026-10-01T10:10:00Z", "2026-10-02T08:00:00Z");

        MemoryModels.PlacementRecord older = new MemoryModels.PlacementRecord(
                "pl-1", "obj-keys", "loc-office", "", "2026-10-01T10:10:00Z", "form", null);
        MemoryModels.PlacementRecord latest = new MemoryModels.PlacementRecord(
                "pl-2", "obj-keys", "loc-bed-table", "", "2026-10-02T08:00:00Z", "command", null);

        return new MemoryModels.MemorySnapshot(
                Arrays.asList(bedroom, office, bedroomDesk, officeDesk),
                Collections.singletonList(keys),
                Arrays.asList(older, latest));
    }

    private static MemoryModels.MemorySnapshot uniquePlaceSnapshot() {
        MemoryModels.LocationRecord bedroom = new MemoryModels.LocationRecord(
                "loc-bedroom", "Bedroom", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.LocationRecord studyTable = new MemoryModels.LocationRecord(
                "loc-study", "Study Table", MemoryModels.LocationKind.FURNITURE, "loc-bedroom",
                "2026-10-01T10:05:00Z", "2026-10-01T10:05:00Z", null);
        return new MemoryModels.MemorySnapshot(
                Arrays.asList(bedroom, studyTable),
                Collections.emptyList(),
                Collections.emptyList());
    }

    /**
     * Exact 5-step hands-free APK demo cycle across 3 separate wake/close/reopen sessions:
     * 1) Wake 1 -> "This place is my study table" -> saves once, sets active place, rearms mic for goodbye.
     * 2) "OK, bye Nova" -> FAREWELL_CLOSE, keeps saved place + 10-min active context.
     * 3) Wake 2 (reopened 3 min later) -> exact telegraphic "keys here" -> saves once at Study Table,
     *    stale duplicate callback produces zero extra entry, rearms mic for goodbye.
     * 4) "okay bye Nova" -> FAREWELL_CLOSE.
     * 5) Wake 3 (reopened 6 min later) -> "where keys?" -> speaks actual latest confirmed Study Table
     *    with timestamp, provenance, and possible-moved caveat, zero duplicate placements.
     */
    @Test
    public void fullFiveStepHandsFreeDemoCycleAcrossThreeWakeSessions() {
        List<MemoryModels.LocationRecord> locs = new ArrayList<>();
        List<MemoryModels.ObjectRecord> objs = new ArrayList<>();
        List<MemoryModels.PlacementRecord> pls = new ArrayList<>();

        long t0 = 1_000_000L;

        // === STEP 1: Wake 1 -> "This place is my study table" ===
        DialogueEngine.State wake1 = DialogueEngine.createInitialState("Nova", null, 0L, true);
        DialogueEngine.Transition teachTr = DialogueEngine.handleUtterance(
                wake1,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "This place is my study table",
                DialogueEngine.Source.VOICE, false, false,
                wake1.turnId, t0, false, "Nova");

        assertEquals(DialogueEngine.EffectKind.COMMIT_TEACH, teachTr.effect.kind);
        assertNotNull(teachTr.effect.proposal);
        assertEquals("Study Table", teachTr.effect.proposal.placeName);
        assertNull(teachTr.effect.proposal.existingLocationId);

        // Simulated DB save for Step 1
        locs.add(new MemoryModels.LocationRecord(
                "loc-study-1", "Study Table", MemoryModels.LocationKind.FURNITURE, null,
                "2026-12-12T10:00:00Z", "2026-12-12T10:00:00Z", null));
        String persistedActivePlaceId = "loc-study-1";
        long persistedActiveAtMs = t0 + 100L;

        DialogueEngine.Transition teachDone = DialogueEngine.commitSucceeded(
                teachTr.state,
                "Saved place \"Study Table\" (Here · Study Table).",
                "Saved Study Table.",
                persistedActivePlaceId,
                persistedActiveAtMs);
        assertEquals(DialogueEngine.Phase.ANSWERED, teachDone.state.phase);
        assertEquals(DialogueEngine.EffectKind.SPEAK, teachDone.effect.kind);
        // MUST rearm bounded foreground conversation mic after readback so "OK, bye Nova" is heard!
        assertTrue(teachDone.effect.listenAfter);
        assertEquals("loc-study-1", teachDone.state.activePlaceId);

        // Repeating the exact same teach statement selects existing place without creating a duplicate!
        DialogueEngine.State afterTeachTts = DialogueEngine.markTtsFinished(teachDone.state, t0 + 1_500L, 450L);
        DialogueEngine.Transition repeatTeach = DialogueEngine.handleUtterance(
                afterTeachTts,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "This is my study table",
                DialogueEngine.Source.VOICE, false, false,
                afterTeachTts.turnId, t0 + 2_200L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_TEACH, repeatTeach.effect.kind);
        assertEquals("loc-study-1", repeatTeach.effect.proposal.existingLocationId);

        // === STEP 2: "OK, bye Nova" -> FAREWELL_CLOSE ===
        DialogueEngine.Transition bye1 = DialogueEngine.handleUtterance(
                afterTeachTts,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "OK, bye Nova",
                DialogueEngine.Source.VOICE, false, false,
                afterTeachTts.turnId, t0 + 3_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.FAREWELL_CLOSE, bye1.effect.kind);
        assertFalse(bye1.effect.listenAfter);
        assertEquals(1, locs.size());
        assertEquals(0, pls.size());

        // === STEP 3: Wake 2 (reopened 3 minutes later, within 10-min TTL) -> exact "keys here" ===
        long tWake2 = t0 + 180_000L;
        DialogueEngine.State wake2 = DialogueEngine.createInitialState(
                "Nova", persistedActivePlaceId, persistedActiveAtMs, true);
        DialogueEngine.Transition rememberTr = DialogueEngine.handleUtterance(
                wake2,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "keys here",
                DialogueEngine.Source.VOICE, false, false,
                wake2.turnId, tWake2, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, rememberTr.effect.kind);
        assertNotNull(rememberTr.effect.proposal);
        assertEquals("Keys", rememberTr.effect.proposal.objectName);
        assertEquals("loc-study-1", rememberTr.effect.proposal.locationId);
        assertEquals("Study Table", rememberTr.effect.proposal.locationPath);

        // Simulated DB save ONCE
        objs.add(new MemoryModels.ObjectRecord(
                "obj-keys-1", "Keys", Collections.emptyList(),
                "2026-12-12T10:03:00Z", "2026-12-12T10:03:00Z"));
        pls.add(new MemoryModels.PlacementRecord(
                "pl-keys-1", "obj-keys-1", "loc-study-1", "",
                "2026-12-12T10:03:00Z", "command", null));

        DialogueEngine.Transition rememberDone = DialogueEngine.commitSucceeded(
                rememberTr.state,
                "Saved Keys at Study Table.",
                "Saved Keys at Study Table.",
                null,
                tWake2 + 100L);
        assertTrue(rememberDone.effect.listenAfter);
        assertEquals(1, pls.size());

        // Stale/duplicate callback with old turnId MUST NOT duplicate placement!
        DialogueEngine.Transition duplicateCallback = DialogueEngine.handleUtterance(
                rememberDone.state,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "keys here",
                DialogueEngine.Source.VOICE, false, false,
                wake2.turnId, tWake2 + 300L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.NONE, duplicateCallback.effect.kind);
        assertEquals(1, pls.size());

        // === STEP 4: "okay bye Nova" -> FAREWELL_CLOSE ===
        DialogueEngine.State afterRemTts = DialogueEngine.markTtsFinished(rememberDone.state, tWake2 + 1_500L, 450L);
        DialogueEngine.Transition bye2 = DialogueEngine.handleUtterance(
                afterRemTts,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "okay bye Nova",
                DialogueEngine.Source.VOICE, false, false,
                afterRemTts.turnId, tWake2 + 2_200L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.FAREWELL_CLOSE, bye2.effect.kind);

        // === STEP 5: Wake 3 (reopened 6 minutes later) -> "where keys?" ===
        long tWake3 = t0 + 360_000L;
        DialogueEngine.State wake3 = DialogueEngine.createInitialState(
                "Nova", persistedActivePlaceId, persistedActiveAtMs, true);
        DialogueEngine.Transition recallTr = DialogueEngine.handleUtterance(
                wake3,
                new MemoryModels.MemorySnapshot(locs, objs, pls),
                "where keys?",
                DialogueEngine.Source.VOICE, false, false,
                wake3.turnId, tWake3, false, "Nova");

        assertEquals(DialogueEngine.Phase.ANSWERED, recallTr.state.phase);
        assertEquals(DialogueEngine.EffectKind.SPEAK, recallTr.effect.kind);
        assertTrue(recallTr.effect.listenAfter);
        assertNotNull(recallTr.state.recallResult);
        assertEquals(MemoryModels.RecallStatus.FOUND, recallTr.state.recallResult.status);
        assertEquals("Study Table", recallTr.state.recallResult.locationPath);
        assertEquals("pl-keys-1", recallTr.state.recallResult.placement.id);
        assertEquals("2026-12-12T10:03:00Z", recallTr.state.recallResult.placement.recordedAt);
        assertEquals("command", recallTr.state.recallResult.placement.provenance);
        assertEquals("You last left your keys on the study table.", recallTr.state.message);
        assertEquals(recallTr.state.message, recallTr.effect.speakText);
        // Zero repeat entries created across cycles!
        assertEquals(1, locs.size());
        assertEquals(1, objs.size());
        assertEquals(1, pls.size());
    }

    @Test
    public void cameraHereNeedsConfirmationEvenWithOnlyOneActivePlace() {
        MemoryModels.MemorySnapshot data = new MemoryModels.MemorySnapshot(
                Collections.singletonList(uniquePlaceSnapshot().findLocation("loc-bedroom")),
                Collections.emptyList(), Collections.emptyList());
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-bedroom", 500L, true);
        DialogueEngine.Transition match = DialogueEngine.handleUtterance(
                state, data, "keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                1_000L, false, "Nova", new DialogueEngine.VisualPlacement("loc-bedroom"));
        assertEquals("Save your keys in the bedroom?", match.effect.speakText);
        assertNull(match.effect.proposal);
        assertEquals("loc-bedroom", DialogueEngine.handleUtterance(
                match.state, data, "yes", DialogueEngine.Source.VOICE, false, false,
                match.state.turnId, 2_000L, false, "Nova").effect.proposal.locationId);

        DialogueEngine.Transition noMatch = DialogueEngine.handleUtterance(
                state, data, "keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                1_000L, false, "Nova", new DialogueEngine.VisualPlacement(null));
        assertEquals("Where should I remember your keys?", noMatch.effect.speakText);
        assertNull(noMatch.effect.proposal);
        assertNull(DialogueEngine.handleUtterance(
                noMatch.state, data, "yes", DialogueEngine.Source.VOICE, false, false,
                noMatch.state.turnId, 2_000L, false, "Nova").effect.proposal);

        DialogueEngine.Transition noPlaces = DialogueEngine.handleUtterance(
                state, MemoryModels.MemorySnapshot.empty(), "keys here", DialogueEngine.Source.VOICE,
                false, false, state.turnId, 1_000L, false, "Nova", new DialogueEngine.VisualPlacement(null));
        assertTrue(noPlaces.effect.speakText.contains("haven't taught any places yet"));
        assertNull(noPlaces.effect.proposal);
    }

    @Test
    public void cameraHereConfirmsVisualPlaceInsteadOfReusingLastActivePlace() {
        MemoryModels.MemorySnapshot sample = sampleSnapshot();
        MemoryModels.MemorySnapshot data = new MemoryModels.MemorySnapshot(
                sample.locations, sample.objects,
                Collections.singletonList(new MemoryModels.PlacementRecord(
                        "pl-before-camera", "obj-keys", "loc-office", "",
                        "2026-10-03T08:00:00Z", "command", null)));
        assertEquals("loc-office", data.latestPlacement("obj-keys").locationId);
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-office", 500L, true);
        DialogueEngine.Transition suggested = DialogueEngine.handleUtterance(
                state, data, "keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                1_000L, false, "Nova", new DialogueEngine.VisualPlacement("loc-bed-table"));
        assertEquals(DialogueEngine.EffectKind.SPEAK, suggested.effect.kind);
        assertEquals("Save your keys on the study table in the bedroom?", suggested.effect.speakText);
        assertNull(suggested.effect.proposal);

        DialogueEngine.Transition accepted = DialogueEngine.handleUtterance(
                suggested.state, data, "yes", DialogueEngine.Source.VOICE, false, false,
                suggested.state.turnId, 2_000L, false, "Nova");
        assertEquals("loc-bed-table", accepted.effect.proposal.locationId);
        assertEquals("obj-keys", accepted.effect.proposal.existingObjectId);

        DialogueEngine.Transition redirected = DialogueEngine.handleUtterance(
                suggested.state, data, "in the OFFice", DialogueEngine.Source.VOICE, false, false,
                suggested.state.turnId, 2_000L, false, "Nova");
        assertEquals("loc-office", redirected.effect.proposal.locationId);
        assertEquals("loc-office",
                DialogueEngine.selectOption(suggested.state, data, "loc-office").effect.proposal.locationId);

        for (String answer : Arrays.asList("no", "I don't know", "study table")) {
            DialogueEngine.Transition abandoned = DialogueEngine.handleUtterance(
                    suggested.state, data, answer, DialogueEngine.Source.VOICE, false, false,
                    suggested.state.turnId, 2_000L, false, "Nova");
            assertNull(abandoned.effect.proposal);
            assertNull(abandoned.state.followUp);
        }
    }

    @Test
    public void uncertainCameraHereAsksForPlaceThroughKeysClarificationAndCameraTyping() {
        MemoryModels.MemorySnapshot data = sampleSnapshot();
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-office", 500L, true);
        DialogueEngine.VisualPlacement uncertain = new DialogueEngine.VisualPlacement(null);
        DialogueEngine.Transition direct = DialogueEngine.handleUtterance(
                state, data, "keys here", DialogueEngine.Source.VOICE, false, false,
                state.turnId, 1_000L, false, "Nova", uncertain);
        assertEquals("Where should I remember your keys?", direct.effect.speakText);
        assertNull(DialogueEngine.handleUtterance(direct.state, data, "yes", DialogueEngine.Source.VOICE,
                false, false, direct.state.turnId, 2_000L, false, "Nova").effect.proposal);

        DialogueEngine.Transition item = DialogueEngine.handleUtterance(
                state, data, "kiss here", DialogueEngine.Source.VOICE, false, false,
                state.turnId, 1_000L, false, "Nova", uncertain);
        DialogueEngine.Transition clarified = DialogueEngine.handleUtterance(
                item.state, data, "yes", DialogueEngine.Source.VOICE, false, false,
                item.state.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.FollowUpKind.CLARIFY_LOCATION, clarified.state.followUp.kind);
        assertNull(clarified.effect.proposal);
        assertEquals("loc-bedroom", DialogueEngine.handleUtterance(
                clarified.state, data, "bedroom", DialogueEngine.Source.VOICE, false, false,
                clarified.state.turnId, 3_000L, false, "Nova").effect.proposal.locationId);

        DialogueEngine.Transition cameraTyped = DialogueEngine.handleUtterance(
                state, data, "keys here", DialogueEngine.Source.TYPED, false, false,
                state.turnId, 1_000L, false, "Nova", uncertain);
        assertEquals("Where should I remember your keys?", cameraTyped.effect.speakText);
        assertNull(cameraTyped.effect.proposal);

        DialogueEngine.Transition literalTyped = DialogueEngine.handleUtterance(
                state, data, "kiss here", DialogueEngine.Source.TYPED, false, false,
                state.turnId, 1_000L, false, "Nova", uncertain);
        assertEquals("Where should I remember your kiss?", literalTyped.effect.speakText);

        DialogueEngine.Transition typeOnly = DialogueEngine.handleUtterance(
                state, data, "keys here", DialogueEngine.Source.TYPED, false, false,
                state.turnId, 1_000L, false, "Nova");
        assertEquals("loc-office", typeOnly.effect.proposal.locationId);
    }

    @Test
    public void cameraAbstentionResolvesSpokenPlaceOnlyToOneExistingOption() {
        MemoryModels.LocationRecord workspace = new MemoryModels.LocationRecord(
                "loc-workspace", "Workspace", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.LocationRecord office = new MemoryModels.LocationRecord(
                "loc-office", "Office", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.ObjectRecord keys = new MemoryModels.ObjectRecord(
                "obj-keys", "Keys", Collections.emptyList(),
                "2026-10-01T10:10:00Z", "2026-10-02T08:00:00Z");
        MemoryModels.PlacementRecord previous = new MemoryModels.PlacementRecord(
                "pl-keys", "obj-keys", "loc-office", "",
                "2026-10-02T08:00:00Z", "command", null);
        MemoryModels.MemorySnapshot data = new MemoryModels.MemorySnapshot(
                Arrays.asList(workspace, office), Collections.singletonList(keys),
                Collections.singletonList(previous));
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-office", 500L, true);

        DialogueEngine.Transition abstained = DialogueEngine.handleUtterance(
                state, data, "Keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                1_000L, false, "Nova", new DialogueEngine.VisualPlacement(null));
        assertEquals(DialogueEngine.Phase.FOLLOWUP, abstained.state.phase);
        assertEquals(2, abstained.state.followUp.options.size());
        assertEquals("Keys", abstained.state.followUp.pendingObjectName);
        assertEquals("obj-keys", abstained.state.followUp.pendingExistingObjectId);
        assertNull(abstained.effect.proposal);

        for (String answer : Arrays.asList("work space", "my workspace", "my work space")) {
            DialogueEngine.Transition chosen = DialogueEngine.handleUtterance(
                    abstained.state, data, answer, DialogueEngine.Source.VOICE, false, false,
                    abstained.state.turnId, 2_000L, false, "Nova");
            assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, chosen.effect.kind);
            assertEquals("loc-workspace", chosen.effect.proposal.locationId);
            assertEquals("obj-keys", chosen.effect.proposal.existingObjectId);
            assertEquals("Keys", chosen.effect.proposal.objectName);
            assertNull(chosen.state.followUp);
        }

        MemoryModels.LocationRecord spacedWorkspace = new MemoryModels.LocationRecord(
                "loc-spaced-workspace", "Work Space", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.MemorySnapshot reverseSpacingData = new MemoryModels.MemorySnapshot(
                Arrays.asList(spacedWorkspace, office), Collections.singletonList(keys),
                Collections.singletonList(previous));
        DialogueEngine.State reverseSpacingState = DialogueEngine.createInitialState(
                "Nova", "loc-office", 500L, true);
        DialogueEngine.Transition reverseAbstained = DialogueEngine.handleUtterance(
                reverseSpacingState, reverseSpacingData, "Keys here", DialogueEngine.Source.VOICE,
                false, false, reverseSpacingState.turnId, 1_000L, false, "Nova",
                new DialogueEngine.VisualPlacement(null));
        DialogueEngine.Transition reverseChosen = DialogueEngine.handleUtterance(
                reverseAbstained.state, reverseSpacingData, "workspace", DialogueEngine.Source.VOICE,
                false, false, reverseAbstained.state.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, reverseChosen.effect.kind);
        assertEquals("loc-spaced-workspace", reverseChosen.effect.proposal.locationId);
        assertEquals("obj-keys", reverseChosen.effect.proposal.existingObjectId);

        for (String answer : Arrays.asList("no", "I don't know")) {
            DialogueEngine.Transition cancelled = DialogueEngine.handleUtterance(
                    abstained.state, data, answer, DialogueEngine.Source.VOICE, false, false,
                    abstained.state.turnId, 2_000L, false, "Nova");
            assertEquals(DialogueEngine.Phase.IDLE, cancelled.state.phase);
            assertNull(cancelled.state.followUp);
            assertNull(cancelled.effect.proposal);
        }

        MemoryModels.LocationRecord otherPlace = new MemoryModels.LocationRecord(
                "loc-other", "Other", MemoryModels.LocationKind.OTHER, null,
                "2026-10-01T10:05:00Z", "2026-10-01T10:05:00Z", null);
        MemoryModels.LocationRecord chair = new MemoryModels.LocationRecord(
                "loc-chair", "Chair", MemoryModels.LocationKind.FURNITURE, null,
                "2026-10-01T10:05:00Z", "2026-10-01T10:05:00Z", null);
        MemoryModels.MemorySnapshot withOther = new MemoryModels.MemorySnapshot(
                Arrays.asList(workspace, office, chair, otherPlace), data.objects, data.placements);
        DialogueEngine.Transition choices = DialogueEngine.handleUtterance(
                state, withOther, "Keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                1_000L, false, "Nova", new DialogueEngine.VisualPlacement(null));
        for (String answer : Arrays.asList("work", "space", "chairman", "other", "yes")) {
            DialogueEngine.Transition rejected = DialogueEngine.handleUtterance(
                    choices.state, withOther, answer, DialogueEngine.Source.VOICE, false, false,
                    choices.state.turnId, 2_000L, false, "Nova");
            assertNull(answer, rejected.effect.proposal);
            assertNull(answer, rejected.state.followUp);
        }
        assertEquals(2, data.locations.size());
    }

    @Test
    public void cameraAbstentionDoesNotChooseBetweenDuplicatePlaceNames() {
        MemoryModels.LocationRecord home = new MemoryModels.LocationRecord(
                "loc-home", "Home", MemoryModels.LocationKind.HOME, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.LocationRecord office = new MemoryModels.LocationRecord(
                "loc-office", "Office", MemoryModels.LocationKind.ROOM, null,
                "2026-10-01T10:00:00Z", "2026-10-01T10:00:00Z", null);
        MemoryModels.LocationRecord homeWorkspace = new MemoryModels.LocationRecord(
                "loc-home-workspace", "Workspace", MemoryModels.LocationKind.ROOM, "loc-home",
                "2026-10-01T10:05:00Z", "2026-10-01T10:05:00Z", null);
        MemoryModels.LocationRecord officeWorkspace = new MemoryModels.LocationRecord(
                "loc-office-workspace", "Work Space", MemoryModels.LocationKind.ROOM, "loc-office",
                "2026-10-01T10:06:00Z", "2026-10-01T10:06:00Z", null);
        MemoryModels.ObjectRecord keys = new MemoryModels.ObjectRecord(
                "obj-keys", "Keys", Collections.emptyList(),
                "2026-10-01T10:10:00Z", "2026-10-02T08:00:00Z");
        MemoryModels.MemorySnapshot data = new MemoryModels.MemorySnapshot(
                Arrays.asList(home, office, homeWorkspace, officeWorkspace),
                Collections.singletonList(keys), Collections.emptyList());
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-office", 500L, true);
        DialogueEngine.Transition abstained = DialogueEngine.handleUtterance(
                state, data, "Keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                1_000L, false, "Nova", new DialogueEngine.VisualPlacement(null));

        DialogueEngine.Transition ambiguous = DialogueEngine.handleUtterance(
                abstained.state, data, "workspace", DialogueEngine.Source.VOICE, false, false,
                abstained.state.turnId, 2_000L, false, "Nova");
        assertNull(ambiguous.effect.proposal);
        assertNull(ambiguous.state.followUp);
        DialogueEngine.Transition explicitPath = DialogueEngine.handleUtterance(
                abstained.state, data, "office workspace", DialogueEngine.Source.VOICE, false, false,
                abstained.state.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, explicitPath.effect.kind);
        assertEquals("loc-office-workspace", explicitPath.effect.proposal.locationId);
        assertEquals("obj-keys", explicitPath.effect.proposal.existingObjectId);
        assertEquals(0, data.placements.size());
        assertEquals(4, data.locations.size());
    }

    @Test
    public void voiceKissPlacementRequiresConfirmationAndFreshPlace() {
        MemoryModels.MemorySnapshot data = uniquePlaceSnapshot();
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-study", 500L, true);
        for (String input : Arrays.asList("kiss here", "my kiss are here", "I left my kiss here")) {
            DialogueEngine.Transition prompt = DialogueEngine.handleUtterance(
                    state, data, input, DialogueEngine.Source.VOICE, false, false,
                    state.turnId, 1_000L, false, "Nova");
            assertEquals("Did you mean keys here?", prompt.effect.speakText);
            assertNull(prompt.effect.proposal);
            for (String answer : Arrays.asList("yes", "keys")) {
                DialogueEngine.Transition saved = DialogueEngine.handleUtterance(
                        prompt.state, data, answer, DialogueEngine.Source.VOICE, false, false,
                        prompt.state.turnId, 2_000L, false, "Nova");
                assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, saved.effect.kind);
                assertEquals("Keys", saved.effect.proposal.objectName);
                assertEquals("loc-study", saved.effect.proposal.locationId);
            }
            for (String answer : Arrays.asList("no", "don't know")) {
                DialogueEngine.Transition declined = DialogueEngine.handleUtterance(
                        prompt.state, data, answer, DialogueEngine.Source.VOICE, false, false,
                        prompt.state.turnId, 2_000L, false, "Nova");
                assertNull(declined.state.followUp);
                assertNull(declined.effect.proposal);
            }
            DialogueEngine.Transition expired = DialogueEngine.handleUtterance(
                    prompt.state, data, "yes", DialogueEngine.Source.VOICE, false, false,
                    prompt.state.turnId, AssistantPrefs.ACTIVE_PLACE_TTL_MS + 501L, false, "Nova");
            assertEquals(DialogueEngine.FollowUpKind.CLARIFY_LOCATION, expired.state.followUp.kind);
            assertNull(expired.effect.proposal);
        }

        DialogueEngine.Transition typed = DialogueEngine.handleUtterance(
                state, data, "kiss here", DialogueEngine.Source.TYPED, false, false,
                state.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, typed.effect.kind);
        assertEquals("Kiss", typed.effect.proposal.objectName);
    }

    @Test
    public void voiceKissRecallUsesUniqueSavedKeysOnlyWithoutLiteralItem() {
        MemoryModels.MemorySnapshot data = sampleSnapshot();
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", null, 0L, true);
        DialogueEngine.Transition keys = DialogueEngine.handleUtterance(
                state, data, "where are my kiss", DialogueEngine.Source.VOICE, false, false,
                state.turnId, 1_000L, false, "Nova");
        assertEquals("Keys", keys.state.recallResult.object.name);
        assertEquals("You last left your keys on the study table in the bedroom.", keys.effect.speakText);

        List<MemoryModels.ObjectRecord> items = new ArrayList<>(data.objects);
        items.add(new MemoryModels.ObjectRecord(
                "obj-kiss", "Kiss", Collections.emptyList(), "2026-10-02T08:00:00Z", "2026-10-02T08:00:00Z"));
        MemoryModels.MemorySnapshot withLiteral = new MemoryModels.MemorySnapshot(data.locations, items, data.placements);
        DialogueEngine.Transition literal = DialogueEngine.handleUtterance(
                state, withLiteral, "where are my kiss", DialogueEngine.Source.VOICE, false, false,
                state.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.FollowUpKind.CLARIFY_RECALL_OBJECT, literal.state.followUp.kind);
        assertEquals(2, literal.state.followUp.options.size());
        DialogueEngine.Transition chosen = DialogueEngine.handleUtterance(
                literal.state, withLiteral, "Kiss", DialogueEngine.Source.VOICE, false, false,
                literal.state.turnId, 2_000L, false, "Nova");
        assertEquals("Kiss", chosen.state.recallResult.object.name);
        assertEquals("I don’t have a saved spot for your kiss yet.", chosen.effect.speakText);

        DialogueEngine.Transition typed = DialogueEngine.handleUtterance(
                state, withLiteral, "where is kiss", DialogueEngine.Source.TYPED, false, false,
                state.turnId, 1_000L, false, "Nova");
        assertEquals("Kiss", typed.state.recallResult.object.name);

        items.set(1, new MemoryModels.ObjectRecord(
                "obj-kiss", "Kiss Perfume", Collections.singletonList("Kiss"),
                "2026-10-02T08:00:00Z", "2026-10-02T08:00:00Z"));
        MemoryModels.MemorySnapshot withAlias = new MemoryModels.MemorySnapshot(data.locations, items, data.placements);
        DialogueEngine.Transition alias = DialogueEngine.handleUtterance(
                state, withAlias, "where is kiss", DialogueEngine.Source.VOICE, false, false,
                state.turnId, 1_000L, false, "Nova");
        assertEquals(2, alias.state.followUp.options.size());
    }

    @Test
    public void voicedFarewellAcceptsExactVoskHomophonesForCurrentName() {
        MemoryModels.MemorySnapshot data = uniquePlaceSnapshot();
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-study", 500L, true);
        for (String text : Arrays.asList("okay by nova", "by nova", "ok by nova", "OK, bye Nova")) {
            DialogueEngine.Transition result = DialogueEngine.handleUtterance(
                    state, data, text, DialogueEngine.Source.VOICE, false, false,
                    state.turnId, 1_000L, false, "Nova");
            assertEquals(text, DialogueEngine.EffectKind.FAREWELL_CLOSE, result.effect.kind);
            assertEquals("loc-study", result.state.activePlaceId);
        }
        for (String text : Arrays.asList("okay by Mira", "by Nova in the bedroom", "the lamp is by Nova")) {
            DialogueEngine.Transition result = DialogueEngine.handleUtterance(
                    state, data, text, DialogueEngine.Source.VOICE, false, false,
                    state.turnId, 1_000L, false, "Nova");
            assertFalse(text, result.effect.kind == DialogueEngine.EffectKind.FAREWELL_CLOSE);
        }
    }

    @Test
    public void ambiguousDeicticPlacementAsksForItemOnceWithoutGuessing() {
        MemoryModels.MemorySnapshot data = uniquePlaceSnapshot();
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", "loc-study", 500L, true);
        for (String text : Arrays.asList("he's here", "hes here", "it is here")) {
            DialogueEngine.Transition prompt = DialogueEngine.handleUtterance(
                    state, data, text, DialogueEngine.Source.VOICE, false, false,
                    state.turnId, 1_000L, false, "Nova");
            assertEquals(DialogueEngine.EffectKind.SPEAK, prompt.effect.kind);
            assertEquals("Which item did you put here?", prompt.effect.speakText);
            assertEquals("loc-study", prompt.state.activePlaceId);
            assertNull(prompt.state.proposal);

            DialogueEngine.Transition named = DialogueEngine.handleUtterance(
                    prompt.state, data, "my keys", DialogueEngine.Source.VOICE, false, false,
                    prompt.state.turnId, 2_000L, false, "Nova");
            assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, named.effect.kind);
            assertEquals("Keys", named.effect.proposal.objectName);
            assertEquals("loc-study", named.effect.proposal.locationId);

            for (String answer : Arrays.asList("don't know", "it is here")) {
                DialogueEngine.Transition skipped = DialogueEngine.handleUtterance(
                        prompt.state, data, answer, DialogueEngine.Source.VOICE, false, false,
                        prompt.state.turnId, 2_000L, false, "Nova");
                assertNull(skipped.state.followUp);
                assertNull(skipped.effect.proposal);
                assertEquals("loc-study", skipped.state.activePlaceId);
            }
        }
    }

    @Test
    public void plainTeachWorksOnFreshInstallAndUnregisteredParentPrompts() {
        MemoryModels.MemorySnapshot empty = new MemoryModels.MemorySnapshot(
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", null, 0L, true);

        DialogueEngine.Transition plain = DialogueEngine.handleUtterance(
                state, empty, "This is my study table",
                DialogueEngine.Source.TYPED, false, false, state.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_TEACH, plain.effect.kind);
        assertEquals("Study Table", plain.effect.proposal.placeName);
        assertEquals(MemoryModels.LocationKind.FURNITURE, plain.effect.proposal.locationKind);

        DialogueEngine.Transition nested = DialogueEngine.handleUtterance(
                state, empty, "This is my study table in my bedroom",
                DialogueEngine.Source.VOICE, false, false, state.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.SPEAK, nested.effect.kind);
        assertEquals(DialogueEngine.FollowUpKind.CLARIFY_PARENT, nested.state.followUp.kind);
        assertEquals("Study Table", nested.state.followUp.pendingPlaceName);
        assertNull(nested.state.proposal);
    }

    @Test
    public void explicitRememberAndTeachAuthorizeDirectlyWithRealUniqueParent() {
        MemoryModels.MemorySnapshot data = uniquePlaceSnapshot();
        DialogueEngine.State s0 = DialogueEngine.createInitialState("Nova", null, 0L, true);

        // One-utterance wake + remember -> direct COMMIT_REMEMBER
        DialogueEngine.Transition rem = DialogueEngine.handleUtterance(
                s0, data, "Nova, I left my keys on the study table",
                DialogueEngine.Source.VOICE, true, false,
                s0.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, rem.effect.kind);
        assertEquals("Keys", rem.effect.proposal.objectName);
        assertEquals("loc-study", rem.effect.proposal.locationId);
        assertEquals("Bedroom → Study Table", rem.effect.proposal.locationPath);

        // Nested teach with real unique parent -> direct COMMIT_TEACH
        DialogueEngine.Transition nested = DialogueEngine.handleUtterance(
                s0, data, "This is my study table in my bedroom",
                DialogueEngine.Source.VOICE, false, false,
                s0.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_TEACH, nested.effect.kind);
        assertEquals("Study Table", nested.effect.proposal.placeName);
        assertEquals("loc-bedroom", nested.effect.proposal.parentId);
        assertEquals("Bedroom", nested.effect.proposal.parentPath);

        // Teach with non-existent parent MUST NOT invent parent -> asks one focused follow-up
        DialogueEngine.Transition missingParent = DialogueEngine.handleUtterance(
                s0, data, "This is my desk in the attic",
                DialogueEngine.Source.VOICE, false, false,
                s0.turnId, 3_000L, false, "Nova");
        assertEquals(DialogueEngine.Phase.FOLLOWUP, missingParent.state.phase);
        assertEquals(DialogueEngine.EffectKind.SPEAK, missingParent.effect.kind);
        assertNotNull(missingParent.state.followUp);
        assertEquals(DialogueEngine.FollowUpKind.CLARIFY_PARENT, missingParent.state.followUp.kind);
    }

    @Test
    public void activePlaceContextHonorsTenMinuteTtlAndDeletionInvalidation() {
        MemoryModels.MemorySnapshot data = uniquePlaceSnapshot();
        long confirmedAt = 10_000L;

        // 1. No active place -> refuses to guess and asks one focused location question
        DialogueEngine.State noActive = DialogueEngine.createInitialState("Nova", null, 0L, true);
        DialogueEngine.Transition tAsk = DialogueEngine.handleUtterance(
                noActive, data, "keys here",
                DialogueEngine.Source.VOICE, false, false,
                noActive.turnId, confirmedAt, false, "Nova");
        assertEquals(DialogueEngine.Phase.FOLLOWUP, tAsk.state.phase);
        assertTrue(tAsk.state.message.toLowerCase().contains("does not guess"));

        // 2. Within 10-minute TTL -> "my keys are here" and "I left my keys here" commit directly
        DialogueEngine.State active = DialogueEngine.createInitialState("Nova", "loc-study", confirmedAt, true);
        DialogueEngine.Transition withinTtl = DialogueEngine.handleUtterance(
                active, data, "my keys are here",
                DialogueEngine.Source.VOICE, false, false,
                active.turnId, confirmedAt + AssistantPrefs.ACTIVE_PLACE_TTL_MS - 1_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, withinTtl.effect.kind);
        assertEquals("loc-study", withinTtl.effect.proposal.locationId);

        DialogueEngine.Transition leftHere = DialogueEngine.handleUtterance(
                active, data, "I left my keys here",
                DialogueEngine.Source.VOICE, false, false,
                active.turnId, confirmedAt + 60_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, leftHere.effect.kind);
        assertEquals("loc-study", leftHere.effect.proposal.locationId);

        // 3. Past 10-minute TTL -> context expired, MUST NOT guess, asks focused location follow-up!
        DialogueEngine.Transition expired = DialogueEngine.handleUtterance(
                active, data, "keys here",
                DialogueEngine.Source.VOICE, false, false,
                active.turnId, confirmedAt + AssistantPrefs.ACTIVE_PLACE_TTL_MS + 1L, false, "Nova");
        assertEquals(DialogueEngine.Phase.FOLLOWUP, expired.state.phase);
        assertNull(expired.state.activePlaceId);
        assertTrue(expired.state.message.toLowerCase().contains("does not guess"));

        // 4. Active place deleted from snapshot -> MUST NOT guess, asks focused location follow-up!
        MemoryModels.MemorySnapshot afterDelete = new MemoryModels.MemorySnapshot(
                Collections.singletonList(data.locations.get(0)), // Bedroom only; loc-study deleted!
                Collections.emptyList(),
                Collections.emptyList());
        DialogueEngine.Transition deletedActive = DialogueEngine.handleUtterance(
                active, afterDelete, "keys here",
                DialogueEngine.Source.VOICE, false, false,
                active.turnId, confirmedAt + 5_000L, false, "Nova");
        assertEquals(DialogueEngine.Phase.FOLLOWUP, deletedActive.state.phase);
        assertNull(deletedActive.state.activePlaceId);
    }

    @Test
    public void farewellWorksInEveryActivePhaseAndDiscardsPendingQuestionWithoutMutation() {
        MemoryModels.MemorySnapshot data = sampleSnapshot();
        DialogueEngine.State s0 = DialogueEngine.createInitialState("Nova", null, 0L, true);

        // Enter FOLLOWUP (two "Study Table" places exist -> ambiguous)
        DialogueEngine.Transition followUp = DialogueEngine.handleUtterance(
                s0, data, "I left my passport on the study table",
                DialogueEngine.Source.VOICE, false, false,
                s0.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.Phase.FOLLOWUP, followUp.state.phase);
        assertNotNull(followUp.state.followUp);

        // Saying "bye Nova" during FOLLOWUP discards the pending question immediately!
        DialogueEngine.Transition byeDuringFollowUp = DialogueEngine.handleUtterance(
                followUp.state, data, "bye Nova",
                DialogueEngine.Source.VOICE, false, false,
                followUp.state.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.FAREWELL_CLOSE, byeDuringFollowUp.effect.kind);
        assertEquals(DialogueEngine.Phase.IDLE, byeDuringFollowUp.state.phase);
        assertNull(byeDuringFollowUp.state.followUp);
        assertNull(byeDuringFollowUp.state.proposal);

        // Renamed wake word "Mira" ignores "OK, bye Nova" and closes on "OK, bye Mira"
        DialogueEngine.State mira = DialogueEngine.createInitialState("Mira", null, 0L, true);
        DialogueEngine.Transition oldBye = DialogueEngine.handleUtterance(
                mira, data, "OK, bye Nova",
                DialogueEngine.Source.VOICE, false, false,
                mira.turnId, 3_000L, false, "Mira");
        assertFalse(oldBye.effect.kind == DialogueEngine.EffectKind.FAREWELL_CLOSE);

        DialogueEngine.Transition newBye = DialogueEngine.handleUtterance(
                mira, data, "OK, bye Mira",
                DialogueEngine.Source.VOICE, false, false,
                mira.turnId, 4_000L, false, "Mira");
        assertEquals(DialogueEngine.EffectKind.FAREWELL_CLOSE, newBye.effect.kind);
    }

    @Test
    public void ambiguousLocationAllowsSingleFollowUpUniqueFullPathAndCleanAbandon() {
        MemoryModels.MemorySnapshot data = sampleSnapshot();
        DialogueEngine.State s0 = DialogueEngine.createInitialState("Nova", null, 0L, true);

        DialogueEngine.Transition t1 = DialogueEngine.handleUtterance(
                s0, data, "I left my passport on the study table",
                DialogueEngine.Source.TYPED, false, false,
                s0.turnId, 1_000L, false, "Nova");
        assertEquals(DialogueEngine.Phase.FOLLOWUP, t1.state.phase);
        assertEquals(2, t1.state.followUp.options.size());

        // Path A: resolve via unique full path -> direct COMMIT_REMEMBER
        DialogueEngine.Transition resolved = DialogueEngine.handleUtterance(
                t1.state, data, "Bedroom → Study Table",
                DialogueEngine.Source.TYPED, false, false,
                t1.state.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, resolved.effect.kind);
        assertEquals("loc-bed-table", resolved.effect.proposal.locationId);

        // Path B: abandon cleanly on "I don't know", "skip", or "stop"
        for (String cancel : Arrays.asList("I don't know", "don't know", "skip", "stop")) {
            DialogueEngine.Transition abandoned = DialogueEngine.handleUtterance(
                    t1.state, data, cancel,
                    DialogueEngine.Source.VOICE, false, false,
                    t1.state.turnId, 2_000L, false, "Nova");
            assertEquals(DialogueEngine.Phase.IDLE, abandoned.state.phase);
            if ("stop".equals(cancel)) {
                assertEquals(DialogueEngine.EffectKind.NONE, abandoned.effect.kind);
            } else {
                assertEquals(DialogueEngine.EffectKind.SPEAK, abandoned.effect.kind);
            }
            assertNull(abandoned.state.proposal);
            assertNull(abandoned.state.followUp);
        }

        // Path C: still ambiguous answer -> MUST abandon after 1 follow-up (never loops!)
        DialogueEngine.Transition stillAmbig = DialogueEngine.handleUtterance(
                t1.state, data, "Study Table",
                DialogueEngine.Source.VOICE, false, false,
                t1.state.turnId, 2_000L, false, "Nova");
        assertEquals(DialogueEngine.Phase.IDLE, stillAmbig.state.phase);
        assertNull(stillAmbig.state.followUp);
    }

    @Test
    public void noHiddenWritesOnGenericWordsDestructiveVoiceTtsEchoStaleTurnOrRename() {
        MemoryModels.MemorySnapshot data = uniquePlaceSnapshot();
        DialogueEngine.State active = DialogueEngine.createInitialState("Nova", "loc-study", 1_000L, true);

        // Generic/non-object telegraphic phrases MUST NOT write
        for (String noise : Arrays.asList("come here", "stay here", "look here", "it here", "hello there", "um")) {
            DialogueEngine.Transition tr = DialogueEngine.handleUtterance(
                    active, data, noise,
                    DialogueEngine.Source.VOICE, false, false,
                    active.turnId, 2_000L, false, "Nova");
            assertFalse("Unexpected commit for: " + noise,
                    tr.effect.kind == DialogueEngine.EffectKind.COMMIT_REMEMBER
                            || tr.effect.kind == DialogueEngine.EffectKind.COMMIT_TEACH);
        }

        // Destructive voice utterance refused; never writes/deletes
        DialogueEngine.Transition del = DialogueEngine.handleUtterance(
                active, sampleSnapshot(), "Nova, delete my keys",
                DialogueEngine.Source.VOICE, true, false,
                active.turnId, 2_500L, false, "Nova");
        assertEquals(DialogueEngine.Phase.ANSWERED, del.state.phase);
        assertTrue(del.state.message.toLowerCase().contains("never done by voice"));

        // Active TTS echo rejected completely
        DialogueEngine.Transition duringTts = DialogueEngine.handleUtterance(
                active, data, "keys here",
                DialogueEngine.Source.VOICE, false, false,
                active.turnId, 3_000L, true, "Nova");
        assertEquals(DialogueEngine.EffectKind.NONE, duringTts.effect.kind);

        // Pre-settle echo rejected completely
        DialogueEngine.State settling = DialogueEngine.markTtsFinished(active, 4_000L, 450L);
        DialogueEngine.Transition preSettle = DialogueEngine.handleUtterance(
                settling, data, "keys here",
                DialogueEngine.Source.VOICE, false, false,
                settling.turnId, 4_100L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.NONE, preSettle.effect.kind);

        // Stale turnId rejected completely
        DialogueEngine.Transition stale = DialogueEngine.handleUtterance(
                active, data, "keys here",
                DialogueEngine.Source.VOICE, false, false,
                active.turnId - 1, 5_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.NONE, stale.effect.kind);

        // Renamed wake word ignores old capture name
        DialogueEngine.State renamed = DialogueEngine.setWakeName(active, "Mira");
        DialogueEngine.Transition oldCapture = DialogueEngine.handleUtterance(
                renamed, data, "Nova, where are my keys?",
                DialogueEngine.Source.VOICE, true, false,
                renamed.turnId, 6_000L, false, "Nova");
        assertEquals(DialogueEngine.EffectKind.NONE, oldCapture.effect.kind);
    }

    @Test
    public void rearmIsOptIn() {
        MemoryModels.MemorySnapshot data = sampleSnapshot();

        // Opt-out -> never rearms
        DialogueEngine.State optedOut = DialogueEngine.createInitialState("Nova", null, 0L, false);
        DialogueEngine.Transition trOut = DialogueEngine.handleUtterance(
                optedOut, data, "Where are my keys?",
                DialogueEngine.Source.VOICE, false, false,
                optedOut.turnId, 1_000L, false, "Nova");
        assertFalse(trOut.state.rearmEligible);
        assertFalse(trOut.effect.listenAfter);

        // Opt-in -> rearms after a spoken answer
        DialogueEngine.State optedIn = DialogueEngine.createInitialState("Nova", null, 0L, true);
        DialogueEngine.Transition trIn = DialogueEngine.handleUtterance(
                optedIn, data, "Where are my keys?",
                DialogueEngine.Source.VOICE, false, false,
                optedIn.turnId, 1_000L, false, "Nova");
        assertTrue(trIn.state.rearmEligible);
        assertTrue(trIn.effect.listenAfter);

    }

    @Test
    public void longConversationContinuesUntilGoodbye() {
        MemoryModels.MemorySnapshot original = sampleSnapshot();
        List<MemoryModels.LocationRecord> places = new ArrayList<>(original.locations);
        List<MemoryModels.ObjectRecord> objects = new ArrayList<>(original.objects);
        List<MemoryModels.PlacementRecord> placements = new ArrayList<>(original.placements);
        DialogueEngine.State state = DialogueEngine.createInitialState("Nova", null, 0L, true);
        String savedAt = "2026-12-12T10:00:00Z";
        long time = 1_000L;

        for (int i = 0; i < 10; i++) {
            String placeId = "loc-desk-" + i;
            String objectId = "obj-pen-" + i;
            String place = "Desk " + i;
            String object = "Pen " + i;
            DialogueEngine.Transition teach = utterance(state,
                    new MemoryModels.MemorySnapshot(places, objects, placements),
                    "This is my " + place, time++);
            assertEquals(DialogueEngine.EffectKind.COMMIT_TEACH, teach.effect.kind);
            assertEquals(place, teach.effect.proposal.placeName);
            places.add(new MemoryModels.LocationRecord(placeId, place, MemoryModels.LocationKind.FURNITURE,
                    null, savedAt, savedAt, null));
            DialogueEngine.Transition taught = DialogueEngine.commitSucceeded(
                    teach.state, "Place saved.", "Place saved.", placeId, time);
            assertTrue(taught.effect.listenAfter);

            DialogueEngine.Transition remember = utterance(taught.state,
                    new MemoryModels.MemorySnapshot(places, objects, placements),
                    "I left my " + object + " on " + place, time++);
            assertEquals(DialogueEngine.EffectKind.COMMIT_REMEMBER, remember.effect.kind);
            assertEquals(placeId, remember.effect.proposal.locationId);
            objects.add(new MemoryModels.ObjectRecord(objectId, object, Collections.emptyList(), savedAt, savedAt));
            placements.add(new MemoryModels.PlacementRecord(
                    "pl-pen-" + i, objectId, placeId, "", savedAt, "command", null));
            DialogueEngine.Transition remembered = DialogueEngine.commitSucceeded(
                    remember.state, "Item saved.", "Item saved.", null, time);
            assertTrue(remembered.effect.listenAfter);

            DialogueEngine.Transition recall = utterance(remembered.state,
                    new MemoryModels.MemorySnapshot(places, objects, placements),
                    "Where are my keys?", time++);
            assertEquals("loc-bed-table", recall.state.recallResult.location.id);
            assertTrue(recall.effect.listenAfter);
            state = recall.state;
        }

        MemoryModels.MemorySnapshot saved = new MemoryModels.MemorySnapshot(places, objects, placements);
        assertEquals(original.locations.size() + 10, saved.locations.size());
        assertEquals(original.placements.size() + 10, saved.placements.size());

        DialogueEngine.Transition prompt = DialogueEngine.handleUtterance(
                state, saved, "keys here", DialogueEngine.Source.VOICE, false, false, state.turnId,
                time++, false, "Nova", new DialogueEngine.VisualPlacement("loc-office"));
        assertNotNull(prompt.state.followUp);
        for (String cancellation : Arrays.asList("no", "don't know", "stop")) {
            DialogueEngine.Transition cancelled = utterance(prompt.state, saved, cancellation, time++);
            assertNull(cancelled.effect.proposal);
            assertNull(cancelled.state.followUp);
        }

        DialogueEngine.Transition stale = DialogueEngine.handleUtterance(
                prompt.state, saved, "yes", DialogueEngine.Source.VOICE, false, false, state.turnId,
                time++, false, "Nova");
        assertNull(stale.effect.proposal);
        assertNotNull(stale.state.ignoredReason);

        DialogueEngine.Transition goodbye = utterance(prompt.state, saved, "OK, bye Nova", time);
        assertEquals(DialogueEngine.EffectKind.FAREWELL_CLOSE, goodbye.effect.kind);
        assertFalse(goodbye.effect.listenAfter);
        assertNull(goodbye.state.followUp);
        DialogueEngine.State reopened = DialogueEngine.createInitialState("Nova", null, 0L, true);
        assertEquals("loc-desk-0", utterance(reopened, saved, "Where is my Pen 0?", time + 1)
                .state.recallResult.location.id);
    }

    private static DialogueEngine.Transition utterance(DialogueEngine.State state,
            MemoryModels.MemorySnapshot data, String text, long time) {
        return DialogueEngine.handleUtterance(state, data, text, DialogueEngine.Source.VOICE,
                false, false, state.turnId, time, false, "Nova");
    }
}
