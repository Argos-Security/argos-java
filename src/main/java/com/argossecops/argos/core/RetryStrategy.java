package com.argossecops.argos.core;

/**
 * Retry strategy for failed requests.
 */
public enum RetryStrategy {
    /** No retries. */
    NONE,
    /** Linear backoff: baseDelay * attempt. */
    LINEAR,
    /** Exponential backoff: baseDelay * 2^(attempt-1). */
    EXPONENTIAL
}
