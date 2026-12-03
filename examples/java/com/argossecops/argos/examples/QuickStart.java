package com.argossecops.argos.examples;

import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.ArgosConfig;
import com.argossecops.argos.models.Event;

import java.time.Duration;
import java.util.Map;

/**
 * Minimal end-to-end example. Point it at the real API with ARGOS_API_KEY,
 * or at the bundled offline stub with {@code ./gradlew quickstart}.
 */
public final class QuickStart {

    public static void main(String[] args) {
        String apiKey = env("ARGOS_API_KEY", "demo-key");
        String baseUrl = env("ARGOS_BASE_URL", "https://api.argossecops.com");
        String environmentId = env("ARGOS_ENVIRONMENT_ID", "");

        ArgosConfig config = ArgosConfig.builder(apiKey)
                .baseUrl(baseUrl)
                .environmentId(environmentId.isEmpty() ? null : environmentId)
                .timeout(Duration.ofSeconds(10))
                .maxRetries(2)
                .retryJitter(false)
                .build();

        try (ArgosClient client = new ArgosClient(config)) {
            Event event = client.ingest(
                    Map.of(
                            "event_type", "login",
                            "user_id", "user123",
                            "status", "success"),
                    Map.of(
                            "externalID", "user123",
                            "client_ip", "203.0.113.10"));

            System.out.println("event_id     = " + event.getId());
            System.out.println("signal       = " + event.getSignal());
            System.out.println("verdict      = " + event.getVerdict());
            System.out.println("anomaly_score= " + event.getAnomalyScore());
            System.out.println("blocked      = " + event.isBlocked());
            System.out.println("environment  = " + client.getEnvironmentId());
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private QuickStart() {
    }
}
