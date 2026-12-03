package com.argossecops.argos.models;

import java.util.Map;
import java.util.Objects;

/**
 * Represents an event from Argos.
 */
public class Event {
    private final String id;
    private final String sessionId;
    private final String environmentId;
    private final String time;
    private final String signal;
    private final Decision decision;
    private final Double anomalyScore;
    private Map<String, Object> payload;

    public Event(String id, String sessionId, String environmentId, String time, String signal, Decision decision, Double anomalyScore) {
        this.id = id;
        this.sessionId = sessionId;
        this.environmentId = environmentId;
        this.time = time;
        this.signal = signal;
        this.decision = decision;
        this.anomalyScore = anomalyScore;
    }

    public String getId() { return id; }
    public String getEventId() { return id; }
    public String getSessionId() { return sessionId; }
    public String getEnvironmentId() { return environmentId; }
    public String getTime() { return time; }
    public String getSignal() { return signal; }
    public String getVerdict() {
        if (signal != null && !signal.isEmpty()) return signal;
        if (decision != null) return decision.getVerdict();
        return "unknown";
    }
    public Decision getDecision() { return decision; }
    public Double getAnomalyScore() { return anomalyScore; }
    public Map<String, Object> getPayload() { return payload; }
    public void setPayload(Map<String, Object> payload) { this.payload = payload; }

    public boolean isBlocked() {
        return "BLOCK".equalsIgnoreCase(signal) || (decision != null && decision.isBlocked());
    }

    @SuppressWarnings("unchecked")
    public static Event fromResponse(Map<String, Object> data) {
        if (data == null) return null;

        String id = (String) data.getOrDefault("id", data.getOrDefault("event_id", data.getOrDefault("eventID", "")));
        String sessionId = (String) data.getOrDefault("session_id", data.getOrDefault("sessionID", ""));
        String envId = (String) data.getOrDefault("environment_id", data.getOrDefault("env_id", ""));
        String time = (String) data.getOrDefault("time", data.getOrDefault("created_at", ""));
        
        String signal = (String) data.getOrDefault("signal", data.getOrDefault("verdict", ""));
        if (signal != null) signal = signal.toUpperCase();

        Decision decision = null;
        Object decisionData = data.get("decision");
        if (decisionData instanceof Map) {
            Map<String, Object> dMap = (Map<String, Object>) decisionData;
            decision = new Decision((String) dMap.get("verdict"), (String) dMap.get("reason"));
        } else if (signal != null && !signal.isEmpty()) {
            decision = new Decision(signal, (String) data.getOrDefault("reason", ""));
        }

        Object scoreObj = data.getOrDefault("anomaly_score", data.get("anomalyScore"));
        Double anomalyScore = null;
        if (scoreObj instanceof Number) {
            anomalyScore = ((Number) scoreObj).doubleValue();
        }

        return new Event(id, sessionId, envId, time, signal, decision, anomalyScore);
    }

    @Override
    public String toString() {
        return "Event{id='" + id + "', signal='" + signal + "', decision=" + decision + "}";
    }
}
