# Verification

## How to reproduce

```bash
./gradlew clean check          # compile (lint, -Werror), tests, zero-dep check
./gradlew benchmark            # measured numbers
./gradlew quickstart           # needs ARGOS_BASE_URL; see examples/mock_server.py
```

Test count at the time of writing: **92 tests, 0 failures, 0 skipped** on
OpenJDK 27 / Gradle 9.9. CI runs the same suite on Java 17, 21 and 25.

## Claim inventory

Legend: **Proved** = an automated test fails if the behaviour is removed.
**Build-enforced** = a Gradle gate. **Limited** = implemented with a documented
constraint. **Server-side** = not the SDK's responsibility.

| # | Claim | Status | Evidence |
|---|-------|--------|----------|
| 1 | `POST /api/v1/ingest` with `{payload, metadata}` | Proved | `ArgosClientTest.ingestSendsExpectedHeadersAndParsesEvent` |
| 2 | `X-API-Key` + `X-Environment-ID`, no `Authorization` | Proved | `ingestSendsExpectedHeadersAndParsesEvent` (`X-API-Key`, `X-Environment-ID`, no `Authorization`); `omitsEnvironmentHeaderWhenDetectionFailed` |
| 3 | Payload is parseable by the v2 parser | Proved | strict mock `StrictIngestResponder` used by all ingest success tests |
| 4 | Flat event normalised to v2 | Proved | `flatEventIsNormalisedIntoV2WithSensibleDefaults` |
| 5 | Nested v2 event preserved | Proved | `nestedV2PayloadIsPreserved` |
| 6 | Missing `event.type` rejected client-side | Proved | `missingEventTypeIsRejectedClientSide` (asserts 0 HTTP requests) |
| 7 | Missing `actor.ip` rejected client-side | Proved | `missingActorIpIsRejectedClientSide` (asserts 0 HTTP requests) |
| 8 | HTTP 400 from server surfaces typed error | Proved | `server400SurfacesAsApiException` |
| 9 | `BLOCK` + HTTP 403 surfaced as block, not error | Proved | `ingestTreats403BlockVerdictAsEvent` |
| 10 | `anomaly_score`, `event_id`, `verdict` parsed | Proved | `ingestSendsExpectedHeadersAndParsesEvent`, `ModelsTest.*` |
| 11 | Retry on 5xx then success | Proved | `retriesServerErrorsThenSucceeds` |
| 12 | Exponential / linear / capped delay | Proved | `RetryCalculatorTest.*`, `retryStrategyNoneProducesNoDelay` |
| 13 | Circuit opens at threshold and stops HTTP | Proved | `opensCircuitAfterThresholdAndStopsCallingHttp` |
| 14 | 401 -> authentication exception | Proved | `maps401ToAuthenticationException` |
| 15 | 429 -> rate-limit exception + `Retry-After` | Proved | `maps429AndHonoursRetryAfter` |
| 16 | Blocklist cache avoids repeat HTTP until TTL | Proved | `blocklistLookupsAreCachedUntilTtlExpires` |
| 17 | IP + user block status combined | Proved | `checkAccessCombinesIpAndUserBlocks` |
| 18 | Block / unblock endpoints | Proved | `blockAndUnblockUseAdminEndpoints` |
| 19 | List blocklist (list and envelope shapes) | Proved | `getBlocklistSupportsListAndEnvelopeShapes` |
| 20 | Auto-block on `BLOCK` verdict | Proved | `autoBlockOnBlockAddsIpToBlocklist` |
| 21 | Async queue flush + re-queue on failure | Proved | `queueFlushesInBackgroundAndRequeuesOnFailure` |
| 22 | `close()` drains queued events | Proved | `closeDrainsQueuedEvents` |
| 23 | Sync mode makes `queueEvent` ingest inline | Proved | `syncModeQueueEventIngestsImmediately` |
| 24 | Environment auto-detection from `/api/v1/me` | Proved | `initializeDetectsEnvironmentId` |
| 25 | Detection failure is non-fatal | Proved | `initializeFailureIsNonFatal` |
| 26 | Jakarta Servlet middleware | Proved | `ArgosServletFilterTest` (10 tests) |
| 27 | Spring WebMVC middleware | Proved | `ArgosSpringInterceptorTest` (6 tests) |
| 28 | Request body readable multiple times | Proved | `CachedBodyRequestWrapperTest` (2 tests) |
| 29 | Trusted-proxy CIDR + XFF resolution | Proved | `IpUtilsTest` (8 tests), `trustedProxyChainResolvesRealClientIp` |
| 30 | Metadata validation (UUID, IP, RFC3339, lengths) | Proved | `MetadataValidatorTest` (9 tests) |
| 31 | JSON escapes / unicode / numeric correctness | Proved | `JsonHelperTest` (3), `JsonHelperEdgeTest` (6) |
| 32 | Configuration defaults | Proved | `ArgosConfigTest` (4 tests) |
| 33 | Zero runtime dependencies | Build-enforced | Gradle `verifyZeroRuntimeDependencies` |
| 34 | Lint-clean main sources | Build-enforced | `compileJava` with `-Xlint:all -Werror` |
| 35 | Java 17+ | Build/CI | `options.release = 17`; CI matrix 17/21/25 |
| 36 | "AI-powered detection / risk scores" | Server-side | SDK only transports `anomaly_score`/verdict (test 10). The model is not in this repository. |
| 37 | "Sub-millisecond cached blocklist" | Proved + measured | test 16; benchmark 36.8 ns/op warm |
| 38 | "Zero-latency ingestion" | Measured | enqueue is 41.2 ns/op; actual network I/O is asynchronous (`docs/benchmarks.md`) |
| 39 | Maven Central availability | **Not supported** | No Maven Central credentials or publication. Release goes to GitHub Packages. |
| 40 | Java 11+ (old README) | **Corrected** | Spring 6 requires Java 17; the artifact targets 17. |

## Strict mock

`src/test/java/com/argossecops/argos/support/StrictIngestResponder.java` parses
the request body the way `services/ingestion/internal/domain/event.go` does:

- requires `payload.schema_version == 2`;
- rejects an empty `X-API-Key` (401) or `X-Environment-ID` (400);
- requires `payload.event.type`, `payload.event.method`, `payload.event.path`
  and `payload.actor.ip`, returning 400 with the offending field;
- validates every packet in `/api/v1/ingest/batch`;
- returns 403 with `{"verdict":"BLOCK",...}` when configured for a blocked
  event.

The permissive `TestServer` fixture is still used for non-ingest endpoints and
for explicit 401/429/500 failure simulation.

## What is not covered

See [limits.md](limits.md). The main gaps are: no live-API integration test (no
credentials in CI), no Maven Central publication, no async-Servlet support, and
no client-side OpenAPI request validation (unlike the C# SDK).
