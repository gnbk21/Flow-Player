package com.brouken.player;

import java.net.InetAddress;
import java.net.URI;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Native endpoint validation and DNS-SD formatting. */
final class FlowEndpoint {
    static String root(String raw) throws Exception {
        URI uri = new URI(raw.trim());
        String host = uri.getHost();
        if (host == null || uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getFragment()!=null
                || uri.getPort()==0 || uri.getPort()>65535 || host.contains("%")
                || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) throw new IOException();
        if (!"https".equals(uri.getScheme())) {
            if (!"http".equals(uri.getScheme()) ||
                    !host.matches("(?:192\\.168|10\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}|127\\.0\\.0\\.1")) {
                throw new IOException();
            }
        }
        return uri.getScheme()+"://"+uri.getRawAuthority();
    }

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
