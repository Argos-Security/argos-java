package com.argossecops.argos.support;

import com.argossecops.argos.util.JsonHelper;

import java.util.List;
import java.util.Map;

/**
 * Strict stand-in for the real ingestion parser.
 *
 * <p>Unlike a permissive stub, this rejects requests the real service would
 * reject: it requires {@code payload.event.type}, {@code payload.event.method},
 * {@code payload.event.path} and {@code payload.actor.ip}, and the
 * {@code X-API-Key} / {@code X-Environment-ID} headers. It returns a 403 with
 * {@code verdict: BLOCK} for a blocked event, matching
 * {@code services/ingestion/internal/domain/event.go} and the documented
 * response contract.</p>
 */
public final class StrictIngestResponder implements java.util.function.Function<TestServer.Recorded, TestServer.Resp> {

    private volatile boolean block;
    private volatile Map<String, Object> lastPayload;
    private volatile List<Map<String, Object>> lastBatch;

    public StrictIngestResponder block(boolean block) {
        this.block = block;
        return this;
    }

    public Map<String, Object> lastPayload() {
        return lastPayload;
    }

    public List<Map<String, Object>> lastBatch() {
        return lastBatch;
    }

    @Override
    public TestServer.Resp apply(TestServer.Recorded request) {
        String apiKey = request.header("X-API-Key");
        String envId = request.header("X-Environment-ID");
        if (apiKey == null || apiKey.isBlank()) {
            return error(401, "X-API-Key is required");
        }
        if (envId == null || envId.isBlank()) {
            return error(400, "X-Environment-ID is required");
        }

        Map<String, Object> packet = JsonHelper.parseJson(request.body);

        if (request.path.equals("/api/v1/ingest/batch")) {
            Object events = packet.get("events");
            if (!(events instanceof List)) return error(400, "events is required");
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) events;
            java.util.List<Map<String, Object>> batch = new java.util.ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof Map)) return error(400, "event packet is required");
                @SuppressWarnings("unchecked")
                Map<String, Object> eventPacket = (Map<String, Object>) item;
                Object p = eventPacket.get("payload");
                if (!(p instanceof Map)) return error(400, "payload is required");
                @SuppressWarnings("unchecked")
                Map<String, Object> batchPayload = (Map<String, Object>) p;
                String batchFailure = validate(batchPayload);
                if (batchFailure != null) return error(400, batchFailure);
                batch.add(batchPayload);
            }
            lastBatch = batch;
            return TestServer.Resp.json(200,
                    "{\"event_ids\":[" + ids(batch.size()) + "],\"verdict\":\"ALLOW\"}");
        }

        Object rawPayload = packet.get("payload");
        if (!(rawPayload instanceof Map)) {
            return error(400, "payload is required");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) rawPayload;

        String failure = validate(payload);
        if (failure != null) return error(400, failure);

        lastPayload = payload;
        if (block) {
            return TestServer.Resp.json(403,
                    "{\"verdict\":\"BLOCK\",\"anomaly_score\":0.93,\"event_id\":\"evt_block\",\"reason\":\"blocked by policy\"}");
        }
        return TestServer.Resp.json(200,
                "{\"verdict\":\"ALLOW\",\"anomaly_score\":0.01,\"event_id\":\"evt_ok\",\"reason\":\"ok\"}");
    }

    public static String validate(Map<String, Object> payload) {
        Object schema = payload.get("schema_version");
        if (!(schema instanceof Number) || ((Number) schema).intValue() != 2) {
            return "schema_version must be 2";
        }
        Object eventObj = payload.get("event");
        Object actorObj = payload.get("actor");
        if (!(eventObj instanceof Map)) return "event is required";
        if (!(actorObj instanceof Map)) return "actor is required";
        @SuppressWarnings("unchecked")
        Map<String, Object> event = (Map<String, Object>) eventObj;
        @SuppressWarnings("unchecked")
        Map<String, Object> actor = (Map<String, Object>) actorObj;

        for (String field : List.of("type", "method", "path")) {
            if (!(event.get(field) instanceof String) || ((String) event.get(field)).isBlank()) {
                return "event." + field + " is required";
            }
        }
        if (!(actor.get("ip") instanceof String) || ((String) actor.get("ip")).isBlank()) {
            return "actor.ip is required";
        }
        return null;
    }

    private static TestServer.Resp error(int status, String message) {
        return TestServer.Resp.json(status, "{\"error\":\"" + message + "\"}");
    }

    private static String ids(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(',');
            sb.append("\"batch_").append(i).append('"');
        }
        return sb.toString();
    }
}
