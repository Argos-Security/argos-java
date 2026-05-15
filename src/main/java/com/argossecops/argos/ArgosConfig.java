package com.argossecops.argos;

import com.argossecops.argos.core.RetryStrategy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Configuration for the Argos client.
 */
public class ArgosConfig {
    private final String apiKey;
    private final String baseUrl;
    private final Duration timeout;
    private final int maxRetries;
    private final RetryStrategy retryStrategy;
    private final Duration retryBaseDelay;
    private final Duration retryMaxDelay;
    private final boolean retryJitter;
    private final int circuitBreakerThreshold;
    private final Duration circuitBreakerTimeout;
    private final int queueSize;
    private final Duration flushInterval;
    private final int batchSize;
    private final boolean autoBlockOnBlock;
    private final Duration autoBlockTtl;
    private final List<String> trustedProxies;
    private final String environmentId;
    private final Duration blocklistCacheTtl;
    private final boolean syncMode;

    private ArgosConfig(Builder builder) {
        this.apiKey = builder.apiKey;
        this.baseUrl = builder.baseUrl;
        this.timeout = builder.timeout;
        this.maxRetries = builder.maxRetries;
        this.retryStrategy = builder.retryStrategy;
        this.retryBaseDelay = builder.retryBaseDelay;
        this.retryMaxDelay = builder.retryMaxDelay;
        this.retryJitter = builder.retryJitter;
        this.circuitBreakerThreshold = builder.circuitBreakerThreshold;
        this.circuitBreakerTimeout = builder.circuitBreakerTimeout;
        this.queueSize = builder.queueSize;
        this.flushInterval = builder.flushInterval;
        this.batchSize = builder.batchSize;
        this.autoBlockOnBlock = builder.autoBlockOnBlock;
        this.autoBlockTtl = builder.autoBlockTtl;
        this.trustedProxies = Collections.unmodifiableList(new ArrayList<>(builder.trustedProxies));
        this.environmentId = builder.environmentId;
        this.blocklistCacheTtl = builder.blocklistCacheTtl;
        this.syncMode = builder.syncMode;
    }

    public static Builder builder(String apiKey) {
        return new Builder(apiKey);
    }

    // Getters
    public String getApiKey() { return apiKey; }
    public String getBaseUrl() { return baseUrl; }
    public Duration getTimeout() { return timeout; }
    public int getMaxRetries() { return maxRetries; }
    public RetryStrategy getRetryStrategy() { return retryStrategy; }
    public Duration getRetryBaseDelay() { return retryBaseDelay; }
    public Duration getRetryMaxDelay() { return retryMaxDelay; }
    public boolean isRetryJitter() { return retryJitter; }
    public int getCircuitBreakerThreshold() { return circuitBreakerThreshold; }
    public Duration getCircuitBreakerTimeout() { return circuitBreakerTimeout; }
    public int getQueueSize() { return queueSize; }
    public Duration getFlushInterval() { return flushInterval; }
    public int getBatchSize() { return batchSize; }
    public boolean isAutoBlockOnBlock() { return autoBlockOnBlock; }
    public Duration getAutoBlockTtl() { return autoBlockTtl; }
    public List<String> getTrustedProxies() { return trustedProxies; }
    public String getEnvironmentId() { return environmentId; }
    public Duration getBlocklistCacheTtl() { return blocklistCacheTtl; }
    public boolean isSyncMode() { return syncMode; }

    public static class Builder {
        private final String apiKey;
        private String baseUrl = "https://api.argossecops.com";
        private Duration timeout = Duration.ofSeconds(30);
        private int maxRetries = 3;
        private RetryStrategy retryStrategy = RetryStrategy.EXPONENTIAL;
        private Duration retryBaseDelay = Duration.ofMillis(500);
        private Duration retryMaxDelay = Duration.ofSeconds(30);
        private boolean retryJitter = true;
        private int circuitBreakerThreshold = 5;
        private Duration circuitBreakerTimeout = Duration.ofSeconds(60);
        private int queueSize = 1000;
        private Duration flushInterval = Duration.ofSeconds(5);
        private int batchSize = 50;
        private boolean autoBlockOnBlock = false;
        private Duration autoBlockTtl = Duration.ofHours(1);
        private List<String> trustedProxies = new ArrayList<>();
        private String environmentId = null;
        private Duration blocklistCacheTtl = Duration.ofSeconds(60);
        private boolean syncMode = false;

        public Builder(String apiKey) {
            if (apiKey == null || apiKey.isEmpty()) {
                throw new IllegalArgumentException("API key is required");
            }
            this.apiKey = apiKey;
        }

        public Builder baseUrl(String baseUrl) { this.baseUrl = baseUrl; return this; }
        public Builder timeout(Duration timeout) { this.timeout = timeout; return this; }
        public Builder maxRetries(int maxRetries) { this.maxRetries = maxRetries; return this; }
        public Builder retryStrategy(RetryStrategy retryStrategy) { this.retryStrategy = retryStrategy; return this; }
        public Builder retryBaseDelay(Duration retryBaseDelay) { this.retryBaseDelay = retryBaseDelay; return this; }
        public Builder retryMaxDelay(Duration retryMaxDelay) { this.retryMaxDelay = retryMaxDelay; return this; }
        public Builder retryJitter(boolean retryJitter) { this.retryJitter = retryJitter; return this; }
        public Builder circuitBreakerThreshold(int threshold) { this.circuitBreakerThreshold = threshold; return this; }
        public Builder circuitBreakerTimeout(Duration timeout) { this.circuitBreakerTimeout = timeout; return this; }
        public Builder queueSize(int queueSize) { this.queueSize = queueSize; return this; }
        public Builder flushInterval(Duration interval) { this.flushInterval = interval; return this; }
        public Builder batchSize(int batchSize) { this.batchSize = batchSize; return this; }
        public Builder autoBlockOnBlock(boolean enabled) { this.autoBlockOnBlock = enabled; return this; }
        public Builder autoBlockTtl(Duration ttl) { this.autoBlockTtl = ttl; return this; }
        public Builder trustedProxies(List<String> proxies) { this.trustedProxies = proxies; return this; }
        public Builder environmentId(String environmentId) { this.environmentId = environmentId; return this; }
        public Builder blocklistCacheTtl(Duration ttl) { this.blocklistCacheTtl = ttl; return this; }
        public Builder syncMode(boolean syncMode) { this.syncMode = syncMode; return this; }

        public ArgosConfig build() {
            return new ArgosConfig(this);
        }
    }
}
