# Argos Java SDK

[![Maven Central](https://img.shields.io/maven-central/v/com.argossecops/argos-java.svg)](https://search.maven.org/artifact/com.argossecops/argos-java)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)

A production-grade Java SDK for real-time threat detection and fraud prevention. Argos monitors every request, scores risk using ML models, and lets you block threats instantly or asynchronously.

---

## 🚀 Features

-   **AI-Powered Detection**: ML models analyze requests in real-time and return risk scores.
-   **Zero-Latency Ingestion**: Background worker automatically flushes event queues without blocking your application.
-   **Smart Caching**: Built-in TTL caching for blocklist checks ensures sub-millisecond response times for repeated IPs.
-   **Framework Middleware**: Drop-in support for **Jakarta Servlet Filters** and **Spring WebMVC Interceptors**.
-   **Resilient Design**: Built-in Circuit Breaker and Retry logic with exponential backoff.
-   **Zero Dependencies**: Core SDK uses only the Java Standard Library (Java 11+).

---

## 📦 Installation

### Maven
```xml
<dependency>
    <groupId>com.argossecops</groupId>
    <artifactId>argos-java</artifactId>
    <version>1.0.0</version>
</dependency>
```

### Gradle
```kotlin
implementation("com.argossecops:argos-java:1.0.0")
```

---

## ⚡ Quick Start

```java
import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.models.Event;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        // Initialize the client
        try (ArgosClient client = ArgosClient.create("your-api-key")) {
            
            // Ingest an event for analysis
            Event event = client.ingest(Map.of(
                "event_type", "login",
                "user_id", "user123",
                "status", "success"
            ), Map.of(
                "externalID", "user123"
            ));

            // Check the verdict
            if ("BLOCK".equalsIgnoreCase(event.getSignal())) {
                System.out.println("Threat detected! Block this request.");
            }
        }
    }
}
```

---

## 🛠️ Configuration

### Creating a Client with Custom Config

```java
import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.ArgosConfig;
import com.argossecops.argos.core.RetryStrategy;
import java.time.Duration;

ArgosConfig config = ArgosConfig.builder("your-api-key")
    .baseUrl("https://api.argossecops.com")
    .timeout(Duration.ofSeconds(30))
    .maxRetries(3)
    .retryStrategy(RetryStrategy.EXPONENTIAL)
    .circuitBreakerThreshold(5)
    .flushInterval(Duration.ofSeconds(1))
    .batchSize(50)
    .autoBlockOnBlock(false)
    .build();

ArgosClient client = new ArgosClient(config);
```

### Configuration Options

| Option | Default | Description |
| :--- | :--- | :--- |
| `apiKey` | `Required` | Your Argos API key |
| `baseUrl` | `https://...` | Base URL of the Argos API |
| `syncMode` | `false` | If true, disables background flushing (all ingestions block) |
| `blocklistCacheTtl` | `60s` | Time-to-live for local blocklist cache |
| `flushInterval` | `5s` | Frequency of background queue flushing |
| `batchSize` | `50` | Maximum events per batch ingestion |
| `maxRetries` | `3` | Maximum retry attempts for failed requests |
| `circuitBreakerThreshold`| `5` | Failures before temporarily suspending requests |

---

## 🧩 Middleware Integration

### Jakarta Servlet Filter
Works with any Servlet container (Tomcat, Jetty) and Spring Boot.

```java
@Bean
public FilterRegistrationBean<ArgosServletFilter> argosFilter(ArgosClient client) {
    FilterRegistrationBean<ArgosServletFilter> registrationBean = new FilterRegistrationBean<>();
    registrationBean.setFilter(new ArgosServletFilter(client));
    registrationBean.addUrlPatterns("/*");
    return registrationBean;
}
```

### Spring WebMVC Interceptor
```java
@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Autowired
    private ArgosClient argosClient;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new ArgosSpringInterceptor(argosClient));
    }
}
```

---

## 🛡️ Blocklist Management

Argos provides a powerful programmatic blocklist that is synced to your local application cache for maximum performance.

```java
// Check if an IP is blocked (uses local cache)
boolean isBlocked = client.isBlocked("192.168.1.1").blocked;

// Programmatically block a user
client.blockUser("user123", "env_123", "Suspicious behavior");

// Unblock instantly
client.unblock("entry_id_123");
```

---

## 📖 Advanced Usage

### Manual Queue Management
While the SDK flushes events in the background by default, you can still queue events manually:

```java
client.queueEvent(Map.of("event_type", "nav"), Map.of("path", "/home"));
// Background worker will pick this up automatically!
```

### Clean Shutdown
The `ArgosClient` implements `AutoCloseable`. Using it in a try-with-resources block or calling `close()` manually ensures all queued events are sent before your process exits.

---

## 📄 License

MIT License - see [LICENSE](LICENSE) for details.
