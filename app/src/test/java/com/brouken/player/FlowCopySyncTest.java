package com.brouken.player;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class FlowCopySyncTest {
    @Test public void reviewBindsBothPositionsToOneFileAndProfile() throws Exception {
        JSONObject held=new JSONObject().put("hash","file").put("index",2).put("operation","a")
                .put("revision",3).put("scope","one");
        assertTrue(FlowCopySync.reviewed(new JSONObject(held.toString()),held));
        for(String k:new String[]{"hash","index","operation","revision","scope"})
            assertFalse(FlowCopySync.reviewed(new JSONObject(held.toString()).put(k,"10"),held));
    }
    @Test public void replayCannotDropARewind() throws Exception {
        JSONObject snapshot = new JSONObject().put("revision",1).put("operation","a").put("scope","one");
        JSONObject changed = new JSONObject(snapshot.toString()).put("operation","b").put("position_ms",31000);
        assertFalse(FlowCopySync.ack(changed,snapshot,3));
        assertTrue(FlowCopySync.ack(changed,snapshot,2));
        assertEquals("b", changed.getString("operation"));
        assertEquals(31000,changed.getInt("position_ms"));
        assertFalse(FlowCopySync.ack(changed,snapshot,2));
        JSONObject now = new JSONObject(changed.toString());
        now.put("scope","two");
        assertFalse(FlowCopySync.ack(now,changed,3));
        assertTrue(FlowCopySync.ack(changed,new JSONObject(changed.toString()),3));
        assertFalse(changed.has("operation"));
    }
}
