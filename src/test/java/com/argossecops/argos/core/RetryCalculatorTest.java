package com.argossecops.argos.core;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

class RetryCalculatorTest {

    @Test
    void testLinearRetry() {
        RetryCalculator calc = new RetryCalculator(
            RetryStrategy.LINEAR, 
            Duration.ofMillis(100), 
            Duration.ofSeconds(1), 
            false
        );
        
        assertEquals(100, calc.calculateDelay(1).toMillis());
        assertEquals(200, calc.calculateDelay(2).toMillis());
        assertEquals(300, calc.calculateDelay(3).toMillis());
    }

    @Test
    void testExponentialRetry() {
        RetryCalculator calc = new RetryCalculator(
            RetryStrategy.EXPONENTIAL, 
            Duration.ofMillis(100), 
            Duration.ofSeconds(1), 
            false
        );
        
        assertEquals(100, calc.calculateDelay(1).toMillis());
        assertEquals(200, calc.calculateDelay(2).toMillis());
        assertEquals(400, calc.calculateDelay(3).toMillis());
        assertEquals(800, calc.calculateDelay(4).toMillis());
    }

    @Test
    void testMaxDelayCap() {
        RetryCalculator calc = new RetryCalculator(
            RetryStrategy.EXPONENTIAL, 
            Duration.ofMillis(100), 
            Duration.ofMillis(500), 
            false
        );
        
        assertEquals(100, calc.calculateDelay(1).toMillis());
        assertEquals(200, calc.calculateDelay(2).toMillis());
        assertEquals(400, calc.calculateDelay(3).toMillis());
        assertEquals(500, calc.calculateDelay(4).toMillis());
        assertEquals(500, calc.calculateDelay(5).toMillis());
    }

    @Test
    void testJitter() {
        RetryCalculator calc = new RetryCalculator(
            RetryStrategy.EXPONENTIAL, 
            Duration.ofMillis(1000), 
            Duration.ofSeconds(10), 
            true
        );
        
        for (int i = 0; i < 100; i++) {
            long delay = calc.calculateDelay(1).toMillis();
            assertTrue(delay >= 500 && delay <= 1000, "Delay with jitter should be between 50% and 100% of base: " + delay);
        }
    }
}
