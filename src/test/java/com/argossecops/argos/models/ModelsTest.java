package com.argossecops.argos.models;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModelsTest {

    @Test
    void eventFromResponseReadsSignalAndNestedDecision() {
        Map<String, Object> data = new HashMap<>();
        data.put("id", "evt_1");
        data.put("session_id", "sess_1");
        data.put("environment_id", "env_1");
        data.put("time", "2026-01-01T00:00:00Z");
        data.put("signal", "block");
        Map<String, Object> decision = new HashMap<>();
        decision.put("verdict", "block");
        decision.put("reason", "bot");
        data.put("decision", decision);
        data.put("anomaly_score", 0.98);

        Event event = Event.fromResponse(data);

        assertEquals("evt_1", event.getEventId());
        assertEquals("sess_1", event.getSessionId());
        assertEquals("BLOCK", event.getSignal());
        assertTrue(event.isBlocked());
        assertEquals("bot", event.getDecision().getReason());
        assertEquals(0.98, event.getAnomalyScore());
        assertTrue(event.toString().contains("evt_1"));
    }

    @Test
    void eventFromResponseFallsBackToVerdictKey() {
        Map<String, Object> data = Map.of("event_id", "e2", "verdict", "allow", "anomalyScore", 0.1);
        Event event = Event.fromResponse(data);
        assertEquals("e2", event.getId());
        assertEquals("ALLOW", event.getSignal());
        assertEquals("allow", event.getDecision().getVerdict());
        assertFalse(event.isBlocked());
    }

    @Test
    void eventFromResponseHandlesNullAndEmpty() {
        assertNull(Event.fromResponse(null));
        Event blank = Event.fromResponse(Map.of());
        assertNotNull(blank);
        assertFalse(blank.isBlocked());
        assertEquals("unknown", blank.getVerdict());
    }

    @Test
    void decisionNormalizesAndDefaultsUnknownToAllow() {
        assertEquals("block", new Decision("BLOCK", null).getVerdict());
        assertTrue(new Decision("BLOCK", null).isBlocked());
        assertTrue(new Decision("pending", null).isPending());
        assertTrue(new Decision("something-else", "x").isAllowed());
        assertTrue(new Decision(null, null).isAllowed());
        assertEquals("", new Decision("allow", null).getReason());
    }

    @Test
    void decisionEquality() {
        assertEquals(new Decision("allow", "ok"), new Decision("ALLOW", "ok"));
        assertEquals(new Decision("allow", "ok").hashCode(), new Decision("ALLOW", "ok").hashCode());
        assertNotEquals(new Decision("allow", "ok"), new Decision("block", "ok"));
    }

    @Test
    void blocklistEntryFromMapAppliesDefaults() {
        BlocklistEntry entry = BlocklistEntry.fromMap(Map.of(
                "id", "b1", "type", "ip", "value", "203.0.113.1", "expires_at", "2026-01-01T00:00:00Z"));
        assertEquals("b1", entry.getId());
        assertTrue(entry.isIp());
        assertFalse(entry.isUser());
        assertEquals("", entry.getReason());
        assertEquals("", entry.getEnvironmentId());
        assertNull(BlocklistEntry.fromMap(null));
        assertTrue(entry.toString().contains("203.0.113.1"));
    }

    @Test
    void blockStatusToStringMentionsReason() {
        BlockStatus status = new BlockStatus();
        status.setBlocked(true);
        status.setBlockReason("bad");
        assertTrue(status.toString().contains("bad"));
    }
}
