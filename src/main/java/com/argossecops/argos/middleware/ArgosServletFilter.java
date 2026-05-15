package com.argossecops.argos.middleware;

import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.models.BlockStatus;
import com.argossecops.argos.models.Event;
import com.argossecops.argos.util.IpUtils;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.*;
import java.util.logging.Logger;

/**
 * Jakarta Servlet Filter for Argos security monitoring.
 */
public class ArgosServletFilter implements Filter {
    private static final Logger logger = Logger.getLogger(ArgosServletFilter.class.getName());

    private final ArgosClient client;
    private final MiddlewareConfig config;

    public ArgosServletFilter(ArgosClient client) {
        this(client, new MiddlewareConfig());
    }

    public ArgosServletFilter(ArgosClient client, MiddlewareConfig config) {
        this.client = client;
        this.config = config;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response);
            return;
        }

        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        
        String path = httpRequest.getRequestURI();
        logger.fine("Argos: Filter hit for path: " + path);

        // Wrap request if we need to read the body
        if (config.isIncludeBody()) {
            try {
                httpRequest = new CachedBodyRequestWrapper(httpRequest);
            } catch (IOException e) {
                logger.warning("Argos: Failed to wrap request body: " + e.getMessage());
            }
        }

        if (shouldSkip(path)) {
            logger.fine("Argos: Skipping excluded path: " + path);
            chain.doFilter(httpRequest, httpResponse);
            return;
        }
        
        logger.fine("Argos: Processing request: " + httpRequest.getMethod() + " " + path + " (Mode: " + config.getMode() + ")");

        String clientIp = IpUtils.extractClientIp(
                httpRequest.getRemoteAddr(),
                httpRequest.getHeader("X-Forwarded-For"),
                httpRequest.getHeader("X-Real-IP"),
                client.getEnvironmentId() != null ? Collections.emptyList() : Collections.emptyList() // Placeholder for trusted proxies
        );
        String userId = httpRequest.getHeader(config.getIdentityHeader());

        // Fail-fast block check
        try {
            BlockStatus status = client.checkAccess(clientIp, userId);
            if (status.isBlocked()) {
                String reason = status.getBlockReason() != null ? status.getBlockReason() : "Access blocked by security policy";
                sendBlockedResponse(httpResponse, reason);
                return;
            }
        } catch (Exception e) {
            logger.warning("Argos: Block check failed: " + e.getMessage());
        }

        // Build payload
        Map<String, Object> payload = buildPayload(httpRequest, clientIp, userId);
        Map<String, String> metadata = new HashMap<>();
        metadata.put("source", "middleware-servlet-" + config.getMode());

        if ("sync".equalsIgnoreCase(config.getMode())) {
            try {
                Event event = client.ingest(payload, metadata);
                logger.fine("Argos: Successfully ingested event " + event.getId() + " (Verdict: " + event.getVerdict() + ")");
                if (event.isBlocked()) {
                    String reason = event.getDecision() != null ? event.getDecision().getReason() : "Request blocked by security policy";
                    sendBlockedResponse(httpResponse, reason);
                    return;
                }
                httpResponse.setHeader("X-Argos-Verdict", event.getSignal());
            } catch (Exception e) {
                logger.warning("Argos: Ingest failed: " + e.getMessage());
            }
        } else {
            client.queueEvent(payload, metadata);
            httpResponse.setHeader("X-Argos-Verdict", "allow");
            httpResponse.setHeader("X-Argos-Reason", "async_pending");
        }
        chain.doFilter(httpRequest, httpResponse);
    }

    private boolean shouldSkip(String path) {
        for (String exclude : config.getExcludePaths()) {
            if (path.startsWith(exclude)) return true;
        }
        return false;
    }

    private Map<String, Object> buildPayload(HttpServletRequest request, String clientIp, String userId) {
        Map<String, Object> event = new HashMap<>();
        event.put("type", "http_request");
        event.put("method", request.getMethod());
        event.put("path", request.getRequestURI());
        event.put("timestamp", java.time.Instant.now().toString());

        Map<String, Object> actor = new HashMap<>();
        actor.put("ip", clientIp);
        if (userId != null) actor.put("user_id", userId);
        actor.put("ua", request.getHeader("User-Agent"));

        Map<String, Object> data = new HashMap<>();
        if (config.isIncludeHeaders()) {
            Map<String, String> headers = new HashMap<>();
            Enumeration<String> headerNames = request.getHeaderNames();
            while (headerNames.hasMoreElements()) {
                String name = headerNames.nextElement();
                headers.put(name, request.getHeader(name));
            }
            data.put("headers", headers);
        }
        data.put("query", request.getQueryString());
        
        if (request instanceof CachedBodyRequestWrapper) {
            data.put("body", ((CachedBodyRequestWrapper) request).getBody());
        }

        Map<String, Object> payload = new HashMap<>();
        payload.put("event", event);
        payload.put("actor", actor);
        payload.put("data", data);

        return payload;
    }

    private void sendBlockedResponse(HttpServletResponse response, String reason) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setHeader("X-Argos-Verdict", "BLOCK");
        response.setHeader("X-Argos-Reason", reason);
        response.getWriter().write("{\"error\":\"blocked\",\"reason\":\"" + reason + "\"}");
    }
}
