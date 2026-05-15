package com.argossecops.argos.exception;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Base exception for all Argos errors.
 */
public class ArgosException extends RuntimeException {
    public ArgosException(String message) {
        super(message);
    }

    public ArgosException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Exception for API errors (non-2xx responses).
     */
    public static class ArgosApiException extends ArgosException {
        private final int statusCode;
        private final String response;

        public ArgosApiException(String message, int statusCode, String response) {
            super(message);
            this.statusCode = statusCode;
            this.response = response;
        }

        public int getStatusCode() { return statusCode; }
        public String getResponse() { return response; }
    }

    /**
     * Exception for authentication errors (401).
     */
    public static class ArgosAuthenticationException extends ArgosApiException {
        public ArgosAuthenticationException(String message, int statusCode, String response) {
            super(message, statusCode, response);
        }
    }

    /**
     * Exception for rate limit errors (429).
     */
    public static class ArgosRateLimitException extends ArgosApiException {
        private final double retryAfter;

        public ArgosRateLimitException(String message, int statusCode, String response, double retryAfter) {
            super(message, statusCode, response);
            this.retryAfter = retryAfter;
        }

        public double getRetryAfter() { return retryAfter; }
    }

    /**
     * Exception for timeout errors.
     */
    public static class ArgosTimeoutException extends ArgosException {
        public ArgosTimeoutException(String message) {
            super(message);
        }
        public ArgosTimeoutException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Exception when circuit breaker is open.
     */
    public static class ArgosCircuitOpenException extends ArgosException {
        public ArgosCircuitOpenException(String message) {
            super(message);
        }
    }

    /**
     * Exception for validation errors.
     */
    public static class ArgosValidationException extends ArgosException {
        private final List<Map<String, String>> errors;

        public ArgosValidationException(String message, List<Map<String, String>> errors) {
            super(message);
            this.errors = errors != null ? errors : new ArrayList<>();
        }

        public List<Map<String, String>> getErrors() { return errors; }
    }
}
