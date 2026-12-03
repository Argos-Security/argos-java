package com.argossecops.argos.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Tiny in-process HTTP server used by {@code ArgosClientTest}. It records every
 * request (method, path, headers, body) and returns a scripted response.
 */
public final class TestServer implements AutoCloseable {

    public static final class Recorded {
        public final String method;
        public final String path;
        public final String query;
        public final Map<String, String> headers;
        public final String body;

        Recorded(String method, String path, String query, Map<String, String> headers, String body) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.headers = headers;
            this.body = body;
        }

        public String header(String name) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name)) return e.getValue();
            }
            return null;
        }
    }

    public static final class Resp {
        public final int status;
        public final String body;
        public final Map<String, String> headers;

        public Resp(int status, String body) {
            this(status, body, Map.of());
        }

        public Resp(int status, String body, Map<String, String> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }

        public static Resp json(int status, String body) {
            return new Resp(status, body, Map.of("Content-Type", "application/json"));
        }
    }

    private final HttpServer server;
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile Function<Recorded, Resp> responder;

    public TestServer(Function<Recorded, Resp> responder) {
        this.responder = responder;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot start test HTTP server", e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    public void respondWith(Function<Recorded, Resp> responder) {
        this.responder = responder;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public List<Recorded> requests() {
        synchronized (requests) {
            return new ArrayList<>(requests);
        }
    }

    public int requestCount() {
        return requests.size();
    }

    public Recorded lastRequest() {
        List<Recorded> all = requests();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((k, v) -> headers.put(k, String.join(",", v)));
        Recorded recorded = new Recorded(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getQuery(),
                headers,
                body);
        requests.add(recorded);

        Resp response;
        try {
            response = responder.apply(recorded);
        } catch (RuntimeException e) {
            response = Resp.json(500, "{\"error\":\"test-responder-failure\"}");
        }
        if (response == null) response = Resp.json(500, "{}");

        response.headers.forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
        byte[] bytes = response.body == null ? new byte[0] : response.body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(response.status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        } else {
            exchange.close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
