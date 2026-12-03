# Limits

Known constraints and deliberately unsupported behaviour. Claims that the real
API contract does not support are listed in
[verification.md](verification.md#claim-inventory) and corrected in the README.

## Platform

- **Java 17+** is required by the published artifact because the Spring 6
  middleware targets Java 17. The dependency-free core classes also compile
  with `--release 11`, but that is not a separate published artifact.
- Spring middleware targets Spring WebMVC 6.x. Spring 5 (`javax.servlet`) is
  not supported by this artifact.
- The Servlet filter targets Jakarta Servlet 6 (`jakarta.*`), i.e. Tomcat 10.1+,
  Jetty 11+, Spring Boot 3+.

## Distribution

- The artifact is **not on Maven Central**. There are no Maven Central
  credentials in the repository and the release workflow publishes to GitHub
  Packages only.
- No release has been published yet. `1.1.0` is prepared but the release command
  is intentionally not run.

## Contract coverage

- The SDK supports single and batch ingest. It does **not** validate requests
  against the server's OpenAPI document (the C# SDK does).
- `X-Session-ID` is optional in the contract; the SDK forwards a session id in
  the payload (`actor.session_id`) but does not set the header.
- The SDK does not retry 4xx responses. `429` is surfaced as
  `ArgosRateLimitException` with `Retry-After`; automatic backoff on 429 is the
  caller's responsibility.
- `getBlocklist()` accepts either a bare JSON array or an envelope with one of
  `entries`, `items`, `data`, `blocklist`. Other response shapes yield an empty
  list.
- Response parsing is optimised for the documented keys (`verdict`,
  `event_id`, `signal`, `decision`). Unknown keys are ignored.

## Resilience

- The circuit breaker and cache are **process-local**; multiple instances do
  not share state.
- In async mode, a full queue drops the oldest event (logged). A failed batch
  is re-queued, but `close()` makes at most three bounded drain attempts; if
  the network is still down the remaining events are lost.
- The circuit breaker counts non-2xx responses and transport failures; it does
  not distinguish business 4xx from infrastructure failure.

## Middleware

- `includeBody=true` buffers the entire request body in memory. Very large
  uploads should exclude those paths.
- `CachedBodyRequestWrapper` is synchronous; asynchronous Servlet request
  processing is not supported.
- Spring interceptor and Servlet filter both fail open on Argos errors.
- Trusted-proxy matching supports exact IPs and CIDR prefixes; there is no DNS
  or hostname matching.

## JSON

- `JsonHelper` is a small spec-oriented parser for objects, arrays, strings,
  numbers, booleans and `null`. It rejects malformed input (strict `parse`) but
  `parseJson` remains lenient and returns an empty map on error.
- It does not support JSON comments or trailing commas. Serialisation of
  arbitrary POJOs falls back to `toString()`; callers should send maps.

## Verification

- No test talks to the real Argos API: CI has no API key. The strict mock
  enforces the parser's required fields and response codes, but it is not the
  real service.
- The Java suite has no mutation testing or fuzzing yet.
