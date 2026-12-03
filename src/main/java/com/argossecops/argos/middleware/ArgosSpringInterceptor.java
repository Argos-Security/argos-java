package com.argossecops.argos.middleware;

import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.models.BlockStatus;
import com.argossecops.argos.models.Event;
import com.argossecops.argos.util.IpUtils;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import java.util.logging.Logger;

/**
 * Spring WebMVC Interceptor for Argos security monitoring.
 */
public class ArgosSpringInterceptor implements HandlerInterceptor {
    private static final Logger logger = Logger.getLogger(ArgosSpringInterceptor.class.getName());

    private final ArgosClient client;
    private final MiddlewareConfig config;

    public ArgosSpringInterceptor(ArgosClient client) {
        this(client, new MiddlewareConfig());
    }

    public ArgosSpringInterceptor(ArgosClient client, MiddlewareConfig config) {
        this.client = client;
        this.config = config;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI();
        if (shouldSkip(path)) {
            return true;
        }

        String clientIp = IpUtils.extractClientIp(
                request.getRemoteAddr(),
                request.getHeader("X-Forwarded-For"),
                request.getHeader("X-Real-IP"),
                client.getConfig().getTrustedProxies()
        );
        String userId = request.getHeader(config.getIdentityHeader());

        // Fail-fast block check
        try {
            BlockStatus status = client.checkAccess(clientIp, userId);
            if (status.isBlocked()) {
                String reason = status.getBlockReason() != null ? status.getBlockReason() : "Access blocked by security policy";
                sendBlockedResponse(response, reason);
                return false;
            }
        } catch (Exception e) {
            logger.warning("Argos: Block check failed: " + e.getMessage());
        }

        // Build payload
        Map<String, Object> payload = buildPayload(request, clientIp, userId);
        Map<String, String> metadata = new HashMap<>();
        metadata.put("source", "middleware-spring-" + config.getMode());

        if ("sync".equalsIgnoreCase(config.getMode())) {
            try {
                Event event = client.ingest(payload, metadata);
                if (event.isBlocked()) {
                    String reason = event.getDecision() != null ? event.getDecision().getReason() : "Request blocked by security policy";
                    sendBlockedResponse(response, reason);
                    return false;
                }
                response.setHeader("X-Argos-Verdict", event.getSignal());
            } catch (Exception e) {
                logger.warning("Argos: Ingest failed: " + e.getMessage());
            }
        } else {
            client.queueEvent(payload, metadata);
            response.setHeader("X-Argos-Verdict", "allow");
            response.setHeader("X-Argos-Reason", "async_pending");
        }

        return true;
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
        data.put("headers", getHeaders(request));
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

    private Map<String, String> getHeaders(HttpServletRequest request) {
        Map<String, String> headers = new HashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name, request.getHeader(name));
        }
        return headers;
    }

    private void sendBlockedResponse(HttpServletResponse response, String reason) throws Exception {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setHeader("X-Argos-Verdict", "BLOCK");
        response.setHeader("X-Argos-Reason", reason);
        response.getWriter().write("{\"error\":\"blocked\",\"reason\":\"" + reason + "\"}");
    }
}
