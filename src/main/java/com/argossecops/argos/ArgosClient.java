package com.argossecops.argos;

import com.argossecops.argos.core.CircuitBreaker;
import com.argossecops.argos.core.RetryCalculator;
import com.argossecops.argos.exception.ArgosException;
import com.argossecops.argos.exception.ArgosException.*;
import com.argossecops.argos.models.*;
import com.argossecops.argos.util.EventNormalizer;
import com.argossecops.argos.util.JsonHelper;
import com.argossecops.argos.validation.MetadataValidator;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Main client for interacting with the Argos security API.
 */
@SuppressWarnings("unchecked")
public class ArgosClient implements AutoCloseable {
    private static final Logger logger = Logger.getLogger(ArgosClient.class.getName());
    private static final String SDK_VERSION = "1.0.0";
    private static final String SCHEMA_VERSION = "2";

    private final ArgosConfig config;
    private final HttpClient httpClient;
    private final CircuitBreaker circuitBreaker;
    private final RetryCalculator retryCalculator;
    
    private final Queue<Map<String, Object>> eventQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger eventQueueSize = new AtomicInteger();
    private final ScheduledExecutorService scheduler;
    
    private final Map<String, CacheEntry> blockCache = new ConcurrentHashMap<>();
    private String environmentId;

    @SuppressWarnings("this-escape")
    public ArgosClient(ArgosConfig config) {
        this.config = config;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(config.getTimeout())
                .build();
        
        this.circuitBreaker = new CircuitBreaker(
                config.getCircuitBreakerThreshold(),
                config.getCircuitBreakerTimeout().toMillis()
        );
        
        this.retryCalculator = new RetryCalculator(
                config.getRetryStrategy(),
                config.getRetryBaseDelay(),
                config.getRetryMaxDelay(),
                config.isRetryJitter()
        );

        this.environmentId = config.getEnvironmentId();

        if (!config.isSyncMode() && config.getFlushInterval().toMillis() > 0) {
            this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ArgosBackgroundWorker");
                t.setDaemon(true);
                return t;
            });
            this.scheduler.scheduleAtFixedRate(this::flushQueue, 
                    config.getFlushInterval().toMillis(), 
                    config.getFlushInterval().toMillis(), 
                    TimeUnit.MILLISECONDS);
            logger.fine("Argos background worker started");
        } else {
            this.scheduler = null;
        }

        if (this.environmentId == null || this.environmentId.isEmpty()) {
            initialize();
        }
    }

    public static ArgosClient create(String apiKey) {
        return new ArgosClient(ArgosConfig.builder(apiKey).build());
    }

    public void initialize() {
        try {
            Map<String, Object> response = request("GET", "/api/v1/me", null);
            String detectedEnvId = (String) response.get("environment_id");
            if (detectedEnvId != null && !detectedEnvId.isEmpty()) {
                this.environmentId = detectedEnvId;
                logger.info("Argos: Auto-detected environmentId: " + this.environmentId);
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "Argos: Could not auto-detect environmentId", e);
        }
    }

    public String getEnvironmentId() {
        return environmentId;
    }

    /** Exposes the effective configuration (used by middleware and tests). */
    public ArgosConfig getConfig() {
        return config;
    }

    public Event ingest(Map<String, Object> payload, Map<String, String> metadata) {
        Map<String, Object> normalized = EventNormalizer.normalizePayload(payload, metadata);
        Map<String, Object> packet = preparePacket(normalized, metadata);
        MetadataValidator.validateMetadata((Map<String, String>) packet.get("metadata"));

        Map<String, Object> response = request("POST", "/api/v1/ingest", packet);
        Event event = Event.fromResponse(response);
        event.setPayload(normalized);

        if (config.isAutoBlockOnBlock() && event.isBlocked()) {
            handleAutoBlock((Map<String, String>) packet.get("metadata"), event.getVerdict());
        }

        return event;
    }

    public List<Event> ingestBatch(List<Map<String, Object>> payloads, List<Map<String, String>> metadata) {
        List<Map<String, Object>> events = new ArrayList<>();
        List<Map<String, Object>> normalizedPayloads = new ArrayList<>();
        for (int i = 0; i < payloads.size(); i++) {
            Map<String, String> m = (metadata != null && i < metadata.size()) ? metadata.get(i) : null;
            Map<String, Object> normalized = EventNormalizer.normalizePayload(payloads.get(i), m);
            normalizedPayloads.add(normalized);
            Map<String, Object> packet = preparePacket(normalized, m);
            MetadataValidator.validateMetadata((Map<String, String>) packet.get("metadata"));
            events.add(packet);
        }

        Map<String, Object> batchData = new HashMap<>();
        batchData.put("events", events);

        Map<String, Object> response = request("POST", "/api/v1/ingest/batch", batchData);
        
        List<Event> result = new ArrayList<>();
        Object eventIdsObj = response.get("event_ids");
        if (eventIdsObj instanceof List) {
            List<String> eventIds = (List<String>) eventIdsObj;
            for (int i = 0; i < eventIds.size(); i++) {
                Event e = new Event(eventIds.get(i), null, null, null, "ACCEPTED", null, null);
                if (i < normalizedPayloads.size()) e.setPayload(normalizedPayloads.get(i));
                result.add(e);
            }
        }
        return result;
    }

    public void queueEvent(Map<String, Object> payload, Map<String, String> metadata) {
        if (config.isSyncMode()) {
            ingest(payload, metadata);
            return;
        }
        while (eventQueueSize.get() >= config.getQueueSize()) {
            if (eventQueue.poll() == null) {
                break;
            }
            eventQueueSize.decrementAndGet();
            logger.warning("Argos: Event queue full, dropping oldest event");
        }
        Map<String, Object> item = new HashMap<>();
        item.put("payload", payload);
        item.put("metadata", metadata);
        eventQueue.add(item);
        eventQueueSize.incrementAndGet();
        logger.fine("Argos: Event queued (Queue size: " + eventQueueSize.get() + ")");
    }

    public List<Event> flushQueue() {
        if (eventQueue.isEmpty()) return Collections.emptyList();

        List<Map<String, Object>> batch = new ArrayList<>();
        int count = Math.min(eventQueueSize.get(), config.getBatchSize());
        for (int i = 0; i < count; i++) {
            Map<String, Object> item = eventQueue.poll();
            if (item == null) break;
            eventQueueSize.decrementAndGet();
            batch.add(item);
        }
        if (batch.isEmpty()) return Collections.emptyList();

        List<Map<String, Object>> payloads = new ArrayList<>();
        List<Map<String, String>> metadata = new ArrayList<>();
        for (Map<String, Object> item : batch) {
            payloads.add((Map<String, Object>) item.get("payload"));
            metadata.add((Map<String, String>) item.get("metadata"));
        }

        try {
            return ingestBatch(payloads, metadata);
        } catch (Exception e) {
            // Do not lose events on a transient failure: put the batch back so
            // the next flush (or close()) can retry it. The queue size bound is
            // enforced by queueEvent(), so re-queueing the same batch is safe.
            requeue(batch);
            logger.log(Level.SEVERE, "Argos: Failed to flush queue; events re-queued for retry", e);
            return Collections.emptyList();
        }
    }

    private void requeue(List<Map<String, Object>> batch) {
        for (Map<String, Object> item : batch) {
            eventQueue.add(item);
            eventQueueSize.incrementAndGet();
        }
    }

    public Decision getDecision(String eventId) {
        if (eventId == null || eventId.isEmpty()) {
            return new Decision(Decision.VERDICT_ALLOW, "no_event_id");
        }
        try {
            Map<String, Object> response = request("GET", "/api/v1/events/" + eventId + "/decision", null);
            return new Decision((String) response.get("verdict"), (String) response.get("reason"));
        } catch (Exception e) {
            return new Decision(Decision.VERDICT_ALLOW, "decision_unavailable: " + e.getMessage());
        }
    }

    public BlockCheckResult isBlocked(String ip) {
        String cacheKey = "ip:" + ip;
        CacheEntry cached = blockCache.get(cacheKey);
        if (cached != null && !cached.isExpired()) {
            return new BlockCheckResult(cached.blocked, cached.reason);
        }

        try {
            Map<String, Object> response = request("GET", "/api/v1/admin/blocklist/ip/check?ip=" + ip, null);
            boolean blocked = (Boolean) response.getOrDefault("blocked", false);
            String reason = (String) response.getOrDefault("reason", "");
            blockCache.put(cacheKey, new CacheEntry(blocked, reason, config.getBlocklistCacheTtl()));
            return new BlockCheckResult(blocked, reason);
        } catch (Exception e) {
            return new BlockCheckResult(false, "check_failed: " + e.getMessage());
        }
    }

    public BlockCheckResult isUserBlocked(String userId) {
        String cacheKey = "user:" + userId;
        CacheEntry cached = blockCache.get(cacheKey);
        if (cached != null && !cached.isExpired()) {
            return new BlockCheckResult(cached.blocked, cached.reason);
        }

        try {
            Map<String, Object> response = request("GET", "/api/v1/admin/blocklist/user/check?user_id=" + userId, null);
            boolean blocked = (Boolean) response.getOrDefault("blocked", false);
            String reason = (String) response.getOrDefault("reason", "");
            blockCache.put(cacheKey, new CacheEntry(blocked, reason, config.getBlocklistCacheTtl()));
            return new BlockCheckResult(blocked, reason);
        } catch (Exception e) {
            return new BlockCheckResult(false, "check_failed: " + e.getMessage());
        }
    }

    public BlockStatus checkAccess(String ip, String userId) {
        BlockStatus status = new BlockStatus();
        if (ip != null && !ip.isEmpty()) {
            BlockCheckResult res = isBlocked(ip);
            status.setIpBlocked(res.blocked);
            status.setIpReason(res.reason);
            if (res.blocked) {
                status.setBlocked(true);
                status.setBlockReason(res.reason);
            }
        }
        if (userId != null && !userId.isEmpty()) {
            BlockCheckResult res = isUserBlocked(userId);
            status.setUserBlocked(res.blocked);
            status.setUserReason(res.reason);
            if (res.blocked) {
                status.setBlocked(true);
                if (status.getBlockReason() == null || status.getBlockReason().isEmpty()) {
                    status.setBlockReason(res.reason);
                } else {
                    status.setBlockReason(status.getBlockReason() + "; " + res.reason);
                }
            }
        }
        return status;
    }

    public List<BlocklistEntry> getBlocklist() {
        Object response = requestValue("GET", "/api/v1/admin/blocklist", null);
        List<Object> entries = null;

        if (response instanceof List) {
            entries = (List<Object>) response;
        } else if (response instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) response;
            for (String key : List.of("entries", "items", "data", "blocklist")) {
                Object candidate = map.get(key);
                if (candidate instanceof List) {
                    entries = (List<Object>) candidate;
                    break;
                }
            }
        }

        if (entries == null) return Collections.emptyList();

        List<BlocklistEntry> result = new ArrayList<>();
        for (Object entry : entries) {
            if (entry instanceof Map) {
                BlocklistEntry parsed = BlocklistEntry.fromMap((Map<String, Object>) entry);
                if (parsed != null) result.add(parsed);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public BlocklistEntry blockIp(String ip, String environmentId, String reason) {
        Map<String, Object> data = new HashMap<>();
        data.put("type", "ip");
        data.put("value", ip);
        data.put("environment_id", environmentId);
        if (reason != null) data.put("reason", reason);

        Map<String, Object> response = request("POST", "/api/v1/admin/blocklist", data);
        return BlocklistEntry.fromMap(response);
    }

    public BlocklistEntry blockUser(String userId, String environmentId, String reason) {
        Map<String, Object> data = new HashMap<>();
        data.put("type", "user");
        data.put("value", userId);
        data.put("environment_id", environmentId);
        if (reason != null) data.put("reason", reason);

        Map<String, Object> response = request("POST", "/api/v1/admin/blocklist", data);
        return BlocklistEntry.fromMap(response);
    }

    public void unblock(String entryId) {
        request("DELETE", "/api/v1/admin/blocklist/" + entryId, null);
    }

    public Map<String, Object> healthCheck() {
        return request("GET", "/health", null);
    }

    @Override
    public void close() {
        if (scheduler != null) {
            scheduler.shutdown();
            try {
                if (!scheduler.awaitTermination(2, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduler.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        if (!eventQueue.isEmpty()) {
            // Best-effort drain. Failures re-queue events, so allow a few
            // attempts before giving up (bounded; no unbounded blocking).
            for (int attempt = 0; attempt < 3 && !eventQueue.isEmpty(); attempt++) {
                flushQueue();
            }
        }
    }

    private Map<String, Object> request(String method, String endpoint, Map<String, Object> body) {
        Object value = requestValue(method, endpoint, body);
        if (value instanceof Map) {
            return (Map<String, Object>) value;
        }
        throw new ArgosException("Unexpected non-object JSON response from " + endpoint);
    }

    private Object requestValue(String method, String endpoint, Map<String, Object> body) {
        if (circuitBreaker.isOpen()) {
            throw new ArgosCircuitOpenException("Circuit breaker is open. Too many recent failures.");
        }

        String url = config.getBaseUrl() + endpoint;
        Exception lastError = null;

        for (int attempt = 0; attempt <= config.getMaxRetries(); attempt++) {
            try {
                HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .header("Content-Type", "application/json")
                        .header("X-API-Key", config.getApiKey())
                        .header("User-Agent", "Argos-Java-SDK/" + SDK_VERSION)
                        .header("X-Argos-Schema-Version", SCHEMA_VERSION);
                
                if (environmentId != null && !environmentId.isEmpty()) {
                    reqBuilder.header("X-Environment-ID", environmentId);
                }

                if ("POST".equalsIgnoreCase(method)) {
                    reqBuilder.POST(HttpRequest.BodyPublishers.ofString(JsonHelper.toJson(body)));
                } else if ("DELETE".equalsIgnoreCase(method)) {
                    reqBuilder.DELETE();
                } else {
                    reqBuilder.GET();
                }

                HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
                
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    circuitBreaker.recordSuccess();
                    String responseBody = response.body();
                    return responseBody == null || responseBody.isBlank()
                            ? Collections.emptyMap()
                            : JsonHelper.parse(responseBody);
                }

                // Handle 403 as valid security response for ingest
                if (response.statusCode() == 403 && "/api/v1/ingest".equals(endpoint)) {
                    Map<String, Object> data = JsonHelper.parseJson(response.body());
                    if (data.containsKey("event_id") || data.containsKey("id")) {
                        circuitBreaker.recordSuccess();
                        return data;
                    }
                }

                circuitBreaker.recordFailure();

                if (response.statusCode() == 401) {
                    throw new ArgosAuthenticationException("Invalid API key", response.statusCode(), response.body());
                } else if (response.statusCode() == 429) {
                    double retryAfter = 60.0;
                    Optional<String> ra = response.headers().firstValue("Retry-After");
                    if (ra.isPresent()) {
                        try { retryAfter = Double.parseDouble(ra.get()); } catch (NumberFormatException ignored) {}
                    }
                    throw new ArgosRateLimitException("Rate limit exceeded", response.statusCode(), response.body(), retryAfter);
                } else if (response.statusCode() >= 500) {
                    logger.severe("Argos: Server error " + response.statusCode() + ": " + response.body());
                    lastError = new ArgosApiException("Server error: " + response.statusCode(), response.statusCode(), response.body());
                    if (attempt < config.getMaxRetries()) {
                        Thread.sleep(retryCalculator.calculateDelay(attempt + 1).toMillis());
                        continue;
                    }
                } else {
                    logger.warning("Argos: API error " + response.statusCode() + ": " + response.body());
                    throw new ArgosApiException("API error: " + response.statusCode(), response.statusCode(), response.body());
                }
            } catch (IOException | InterruptedException e) {
                lastError = e;
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                if (attempt < config.getMaxRetries()) {
                    try { Thread.sleep(retryCalculator.calculateDelay(attempt + 1).toMillis()); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    continue;
                }
                circuitBreaker.recordFailure();
            }
        }
        
        if (lastError instanceof ArgosException) throw (ArgosException) lastError;
        throw new ArgosException("Request failed: " + (lastError != null ? lastError.getMessage() : "unknown"), lastError);
    }

    private Map<String, Object> preparePacket(Map<String, Object> payload, Map<String, String> metadata) {
        Map<String, String> m = metadata != null ? new HashMap<>(metadata) : new HashMap<>();
        
        if (m.get("env_id") == null && environmentId != null && !environmentId.isEmpty()) {
            m.put("env_id", environmentId);
        }

        if (m.get("client_ip") == null) {
            if (m.get("ipAddress") != null) {
                m.put("client_ip", m.get("ipAddress"));
            } else if (payload.get("ip_address") != null) {
                m.put("client_ip", (String) payload.get("ip_address"));
            } else if (payload.get("actor") instanceof Map) {
                Map<String, Object> actor = (Map<String, Object>) payload.get("actor");
                if (actor.get("ip") != null) m.put("client_ip", (String) actor.get("ip"));
            }
        }

        if (m.get("externalID") == null && m.get("external_id") == null) {
            String userId = (String) payload.get("user_id");
            if (userId == null && payload.get("actor") instanceof Map) {
                userId = (String) ((Map<String, Object>) payload.get("actor")).get("user_id");
            }
            m.put("externalID", userId != null ? userId : "anonymous");
        }

        if (m.get("userAgent") == null) {
            if (m.get("user_agent") != null) {
                m.put("userAgent", m.get("user_agent"));
            } else if (payload.get("actor") instanceof Map) {
                Map<String, Object> actor = (Map<String, Object>) payload.get("actor");
                if (actor.get("ua") != null) m.put("userAgent", (String) actor.get("ua"));
            }
        }
        
        if (m.get("time") == null) {
            if (payload.get("event") instanceof Map) {
                Map<String, Object> event = (Map<String, Object>) payload.get("event");
                if (event.get("timestamp") != null) m.put("time", (String) event.get("timestamp"));
            }
            if (m.get("time") == null) {
                m.put("time", java.time.Instant.now().toString());
            }
        }

        Map<String, Object> packet = new HashMap<>();
        packet.put("payload", payload);
        packet.put("metadata", m);
        return packet;
    }

    private void handleAutoBlock(Map<String, String> metadata, String verdict) {
        String clientIp = metadata.get("client_ip");
        String envId = metadata.get("env_id");
        
        logger.fine("Argos: handleAutoBlock triggered for verdict: " + verdict + " (IP: " + clientIp + ", Env: " + envId + ")");
        
        if (clientIp != null && envId != null) {
            try {
                blockIp(clientIp, envId, "auto_blocked: " + verdict + " verdict");
                logger.info("Argos: Successfully auto-blocked IP " + clientIp);
            } catch (Exception e) {
                logger.log(Level.WARNING, "Argos: Auto-block request failed for IP " + clientIp, e);
            }
        } else {
            logger.warning("Argos: Auto-block skipped: missing client_ip or env_id in metadata");
        }
    }

    private static class CacheEntry {
        final boolean blocked;
        final String reason;
        final long expiresAt;

        CacheEntry(boolean blocked, String reason, Duration ttl) {
            this.blocked = blocked;
            this.reason = reason;
            this.expiresAt = System.currentTimeMillis() + ttl.toMillis();
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAt;
        }
    }

    public static class BlockCheckResult {
        public final boolean blocked;
        public final String reason;
        public BlockCheckResult(boolean blocked, String reason) {
            this.blocked = blocked;
            this.reason = reason;
        }
    }
}
