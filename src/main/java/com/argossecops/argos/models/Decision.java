package com.argossecops.argos.models;

import java.util.Objects;
import java.util.Set;

/**
 * Represents a decision/verdict from Argos.
 */
public class Decision {
    public static final String VERDICT_ALLOW = "allow";
    public static final String VERDICT_BLOCK = "block";
    public static final String VERDICT_PENDING = "pending";

    private static final Set<String> VALID_VERDICTS = Set.of(VERDICT_ALLOW, VERDICT_BLOCK, VERDICT_PENDING);

    private final String verdict;
    private final String reason;

    public Decision(String verdict, String reason) {
        String normalized = verdict == null ? "" : verdict.toLowerCase();
        if (!VALID_VERDICTS.contains(normalized)) {
            // Default to allow if unknown to be safe, but we should ideally log this
            this.verdict = VERDICT_ALLOW;
        } else {
            this.verdict = normalized;
        }
        this.reason = reason == null ? "" : reason;
    }

    public String getVerdict() { return verdict; }
    public String getReason() { return reason; }

    public boolean isAllowed() { return VERDICT_ALLOW.equals(verdict); }
    public boolean isBlocked() { return VERDICT_BLOCK.equals(verdict); }
    public boolean isPending() { return VERDICT_PENDING.equals(verdict); }

    @Override
    public String toString() {
        return "Decision{verdict='" + verdict + "', reason='" + reason + "'}";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Decision decision = (Decision) o;
        return Objects.equals(verdict, decision.verdict) && Objects.equals(reason, decision.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(verdict, reason);
    }
}
