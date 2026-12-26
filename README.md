# Argos Java SDK

[![CI](https://github.com/Argos-Security/argos-java/actions/workflows/ci.yml/badge.svg)](https://github.com/Argos-Security/argos-java/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

A dependency-free Java SDK for the Argos Security API: real-time event
ingestion, blocklist checks, and drop-in Servlet / Spring WebMVC middleware.
The SDK speaks the **v2 ingestion contract**: a flat convenience event is
normalised into the strict `{schema_version, event, actor, data}` shape that
the server-side parser requires, or rejected locally with a clear error.

- **Java 17+** (the Spring 6 middleware requires 17; see [limits](docs/limits.md)).
- **Zero runtime dependencies** for the core SDK (`./gradlew check` enforces it).
- Current version: **1.1.0** ([changelog](CHANGELOG.md)).

## Install

> No release is published to Maven Central or GitHub Packages yet (see
> [docs/limits.md](docs/limits.md)). Until a tagged release is published,
> build and install the artifact locally:

```bash
./gradlew publishToMavenLocal
```

Then depend on it in Maven:

```xml
<dependency>
  <groupId>com.argossecops</groupId>
  <artifactId>argos-java</artifactId>
  <version>1.1.0</version>
</dependency>
```

Or in Kotlin or Gradle:

```kotlin
implementation("com.argossecops:argos-java:1.1.0")
```

## Quick start (verified output)

```java
import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.ArgosConfig;
import com.argossecops.argos.models.Event;
import java.time.Duration;
import java.util.Map;

ArgosConfig config = ArgosConfig.builder("your-api-key")
        .baseUrl("https://api.argossecops.com")
        .timeout(Duration.ofSeconds(10))
        .maxRetries(2)
        .build();

try (ArgosClient client = new ArgosClient(config)) {
    Event event = client.ingest(
            Map.of(
                    "event_type", "login",          // mapped to event.type
                    "user_id", "user123",           // mapped to actor.user_id
                    "status", "success"),
            Map.of(
                    "externalID", "user123",
                    "client_ip", "203.0.113.10")); // required -> actor.ip

    System.out.println("event_id     = " + event.getId());
    System.out.println("signal       = " + event.getSignal());
    System.out.println("verdict      = " + event.getVerdict());
    System.out.println("anomaly_score= " + event.getAnomalyScore());
    System.out.println("blocked      = " + event.isBlocked());
}
```

Run the exact example in [`examples/java`](examples/java) against the bundled
offline stub (the stub enforces the same required fields as the real parser):

```bash
python3 examples/mock_server.py 18080 &
ARGOS_BASE_URL=http://127.0.0.1:18080 ./gradlew quickstart --console=plain --quiet
```

Measured output on 2026-12-03 (OpenJDK 27, Linux):

```
INFO: Argos: Auto-detected environmentId: 11111111-1111-1111-1111-111111111111
event_id     = evt_demo_1
signal       = ALLOW
verdict      = ALLOW
anomaly_score= 0.07
blocked      = false
environment  = 11111111-1111-1111-1111-111111111111
```

## Event contract

The SDK sends `POST /api/v1/ingest` with `{payload, metadata}` and the headers
`X-API-Key` and `X-Environment-ID` (never `Authorization`). `metadata` carries
`env_id`, `client_ip`, `externalID` and `userAgent` when available.

A flat event is normalised into:

```json
{
  "payload": {
    "schema_version": 2,
    "event": { "type": "login", "method": "POST", "path": "/", "timestamp": "..." },
    "actor": { "ip": "203.0.113.10", "user_id": "user123", "ua": "..." },
    "data":  { "query": {}, "headers": {}, "body": "...", "body_encoding": "json" },
    "performance": { "status_code": 200, "latency_ms": 12 }
  },
  "metadata": { "env_id": "...", "client_ip": "...", "externalID": "...", "time": "..." }
}
```

Normalisation rules:

| Flat input | v2 destination | Default |
| :--- | :--- | :--- |
| `event_type`, `type` | `event.type` | **required**, rejected if absent |
| `method`, `http_method` | `event.method` | `POST` |
| `path`, `route`, `url` | `event.path` | `/` |
| `timestamp`, `time` | `event.timestamp` | current instant |
| `client_ip`, `ip_address`, `ip`, `metadata.client_ip` | `actor.ip` | **required**, rejected if absent |
| `user_id`, `userId`, `metadata.externalID` | `actor.user_id` | absent |
| `user_agent`, `userAgent`, `metadata.userAgent` | `actor.ua` | absent |
| `body`, `query`, `headers` | `data.*` | empty maps; `body_encoding=json` when a body exists |
| `status_code`, `latency_ms` | `performance.*` | omitted |

Missing required fields raise `ArgosValidationException` **before any HTTP
request**, with a message such as `Invalid v2 event: actor.ip is required`.
A fully nested v2 payload passes through unchanged (apart from defaults).

## Configuration

| Option | Default | Description |
| :--- | :--- | :--- |
| `apiKey` | required | Argos API key |
| `baseUrl` | `https://api.argossecops.com` | API base URL |
| `timeout` | `30s` | HTTP connect timeout |
| `syncMode` | `false` | If true, disables the background flusher |
| `blocklistCacheTtl` | `60s` | Local blocklist cache TTL |
| `flushInterval` | `5s` | Background queue flush interval |
| `batchSize` | `50` | Maximum events per batch |
| `queueSize` | `1000` | Bounded in-memory queue |
| `maxRetries` | `3` | Retries for 5xx / transport errors |
| `retryStrategy` | `EXPONENTIAL` | `NONE`, `LINEAR` or `EXPONENTIAL` |
| `circuitBreakerThreshold` | `5` | Failures before the circuit opens |
| `circuitBreakerTimeout` | `60s` | Time before a half-open retry |
| `autoBlockOnBlock` | `false` | Add the client IP on a `BLOCK` verdict |
| `trustedProxies` | empty | CIDRs trusted to supply `X-Forwarded-For` |

## Middleware

**Jakarta Servlet** (Tomcat, Jetty, Spring Boot):

```java
@Bean
public FilterRegistrationBean<ArgosServletFilter> argosFilter(ArgosClient client) {
    var registration = new FilterRegistrationBean<>(new ArgosServletFilter(client));
    registration.addUrlPatterns("/*");
    return registration;
}
```

**Spring WebMVC**:

```java
@Override
public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(new ArgosSpringInterceptor(argosClient));
}
```

Both support `mode=async` (queue + continue) and `mode=sync` (ingest and block
on a `BLOCK` verdict). Excluded paths, header/body capture, identity header and
trusted-proxy IP extraction are configurable via `MiddlewareConfig`.

## Blocklist

```java
boolean blocked = client.isBlocked("203.0.113.10").blocked;   // cached
client.blockUser("user123", envId, "Suspicious behavior");
client.unblock("entry_id_123");
List<BlocklistEntry> entries = client.getBlocklist();
```

## Capability → proving test

| Claim | Evidence (test) |
| :--- | :--- |
| v2 payload is accepted by a strict parser | `ArgosClientTest.flatEventIsNormalisedIntoV2WithSensibleDefaults`, `nestedV2PayloadIsPreserved` |
| Invalid events are rejected client-side | `ArgosClientTest.missingEventTypeIsRejectedClientSide`, `missingActorIpIsRejectedClientSide` |
| Header contract (`X-API-Key`, `X-Environment-ID`, no `Authorization`) | `ArgosClientTest.ingestSendsExpectedHeadersAndParsesEvent` |
| `BLOCK` on HTTP 403 is surfaced as a block | `ArgosClientTest.ingestTreats403BlockVerdictAsEvent` |
| Retry with exponential/linear backoff and cap | `RetryCalculatorTest.*`, `ArgosClientTest.retriesServerErrorsThenSucceeds` |
| Circuit breaker opens and stops HTTP calls | `CircuitBreakerTest.*`, `ArgosClientTest.opensCircuitAfterThresholdAndStopsCallingHttp` |
| 401 / 429 map to typed exceptions | `ArgosClientTest.maps401ToAuthenticationException`, `maps429AndHonoursRetryAfter` |
| Blocklist cache is TTL-bounded | `ArgosClientTest.blocklistLookupsAreCachedUntilTtlExpires` |
| IP + user block status is combined | `ArgosClientTest.checkAccessCombinesIpAndUserBlocks` |
| Block / list / unblock API | `ArgosClientTest.blockAndUnblockUseAdminEndpoints`, `getBlocklistSupportsListAndEnvelopeShapes` |
| Auto-block on `BLOCK` | `ArgosClientTest.autoBlockOnBlockAddsIpToBlocklist` |
| Async queue flushes and re-queues on failure | `ArgosClientTest.queueFlushesInBackgroundAndRequeuesOnFailure` |
| Clean shutdown drains the queue | `ArgosClientTest.closeDrainsQueuedEvents` |
| Jakarta Servlet middleware | `ArgosServletFilterTest.*` |
| Spring WebMVC middleware | `ArgosSpringInterceptorTest.*` |
| Body re-readability | `CachedBodyRequestWrapperTest.*` |
| Trusted-proxy IP extraction | `IpUtilsTest.*`, `ArgosServletFilterTest.trustedProxyChainResolvesRealClientIp` |
| JSON is dependency-free and escape-correct | `JsonHelperTest.*`, `JsonHelperEdgeTest.*` |
| Configuration defaults | `ArgosConfigTest.*` |
| Zero runtime dependencies | Gradle task `verifyZeroRuntimeDependencies` (part of `check`) |

The full inventory, including untested or limited items, is in
[docs/verification.md](docs/verification.md).

## Documentation

- [Architecture](docs/architecture.md)
- [Verification](docs/verification.md)
- [Benchmarks](docs/benchmarks.md)
- [Limits](docs/limits.md)
- [Changelog](CHANGELOG.md)

## Release (documented, not run here)

```bash
./gradlew clean build                        # gate: lint, tests, zero-dep check
MAVEN_REPO_URL=https://maven.pkg.github.com/Argos-Security/argos-java \
MAVEN_REPO_USERNAME=<actor> \
MAVEN_REPO_PASSWORD=<token> \
./gradlew publish                            # publishes 1.1.0 to GitHub Packages

git tag v1.1.0 && git push origin v1.1.0    # triggers .github/workflows/release.yml
```

The release workflow runs only on `v*` tags; it never publishes from a pull
request. Do not run the publish command until credentials and a release
decision exist.

## License

MIT. See [LICENSE](LICENSE). Copyright (C) 2026 Argos-Security <contact@argossecops.com>.
