package com.argossecops.argos.middleware;

import com.argossecops.argos.support.MiddlewareTestSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CachedBodyRequestWrapperTest {

    @Test
    void bodyCanBeReadRepeatedlyAsStreamAndReader() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getInputStream()).thenReturn(
                MiddlewareTestSupport.inputStream("hello world".getBytes(StandardCharsets.UTF_8)));

        CachedBodyRequestWrapper wrapper = new CachedBodyRequestWrapper(request);

        assertEquals("hello world", wrapper.getBody());
        assertArrayEquals("hello world".getBytes(StandardCharsets.UTF_8), wrapper.getInputStream().readAllBytes());
        assertArrayEquals("hello world".getBytes(StandardCharsets.UTF_8), wrapper.getInputStream().readAllBytes());
        assertEquals("hello world", wrapper.getReader().readLine());
    }

    @Test
    void emptyBodyIsHandled() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getInputStream()).thenReturn(MiddlewareTestSupport.inputStream(new byte[0]));

        CachedBodyRequestWrapper wrapper = new CachedBodyRequestWrapper(request);
        assertEquals("", wrapper.getBody());
        assertTrue(wrapper.getInputStream().isFinished());
    }
}
