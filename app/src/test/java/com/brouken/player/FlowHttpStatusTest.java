package com.brouken.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class FlowHttpStatusTest {
    @Test public void keepOnlyStatus() {
        String raw = "HTTP error 410\nFailed to open http://lan/flow/play/private?ss=x";
        assertEquals("HTTP error 410", FlowHttpStatus.reason(raw));
        assertEquals(410, FlowHttpStatus.read("Response code: 410"));
        assertEquals(410, FlowHttpStatus.read("[ffmpeg] HTTP/1.1 410 Gone"));
        assertEquals(0, FlowHttpStatus.read("Failed http://host/flow/play/410abc"));
        assertFalse(FlowHttpStatus.reason("http://user:secret@host").contains("secret"));
        assertEquals(503, FlowHttpStatus.read("HTTP error 503"));
    }
}
