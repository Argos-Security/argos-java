package com.argossecops.argos.core;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Calculate delays for retry attempts.
 */
public class RetryCalculator {
    private final RetryStrategy strategy;
    private final long baseDelayMillis;
    private final long maxDelayMillis;
    private final boolean jitter;

    public RetryCalculator(RetryStrategy strategy, Duration baseDelay, Duration maxDelay, boolean jitter) {
        this.strategy = strategy;
        this.baseDelayMillis = baseDelay.toMillis();
        this.maxDelayMillis = maxDelay.toMillis();
        this.jitter = jitter;
    }

    public Duration calculateDelay(int attempt) {
        if (strategy == RetryStrategy.NONE) {
            return Duration.ZERO;
        }

        long delay;
        if (strategy == RetryStrategy.LINEAR) {
            delay = baseDelayMillis * attempt;
        } else {
            // Exponential: base * 2^(attempt-1)
            delay = baseDelayMillis * (long) Math.pow(2, attempt - 1);
        }

        delay = Math.min(delay, maxDelayMillis);

        if (jitter) {
            // Jitter: delay * (0.5 + random * 0.5)
            double factor = 0.5 + ThreadLocalRandom.current().nextDouble() * 0.5;
            delay = (long) (delay * factor);
        }

        return Duration.ofMillis(delay);
    }
}
