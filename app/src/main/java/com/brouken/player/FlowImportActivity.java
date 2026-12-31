package com.brouken.player;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.widget.EditText;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Exported entry point. Never connect, read a stream or send metadata on receipt. */
public final class FlowImportActivity extends AppCompatActivity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private FlowConnection owner;
    private final String job = UUID.randomUUID().toString();
    private JSONObject request;
    private final ActivityResultLauncher<String[]> choose = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) finish();
                else consent(null, uri);
            });

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Accent.apply(this);
        owner = FlowConnection.connected();
        if (owner == null || !owner.features.addMedia) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setMessage(R.string.flow_permission)
                    .setPositiveButton(R.string.flow_hub, (d, w) -> { FlowLibraryActivity.open(this); finish(); })
                    .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
            return;
        }
        Intent intent = getIntent();
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action) && "application/x-bittorrent".equals(intent.getType())) {
            Object extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (!(extra instanceof Uri)) { error(); return; }
            consent(null, (Uri) extra);
            return;
        }
        EditText text = new EditText(this);
        text.setHint(R.string.flow_magnet);
        text.setMaxLines(4);
        text.setSaveEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 26) text.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        String input = Intent.ACTION_VIEW.equals(action) ? intent.getDataString() :
                Intent.ACTION_SEND.equals(action) ? intent.getStringExtra(Intent.EXTRA_TEXT) : null;
        if (input != null && input.length() <= 16384 && input.trim().startsWith("magnet:?"))
            text.setText(input.trim());
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(R.string.flow_add).setView(text)
                .setNeutralButton(R.string.flow_torrent, (d, w) ->
                        choose.launch(new String[]{"application/x-bittorrent","application/octet-stream"}))
                .setPositiveButton(R.string.flow_preview, (d, w) -> consent(text.getText().toString().trim(), null))
                .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                .setOnCancelListener(d -> finish()).show();
    }

    private void consent(String magnet, Uri file) {
        if (file == null ? magnet == null || !magnet.startsWith("magnet:?") || magnet.length() > 16384
                : !"content".equals(file.getScheme()) || file.getAuthority() == null
                    || file.getAuthority().startsWith(getPackageName())) { error(); return; }
        String label = file == null ? "Magnet" : file.getAuthority();
        // Android magnet URIs are opaque. Display the source without exposing query secrets.
        if (label == null) label = "Magnet";
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(R.string.flow_preview)
                .setMessage(label + "\n\n" + getString(R.string.flow_import_warning, owner.base))
                .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .setPositiveButton(R.string.flow_preview, (d, w) -> send(magnet, file, null)).show();
    }

    private String read(Uri file) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(file);
             ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            if (in == null) throw new IOException();
            byte[] block = new byte[32768];
            for (int n; (n = in.read(block)) >= 0;) {
                if (data.size() + n > 2 * 1024 * 1024) throw new IOException();
                data.write(block, 0, n);
            }
            return Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
        }
    }

    private void send(String magnet, Uri file, String confirmed) {
        AlertDialog pending = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setMessage(R.string.flow_loading)
                .setOnCancelListener(d -> finish()).show();
        io.execute(() -> {
            try {
                if (request == null) {
                    JSONObject data = new JSONObject().put("id", job);
                    if (file == null) data.put("magnet", magnet);
                    else data.put("document", read(file));
                    request = data;
                }
                if (confirmed != null) request.put("confirm", confirmed);
                if (Thread.currentThread().isInterrupted() || !owner.active()) throw new IOException();
                JSONObject result = owner.call("device/import", request);
                String hash = result.getString("hash");
                if (!hash.matches("[0-9a-f]{40}|[0-9a-f]{64}")) throw new IOException();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    pending.dismiss();
                    if (!owner.active()) { error(); return; }
                    String title = result.optString("title", "");
                    if (result.optBoolean("accepted")) {
                        Toast.makeText(this, R.string.flow_added, Toast.LENGTH_LONG).show();
                        open(hash, title);
                        return;
                    }
                    boolean duplicate = result.optBoolean("duplicate");
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(duplicate ? R.string.flow_existing : R.string.flow_confirm_add)
                            .setMessage(title + "\n\n" + hash + "\n\n" + owner.base)
                            .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                            .setOnCancelListener(d -> finish())
                            .setPositiveButton(duplicate ? R.string.flow_open_title : R.string.flow_confirm_add, (d, w) -> {
                                if (duplicate) open(hash, title);
                                else send(null, null, hash);
                            }).show();
                });
            } catch (Exception failed) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    pending.dismiss();
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setMessage(R.string.flow_import_problem)
                            .setNegativeButton(android.R.string.cancel, (d,w) -> finish())
                            .setOnCancelListener(d -> finish())
                            .setPositiveButton(R.string.flow_retry, (d,w) -> send(magnet, file, confirmed)).show();
                });
            }
        });
    }

    private void error() {
        Toast.makeText(this, R.string.flow_import_problem, Toast.LENGTH_LONG).show();
        finish();
    }

    private void open(String hash, String title) {
        startActivity(new Intent(this, FlowLibraryActivity.class)
                .putExtra("imported_hash", hash).putExtra("imported_title", title));
        finish();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}
