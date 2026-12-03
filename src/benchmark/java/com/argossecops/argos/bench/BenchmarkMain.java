package com.argossecops.argos.bench;

import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.ArgosConfig;
import com.argossecops.argos.core.RetryCalculator;
import com.argossecops.argos.core.RetryStrategy;
import com.argossecops.argos.util.JsonHelper;
import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dependency-free micro-benchmark harness.
 *
 * <p>Run with {@code ./gradlew benchmark}. It warms each operation, runs
 * several timed rounds and prints the median. This is intentionally not JMH:
 * the SDK has a zero-dependency policy and the numbers only need to support or
 * refute the README's performance claims. Methodology and measured output are
 * recorded in {@code docs/benchmarks.md}.</p>
 */
public final class BenchmarkMain {

    private static final String ENV = "11111111-1111-1111-1111-111111111111";
    private static final int ROUNDS = 5;
    private static volatile long sink;

    private interface Op {
        long run();
    }

    public static void main(String[] args) throws Exception {
        int iterations = Integer.getInteger("bench.iterations", 100_000);
        System.out.println("Argos Java SDK benchmark");
        System.out.println("JVM: " + System.getProperty("java.version")
                + " (" + System.getProperty("java.vm.name") + ")");
        System.out.println("Iterations per round: " + iterations + ", rounds: " + ROUNDS);
        System.out.println();

        Map<String, Object> packet = typicalPacket();
        String responseWire =
                "{\"id\":\"evt_1\",\"signal\":\"ALLOW\",\"decision\":{\"verdict\":\"allow\",\"reason\":\"ok\"},"
                        + "\"anomaly_score\":0.12,\"tags\":[\"login\",\"web\"]}";

        bench("JsonHelper.toJson (typical packet)", iterations, () -> JsonHelper.toJson(packet).length());
        bench("JsonHelper.parse (typical response)", iterations, () -> JsonHelper.parse(responseWire).hashCode());
        bench("RetryCalculator exponential delay", iterations, () -> new RetryCalculator(
                RetryStrategy.EXPONENTIAL, Duration.ofMillis(500), Duration.ofSeconds(30), true)
                .calculateDelay(3).toMillis());

        HttpServer server = startCacheServer();
        ArgosClient client = new ArgosClient(ArgosConfig.builder("bench-key")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .environmentId(ENV)
                .syncMode(true)
                .blocklistCacheTtl(Duration.ofHours(1))
                .retryJitter(false)
                .build());
        // Prime the cache: the first lookup performs a real HTTP request.
        client.isBlocked("203.0.113.10");
        bench("ArgosClient.isBlocked (warm cache)", iterations, () -> client.isBlocked("203.0.113.10").blocked ? 1 : 0);
        client.close();

        ArgosClient queuingClient = new ArgosClient(ArgosConfig.builder("bench-key")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .environmentId(ENV)
                .syncMode(false)
                .flushInterval(Duration.ZERO)
                .queueSize(1_000_000)
                .batchSize(100_000)
                .retryJitter(false)
                .build());
        bench("ArgosClient.queueEvent (async enqueue)", Math.min(iterations, 50_000), () -> {
            queuingClient.queueEvent(packet, null);
            return 1;
        });
        queuingClient.close();
        server.stop(0);

        System.out.println();
        System.out.println("sink=" + sink + " (prevents dead-code elimination)");
    }

    private static void bench(String name, int iterations, Op op) {
        // Warm-up: 3 x iterations, capped so the harness stays quick.
        int warmup = Math.min(iterations * 3, 300_000);
        for (int i = 0; i < warmup; i++) sink += op.run();

        List<Double> nsPerOp = new ArrayList<>();
        for (int round = 0; round < ROUNDS; round++) {
            long start = System.nanoTime();
            long local = 0;
            for (int i = 0; i < iterations; i++) local += op.run();
            long elapsed = System.nanoTime() - start;
            sink += local;
            nsPerOp.add((double) elapsed / iterations);
        }
        nsPerOp.sort(Double::compareTo);
        double median = nsPerOp.get(nsPerOp.size() / 2);
        double opsPerSecond = 1_000_000_000.0 / median;
        System.out.printf("%-42s %10.1f ns/op %14.0f ops/s%n", name, median, opsPerSecond);
    }

    private static Map<String, Object> typicalPacket() {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "http_request");
        event.put("method", "POST");
        event.put("path", "/api/orders");
        event.put("timestamp", "2026-12-03T10:15:30Z");

        Map<String, Object> actor = new LinkedHashMap<>();
        actor.put("ip", "203.0.113.10");
        actor.put("user_id", "user-123");
        actor.put("ua", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("headers", Map.of("content-type", "application/json", "accept", "application/json"));
        data.put("query", Map.of("page", "2"));
        data.put("body", "{\"items\":[1,2,3]}");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event);
        payload.put("actor", actor);
        payload.put("data", data);
        return payload;
    }

    private static HttpServer startCacheServer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body;
            if (path.contains("/blocklist/ip/check")) {
                body = "{\"blocked\":true,\"reason\":\"bench\"}";
            } else if (path.equals("/api/v1/ingest/batch")) {
                body = "{\"event_ids\":[\"e\"]}";
            } else {
                body = "{}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return server;
    }

    private BenchmarkMain() {
    }
}
