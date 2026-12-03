# Changelog

All notable changes to `argos-java` are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
semantic versioning.

## [1.1.0] — 2026-12-03

### Added

- v2 ingestion normaliser (`EventNormalizer`): flat `event_type` events are
  mapped to `{schema_version, event, actor, data}` with `POST` / `/` defaults;
  nested v2 payloads pass through.
- Client-side rejection of invalid events with a field-naming
  `ArgosValidationException` before any HTTP request.
- Strict test mock that parses requests like the real ingestion service and
  returns 400 / 403 + `verdict: BLOCK`.
- Tests for the header contract (`X-API-Key`, `X-Environment-ID`, no
  `Authorization`), flat/nested normalisation, and client-side rejection.
- `getBlocklist()` implementation for list and envelope responses.
- Trusted-proxy support in both middleware adapters.
- Benchmark harness (`./gradlew benchmark`) and measured numbers.
- Runnable offline quick start (`./gradlew quickstart`) and mock server.
- CI matrix (Java 17/21/25), lint/Javadoc job, offline quick-start job, and a
  tag-only release workflow.
- `docs/architecture.md`, `docs/verification.md`, `docs/benchmarks.md`,
  `docs/limits.md`, MIT `LICENSE`, Gradle wrapper.

### Changed

- Queue is now a bounded `ConcurrentLinkedQueue` with O(1) enqueue; failed
  batches are re-queued instead of dropped, and `close()` retries a bounded
  number of drains.
- JSON parser rewritten as a recursive-descent parser with correct escapes,
  unicode, negative and exponent numbers; fixed integers being boxed as
  `Double`.
- `Event.getVerdict()` returns `unknown` instead of an empty string when no
  verdict is present.
- Minimum Java is documented as 17 (was incorrectly 11+); build and CI align.

### Fixed

- `getBlocklist()` no longer returns an empty placeholder.
- Middleware no longer ignores configured trusted proxies.
- Corrected the README example to include `client_ip`, which the real parser
  requires.

## [1.0.0] — 2026-01-01

- Initial public skeleton (client, models, middleware, core helpers).
