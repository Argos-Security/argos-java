package com.argossecops.argos.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CircuitBreakerTest {

    @Test
    void testCircuitOpensAfterThreshold() {
        CircuitBreaker cb = new CircuitBreaker(3, 1000);
        
        assertFalse(cb.isOpen());
        
        cb.recordFailure();
        assertFalse(cb.isOpen());
        
        cb.recordFailure();
        assertFalse(cb.isOpen());
        
        cb.recordFailure();
        assertTrue(cb.isOpen());
    }

    @Test
    void testCircuitResetsOnSuccess() {
        CircuitBreaker cb = new CircuitBreaker(3, 1000);
        
        cb.recordFailure();
        cb.recordFailure();
        cb.recordSuccess();
        cb.recordFailure();
        cb.recordFailure();
        
        assertFalse(cb.isOpen());
        
        cb.recordFailure();
        assertTrue(cb.isOpen());
    }

    @Test
    void testCircuitRecoveryAfterTimeout() throws InterruptedException {
        CircuitBreaker cb = new CircuitBreaker(1, 100);
        
        cb.recordFailure();
        assertTrue(cb.isOpen());
        
        Thread.sleep(150);
        
        assertFalse(cb.isOpen());
    }
}
