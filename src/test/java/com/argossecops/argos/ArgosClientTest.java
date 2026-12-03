package com.argossecops.argos;

import com.argossecops.argos.core.RetryStrategy;
import com.argossecops.argos.exception.ArgosException;
import com.argossecops.argos.exception.ArgosException.ArgosApiException;
import com.argossecops.argos.exception.ArgosException.ArgosAuthenticationException;
import com.argossecops.argos.exception.ArgosException.ArgosCircuitOpenException;
import com.argossecops.argos.exception.ArgosException.ArgosRateLimitException;
import com.argossecops.argos.exception.ArgosException.ArgosValidationException;
import com.argossecops.argos.models.BlockStatus;
import com.argossecops.argos.models.BlocklistEntry;
import com.argossecops.argos.models.Decision;
import com.argossecops.argos.models.Event;
import com.argossecops.argos.support.StrictIngestResponder;
import com.argossecops.argos.support.TestServer;
import com.argossecops.argos.util.JsonHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ArgosClientTest {

    private static final String ENV = "11111111-1111-1111-1111-111111111111";

    private TestServer server;
    private ArgosClient client;

    @BeforeEach
    void setUp() {
        server = new TestServer(req -> TestServer.Resp.json(200, "{}"));
    }

    @AfterEach
    void tearDown() {
        if (client != null) client.close();
        server.close();
    }

    private ArgosConfig.Builder config() {
        return ArgosConfig.builder("test-key")
                .baseUrl(server.baseUrl())
                .environmentId(ENV)
                .syncMode(true)
                .maxRetries(0)
                .retryJitter(false)
                .retryBaseDelay(Duration.ofMillis(1))
                .timeout(Duration.ofSeconds(5));
    }

    private ArgosClient newClient(ArgosConfig cfg) {
        client = new ArgosClient(cfg);
        return client;
    }

    private Map<String, Object> packet(TestServer.Recorded request) {
        return JsonHelper.parseJson(request.body);
    }

    @Test
    void ingestSendsExpectedHeadersAndParsesEvent() {
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(strict);

        Event event = newClient(config().build()).ingest(
                Map.of("event_type", "login", "user_id", "user123"),
                Map.of("externalID", "user123", "client_ip", "203.0.113.7"));

        assertEquals("evt_ok", event.getId());
        assertEquals("ALLOW", event.getSignal());
        assertTrue(event.getDecision().isAllowed());
        assertEquals(0.01, event.getAnomalyScore());
        assertFalse(event.isBlocked());

        TestServer.Recorded req = server.lastRequest();
        assertEquals("POST", req.method);
        assertEquals("/api/v1/ingest", req.path);
        assertEquals("test-key", req.header("X-API-Key"));
        assertEquals("Argos-Java-SDK/1.0.0", req.header("User-Agent"));
        assertEquals("2", req.header("X-Argos-Schema-Version"));
        assertEquals(ENV, req.header("X-Environment-ID"));
        assertEquals("application/json", req.header("Content-Type"));
        assertNull(req.header("Authorization"), "SDK must use X-API-Key, not Authorization");

        Map<String, Object> payload = strict.lastPayload();
        assertEquals(2, ((Number) payload.get("schema_version")).intValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> eventNode = (Map<String, Object>) payload.get("event");
        assertEquals("login", eventNode.get("type"));
        assertEquals("POST", eventNode.get("method"));
        assertEquals("/", eventNode.get("path"));
        @SuppressWarnings("unchecked")
        Map<String, Object> actor = (Map<String, Object>) payload.get("actor");
        assertEquals("203.0.113.7", actor.get("ip"));
        assertEquals("user123", actor.get("user_id"));
    }

    @Test
    void ingestNormalizesMetadata() {
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(strict);

        newClient(config().build()).ingest(
                Map.of("event_type", "login",
                        "actor", Map.of("ip", "198.51.100.4", "user_id", "u-9", "ua", "JUnit")),
                null);

        Map<String, Object> body = packet(server.lastRequest());
        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) body.get("metadata");
        assertEquals("u-9", metadata.get("externalID"));
        assertEquals("198.51.100.4", metadata.get("client_ip"));
        assertEquals(ENV, metadata.get("env_id"));
        assertEquals("JUnit", metadata.get("userAgent"));
        assertNotNull(metadata.get("time"));

        Map<String, Object> payload = strict.lastPayload();
        @SuppressWarnings("unchecked")
        Map<String, Object> actor = (Map<String, Object>) payload.get("actor");
        assertEquals("198.51.100.4", actor.get("ip"));
        assertEquals("u-9", actor.get("user_id"));
        assertEquals("JUnit", actor.get("ua"));
    }

    @Test
    void ingestTreats403BlockVerdictAsEvent() {
        server.respondWith(new StrictIngestResponder().block(true));

        Event event = newClient(config().build()).ingest(Map.of("event_type", "login"),
                Map.of("client_ip", "203.0.113.5"));

        assertEquals("evt_block", event.getId());
        assertTrue(event.isBlocked());
        assertEquals("blocked by policy", event.getDecision().getReason());
        assertEquals("BLOCK", event.getSignal());
    }

    @Test
    void ingestRejectsInvalidEnvironmentId() {
        server.respondWith(req -> TestServer.Resp.json(200, "{}"));
        // MetadataValidator rejects a non-UUID env_id before any HTTP call.
        assertThrows(ArgosValidationException.class, () ->
                newClient(config().build()).ingest(Map.of("event_type", "login"),
                        Map.of("env_id", "not-a-uuid", "client_ip", "203.0.113.5")));
    }

    @Test
    void retriesServerErrorsThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(req -> calls.incrementAndGet() == 1
                ? TestServer.Resp.json(500, "{\"error\":\"boom\"}")
                : strict.apply(req));

        Event event = newClient(config().maxRetries(2).build())
                .ingest(Map.of("event_type", "login"), Map.of("client_ip", "203.0.113.5"));

        assertEquals("evt_ok", event.getId());
        assertEquals(2, calls.get());
    }

    @Test
    void opensCircuitAfterThresholdAndStopsCallingHttp() {
        server.respondWith(req -> TestServer.Resp.json(500, "{\"error\":\"down\"}"));

        ArgosClient c = newClient(config().circuitBreakerThreshold(1).build());
        assertThrows(ArgosApiException.class, () -> c.ingest(Map.of("event_type", "login"),
                Map.of("client_ip", "203.0.113.5")));
        assertEquals(1, server.requestCount());

        assertThrows(ArgosCircuitOpenException.class, () -> c.ingest(Map.of("event_type", "login"),
                Map.of("client_ip", "203.0.113.5")));
        assertEquals(1, server.requestCount(), "open circuit must not issue another HTTP request");
    }

    @Test
    void maps401ToAuthenticationException() {
        server.respondWith(req -> TestServer.Resp.json(401, "{\"error\":\"bad key\"}"));
        assertThrows(ArgosAuthenticationException.class, () ->
                newClient(config().build()).ingest(Map.of("event_type", "login"),
                        Map.of("client_ip", "203.0.113.5")));
    }

    @Test
    void maps429AndHonoursRetryAfter() {
        server.respondWith(req -> new TestServer.Resp(429, "{\"error\":\"slow down\"}",
                Map.of("Retry-After", "2.5")));

        ArgosRateLimitException ex = assertThrows(ArgosRateLimitException.class, () ->
                newClient(config().build()).ingest(Map.of("event_type", "login"),
                        Map.of("client_ip", "203.0.113.5")));
        assertEquals(2.5, ex.getRetryAfter());
        assertEquals(429, ex.getStatusCode());
    }

    @Test
    void blocklistLookupsAreCachedUntilTtlExpires() throws Exception {
        server.respondWith(req -> TestServer.Resp.json(200, "{\"blocked\":true,\"reason\":\"bad ip\"}"));

        ArgosClient c = newClient(config().blocklistCacheTtl(Duration.ofHours(1)).build());
        assertTrue(c.isBlocked("203.0.113.9").blocked);
        assertTrue(c.isBlocked("203.0.113.9").blocked);
        assertEquals(1, server.requestCount(), "second lookup must be served from cache");
        assertEquals("/api/v1/admin/blocklist/ip/check", server.lastRequest().path);
        assertEquals("ip=203.0.113.9", server.lastRequest().query);

        server.respondWith(req -> TestServer.Resp.json(200, "{\"blocked\":true,\"reason\":\"bad ip\"}"));
        ArgosClient expiring = new ArgosClient(config().blocklistCacheTtl(Duration.ofMillis(40)).build());
        try {
            int before = server.requestCount();
            expiring.isBlocked("198.51.100.9");
            Thread.sleep(80);
            expiring.isBlocked("198.51.100.9");
            assertEquals(before + 2, server.requestCount(), "expired entry must be refetched");
        } finally {
            expiring.close();
        }
    }

    @Test
    void checkAccessCombinesIpAndUserBlocks() {
        server.respondWith(req -> {
            if (req.path.contains("/ip/")) return TestServer.Resp.json(200, "{\"blocked\":true,\"reason\":\"ip bad\"}");
            return TestServer.Resp.json(200, "{\"blocked\":true,\"reason\":\"user bad\"}");
        });

        BlockStatus status = newClient(config().build()).checkAccess("203.0.113.9", "user-1");

        assertTrue(status.isBlocked());
        assertTrue(status.isIpBlocked());
        assertTrue(status.isUserBlocked());
        assertTrue(status.getBlockReason().contains("ip bad"));
        assertTrue(status.getBlockReason().contains("user bad"));
    }

    @Test
    void getDecisionUnavailableFailsOpen() {
        server.respondWith(req -> TestServer.Resp.json(500, "{}"));
        Decision decision = newClient(config().build()).getDecision("missing");
        assertTrue(decision.isAllowed());
        assertTrue(decision.getReason().startsWith("decision_unavailable"));
    }

    @Test
    void healthCheckHitsHealthEndpoint() {
        server.respondWith(req -> TestServer.Resp.json(200, "{\"status\":\"ok\"}"));
        assertEquals("ok", newClient(config().build()).healthCheck().get("status"));
        assertEquals("/health", server.lastRequest().path);
    }

    @Test
    void getBlocklistSupportsListAndEnvelopeShapes() {
        server.respondWith(req -> TestServer.Resp.json(200,
                "[{\"id\":\"b1\",\"type\":\"ip\",\"value\":\"203.0.113.1\"}]"));
        List<BlocklistEntry> list = newClient(config().build()).getBlocklist();
        assertEquals(1, list.size());
        assertTrue(list.get(0).isIp());
        assertEquals("203.0.113.1", list.get(0).getValue());

        server.respondWith(req -> TestServer.Resp.json(200,
                "{\"entries\":[{\"id\":\"u1\",\"type\":\"user\",\"value\":\"user-1\"}]}"));
        List<BlocklistEntry> envelope = newClient(config().build()).getBlocklist();
        assertEquals(1, envelope.size());
        assertTrue(envelope.get(0).isUser());
    }

    @Test
    void blockAndUnblockUseAdminEndpoints() {
        server.respondWith(req -> {
            if ("DELETE".equals(req.method)) return new TestServer.Resp(204, "");
            return TestServer.Resp.json(200, "{\"id\":\"entry_1\",\"type\":\"ip\",\"value\":\"203.0.113.1\"}");
        });

        ArgosClient c = newClient(config().build());
        BlocklistEntry entry = c.blockIp("203.0.113.1", ENV, "spam");
        assertEquals("entry_1", entry.getId());
        assertEquals("/api/v1/admin/blocklist", server.lastRequest().path);

        c.unblock("entry_1");
        assertEquals("DELETE", server.lastRequest().method);
        assertEquals("/api/v1/admin/blocklist/entry_1", server.lastRequest().path);
    }

    @Test
    void autoBlockOnBlockAddsIpToBlocklist() {
        StrictIngestResponder strict = new StrictIngestResponder().block(true);
        server.respondWith(req -> {
            if (req.path.equals("/api/v1/ingest")) {
                return strict.apply(req);
            }
            return TestServer.Resp.json(200, "{\"id\":\"blk\",\"type\":\"ip\",\"value\":\"203.0.113.5\"}");
        });

        ArgosClient c = newClient(config().autoBlockOnBlock(true).build());
        Event event = c.ingest(Map.of("event_type", "login"),
                Map.of("client_ip", "203.0.113.5", "externalID", "u1"));

        assertTrue(event.isBlocked());
        assertEquals("POST", server.lastRequest().method);
        assertEquals("/api/v1/admin/blocklist", server.lastRequest().path);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = JsonHelper.parseJson(server.lastRequest().body);
        assertEquals("ip", body.get("type"));
        assertEquals("203.0.113.5", body.get("value"));
    }

    @Test
    void queueFlushesInBackgroundAndRequeuesOnFailure() {
        AtomicInteger batchCalls = new AtomicInteger();
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(req -> {
            if (req.path.equals("/api/v1/ingest/batch")) {
                if (batchCalls.incrementAndGet() == 1) return TestServer.Resp.json(500, "{}");
                return strict.apply(req);
            }
            return TestServer.Resp.json(200, "{}");
        });

        ArgosClient c = newClient(config().syncMode(false).flushInterval(Duration.ZERO).build());
        c.queueEvent(Map.of("event_type", "nav"), Map.of("client_ip", "203.0.113.5"));
        c.queueEvent(Map.of("event_type", "click"), Map.of("client_ip", "203.0.113.5"));

        List<Event> failed = c.flushQueue();
        assertTrue(failed.isEmpty());
        assertEquals(1, batchCalls.get());

        // The batch was requeued rather than dropped.
        List<Event> retried = c.flushQueue();
        assertEquals(2, retried.size());
        assertEquals("batch_0", retried.get(0).getId());
        assertEquals("batch_1", retried.get(1).getId());
        assertEquals(2, batchCalls.get());
        assertEquals(2, strict.lastBatch().size());
    }

    @Test
    void closeDrainsQueuedEvents() {
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(strict);
        ArgosClient c = new ArgosClient(config().syncMode(false).flushInterval(Duration.ZERO).build());
        c.queueEvent(Map.of("event_type", "nav"), Map.of("client_ip", "203.0.113.5"));
        c.close();
        client = null;

        assertEquals(1, server.requestCount());
        assertEquals("/api/v1/ingest/batch", server.lastRequest().path);
        assertEquals(1, strict.lastBatch().size());
    }

    @Test
    void initializeDetectsEnvironmentId() {
        server.respondWith(req -> TestServer.Resp.json(200, "{\"environment_id\":\"" + ENV + "\"}"));
        ArgosClient c = new ArgosClient(config().environmentId("").build());
        client = c;
        assertEquals(ENV, c.getEnvironmentId());
        assertEquals("/api/v1/me", server.lastRequest().path);
    }

    @Test
    void initializeFailureIsNonFatal() {
        server.respondWith(req -> TestServer.Resp.json(500, "{}"));
        ArgosClient c = new ArgosClient(config().environmentId("").build());
        client = c;
        assertTrue(c.getEnvironmentId() == null || c.getEnvironmentId().isEmpty());
    }

    @Test
    void ingestBatchReturnsAcceptedEventsAndFillsMetadata() {
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(strict);
        List<Map<String, Object>> payloads = new ArrayList<>();
        payloads.add(Map.of("event_type", "a", "ip_address", "203.0.113.5"));
        payloads.add(Map.of("event_type", "b", "ip_address", "203.0.113.5"));

        List<Event> events = newClient(config().build()).ingestBatch(payloads, null);

        assertEquals(2, events.size());
        assertEquals("batch_0", events.get(0).getId());
        assertEquals("ACCEPTED", events.get(0).getSignal());
        assertEquals("/api/v1/ingest/batch", server.lastRequest().path);
        assertEquals(2, strict.lastBatch().size());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = JsonHelper.parseJson(server.lastRequest().body);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> packets = (List<Map<String, Object>>) body.get("events");
        assertEquals(2, packets.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) packets.get(0).get("metadata");
        assertEquals("anonymous", metadata.get("externalID"));
        assertEquals(ENV, metadata.get("env_id"));
    }

    @Test
    void syncModeQueueEventIngestsImmediately() {
        server.respondWith(new StrictIngestResponder());
        assertDoesNotThrow(() -> newClient(config().build())
                .queueEvent(Map.of("event_type", "nav"), Map.of("client_ip", "203.0.113.5")));
        assertEquals("/api/v1/ingest", server.lastRequest().path);
    }

    @Test
    void unexpectedJsonShapeThrowsArgosException() {
        server.respondWith(req -> TestServer.Resp.json(200, "[1,2,3]"));
        assertThrows(ArgosException.class, () -> newClient(config().build()).healthCheck());
    }

    @Test
    void flatEventIsNormalisedIntoV2WithSensibleDefaults() {
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(strict);

        newClient(config().build()).ingest(
                Map.of("event_type", "login", "user_id", "u-1", "body", "{\"ok\":true}", "query", "page=2&sort=asc"),
                Map.of("client_ip", "203.0.113.11"));

        Map<String, Object> payload = strict.lastPayload();
        assertEquals(2, ((Number) payload.get("schema_version")).intValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> event = (Map<String, Object>) payload.get("event");
        assertEquals("login", event.get("type"));
        assertEquals("POST", event.get("method"));
        assertEquals("/", event.get("path"));
        assertNotNull(event.get("timestamp"));
        @SuppressWarnings("unchecked")
        Map<String, Object> actor = (Map<String, Object>) payload.get("actor");
        assertEquals("203.0.113.11", actor.get("ip"));
        assertEquals("u-1", actor.get("user_id"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) payload.get("data");
        assertEquals("{\"ok\":true}", data.get("body"));
        assertEquals("json", data.get("body_encoding"));
        @SuppressWarnings("unchecked")
        Map<String, Object> query = (Map<String, Object>) data.get("query");
        assertEquals("2", query.get("page"));
        assertEquals("asc", query.get("sort"));
    }

    @Test
    void nestedV2PayloadIsPreserved() {
        StrictIngestResponder strict = new StrictIngestResponder();
        server.respondWith(strict);

        Map<String, Object> nested = Map.of(
                "schema_version", 2,
                "event", Map.of("type", "login", "method", "GET", "path", "/api/login",
                        "timestamp", "2026-12-03T10:15:30Z"),
                "actor", Map.of("ip", "198.51.100.8", "user_id", "u-2"),
                "data", Map.of("query", Map.of("next", "/home"), "headers", Map.of("accept", "*/*")));

        newClient(config().build()).ingest(nested, null);

        Map<String, Object> payload = strict.lastPayload();
        @SuppressWarnings("unchecked")
        Map<String, Object> event = (Map<String, Object>) payload.get("event");
        assertEquals("GET", event.get("method"));
        assertEquals("/api/login", event.get("path"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) payload.get("data");
        @SuppressWarnings("unchecked")
        Map<String, Object> query = (Map<String, Object>) data.get("query");
        assertEquals("/home", query.get("next"));
    }

    @Test
    void missingEventTypeIsRejectedClientSide() {
        ArgosValidationException ex = assertThrows(ArgosValidationException.class, () ->
                newClient(config().build()).ingest(Map.of("path", "/x"),
                        Map.of("client_ip", "203.0.113.5")));
        assertTrue(ex.getMessage().contains("event.type"));
        assertEquals(0, server.requestCount(), "invalid event must not reach the network");
    }

    @Test
    void missingActorIpIsRejectedClientSide() {
        ArgosValidationException ex = assertThrows(ArgosValidationException.class, () ->
                newClient(config().build()).ingest(Map.of("event_type", "login"),
                        Map.of("externalID", "u-1")));
        assertTrue(ex.getMessage().contains("actor.ip"));
        assertEquals(0, server.requestCount(), "invalid event must not reach the network");
    }

    @Test
    void server400SurfacesAsApiException() {
        server.respondWith(req -> TestServer.Resp.json(400, "{\"error\":\"event.type is required\"}"));
        ArgosApiException ex = assertThrows(ArgosApiException.class, () ->
                newClient(config().build()).ingest(Map.of("event_type", "login"),
                        Map.of("client_ip", "203.0.113.5")));
        assertEquals(400, ex.getStatusCode());
        assertTrue(ex.getResponse().contains("event.type"));
    }

    @Test
    void batchRejectsInvalidEventBeforeNetwork() {
        List<Map<String, Object>> payloads = new ArrayList<>();
        payloads.add(Map.of("event_type", "a", "ip_address", "203.0.113.5"));
        payloads.add(Map.of("path", "/missing-type"));
        assertThrows(ArgosValidationException.class, () ->
                newClient(config().build()).ingestBatch(payloads, null));
        assertEquals(0, server.requestCount());
    }

    @Test
    void omitsEnvironmentHeaderWhenDetectionFailed() {
        server.respondWith(req -> req.path.equals("/api/v1/me")
                ? TestServer.Resp.json(500, "{}")
                : TestServer.Resp.json(200, "{\"event_id\":\"e\",\"verdict\":\"ALLOW\"}"));

        ArgosClient c = newClient(config().environmentId("").build());
        c.ingest(Map.of("event_type", "login"), Map.of("client_ip", "203.0.113.5"));

        assertNull(server.lastRequest().header("X-Environment-ID"));
    }

    @Test
    void retryStrategyNoneProducesNoDelay() {
        assertEquals(0, new com.argossecops.argos.core.RetryCalculator(
                RetryStrategy.NONE, Duration.ofMillis(100), Duration.ofSeconds(1), false)
                .calculateDelay(3).toMillis());
    }
}
