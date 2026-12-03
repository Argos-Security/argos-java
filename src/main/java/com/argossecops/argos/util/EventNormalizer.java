package com.argossecops.argos.util;

import com.argossecops.argos.exception.ArgosException.ArgosValidationException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Normalises caller input into the v2 event envelope that the Argos
 * ingestion parser requires.
 *
 * <p>The server-side parser requires {@code event.type}, {@code event.method},
 * {@code event.path} and {@code actor.ip}. Callers may supply either the full
 * nested shape or an ergonomic flat event ({@code event_type}, {@code user_id},
 * {@code ip_address}, …). Flat events are mapped into the v2 shape; required
 * fields that cannot be filled are rejected locally with a clear error so a
 * request is never sent to a server that would return 400.</p>
 */
public final class EventNormalizer {

    public static final int SCHEMA_VERSION = 2;

    private EventNormalizer() {
    }

    /**
     * Returns a new v2 payload. The caller's map is never mutated.
     *
     * @throws ArgosValidationException if a required field is missing
     */
    public static Map<String, Object> normalizePayload(Map<String, Object> payload,
                                                       Map<String, String> metadata) {
        if (payload == null) {
            throw invalid("payload", "payload is required");
        }
        Map<String, String> meta = metadata == null ? Map.of() : metadata;

        Map<String, Object> event = new LinkedHashMap<>();
        Map<String, Object> actor = new LinkedHashMap<>();
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> performance = new LinkedHashMap<>();

        Object nestedEvent = payload.get("event");
        boolean nested = nestedEvent instanceof Map;

        if (nested) {
            copyMap(event, nestedEvent);
            copyMap(actor, payload.get("actor"));
            copyMap(data, payload.get("data"));
            copyMap(performance, payload.get("performance"));
            if (event.get("timestamp") == null) {
                event.put("timestamp", firstNonBlank(stringValue(payload.get("timestamp")),
                        stringValue(payload.get("time")), Instant.now().toString()));
            }
        } else {
            // Accept a partially-nested ergonomic event: callers may provide
            // actor/data maps without the full v2 event node.
            copyMap(actor, payload.get("actor"));
            copyMap(data, payload.get("data"));
            copyMap(performance, payload.get("performance"));

            String type = firstNonBlank(
                    stringValue(payload.get("event_type")),
                    stringValue(payload.get("type")));
            if (type != null) event.put("type", type);
            event.put("method", firstNonBlank(
                    stringValue(payload.get("method")),
                    stringValue(payload.get("http_method")), "POST"));
            event.put("path", firstNonBlank(
                    stringValue(payload.get("path")),
                    stringValue(payload.get("route")),
                    stringValue(payload.get("url")), "/"));
            event.put("timestamp", firstNonBlank(
                    stringValue(payload.get("timestamp")),
                    stringValue(payload.get("time")), Instant.now().toString()));

            putIfNotNull(actor, "user_id", firstNonBlank(
                    stringValue(payload.get("user_id")),
                    stringValue(payload.get("userId"))));
            putIfNotNull(actor, "ua", firstNonBlank(
                    stringValue(payload.get("user_agent")),
                    stringValue(payload.get("userAgent"))));
            putIfNotNull(actor, "session_id", firstNonBlank(
                    stringValue(payload.get("session_id")),
                    stringValue(payload.get("sessionId"))));
            putIfNotNull(actor, "ip", firstNonBlank(
                    stringValue(payload.get("client_ip")),
                    stringValue(payload.get("ip_address")),
                    stringValue(payload.get("ip"))));

            copyMap(data, payload.get("data"));
            copyMap(performance, payload.get("performance"));
        }

        // Metadata is the second source of truth for identity fields; it is
        // what middleware integrations populate.
        if (isBlank(stringValue(actor.get("ip")))) {
            putIfNotNull(actor, "ip", firstNonBlank(
                    meta.get("client_ip"), meta.get("ipAddress"), meta.get("ip")));
        }
        if (isBlank(stringValue(actor.get("user_id")))) {
            putIfNotNull(actor, "user_id", firstNonBlank(
                    meta.get("externalID"), meta.get("external_id")));
        }
        if (isBlank(stringValue(actor.get("ua")))) {
            putIfNotNull(actor, "ua", firstNonBlank(
                    meta.get("userAgent"), meta.get("user_agent")));
        }
        if (isBlank(stringValue(actor.get("session_id")))) {
            putIfNotNull(actor, "session_id", firstNonBlank(
                    meta.get("sessionID"), meta.get("session_id")));
        }

        // Data defaults. A body carried at the top level of a flat event is
        // promoted into data so the parser sees one canonical shape.
        if (!nested) {
            putIfNotNull(data, "query", payload.get("query"));
            putIfNotNull(data, "headers", payload.get("headers"));
            putIfNotNull(data, "body", payload.get("body"));
        }
        Object query = data.get("query");
        if (query instanceof String) {
            data.put("query", parseQuery((String) query));
        } else if (!(query instanceof Map)) {
            data.put("query", new LinkedHashMap<String, Object>());
        }
        if (!(data.get("headers") instanceof Map)) {
            data.put("headers", new LinkedHashMap<String, Object>());
        }
        if (data.get("body") != null && data.get("body_encoding") == null) {
            data.put("body_encoding", "json");
        }

        if (!nested) {
            putIfNotNull(performance, "status_code", payload.get("status_code"));
            putIfNotNull(performance, "latency_ms", payload.get("latency_ms"));
        }

        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("schema_version", SCHEMA_VERSION);
        normalized.put("event", event);
        normalized.put("actor", actor);
        normalized.put("data", data);
        if (!performance.isEmpty()) {
            normalized.put("performance", performance);
        }

        validate(normalized);
        return normalized;
    }

    /**
     * Enforces the fields the real parser requires. Kept separate so tests can
     * assert the exact error contract.
     */
    public static void validate(Map<String, Object> payload) {
        Map<String, Object> event = mapValue(payload.get("event"));
        Map<String, Object> actor = mapValue(payload.get("actor"));

        require(event, "event.type", "type");
        require(event, "event.method", "method");
        require(event, "event.path", "path");
        require(actor, "actor.ip", "ip");

        Object schema = payload.get("schema_version");
        if (!(schema instanceof Number) || ((Number) schema).intValue() != SCHEMA_VERSION) {
            throw invalid("schema_version", "must be " + SCHEMA_VERSION);
        }
    }

    private static void require(Map<String, Object> map, String field, String key) {
        if (isBlank(stringValue(map.get(key)))) {
            throw invalid(field, "is required");
        }
    }

    private static ArgosValidationException invalid(String field, String message) {
        List<Map<String, String>> errors = new ArrayList<>();
        Map<String, String> error = new LinkedHashMap<>();
        error.put("field", field);
        error.put("message", message);
        errors.add(error);
        return new ArgosValidationException("Invalid v2 event: " + field + " " + message, errors);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapValue(Object value) {
        if (value instanceof Map) return (Map<String, Object>) value;
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    private static void copyMap(Map<String, Object> target, Object source) {
        if (source instanceof Map) {
            target.putAll((Map<String, Object>) source);
        }
    }

    private static void putIfNotNull(Map<String, Object> map, String key, Object value) {
        if (value != null) map.put(key, value);
    }

    private static String stringValue(Object value) {
        if (value == null) return null;
        if (value instanceof String) return (String) value;
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (!isBlank(value)) return value;
        }
        return null;
    }

    private static Map<String, Object> parseQuery(String raw) {
        Map<String, Object> query = new LinkedHashMap<>();
        if (isBlank(raw)) return query;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            query.put(decode(key), decode(value));
        }
        return query;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
