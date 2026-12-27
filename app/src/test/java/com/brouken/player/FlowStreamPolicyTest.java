package com.brouken.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class FlowStreamPolicyTest {
    private static final String VIDEO = "http://192.0.2.1:8091/flow/play/0123456789abcdef.0123456789abcdef";

    @Test public void repeatedBreakDoesNotFinishMovie() {
        assertTrue(FlowStreamPolicy.interrupted(VIDEO, 90_000, 600_000));
        assertTrue(FlowStreamPolicy.interrupted(VIDEO, 530_000, 600_000));
        assertFalse(FlowStreamPolicy.interrupted(VIDEO, 592_000, 600_000));
        assertFalse(FlowStreamPolicy.interrupted(VIDEO, 90_000, -1));
        assertFalse(FlowStreamPolicy.interrupted("https://example.org/movie", 90_000, 600_000));
    }

    @Test public void directVideoOnly() {
        assertTrue(FlowStreamPolicy.isDirect(VIDEO + "?ss=sample"));
        assertTrue(FlowStreamPolicy.isDirect(VIDEO.replace("http:", "https:") + "/media.mkv"));
        for (String suffix : new String[]{"/media.m3u8", "/media.vtt", "/../media.ts", "/manifest", "%2f"}) {
            assertFalse(FlowStreamPolicy.isDirect(VIDEO + suffix));
        }
        assertFalse(FlowStreamPolicy.isDirect("https://example.org/?url=" + VIDEO));
        assertFalse(FlowStreamPolicy.isDirect(VIDEO.replace("http:", "file:")));
        assertFalse(FlowStreamPolicy.isDirect(VIDEO.replace("//", "//user@")));
        assertFalse(FlowStreamPolicy.isDirect("http://a/flow/play/invalid input"));
        assertFalse(FlowStreamPolicy.isDirect(null));
    }

    @Test public void waitForPieceAndRangeRetryButGiveUpOnNoProgress() {
        assertTrue(FlowStreamPolicy.READ_MS > 60_000);
        assertTrue(FlowStreamPolicy.NO_PROGRESS_MS > FlowStreamPolicy.READ_MS);
        FlowStreamPolicy.Progress p = new FlowStreamPolicy.Progress(
                FlowStreamPolicy.NO_PROGRESS_MS, 0, 5_000, 2_000);
        assertTrue(p.waiting(30_000, 5_000, 2_000));
        assertTrue(p.waiting(60_000, 5_250, 2_000));
        assertTrue(p.waiting(80_000, 0, 2_250));
        assertTrue(p.waiting(130_000, 5_250, 2_250));
        assertFalse(p.waiting(160_000, 5_250, 2_250));
    }

    @Test public void unknownPositionsDoNotPreventRecovery() {
        FlowStreamPolicy.Progress p = new FlowStreamPolicy.Progress(30_000, 0, -1, -1);
        assertFalse(p.waiting(30_000, Long.MIN_VALUE + 1, 0));
    }
}
