package com.brouken.player;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class PlaybackClockTest {
    @Test public void startupSeekPauseAndStallRemainSeparate() {
        PlaybackClock c = new PlaybackClock();
        c.observe(0, true, false, true, false);
        c.observe(1500, true, true, false, false);
        c.observe(2500, true, false, true, true);
        c.observe(3500, false, false, true, false);
        c.observe(5500, true, false, true, false);
        c.observe(6000, true, true, false, false);
        c.observe(7000, true, false, true, false);
        c.observe(7100, true, false, true, false);
        c.observe(7400, false, false, true, false);
        c.observe(9500, true, true, false, false);
        assertEquals(1500, c.startup);
        assertEquals(1500, c.lastSeek);
        assertEquals(1, c.seeks);
        assertEquals(1, c.count);
        assertEquals(400, c.stalled);
    }
}
