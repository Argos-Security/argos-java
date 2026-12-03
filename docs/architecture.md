# Architecture

## Purpose

`argos-java` is a thin, dependency-free client for the Argos Security API plus
two optional framework adapters. It owns four concerns:

1. **Wire contract** — build `{payload, metadata}`, set the required headers,
   and parse the response into `Event` / `Decision`.
2. **Event normalisation** — convert ergonomic flat events into the strict v2
   shape, or reject invalid input before it reaches the network.
3. **Resilience** — retry with backoff and a process-local circuit breaker.
4. **Local acceleration** — a TTL blocklist cache and an asynchronous queue.

It deliberately does **not** score events; ML decisions are server-side.

## Package layout

```
com.argossecops.argos
├── ArgosClient              facade: HTTP, retries, queue, cache, blocklist
├── ArgosConfig              immutable configuration + builder
├── core/
│   ├── CircuitBreaker       consecutive-failure state machine
│   ├── RetryCalculator      delay computation (none/linear/exponential + jitter)
│   └── RetryStrategy
├── models/                  Event, Decision, BlockStatus, BlocklistEntry
├── util/
│   ├── EventNormalizer      flat -> v2 payload; strict required-field validation
│   ├── JsonHelper           zero-dependency JSON reader/writer
│   └── IpUtils              CIDR + X-Forwarded-For resolution
├── validation/
│   └── MetadataValidator    metadata field rules (UUID, IP, RFC3339, lengths)
├── exception/ArgosException typed errors (auth, rate limit, circuit, validation)
└── middleware/
    ├── MiddlewareConfig
    ├── ArgosServletFilter   Jakarta Servlet adapter
    ├── ArgosSpringInterceptor Spring WebMVC adapter
    └── CachedBodyRequestWrapper
```

## Ingest data flow

```
caller payload + metadata
        │
        ▼
EventNormalizer.normalizePayload   ← required fields: event.type, event.method,
        │                            event.path, actor.ip; schema_version = 2
        ▼
preparePacket                      ← metadata defaults: env_id, client_ip,
        │                            externalID, userAgent, time
        ▼
MetadataValidator.validateMetadata ← rejects invalid UUID/IP/RFC3339/lengths
        │
        ▼
CircuitBreaker.isOpen? ──yes──► ArgosCircuitOpenException (no HTTP)
        │no
        ▼
HttpClient POST /api/v1/ingest
  X-API-Key, X-Environment-ID, X-Argos-Schema-Version: 2
        │
        ├── 2xx ──► JSON parse ──► Event
        ├── 403 with event id / verdict ──► Event (blocked)
        ├── 401 ──► ArgosAuthenticationException
        ├── 429 ──► ArgosRateLimitException(retryAfter)
        ├── 5xx ──► retry with backoff; then ArgosApiException
        └── other 4xx ──► ArgosApiException
```

Async mode enqueues the raw payload + metadata; `flushQueue()` normalises each
event through the same path before `POST /api/v1/ingest/batch`.

## Concurrency model

- `eventQueue` is a `ConcurrentLinkedQueue` with an `AtomicInteger` bound.
  `queueEvent` is O(1); a full queue evicts the oldest event.
- The background flusher is a single daemon thread scheduled at
  `flushInterval`. A failed flush re-queues the batch so `close()` can retry.
- `close()` stops the scheduler, then attempts up to three bounded drains.
- `blockCache` is a `ConcurrentHashMap`; entries expire by wall-clock TTL.
- The circuit breaker uses atomics and is safe for concurrent callers.

## Middleware

Both adapters follow the same sequence:

1. Skip excluded paths.
2. Resolve the client IP using trusted proxies (CIDR) and identity header.
3. `checkAccess` — fail open on transport errors.
4. `async`: `queueEvent`, set `X-Argos-Verdict: allow`, continue.
5. `sync`: `ingest`; on `BLOCK` return 403 with `X-Argos-Verdict: BLOCK` and a
   JSON body; otherwise set the verdict header and continue.
6. Any Argos failure fails open (the request continues) and is logged.

`CachedBodyRequestWrapper` buffers the request body once so middleware and the
application can both read it.

## Error model

All SDK errors extend `ArgosException`. Subtypes carry the HTTP status, response
body, rate-limit delay, or field-level validation errors. A caller can therefore
distinguish "blocked by policy" (a successful `Event` with a `BLOCK` verdict)
from "SDK/network failure" (an exception) and from "invalid input" (thrown
before I/O).

## Test architecture

- `TestServer` — in-process `com.sun.net.httpserver` fixture recording method,
  path, headers and body.
- `StrictIngestResponder` — enforces the same required v2 fields and headers as
  the real ingestion parser; returns 400 for invalid requests and 403 with
  `verdict: BLOCK` for blocked events. Success-path ingest tests use it instead
  of a permissive stub.
- Mockito is used only for the Servlet/Spring interfaces, not for the wire
  contract.
