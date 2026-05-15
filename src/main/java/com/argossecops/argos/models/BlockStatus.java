package com.argossecops.argos.models;

/**
 * Result of an access check.
 */
public class BlockStatus {
    private boolean ipBlocked = false;
    private String ipReason = "";
    private boolean userBlocked = false;
    private String userReason = "";
    private boolean blocked = false;
    private String blockReason = "";

    public boolean isIpBlocked() { return ipBlocked; }
    public void setIpBlocked(boolean ipBlocked) { this.ipBlocked = ipBlocked; }

    public String getIpReason() { return ipReason; }
    public void setIpReason(String ipReason) { this.ipReason = ipReason; }

    public boolean isUserBlocked() { return userBlocked; }
    public void setUserBlocked(boolean userBlocked) { this.userBlocked = userBlocked; }

    public String getUserReason() { return userReason; }
    public void setUserReason(String userReason) { this.userReason = userReason; }

    public boolean isBlocked() { return blocked; }
    public void setBlocked(boolean blocked) { this.blocked = blocked; }

    public String getBlockReason() { return blockReason; }
    public void setBlockReason(String blockReason) { this.blockReason = blockReason; }

    @Override
    public String toString() {
        return "BlockStatus{blocked=" + blocked + ", reason='" + blockReason + "'}";
    }
}
