package com.brouken.player;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;

/** Foreground discovery. Selection fills the pairing form without sending credentials. */
final class FlowDiscovery implements NsdManager.DiscoveryListener, DefaultLifecycleObserver {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedHashSet<String> addresses = new LinkedHashSet<>();
    private final ArrayDeque<NsdServiceInfo> pending = new ArrayDeque<>();
    private final NsdManager manager;
    private final AlertDialog dialog;
    private final FragmentActivity owner;
    private boolean closed, resolving;
    private int attempts;

    static void show(FragmentActivity owner) {
        new FlowDiscovery(owner).start();
    }

    private FlowDiscovery(FragmentActivity owner) {
        this.owner = owner;
        manager = owner.getSystemService(NsdManager.class);
        dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(owner)
                .setTitle(R.string.flow_discovery)
                .setMessage(R.string.flow_searching)
                .setNeutralButton(R.string.flow_connect, (d,w) -> select())
                .setPositiveButton(android.R.string.cancel, null).create();
    }

    private void select() {
        String[] targets = addresses.toArray(new String[0]);
        if (targets.length == 0) { FlowConnection.show(owner); return; }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(owner).setTitle(R.string.flow_discovery)
            .setItems(targets,(dialog,which) -> FlowConnection.show(owner,targets[which]))
            .setNegativeButton(android.R.string.cancel,null).show();
    }

    private void start() {
        dialog.setOnDismissListener(d -> finish(false));
        dialog.show();
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) message.setTextIsSelectable(true);
        owner.getLifecycle().addObserver(this);
        main.postDelayed(() -> finish(false), 12000);
        try {
            manager.discoverServices("_torrserver._tcp", NsdManager.PROTOCOL_DNS_SD, this);
        } catch (RuntimeException e) {
            finish(true);
        }
    }

    private void finish(boolean error) {
        if (closed) return;
        closed = true;
        pending.clear();
        main.removeCallbacksAndMessages(null);
        try { manager.stopServiceDiscovery(this); } catch (RuntimeException ignored) { }
        owner.getLifecycle().removeObserver(this);
        if (dialog.isShowing()) render(error);
    }

    private void render(boolean error) {
        String status = error ? owner.getString(R.string.flow_scan_error)
                : !addresses.isEmpty() ? String.join("\n", addresses)
                : owner.getString(closed ? R.string.flow_scan_empty : R.string.flow_searching);
        dialog.setMessage(status + "\n\n" + owner.getString(R.string.flow_untrusted));
    }

    public void onStop(LifecycleOwner owner) {
        finish(false);
        dialog.dismiss();
    }

    public void onDiscoveryStarted(String type) {}
    public void onDiscoveryStopped(String type) { main.post(() -> finish(false)); }
    public void onStartDiscoveryFailed(String type, int code) { main.post(() -> finish(true)); }
    public void onStopDiscoveryFailed(String type, int code) { main.post(() -> finish(true)); }
    public void onServiceLost(NsdServiceInfo service) { /* results describe this one scan */ }
    public void onServiceFound(NsdServiceInfo service) {
        main.post(() -> {
            if (closed || attempts >= 24) return;
            attempts++;
            pending.add(service);
            next();
        });
    }

    // Older versions of NSD allow only one pending resolution per process.
    @SuppressWarnings("deprecation")
    private void next() {
        if (closed || resolving || pending.isEmpty()) return;
        resolving = true;
        try {
            manager.resolveService(pending.remove(), new NsdManager.ResolveListener() {
                public void onResolveFailed(NsdServiceInfo info, int code) { resolved(null); }
                public void onServiceResolved(NsdServiceInfo info) {
                    resolved(FlowEndpoint.format(info.getHost(), info.getPort(), info.getAttributes().get("https")));
                }
            });
        } catch (RuntimeException ex) {
            resolved(null);
        }
    }

    private void resolved(String endpoint) {
        main.post(() -> {
            if (closed) return;
            if (endpoint != null && addresses.add(endpoint)) render(false);
            resolving = false;
            next();
        });
    }
}
