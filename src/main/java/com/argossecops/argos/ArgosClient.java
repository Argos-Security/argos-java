package com.argossecops.argos;

import com.argossecops.argos.core.CircuitBreaker;
import com.argossecops.argos.core.RetryCalculator;
import com.argossecops.argos.exception.ArgosException;
import com.argossecops.argos.exception.ArgosException.*;
import com.argossecops.argos.models.*;
import com.argossecops.argos.util.JsonHelper;
import com.argossecops.argos.validation.MetadataValidator;
import com.argossecops.argos.validation.SpecValidator;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Main client for interacting with the Argos security API.
 */
public class ArgosClient implements AutoCloseable {
    private static final Logger logger = Logger.getLogger(ArgosClient.class.getName());
    private static final String SDK_VERSION = "1.0.0";
    private static final String SCHEMA_VERSION = "2";

    private final ArgosConfig config;
    private final HttpClient httpClient;
    private final CircuitBreaker circuitBreaker;
    private final RetryCalculator retryCalculator;
    private final SpecValidator specValidator;
    
    private final List<Map<String, Object>> eventQueue = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler;
    
    private final Map<String, CacheEntry> blockCache = new ConcurrentHashMap<>();
    private String environmentId;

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

        this.specValidator = new SpecValidator(config.getBaseUrl(), config.getApiKey(), this.httpClient);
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
        specValidator.initialize();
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

    public Event ingest(Map<String, Object> payload, Map<String, String> metadata) {
        Map<String, Object> packet = preparePacket(payload, metadata);
        MetadataValidator.validateMetadata((Map<String, String>) packet.get("metadata"));

        Map<String, Object> response = request("POST", "/api/v1/ingest", packet);
        Event event = Event.fromResponse(response);
        event.setPayload(payload);

        if (config.isAutoBlockOnBlock() && event.isBlocked()) {
            handleAutoBlock((Map<String, String>) packet.get("metadata"), event.getVerdict());
        }

        return event;
    }

    public List<Event> ingestBatch(List<Map<String, Object>> payloads, List<Map<String, String>> metadata) {
        List<Map<String, Object>> events = new ArrayList<>();
        for (int i = 0; i < payloads.size(); i++) {
            Map<String, String> m = (metadata != null && i < metadata.size()) ? metadata.get(i) : null;
            Map<String, Object> packet = preparePacket(payloads.get(i), m);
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
                if (i < payloads.size()) e.setPayload(payloads.get(i));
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
        if (eventQueue.size() >= config.getQueueSize()) {
            logger.warning("Argos: Event queue full, dropping oldest event");
            eventQueue.remove(0);
        }
        Map<String, Object> item = new HashMap<>();
        item.put("payload", payload);
        item.put("metadata", metadata);
        eventQueue.add(item);
        logger.fine("Argos: Event queued (Queue size: " + eventQueue.size() + ")");
    }

    public List<Event> flushQueue() {
        if (eventQueue.isEmpty()) return Collections.emptyList();

        List<Map<String, Object>> batch = new ArrayList<>();
        int count = Math.min(eventQueue.size(), config.getBatchSize());
        for (int i = 0; i < count; i++) {
            batch.add(eventQueue.remove(0));
        }

        List<Map<String, Object>> payloads = new ArrayList<>();
        List<Map<String, String>> metadata = new ArrayList<>();
        for (Map<String, Object> item : batch) {
            payloads.add((Map<String, Object>) item.get("payload"));
            metadata.add((Map<String, String>) item.get("metadata"));
        }

        try {
            return ingestBatch(payloads, metadata);
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Argos: Failed to flush queue", e);
            return Collections.emptyList();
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
        Map<String, Object> response = request("GET", "/api/v1/admin/blocklist", null);
        // Assuming response is a map with a list, or adjust if API returns list directly
        // The request method currently returns Map, so we might need to handle this.
        return Collections.emptyList(); // Placeholder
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
            flushQueue();
        }
    }

    private Map<String, Object> request(String method, String endpoint, Map<String, Object> body) {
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
                
                if (environmentId != null) {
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
                    return JsonHelper.parseJson(response.body());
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
        
        if (m.get("env_id") == null && environmentId != null) {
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

        validateSpecLocally(payload, m);

        Map<String, Object> packet = new HashMap<>();
        packet.put("payload", payload);
        packet.put("metadata", m);
        return packet;
    }

    @SuppressWarnings("unchecked")
    private void validateSpecLocally(Map<String, Object> payload, Map<String, String> metadata) {
        if (this.specValidator == null) {
            return;
        }

        String method = "";
        String path = "";
        String body = null;
        Map<String, String> headers = new HashMap<>();
        Map<String, String> query = new HashMap<>();

        if (payload.get("event") instanceof Map) {
            Map<String, Object> event = (Map<String, Object>) payload.get("event");
            if (event.get("method") instanceof String) {
                method = (String) event.get("method");
            }
            if (event.get("path") instanceof String) {
                path = (String) event.get("path");
            }
        }

        if (payload.get("data") instanceof Map) {
            Map<String, Object> data = (Map<String, Object>) payload.get("data");
            if (data.get("headers") instanceof Map) {
                Map<String, Object> h = (Map<String, Object>) data.get("headers");
                for (Map.Entry<String, Object> entry : h.entrySet()) {
                    if (entry.getValue() != null) {
                        headers.put(entry.getKey(), entry.getValue().toString());
                    }
                }
            }
            if (data.get("query") instanceof Map) {
                Map<String, Object> q = (Map<String, Object>) data.get("query");
                for (Map.Entry<String, Object> entry : q.entrySet()) {
                    if (entry.getValue() != null) {
                        query.put(entry.getKey(), entry.getValue().toString());
                    }
                }
            }
            if (data.get("body") instanceof String) {
                body = (String) data.get("body");
            }
        }

        if (!method.isEmpty() && !path.isEmpty()) {
            try {
                Map<String, Object> res = this.specValidator.validate(method, path, headers, query, body);
                if (res != null) {
                    metadata.put("sdk_validation", JsonHelper.toJson(res));
                    logger.info(String.format("[Argos-SDK] Event validated locally: valid=%b route_matched=%b",
                            res.get("valid"), res.get("route_matched")));
                }
            } catch (Exception e) {
                logger.log(Level.WARNING, "[Argos-SDK] Event local validation failed", e);
            }
        }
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
