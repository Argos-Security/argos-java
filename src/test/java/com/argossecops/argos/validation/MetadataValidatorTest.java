package com.argossecops.argos.validation;

import com.argossecops.argos.exception.ArgosException.ArgosValidationException;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MetadataValidatorTest {

    private static Map<String, String> valid() {
        Map<String, String> m = new HashMap<>();
        m.put("externalID", "user-1");
        return m;
    }

    @Test
    void nullAndMinimalMetadataAreAccepted() {
        assertDoesNotThrow(() -> MetadataValidator.validateMetadata(null));
        assertDoesNotThrow(() -> MetadataValidator.validateMetadata(Map.of("externalID", "x")));
    }

    @Test
    void externalIdIsRequiredAndBounded() {
        ArgosValidationException missing = assertThrows(ArgosValidationException.class,
                () -> MetadataValidator.validateMetadata(new HashMap<>()));
        assertEquals("externalID", missing.getErrors().get(0).get("field"));

        Map<String, String> tooLong = valid();
        tooLong.put("externalID", "x".repeat(513));
        assertThrows(ArgosValidationException.class, () -> MetadataValidator.validateMetadata(tooLong));
    }

    @Test
    void externalIdAliasIsAccepted() {
        assertDoesNotThrow(() -> MetadataValidator.validateMetadata(Map.of("external_id", "x")));
    }

    @Test
    void environmentIdMustBeUuidWhenPresent() {
        Map<String, String> ok = valid();
        ok.put("env_id", "11111111-1111-1111-1111-111111111111");
        assertDoesNotThrow(() -> MetadataValidator.validateMetadata(ok));

        Map<String, String> bad = valid();
        bad.put("env_id", "env_123");
        ArgosValidationException ex = assertThrows(ArgosValidationException.class,
                () -> MetadataValidator.validateMetadata(bad));
        assertEquals("env_id", ex.getErrors().get(0).get("field"));
    }

    @Test
    void clientIpMustParseAsIpv4OrIpv6() {
        for (String ip : List.of("1.1.1.1", "255.255.255.255", "2001:db8::1", "::1")) {
            Map<String, String> m = valid();
            m.put("client_ip", ip);
            assertDoesNotThrow(() -> MetadataValidator.validateMetadata(m), "should accept " + ip);
        }
        for (String ip : List.of("999.1.1.1", "1.1.1", "not-an-ip", "2001:::1")) {
            Map<String, String> m = valid();
            m.put("client_ip", ip);
            assertThrows(ArgosValidationException.class,
                    () -> MetadataValidator.validateMetadata(m), "should reject " + ip);
        }
    }

    @Test
    void timestampMustBeRfc3339() {
        Map<String, String> ok = valid();
        ok.put("timestamp", "2026-12-03T10:15:30.123Z");
        assertDoesNotThrow(() -> MetadataValidator.validateMetadata(ok));

        Map<String, String> bad = valid();
        bad.put("timestamp", "03/12/2026 10:15");
        ArgosValidationException ex = assertThrows(ArgosValidationException.class,
                () -> MetadataValidator.validateMetadata(bad));
        assertEquals("timestamp", ex.getErrors().get(0).get("field"));
    }

    @Test
    void aggregatesMultipleErrors() {
        Map<String, String> bad = new HashMap<>();
        bad.put("env_id", "nope");
        bad.put("client_ip", "nope");
        bad.put("timestamp", "nope");
        ArgosValidationException ex = assertThrows(ArgosValidationException.class,
                () -> MetadataValidator.validateMetadata(bad));
        assertEquals(4, ex.getErrors().size()); // externalID + env_id + client_ip + timestamp
    }

    @Test
    void longUserAgentAndSessionAreRejected() {
        Map<String, String> ua = valid();
        ua.put("userAgent", "x".repeat(1025));
        assertThrows(ArgosValidationException.class, () -> MetadataValidator.validateMetadata(ua));

        Map<String, String> sid = valid();
        sid.put("sessionID", "x".repeat(257));
        assertThrows(ArgosValidationException.class, () -> MetadataValidator.validateMetadata(sid));
    }

    @Test
    void aliasesForIpUserAgentAndSessionAreHonoured() {
        Map<String, String> m = valid();
        m.put("ipAddress", "203.0.113.5");
        m.put("user_agent", "JUnit");
        m.put("session_id", "s1");
        assertDoesNotThrow(() -> MetadataValidator.validateMetadata(m));
    }
}
