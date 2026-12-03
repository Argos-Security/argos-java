package com.argossecops.argos.support;

import com.argossecops.argos.models.BlockStatus;
import com.argossecops.argos.models.Decision;
import com.argossecops.argos.models.Event;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class MiddlewareTestSupport {

    private MiddlewareTestSupport() {
    }

    public static HttpServletRequest request(String body) throws IOException {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/orders");
        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn("203.0.113.10");
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getQueryString()).thenReturn("a=1");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(request.getInputStream()).thenReturn(inputStream(bytes));
        return request;
    }

    public static ServletInputStream inputStream(byte[] bytes) {
        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                // synchronous test stream
            }

            @Override
            public int read() {
                return in.read();
            }
        };
    }

    public static HttpServletResponse response(StringWriter out) throws IOException {
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(out, true));
        return response;
    }

    public static BlockStatus status(boolean blocked, String reason) {
        BlockStatus status = new BlockStatus();
        status.setBlocked(blocked);
        status.setBlockReason(reason);
        return status;
    }

    public static Event event(String signal, String reason) {
        return new Event("evt_1", "sess_1", "env_1", "2026-01-01T00:00:00Z",
                signal, new Decision(signal, reason), 0.5);
    }
}
