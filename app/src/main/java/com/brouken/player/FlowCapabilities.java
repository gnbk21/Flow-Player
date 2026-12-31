package com.brouken.player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** Feature advertisement only. This never establishes trust or authorizes a request. */
final class FlowCapabilities {
    final boolean fileHandoff, trusted, transfer, control,timing,art,reconcile,order,browse;
    final boolean pairing;
    final boolean continuity;
    final boolean shelf, editShelf, health, offline, addMedia;

    private FlowCapabilities(boolean fileHandoff, boolean pairing, boolean continuity, Set<String> features) {
        this.fileHandoff = fileHandoff;
        browse=pairing && features.contains("device_browse");
        art=pairing && features.contains("device_art");
        timing=pairing && features.contains("device_timing");
        transfer=pairing && features.contains("device_transfer");
        control=transfer && features.contains("device_control");
        trusted=pairing && features.contains("device_reconnect");
        this.pairing = pairing;
        order=pairing && features.contains("device_queue_order");
        reconcile=pairing && features.contains("device_reconcile");
        this.continuity = continuity;
        shelf = pairing && features.contains("device_shelf");
        editShelf = shelf && features.contains("device_shelf_edit");
        addMedia = pairing && features.contains("device_add");
        offline = pairing && features.contains("device_offline");
        health = pairing && features.contains("device_health");
    }

    static FlowCapabilities read(JSONObject response) {
        FlowCapabilities unavailable = new FlowCapabilities(false, false, false, new HashSet<>());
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
                pairing && names.contains("sessions") && names.contains("progress"), names);
    }
}
