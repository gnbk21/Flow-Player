package com.brouken.player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** Feature advertisement only. This never establishes trust or authorizes a request. */
final class FlowCapabilities {
    final boolean fileHandoff;
    final boolean pairing;
    final boolean continuity;

    private FlowCapabilities(boolean fileHandoff, boolean pairing, boolean continuity) {
        this.fileHandoff = fileHandoff;
        this.pairing = pairing;
        this.continuity = continuity;
    }

    static FlowCapabilities read(JSONObject response) {
        FlowCapabilities unavailable = new FlowCapabilities(false, false, false);
        if (response == null || !Integer.valueOf(1).equals(response.opt("version"))) {
            return unavailable;
        }
        JSONArray features = response.optJSONArray("features");
        if (features == null) return unavailable;
        Set<String> names = new HashSet<>();
        for (int i = 0; i < features.length(); i++) {
            Object item = features.opt(i);
            if (!(item instanceof String) || !names.add((String) item)) return unavailable;
        }
        boolean pairing = Boolean.TRUE.equals(response.opt("paired_devices"));
        return new FlowCapabilities(names.contains("file_handoff"), pairing,
                pairing && names.contains("sessions") && names.contains("progress"));
    }
}
