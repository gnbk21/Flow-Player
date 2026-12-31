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
            if (!"http".equals(uri.getScheme()) || !localLiteral(host)) throw new IOException();
        }
        return uri.getScheme()+"://"+uri.getRawAuthority();
    }

    // Cleartext is a manually approved LAN exception. Do not resolve untrusted
    // hostnames to decide whether they qualify.
    private static boolean localLiteral(String raw) throws IOException {
        if (raw.startsWith("[") && raw.endsWith("]")) {
            String address = raw.substring(1, raw.length() - 1);
            if (!address.matches("[a-fA-F0-9:]+")) return false;
            byte[] bytes = InetAddress.getByName(address).getAddress();
            return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
        }
        String[] octets = raw.split("\\.", -1);
        if (octets.length != 4) return false;
        for (String part : octets) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        int a = Integer.parseInt(octets[0]), b = Integer.parseInt(octets[1]);
        return a == 10 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31)
                || raw.equals("127.0.0.1");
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
