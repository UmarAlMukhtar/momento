package com.memento.local;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.memento.local.data.MemoryModels;
import com.memento.local.data.SqliteMemoryRepository;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/** Native Privacy Centre: honest storage disclosures, offline JSON backup, and explicit wipe. */
public final class PrivacyActivity extends Activity {
    private static final int REQ_EXPORT_JSON = 4401;

    private SqliteMemoryRepository repository;
    private TextView countsView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        repository = SqliteMemoryRepository.getInstance(this);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 18);
        root.setPadding(pad, UiKit.dp(this, 20), pad, UiKit.dp(this, 36));

        Button backBtn = UiKit.chipButton(this, "← Home", false);
        backBtn.setOnClickListener(v -> finish());
        root.addView(backBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        root.addView(UiKit.title(this, "Privacy & Local Storage", 24), UiKit.matchWrap(14, this));

        LinearLayout storeCard = UiKit.card(this);
        storeCard.addView(UiKit.eyebrow(this, "On this phone only"));
        countsView = UiKit.title(this, "", 17);
        storeCard.addView(countsView, UiKit.matchWrap(6, this));
        storeCard.addView(
                UiKit.body(
                        this,
                        "Places, objects, placements, confirmed photos and visual place fingerprints stay in app-private storage. Memento has no Internet permission and sends no telemetry."),
                UiKit.matchWrap(8, this));
        String migSummary = AssistantPrefs.getMigrationSummary(this);
        if (!migSummary.isEmpty()) {
            storeCard.addView(UiKit.muted(this, "Upgrade migration: " + migSummary), UiKit.matchWrap(8, this));
        }
        root.addView(storeCard, UiKit.matchWrap(14, this));

        LinearLayout boundaryCard = UiKit.card(this);
        boundaryCard.addView(UiKit.eyebrow(this, "Honest limits"));
        boundaryCard.addView(
                UiKit.body(
                        this,
                        "• The camera opens for an intentional foreground action or unlocked wake. When you teach a place with the camera on, Memento saves a visual fingerprint and discards the viewfinder frame. Photos are saved only when you confirm. Deleting a place removes its fingerprint. JSON exports exclude fingerprints.\n"
                                + "• Voice uses installed Android on-device English or the bundled Vosk small-en-us-0.15 model in RAM. Audio is never recorded to storage.\n"
                                + "• Persistent custom-name listening is strictly opt-in, uses an ordinary Android microphone foreground service with a visible mic indicator and ongoing Pause/Stop notification, never auto-starts on boot, and obeys OS/Samsung screen-off and battery limits.\n"
                                + "• While locked, Memento shows only a generic wake acknowledgement with no private content and asks Android for normal unlock before opening camera or memories.\n"
                                + "• Spoken confirmation applies only to Teach and Remember drafts. Deleting items always requires an explicit tap in the app."),
                UiKit.matchWrap(8, this));
        root.addView(boundaryCard, UiKit.matchWrap(14, this));

        Button exportBtn = UiKit.secondaryButton(this, "Export local JSON backup");
        exportBtn.setOnClickListener(v -> startJsonExport());
        root.addView(exportBtn, UiKit.matchWrap(16, this));

        Button wipeBtn = UiKit.dangerButton(this, "Delete all local memories");
        wipeBtn.setOnClickListener(v -> confirmDeleteAll());
        root.addView(wipeBtn, UiKit.matchWrap(10, this));

        scroll.addView(root);
        setContentView(scroll);
        refreshCounts();
    }

    private void refreshCounts() {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        countsView.setText(
                snap.locations.size() + " places · "
                        + snap.objects.size() + " objects · "
                        + snap.placements.size() + " placements");
    }

    private void startJsonExport() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "memento-backup-" + LocalDate.now() + ".json");
        //noinspection deprecation
        startActivityForResult(intent, REQ_EXPORT_JSON);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EXPORT_JSON && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("Could not open export file.");
                String json = repository.exportBackupJson();
                out.write(json.getBytes(StandardCharsets.UTF_8));
                out.flush();
                Toast.makeText(this, "Saved local JSON backup.", Toast.LENGTH_LONG).show();
            } catch (Exception failed) {
                Toast.makeText(this, "Export failed: " + failed.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void confirmDeleteAll() {
        EditText input = UiKit.input(this, "Type DELETE");
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 18);
        wrap.setPadding(p, p, p, p);
        wrap.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("Delete all local memories?")
                .setMessage("This permanently removes all places, objects, placements, photos and visual fingerprints. Type DELETE to confirm.")
                .setView(wrap)
                .setPositiveButton("Delete everything", (d, w) -> {
                    if (!"DELETE".equals(input.getText().toString().trim())) {
                        Toast.makeText(this, "Type DELETE exactly to confirm.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    repository.clearAll();
                    AssistantPrefs.clearActivePlace(this);
                    refreshCounts();
                    Toast.makeText(this, "All local memories deleted.", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
