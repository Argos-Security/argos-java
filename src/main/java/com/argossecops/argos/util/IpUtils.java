package com.argossecops.argos.util;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * IP address utilities.
 */
public class IpUtils {
    
    public static String extractClientIp(String directIp, String xForwardedFor, String xRealIp, List<String> trustedProxies) {
        if (directIp == null || directIp.isEmpty()) {
            directIp = "unknown";
        }

        if (trustedProxies == null || trustedProxies.isEmpty()) {
            return directIp;
        }

        boolean isTrusted = false;
        for (String cidr : trustedProxies) {
            if (isIpInCidr(directIp, cidr)) {
                isTrusted = true;
                break;
            }
        }

        if (!isTrusted) {
            return directIp;
        }

        if (xForwardedFor != null && !xForwardedFor.isEmpty()) {
            String[] parts = xForwardedFor.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String part = parts[i].trim();
                if (part.isEmpty()) continue;

                boolean partTrusted = false;
                for (String cidr : trustedProxies) {
                    if (isIpInCidr(part, cidr)) {
                        partTrusted = true;
                        break;
                    }
                }

                if (!partTrusted) {
                    return part;
                }
            }
        }

        if (xRealIp != null && !xRealIp.isEmpty()) {
            return xRealIp;
        }

        return directIp;
    }

    public static boolean isIpInCidr(String ip, String cidr) {
        try {
            if (!cidr.contains("/")) {
                return ip.equals(cidr);
            }

            String[] parts = cidr.split("/");
            String networkAddr = parts[0];
            int prefixLength = Integer.parseInt(parts[1]);

            InetAddress inetIp = InetAddress.getByName(ip);
            InetAddress inetNetwork = InetAddress.getByName(networkAddr);

            byte[] ipBytes = inetIp.getAddress();
            byte[] networkBytes = inetNetwork.getAddress();

            if (ipBytes.length != networkBytes.length) {
                return false;
            }

            int fullBytes = prefixLength / 8;
            int remainingBits = prefixLength % 8;

            for (int i = 0; i < fullBytes; i++) {
                if (ipBytes[i] != networkBytes[i]) {
                    return false;
                }
            }

            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (ipBytes[fullBytes] & mask) == (networkBytes[fullBytes] & mask);
            }

            return true;
        } catch (UnknownHostException | NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return false;
        }
    }
}
