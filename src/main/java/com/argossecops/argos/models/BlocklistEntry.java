package com.argossecops.argos.models;

import java.util.Map;

/**
 * Represents an entry in the blocklist.
 */
public class BlocklistEntry {
    private final String id;
    private final String type;
    private final String value;
    private final String reason;
    private final String blockedAt;
    private final String expiresAt;
    private final String environmentId;

    public BlocklistEntry(String id, String type, String value, String reason, String blockedAt, String expiresAt, String environmentId) {
        this.id = id;
        this.type = type;
        this.value = value;
        this.reason = reason;
        this.blockedAt = blockedAt;
        this.expiresAt = expiresAt;
        this.environmentId = environmentId;
    }

    public String getId() { return id; }
    public String getType() { return type; }
    public String getValue() { return value; }
    public String getReason() { return reason; }
    public String getBlockedAt() { return blockedAt; }
    public String getExpiresAt() { return expiresAt; }
    public String getEnvironmentId() { return environmentId; }

    public boolean isIp() { return "ip".equals(type); }
    public boolean isUser() { return "user".equals(type); }

    public static BlocklistEntry fromMap(Map<String, Object> data) {
        if (data == null) return null;
        return new BlocklistEntry(
            (String) data.get("id"),
            (String) data.get("type"),
            (String) data.get("value"),
            (String) data.getOrDefault("reason", ""),
            (String) data.getOrDefault("blocked_at", ""),
            (String) data.get("expires_at"),
            (String) data.getOrDefault("environment_id", "")
        );
    }

    @Override
    public String toString() {
        return "BlocklistEntry{type='" + type + "', value='" + value + "'}";
    }
}
