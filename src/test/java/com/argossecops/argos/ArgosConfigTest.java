package com.argossecops.argos;

import com.argossecops.argos.core.RetryStrategy;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ArgosConfigTest {

    @Test
    void builderAppliesDocumentedDefaults() {
        ArgosConfig config = ArgosConfig.builder("key").build();

        assertEquals("key", config.getApiKey());
        assertEquals("https://api.argossecops.com", config.getBaseUrl());
        assertEquals(Duration.ofSeconds(30), config.getTimeout());
        assertEquals(3, config.getMaxRetries());
        assertEquals(RetryStrategy.EXPONENTIAL, config.getRetryStrategy());
        assertEquals(Duration.ofMillis(500), config.getRetryBaseDelay());
        assertEquals(Duration.ofSeconds(30), config.getRetryMaxDelay());
        assertTrue(config.isRetryJitter());
        assertEquals(5, config.getCircuitBreakerThreshold());
        assertEquals(Duration.ofSeconds(60), config.getCircuitBreakerTimeout());
        assertEquals(1000, config.getQueueSize());
        assertEquals(Duration.ofSeconds(5), config.getFlushInterval());
        assertEquals(50, config.getBatchSize());
        assertFalse(config.isAutoBlockOnBlock());
        assertEquals(Duration.ofHours(1), config.getAutoBlockTtl());
        assertEquals(Duration.ofSeconds(60), config.getBlocklistCacheTtl());
        assertFalse(config.isSyncMode());
        assertTrue(config.getTrustedProxies().isEmpty());
        assertNull(config.getEnvironmentId());
    }

    @Test
    void builderOverridesEveryDocumentedOption() {
        ArgosConfig config = ArgosConfig.builder("key")
                .baseUrl("http://localhost:9999")
                .timeout(Duration.ofSeconds(1))
                .maxRetries(7)
                .retryStrategy(RetryStrategy.LINEAR)
                .retryBaseDelay(Duration.ofMillis(10))
                .retryMaxDelay(Duration.ofMillis(20))
                .retryJitter(false)
                .circuitBreakerThreshold(2)
                .circuitBreakerTimeout(Duration.ofSeconds(3))
                .queueSize(4)
                .flushInterval(Duration.ofSeconds(5))
                .batchSize(6)
                .autoBlockOnBlock(true)
                .autoBlockTtl(Duration.ofMinutes(7))
                .trustedProxies(List.of("10.0.0.0/8"))
                .environmentId("11111111-1111-1111-1111-111111111111")
                .blocklistCacheTtl(Duration.ofSeconds(8))
                .syncMode(true)
                .build();

        assertEquals("http://localhost:9999", config.getBaseUrl());
        assertEquals(7, config.getMaxRetries());
        assertEquals(RetryStrategy.LINEAR, config.getRetryStrategy());
        assertFalse(config.isRetryJitter());
        assertEquals(2, config.getCircuitBreakerThreshold());
        assertEquals(4, config.getQueueSize());
        assertEquals(6, config.getBatchSize());
        assertTrue(config.isAutoBlockOnBlock());
        assertEquals(List.of("10.0.0.0/8"), config.getTrustedProxies());
        assertTrue(config.isSyncMode());
    }

    @Test
    void apiKeyIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> ArgosConfig.builder(null));
        assertThrows(IllegalArgumentException.class, () -> ArgosConfig.builder(""));
    }

    @Test
    void trustedProxyListIsDefensivelyCopied() {
        List<String> source = new ArrayList<>(List.of("10.0.0.0/8"));
        ArgosConfig config = ArgosConfig.builder("key").trustedProxies(source).build();
        source.add("192.168.0.0/16");

        assertEquals(List.of("10.0.0.0/8"), config.getTrustedProxies());
        assertThrows(UnsupportedOperationException.class,
                () -> config.getTrustedProxies().add("203.0.113.0/24"));
    }
}
