# Benchmarks

These numbers support or refute the README's performance claims. They are
micro-benchmarks of the SDK's own code paths, not end-to-end HTTP throughput.

## Environment

| Field | Value |
|---|---|
| Date | 2026-12-03 |
| CPU / OS | Linux x86_64 (Arch), container host |
| JVM | OpenJDK 27.0.1.1 |
| Gradle | 9.9.0 |
| Harness | `src/benchmark/java/.../BenchmarkMain.java` |
| Rounds | 5, median reported |
| Iterations | 100,000 per round (50,000 for enqueue) |
| Warm-up | 3× iterations (capped at 300,000) |

## Reproduce

```bash
./gradlew benchmark --console=plain
```

The harness warms each operation, runs five timed rounds, reports the median
ns/op and ops/s, and keeps a volatile sink so the JIT cannot eliminate work.

## Measured results

| Operation | ns/op | ops/s | What it supports |
|---|---:|---:|---|
| `JsonHelper.toJson` (typical HTTP event packet) | 1,755.8 | 569,550 | serialisation is not the bottleneck |
| `JsonHelper.parse` (typical response) | 754.8 | 1,324,929 | response parsing overhead |
| `RetryCalculator` exponential delay (attempt 3) | 28.0 | 35,667,854 | retry delay computation is negligible |
| `ArgosClient.isBlocked` **warm cache** | **36.8** | **27,177,753** | README's "sub-millisecond" cached check |
| `ArgosClient.queueEvent` **async enqueue** | **41.2** | **24,266,897** | README's "zero-latency" background ingestion |

## Interpretation

- A warm blocklist lookup costs **~37 ns** on the calling thread, i.e. roughly
  **0.000037 ms**. The "sub-millisecond response times for repeated IPs" claim
  is comfortably true for the cache path.
- Enqueuing an event in async mode costs **~41 ns**; the HTTP call happens on
  the background flusher, so request latency is not coupled to the gateway.
  "Zero-latency" is marketing shorthand: the enqueue is sub-microsecond, but
  the network work still happens asynchronously and is not free.
- Full event serialisation is **~1.8 µs**, which is small relative to any
  network round trip but not zero. The SDK allocates a JSON string per request.

## Caveats

- Values are single-host, single-JVM and JIT-dependent; treat them as an order
  of magnitude, not a service-level guarantee.
- The benchmark does not measure network latency, TLS, DNS, or server time.
- `isBlocked` measures the cache hit path only. The first call performs HTTP.
- No JMH: the core SDK has a zero-dependency policy. The harness follows the
  same warm-up/median discipline but lacks JMH's fork isolation and
  blackhole/profiler integration.
