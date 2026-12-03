package com.argossecops.argos.middleware;

import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.ArgosConfig;
import com.argossecops.argos.models.Event;
import com.argossecops.argos.support.MiddlewareTestSupport;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.StringWriter;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArgosServletFilterTest {

    private static final String ENV = "11111111-1111-1111-1111-111111111111";

    private ArgosClient client;
    private FilterChain chain;
    private StringWriter body;

    @BeforeEach
    void setUp() {
        client = mock(ArgosClient.class);
        chain = mock(FilterChain.class);
        body = new StringWriter();
        when(client.getConfig()).thenReturn(ArgosConfig.builder("key").environmentId(ENV).syncMode(true).build());
        when(client.checkAccess(any(), any())).thenReturn(MiddlewareTestSupport.status(false, ""));
    }

    private ArgosServletFilter filter(String mode) {
        MiddlewareConfig config = new MiddlewareConfig();
        config.setMode(mode);
        config.setIncludeBody(false);
        return new ArgosServletFilter(client, config);
    }

    @Test
    void passesThroughNonHttpRequestsUntouched() throws Exception {
        ServletRequest request = mock(ServletRequest.class);
        ServletResponse response = mock(ServletResponse.class);

        filter("async").doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(client);
    }

    @Test
    void blockedRequestShortCircuitsWith403AndNoChainCall() throws Exception {
        when(client.checkAccess("203.0.113.10", null))
                .thenReturn(MiddlewareTestSupport.status(true, "known bot"));
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        filter("async").doFilter(request, response, chain);

        verify(response).setStatus(403);
        verify(response).setHeader("X-Argos-Verdict", "BLOCK");
        verify(response).setHeader("X-Argos-Reason", "known bot");
        assertTrue(body.toString().contains("known bot"));
        verifyNoInteractions(chain);
        verify(client, never()).queueEvent(any(), any());
    }

    @Test
    void excludedPathBypassesArgos() throws Exception {
        HttpServletRequest request = MiddlewareTestSupport.request("");
        when(request.getRequestURI()).thenReturn("/health/live");

        filter("sync").doFilter(request, MiddlewareTestSupport.response(body), chain);

        verify(chain).doFilter(any(), any());
        verify(client, never()).checkAccess(any(), any());
    }

    @Test
    void asyncModeQueuesEventAndAllowsRequest() throws Exception {
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        filter("async").doFilter(request, response, chain);

        verify(client).queueEvent(any(), eq(Map.of("source", "middleware-servlet-async")));
        verify(response).setHeader("X-Argos-Verdict", "allow");
        verify(response).setHeader("X-Argos-Reason", "async_pending");
        verify(chain).doFilter(any(), any());
    }

    @Test
    void syncAllowedEventContinuesChainWithVerdictHeader() throws Exception {
        when(client.ingest(any(), any())).thenReturn(MiddlewareTestSupport.event("ALLOW", "ok"));
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        filter("sync").doFilter(request, response, chain);

        verify(client).ingest(any(), eq(Map.of("source", "middleware-servlet-sync")));
        verify(response).setHeader("X-Argos-Verdict", "ALLOW");
        verify(chain).doFilter(any(), any());
    }

    @Test
    void syncBlockedEventReturns403() throws Exception {
        when(client.ingest(any(), any())).thenReturn(MiddlewareTestSupport.event("BLOCK", "bad payload"));
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        filter("sync").doFilter(request, response, chain);

        verify(response).setStatus(403);
        verify(response).setHeader("X-Argos-Reason", "bad payload");
        assertTrue(body.toString().contains("bad payload"));
        verifyNoInteractions(chain);
    }

    @Test
    void ingestFailureFailsOpenAndContinues() throws Exception {
        when(client.ingest(any(), any())).thenThrow(new RuntimeException("gateway down"));
        HttpServletRequest request = MiddlewareTestSupport.request("");

        filter("sync").doFilter(request, MiddlewareTestSupport.response(body), chain);

        verify(chain).doFilter(any(), any());
    }

    @Test
    void blockCheckFailureFailsOpenAndContinues() throws Exception {
        when(client.checkAccess(any(), any())).thenThrow(new RuntimeException("cache down"));
        HttpServletRequest request = MiddlewareTestSupport.request("");

        filter("async").doFilter(request, MiddlewareTestSupport.response(body), chain);

        verify(chain).doFilter(any(), any());
        verify(client).queueEvent(any(), any());
    }

    @Test
    void bodyIsCapturedWhenEnabled() throws Exception {
        MiddlewareConfig config = new MiddlewareConfig();
        config.setIncludeBody(true);
        config.setIncludeHeaders(false);
        HttpServletRequest request = MiddlewareTestSupport.request("{\"amount\":10}");

        new ArgosServletFilter(client, config).doFilter(request, MiddlewareTestSupport.response(body), chain);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(client).queueEvent(payload.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) payload.getValue().get("data");
        assertEquals("{\"amount\":10}", data.get("body"));
        assertFalse(data.containsKey("headers"));
        assertEquals("a=1", data.get("query"));
    }

    @Test
    void trustedProxyChainResolvesRealClientIp() throws Exception {
        ArgosConfig proxyConfig = ArgosConfig.builder("key")
                .environmentId(ENV)
                .trustedProxies(java.util.List.of("10.0.0.0/8"))
                .build();
        when(client.getConfig()).thenReturn(proxyConfig);
        HttpServletRequest request = MiddlewareTestSupport.request("");
        when(request.getRemoteAddr()).thenReturn("10.1.2.3");
        when(request.getHeader("X-Forwarded-For")).thenReturn("198.51.100.7, 10.9.9.9");

        filter("async").doFilter(request, MiddlewareTestSupport.response(body), chain);

        verify(client).checkAccess("198.51.100.7", null);
    }
}
