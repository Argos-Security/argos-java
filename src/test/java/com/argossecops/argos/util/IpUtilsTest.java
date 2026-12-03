package com.argossecops.argos.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IpUtilsTest {

    @Test
    void ignoresForwardedHeadersWhenNoProxyIsTrusted() {
        assertEquals("203.0.113.9", IpUtils.extractClientIp(
                "203.0.113.9", "1.2.3.4", "5.6.7.8", List.of()));
        assertEquals("203.0.113.9", IpUtils.extractClientIp(
                "203.0.113.9", "1.2.3.4", "5.6.7.8", null));
    }

    @Test
    void ignoresForwardedHeadersFromUntrustedDirectPeer() {
        assertEquals("203.0.113.9", IpUtils.extractClientIp(
                "203.0.113.9", "1.2.3.4", "5.6.7.8", List.of("10.0.0.0/8")));
    }

    @Test
    void extractsRightmostUntrustedAddressFromForwardedChain() {
        String ip = IpUtils.extractClientIp(
                "10.1.2.3",
                "198.51.100.7, 10.9.9.9, 10.1.2.3",
                null,
                List.of("10.0.0.0/8"));
        assertEquals("198.51.100.7", ip);
    }

    @Test
    void skipsTrustedHopsWhenWalkingRightToLeft() {
        String ip = IpUtils.extractClientIp(
                "10.1.2.3",
                "198.51.100.7, 10.9.9.9",
                null,
                List.of("10.0.0.0/8"));
        assertEquals("198.51.100.7", ip);
    }

    @Test
    void fallsBackToRealIpWhenForwardedChainIsAllTrusted() {
        String ip = IpUtils.extractClientIp(
                "10.1.2.3", "10.9.9.9", "198.51.100.7", List.of("10.0.0.0/8"));
        assertEquals("198.51.100.7", ip);
    }

    @Test
    void fallsBackToDirectIpWhenEverythingIsTrusted() {
        assertEquals("10.1.2.3", IpUtils.extractClientIp(
                "10.1.2.3", "10.9.9.9", null, List.of("10.0.0.0/8")));
    }

    @Test
    void handlesUnknownDirectIpAndIpv6() {
        assertEquals("unknown", IpUtils.extractClientIp(null, null, null, List.of()));
        assertTrue(IpUtils.isIpInCidr("2001:db8::1", "2001:db8::/32"));
        assertTrue(IpUtils.isIpInCidr("2001:db8::1", "2001:db8::1"));
        assertFalse(IpUtils.isIpInCidr("2001:db8::1", "2001:dead::/32"));
    }

    @Test
    void cidrEdgeCases() {
        assertTrue(IpUtils.isIpInCidr("192.168.1.5", "192.168.1.0/24"));
        assertFalse(IpUtils.isIpInCidr("192.168.2.5", "192.168.1.0/24"));
        assertTrue(IpUtils.isIpInCidr("10.1.2.3", "10.0.0.0/8"));
        assertFalse(IpUtils.isIpInCidr("11.1.2.3", "10.0.0.0/8"));
        assertFalse(IpUtils.isIpInCidr("not-an-ip", "10.0.0.0/8"));
        assertFalse(IpUtils.isIpInCidr("10.1.2.3", "10.0.0.0/notanumber"));
        assertFalse(IpUtils.isIpInCidr("10.1.2.3", "10.0.0.0/99"));
        assertFalse(IpUtils.isIpInCidr("10.1.2.3", "2001:db8::/32"));
    }
}
