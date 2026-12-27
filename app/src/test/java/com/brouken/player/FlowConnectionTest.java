package com.brouken.player;
import org.junit.Test;
import static org.junit.Assert.*;
public class FlowConnectionTest {
    @Test public void requireRootAndTrustedTransport() throws Exception {
        assertEquals("http://192.168.1.20:8091",FlowEndpoint.root("http://192.168.1.20:8091/"));
        assertEquals("https://example.org",FlowEndpoint.root("https://example.org"));
        for(String uri:new String[]{"http://example.org","http://172.32.0.1","http://192.168.1.3:0",
                "https://user@example.org","https://host/?secret","https://host/#x","https://host/flow/play/x"}){
            assertThrows(Exception.class,()->FlowEndpoint.root(uri));
        }
    }
}
