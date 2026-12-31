package com.brouken.player;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class FlowCapabilitiesTest {
    private JSONObject proposed() throws Exception {
        return new JSONObject().put("version", 1).put("paired_devices", true)
                .put("features", new JSONArray().put("progress").put("sessions").put("future_feature"));
    }

    @Test public void permissionsFailClosed() throws Exception {
        JSONObject source = proposed();
        assertFalse(FlowCapabilities.read(source).offline);
        source.getJSONArray("features").put("device_shelf_edit");
        assertFalse(FlowCapabilities.read(source).editShelf);
        source.getJSONArray("features").put("device_shelf").put("device_offline");
        assertTrue(FlowCapabilities.read(source).editShelf);
        assertTrue(FlowCapabilities.read(source).offline);
        source.put("paired_devices", false);
        assertFalse(FlowCapabilities.read(source).offline);
        assertFalse(FlowCapabilities.read(source).editShelf);
    }

    @Test public void previousServerKeepsGuestHandoffSeparate() throws Exception {
        JSONObject previous = new JSONObject().put("version", 1).put("paired_devices", false)
                .put("features", new JSONArray().put("caption_choices").put("file_handoff").put("caption_attachment"));
        FlowCapabilities caps = FlowCapabilities.read(previous);
        assertTrue(caps.fileHandoff);
        assertFalse(caps.pairing);
        assertFalse(caps.continuity);
    }

    @Test public void requiresBothFeaturesAndPairedDeviceSupport() throws Exception {
        assertTrue(FlowCapabilities.read(proposed()).continuity);
        assertFalse(FlowCapabilities.read(proposed().put("paired_devices", false)).continuity);
        for (String feature : new String[]{"sessions", "progress"}) {
            JSONObject partial = proposed().put("features", new JSONArray().put(feature));
            assertTrue(FlowCapabilities.read(partial).pairing);
            assertFalse(FlowCapabilities.read(partial).continuity);
        }
    }

    @Test public void unknownOrMalformedResponsesDisableSync() throws Exception {
        assertFalse(FlowCapabilities.read(null).continuity);
        assertFalse(FlowCapabilities.read(proposed().put("version", 2)).continuity);
        assertFalse(FlowCapabilities.read(proposed().put("version", "1")).continuity);
        assertFalse(FlowCapabilities.read(proposed().put("paired_devices", "true")).continuity);
        assertFalse(FlowCapabilities.read(proposed().put("features", "progress,sessions")).continuity);
        for (Object bad : new Object[]{42, "sessions", JSONObject.NULL}) {
            JSONObject response = proposed();
            response.getJSONArray("features").put(bad);
            assertFalse(FlowCapabilities.read(response).continuity);
        }
    }
}
