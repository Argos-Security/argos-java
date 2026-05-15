package com.argossecops.argos.middleware;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Configuration for Argos middleware.
 */
public class MiddlewareConfig {
    private String mode = "async";
    private boolean includeHeaders = true;
    private boolean includeBody = true;
    private Set<String> excludePaths = new HashSet<>(Arrays.asList("/health", "/metrics", "/_health", "/static", "/favicon.ico"));
    private String identityHeader = "X-User-ID";

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }

    public boolean isIncludeHeaders() { return includeHeaders; }
    public void setIncludeHeaders(boolean includeHeaders) { this.includeHeaders = includeHeaders; }

    public boolean isIncludeBody() { return includeBody; }
    public void setIncludeBody(boolean includeBody) { this.includeBody = includeBody; }

    public Set<String> getExcludePaths() { return excludePaths; }
    public void setExcludePaths(Set<String> excludePaths) { this.excludePaths = excludePaths; }

    public String getIdentityHeader() { return identityHeader; }
    public void setIdentityHeader(String identityHeader) { this.identityHeader = identityHeader; }
}
