package com.brouken.player;

import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

public class FlowEndpointTest {
    @Test public void respectsPortHostAndScheme() throws Exception {
        InetAddress host = InetAddress.getByName("192.168.1.10");
        assertEquals("http://192.168.1.10:8091", FlowEndpoint.format(host,8091,"8443".getBytes()));
        assertEquals("https://192.168.1.10:8443", FlowEndpoint.format(host,8443,"8443".getBytes()));
        assertTrue(FlowEndpoint.format(InetAddress.getByName("fd00::4"),8123,null).endsWith("]:8123"));
        assertNull(FlowEndpoint.format(host,0,null));
        assertNull(FlowEndpoint.format(InetAddress.getLoopbackAddress(),8090,null));
        assertNull(FlowEndpoint.format(InetAddress.getByName("224.0.0.1"),8090,null));
    }
}
