package com.argossecops.argos.validation;

import com.argossecops.argos.exception.ArgosException.ArgosValidationException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Validation logic for Argos metadata.
 */
public class MetadataValidator {
    private static final Pattern UUID_PATTERN = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern IPV4_PATTERN = Pattern.compile("^(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)$");
    private static final Pattern IPV6_PATTERN = Pattern.compile("^([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}$|^(([0-9a-fA-F]{1,4}:){0,6}[0-9a-fA-F]{1,4})?::(([0-9a-fA-F]{1,4}:){0,6}[0-9a-fA-F]{1,4})?$");
    private static final Pattern RFC3339_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})$");

    public static void validateMetadata(Map<String, String> metadata) {
        if (metadata == null) return;

        List<Map<String, String>> errors = new ArrayList<>();

        // externalID is required
        String extId = metadata.get("externalID");
        if (extId == null || extId.isEmpty()) {
            extId = metadata.get("external_id");
        }
        if (extId == null || extId.isEmpty()) {
            addError(errors, "externalID", "cannot be empty");
        } else if (extId.length() > 512) {
            addError(errors, "externalID", "exceeds maximum length");
        }

        // env_id
        String envId = metadata.get("env_id");
        if (envId == null) envId = metadata.get("environment_id");
        if (envId != null && !envId.isEmpty() && !UUID_PATTERN.matcher(envId).matches()) {
            addError(errors, "env_id", "must be a valid UUID");
        }

        // client_ip
        String clientIp = metadata.get("client_ip");
        if (clientIp == null) clientIp = metadata.get("ipAddress");
        if (clientIp != null && !clientIp.isEmpty()) {
            if (!IPV4_PATTERN.matcher(clientIp).matches() && !IPV6_PATTERN.matcher(clientIp).matches()) {
                addError(errors, "client_ip", "invalid IP address format");
            }
        }

        // timestamp
        String timestamp = metadata.get("timestamp");
        if (timestamp == null) timestamp = metadata.get("time");
        if (timestamp != null && !timestamp.isEmpty() && !RFC3339_PATTERN.matcher(timestamp).matches()) {
            addError(errors, "timestamp", "must be a valid RFC3339 datetime");
        }

        // userAgent
        String ua = metadata.get("userAgent");
        if (ua == null) ua = metadata.get("user_agent");
        if (ua != null && ua.length() > 1024) {
            addError(errors, "userAgent", "exceeds maximum length");
        }

        // sessionID
        String sid = metadata.get("sessionID");
        if (sid == null) sid = metadata.get("session_id");
        if (sid != null && sid.length() > 256) {
            addError(errors, "sessionID", "exceeds maximum length");
        }

        if (!errors.isEmpty()) {
            throw new ArgosValidationException("Validation failed", errors);
        }
    }

    private static void addError(List<Map<String, String>> errors, String field, String message) {
        Map<String, String> error = new HashMap<>();
        error.put("field", field);
        error.put("message", message);
        errors.add(error);
    }
}
