package com.brouken.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class FlowTimingTest {
    @Test public void openingAndRewind() {
        assertEquals(100,FlowTiming.effective(139999,140000,8000,100));
        assertEquals(8100,FlowTiming.effective(140000,140000,8000,100));
        assertEquals(8100,FlowTiming.effective(960000,140000,8000,100));
        assertEquals(100,FlowTiming.effective(0,140000,8000,100));
    }
    @Test public void limits(){
        assertEquals(-12000,FlowTiming.effective(1,0,Integer.MIN_VALUE,0));
        assertEquals(12000,FlowTiming.effective(1,0,Integer.MAX_VALUE,0));
    }
}
