package com.brouken.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class FlowRemoteClockTest {
    @Test public void exactLocations() {
        assertEquals(0, FlowScreens.seekMillis("00:00"));
        assertEquals(2537000, FlowScreens.seekMillis("42:17"));
        assertEquals(6190000, FlowScreens.seekMillis(" 1:43:10 "));
        assertEquals(604800000, FlowScreens.seekMillis("168:00:00"));
    }
    @Test public void refuseInvalidOrAmbiguousTimes() {
        for (String time : new String[]{"",":","3:2","1","0:60","-1:00","168:00:01","1:60:00","0:99:99","00:00:"})
            assertEquals(time, -1, FlowScreens.seekMillis(time));
    }
}
