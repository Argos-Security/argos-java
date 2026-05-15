package com.argossecops.argos.core;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Circuit breaker for preventing cascade failures.
 */
public class CircuitBreaker {
    private static final Logger logger = Logger.getLogger(CircuitBreaker.class.getName());

    private final int threshold;
    private final long timeoutMillis;

    private final AtomicInteger failureCount = new AtomicInteger(0);
    private final AtomicLong lastFailureTime = new AtomicLong(0);
    private final AtomicBoolean circuitOpen = new AtomicBoolean(false);

    public CircuitBreaker(int threshold, long timeoutMillis) {
        this.threshold = threshold;
        this.timeoutMillis = timeoutMillis;
    }

    public boolean isOpen() {
        if (!circuitOpen.get()) {
            return false;
        }

        long lastFailure = lastFailureTime.get();
        if (lastFailure > 0) {
            long elapsed = System.currentTimeMillis() - lastFailure;
            if (elapsed > timeoutMillis) {
                logger.info("Circuit breaker: attempting reset");
                circuitOpen.set(false);
                failureCount.set(0);
                return false;
            }
        }

        return true;
    }

    public void recordSuccess() {
        failureCount.set(0);
        circuitOpen.set(false);
    }

    public void recordFailure() {
        lastFailureTime.set(System.currentTimeMillis());
        int count = failureCount.incrementAndGet();

        if (count >= threshold) {
            circuitOpen.set(true);
            logger.warning("Circuit breaker opened after " + count + " failures");
        }
    }
}
