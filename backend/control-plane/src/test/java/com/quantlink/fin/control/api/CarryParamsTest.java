package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarryParamsTest {
    private static final Set<String> KNOWN = Set.of("ag2702C14000", "ag2702P14000");
    private static final String CONFIG = """
        {"displayName":"AG","underlying":"ag2702","carry":{"product":"AG","rate":0.02,"expiries":[
          {"expiry":2702,"underlyingId":"ag2702","pivotShiftVolPt":0.5,
           "contracts":{"ag2702C14000":{"thetaVolPt":0.3,"bandWidthMult":1.25}}},
          {"expiry":2703,"underlyingId":"ag2703"}]}}
        """;

    @Test
    void draftIsCanonicalAndKeyOrderDoesNotChangeItsHash() {
        CarryParams.Draft first = CarryParams.draft(2702, Map.of(
            "pivotShiftVolPt", 0.7,
            "contracts", Map.of("ag2702C14000", Map.of("bandWidthMult", 1.25, "thetaVolPt", 0.3),
                "ag2702P14000", Map.of("thetaVolPt", -0.2))), KNOWN);
        CarryParams.Draft second = CarryParams.draft(2702, Map.of(
            "contracts", Map.of("ag2702P14000", Map.of("thetaVolPt", -0.2),
                "ag2702C14000", Map.of("thetaVolPt", 0.3, "bandWidthMult", 1.25)),
            "pivotShiftVolPt", 0.7), KNOWN);

        assertEquals(first.json(), second.json());
        assertEquals(first.hash(), second.hash());
        assertEquals(64, first.hash().length());
        assertEquals(0.7, first.pivotShiftVolPt());
        assertEquals(0.3, first.contracts().get("ag2702C14000").thetaVolPt());
        assertEquals(1.25, first.contracts().get("ag2702C14000").bandWidthMult());
        assertTrue(first.json().indexOf("\"contracts\"") < first.json().indexOf("\"pivotShiftVolPt\""));
        // A stored draft re-reads to the same hash, so a preview stays matched to it.
        assertEquals(first.hash(), CarryParams.stored(2702, first.json()).hash());
        assertNotEquals(first.hash(), CarryParams.draft(2702, Map.of("pivotShiftVolPt", 0.8),
            KNOWN).hash());
    }

    @Test
    void draftRejectsWhatTheRunnerCouldNotApply() {
        assertThrows(IllegalArgumentException.class,
            () -> CarryParams.draft(2702, Map.of("pivotShiftVolPt", 99), KNOWN));
        assertThrows(IllegalArgumentException.class, () -> CarryParams.draft(2702,
            Map.of("contracts", Map.of("au2612C920", Map.of("thetaVolPt", 0.1))), KNOWN));
        assertThrows(IllegalArgumentException.class, () -> CarryParams.draft(2702,
            Map.of("contracts", Map.of("ag2702C14000", Map.of("bandWidthMult", 0))), KNOWN));
        assertThrows(IllegalArgumentException.class, () -> CarryParams.draft(2702,
            Map.of("contracts", Map.of("ag2702C14000", Map.of("thetaVolPt", 40))), KNOWN));
        assertThrows(IllegalArgumentException.class,
            () -> CarryParams.draft(2702, Map.of("contracts", Map.of("ag2702C14000", Map.of())),
                Set.of()));
        assertThrows(IllegalArgumentException.class,
            () -> CarryParams.draft(2702, Map.of("contracts", List.of()), KNOWN));
        assertThrows(IllegalArgumentException.class,
            () -> CarryParams.draft(2702, Map.of("pivotShiftVolPt", "abc"), KNOWN));
    }

    @Test
    void publishMergesOnlyTheDraftedExpiry() {
        CarryParams.Draft draft = CarryParams.draft(2702, Map.of(
            "pivotShiftVolPt", 0.7,
            "contracts", Map.of("ag2702P14000", Map.of("thetaVolPt", -0.2))), KNOWN);

        String merged = CarryParams.publish(CONFIG, draft);

        assertTrue(merged.contains("\"expiry\":2702"));
        assertTrue(merged.contains("\"pivotShiftVolPt\":0.7"));
        assertTrue(merged.contains("\"ag2702P14000\":{\"thetaVolPt\":-0.2}"));
        assertTrue(merged.contains("\"ag2702C14000\"") == false,
            "the previous contract override is replaced by the draft");
        assertTrue(merged.contains("\"underlyingId\":\"ag2703\""));
        assertTrue(merged.contains("\"rate\":0.02"), "other carry settings are untouched");
    }

    @Test
    void resetClearsTheExpiryAndUnknownExpiriesAreRefused() {
        String reset = CarryParams.reset(CONFIG, 2702);

        assertTrue(reset.contains("\"pivotShiftVolPt\":0.0"));
        assertTrue(reset.contains("\"contracts\":{}"));
        assertTrue(reset.contains("\"expiry\":2703"));
        assertThrows(IllegalArgumentException.class, () -> CarryParams.reset(CONFIG, 2706));
    }

    @Test
    void versionsIncreaseIndependentlyOfSemanticVersions() {
        assertEquals("v1", CarryParams.nextVersion(List.of()));
        assertEquals("v19", CarryParams.nextVersion(List.of("v0.1.0", "v18", "draft-x")));
        assertEquals("v2", CarryParams.nextVersion(List.of("v1", "v1")));
    }

    @Test
    void carryBlockReadsProductAndExpiries() {
        CarryParams.CarryBlock block = CarryParams.carryBlock(CONFIG);

        assertEquals("AG", block.product());
        assertEquals(2, block.underlyings().size());
        assertEquals("ag2703", block.underlyings().get(2703));
        assertEquals("", CarryParams.carryBlock("{}").product());
    }
}
