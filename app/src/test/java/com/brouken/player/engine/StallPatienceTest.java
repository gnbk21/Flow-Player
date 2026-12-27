package com.brouken.player.engine;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StallPatienceTest {

    @Test
    public void highBitrateUsesOnlyAvailableMemory() {
        StallPatience p = new StallPatience();
        p.onStall(0);
        assertEquals(1500, p.recoveryMs(5000, 96_000_000, 24_000_000));
        assertEquals(8000, p.recoveryMs(8000, -1, 24_000_000));
    }

    @Test
    public void stopsCloseTogetherWaitLongerEachTime() {
        final StallPatience patience = new StallPatience();
        assertEquals(2_000, patience.onStall(0));
        assertEquals(4_000, patience.onStall(10_000));
        assertEquals(8_000, patience.onStall(30_000));
        assertEquals(16_000, patience.onStall(70_000));
        assertEquals(30_000, patience.onStall(80_000));
        assertEquals(30_000, patience.onStall(90_000));
        assertEquals(15_000, patience.onStall(150_000));
        assertEquals(3_750, patience.onStall(300_000));
    }

    @Test
    public void threeCalmMinutesStartOver() {
        final StallPatience patience = new StallPatience();
        patience.onStall(0);
        patience.onStall(5_000);
        assertEquals(2_000, patience.onStall(5_000 + StallPatience.CALM_MS + 1));
    }
}
