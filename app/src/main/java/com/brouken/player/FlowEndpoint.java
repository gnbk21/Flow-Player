package com.brouken.player;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

/** The SRV port is the primary port. A different https TXT port is a second listener. */
final class FlowEndpoint {
    static String format(InetAddress ip, int port, byte[] https) {
        if (ip == null || ip.isLoopbackAddress() || ip.isAnyLocalAddress() || ip.isMulticastAddress()
                || port < 1 || port > 65535) return null;
        String addr = ip.getHostAddress();
        if (addr == null || addr.contains("%")) return null;
        if (addr.contains(":")) addr = "[" + addr + "]";
        boolean tls = https != null && Integer.toString(port).equals(new String(https, StandardCharsets.US_ASCII));
        return (tls ? "https://" : "http://") + addr + ":" + port;
    }
}
