package com.argossecops.argos.middleware;

import com.argossecops.argos.ArgosClient;
import com.argossecops.argos.ArgosConfig;
import com.argossecops.argos.support.MiddlewareTestSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ArgosSpringInterceptorTest {

    private static final String ENV = "11111111-1111-1111-1111-111111111111";

    private ArgosClient client;
    private StringWriter body;

    @BeforeEach
    void setUp() {
        client = mock(ArgosClient.class);
        body = new StringWriter();
        when(client.getConfig()).thenReturn(ArgosConfig.builder("key").environmentId(ENV).syncMode(true).build());
        when(client.checkAccess(any(), any())).thenReturn(MiddlewareTestSupport.status(false, ""));
    }

    private ArgosSpringInterceptor interceptor(String mode) {
        MiddlewareConfig config = new MiddlewareConfig();
        config.setMode(mode);
        return new ArgosSpringInterceptor(client, config);
    }

    @Test
    void excludedPathReturnsTrueWithoutCallingArgos() throws Exception {
        HttpServletRequest request = MiddlewareTestSupport.request("");
        when(request.getRequestURI()).thenReturn("/metrics");

        assertTrue(interceptor("sync").preHandle(request, MiddlewareTestSupport.response(body), new Object()));

        verify(client, never()).checkAccess(any(), any());
    }

    @Test
    void blockedRequestReturnsFalseAndWrites403() throws Exception {
        when(client.checkAccess("203.0.113.10", null))
                .thenReturn(MiddlewareTestSupport.status(true, "blocked user"));
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        assertFalse(interceptor("async").preHandle(request, response, new Object()));

        verify(response).setStatus(403);
        verify(response).setHeader("X-Argos-Verdict", "BLOCK");
        assertTrue(body.toString().contains("blocked user"));
        verify(client, never()).queueEvent(any(), any());
    }

    @Test
    void asyncModeQueuesEventAndReturnsTrue() throws Exception {
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        assertTrue(interceptor("async").preHandle(request, response, new Object()));

        verify(client).queueEvent(any(), any());
        verify(response).setHeader("X-Argos-Verdict", "allow");
    }

    @Test
    void syncBlockReturnsFalse() throws Exception {
        when(client.ingest(any(), any())).thenReturn(MiddlewareTestSupport.event("BLOCK", "bot"));
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        assertFalse(interceptor("sync").preHandle(request, response, new Object()));

        verify(response).setStatus(403);
        verify(response).setHeader("X-Argos-Reason", "bot");
    }

    @Test
    void syncAllowReturnsTrueAndSetsHeader() throws Exception {
        when(client.ingest(any(), any())).thenReturn(MiddlewareTestSupport.event("ALLOW", ""));
        HttpServletRequest request = MiddlewareTestSupport.request("");
        HttpServletResponse response = MiddlewareTestSupport.response(body);

        assertTrue(interceptor("sync").preHandle(request, response, new Object()));
        verify(response).setHeader("X-Argos-Verdict", "ALLOW");
    }

    @Test
    void argosFailureFailsOpen() throws Exception {
        when(client.checkAccess(any(), any())).thenThrow(new RuntimeException("offline"));
        when(client.ingest(any(), any())).thenThrow(new RuntimeException("offline"));
        HttpServletRequest request = MiddlewareTestSupport.request("");

        assertTrue(interceptor("sync").preHandle(request, MiddlewareTestSupport.response(body), new Object()));
    }
}
