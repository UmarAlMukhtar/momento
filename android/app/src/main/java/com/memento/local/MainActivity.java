package com.memento.local;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.memento.local.data.LegacyWebViewMigrator;
import com.memento.local.data.MemoryModels;
import com.memento.local.data.SqliteMemoryRepository;
import com.memento.local.dialogue.DialogueEngine;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Memento native Android Home Activity (versionCode 3 — zero WebView UI).
 *
 * Provides:
 * - Minimal editable/renameable wake name first-run setup (suggested "Nova").
 * - Chosen wake name, real offline voice readiness, Talk / Type / Library / Teach.
 * - One-time consent-gated offline legacy IndexedDB migration banner ONLY when a
 *   prior v1/v2 WebView IndexedDB store exists on disk (fresh installs never
 *   construct a WebView).
 * - Public Android default Assistant role setup (RoleManager) and separately
 *   opt-in persistent custom-name wake microphone foreground service controls.
 * - Recent confirmed placements list and native Privacy & Backup access.
 */
public final class MainActivity extends Activity {
    private static final int WAKE_PERMISSIONS_REQUEST = 4103;
    private static final int ASSISTANT_ROLE_REQUEST = 4104;

    private static volatile WeakReference<MainActivity> activeInstance = new WeakReference<>(null);

    private SqliteMemoryRepository repository;
    private NativeVoiceController voiceProbe;
    private OfflineTtsManager ttsProbe;

    private LinearLayout rootContent;
    private TextView wakeReadinessText;
    private TextView ttsReadinessText;
    private TextView assistantRoleText;
    private TextView persistentWakeText;
    private LinearLayout recentContainer;
    private LinearLayout migrationCard;
    private boolean showSetupPanel;
    private boolean migrationRunning;

    public static void notifyAssistantStatusChanged() {
        MainActivity activity = activeInstance.get();
        if (activity != null) {
            activity.runOnUiThread(activity::refreshDynamicSections);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activeInstance = new WeakReference<>(this);

        repository = SqliteMemoryRepository.getInstance(this);
        voiceProbe = new NativeVoiceController(this);
        ttsProbe = new OfflineTtsManager(this, new OfflineTtsManager.Listener() {
            @Override
            public void onTtsReadyChanged(boolean ready, String detail) {
                refreshDynamicSections();
            }

            @Override
            public void onTtsStart(String utteranceId) {
            }

            @Override
            public void onTtsDone(String utteranceId) {
            }
        });

        buildBaseLayout();
        voiceProbe.checkSupport((state, detail) -> runOnUiThread(this::refreshDynamicSections));
        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activeInstance = new WeakReference<>(this);
        rebuildHome();
    }

    @Override
    protected void onDestroy() {
        if (activeInstance.get() == this) {
            activeInstance = new WeakReference<>(null);
        }
        if (voiceProbe != null) voiceProbe.release();
        if (ttsProbe != null) ttsProbe.shutdown();
        super.onDestroy();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        boolean isAssist = Intent.ACTION_ASSIST.equals(action);
        boolean isWakeLaunch = AssistantPrefs.ACTION_WAKE_LAUNCH.equals(action);
        if (!isAssist && !isWakeLaunch) return;

        String source = intent.getStringExtra(AssistantPrefs.EXTRA_SOURCE);
        if (source == null || source.trim().isEmpty()) {
            source = isAssist ? "assist_intent" : "wake_service";
        }
        String utterance = intent.getStringExtra(AssistantPrefs.EXTRA_UTTERANCE);
        if (utterance == null) utterance = "";
        long wakeElapsedMs = intent.getLongExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, -1L);

        // Strict lock-screen boundary: NEVER open camera or memories while locked!
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            Intent lockAck = new Intent(this, LockAckActivity.class);
            lockAck.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            lockAck.putExtra(AssistantPrefs.EXTRA_SOURCE, source);
            if (wakeElapsedMs > 0L) lockAck.putExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, wakeElapsedMs);
            if (!utterance.isEmpty()) lockAck.putExtra(AssistantPrefs.EXTRA_UTTERANCE, utterance);
            startActivity(lockAck);
            return;
        }

        openAssistantActivity("assistant", utterance, source, wakeElapsedMs);
    }

    private void openAssistantActivity(String mode, String utterance, String source) {
        openAssistantActivity(mode, utterance, source, -1L);
    }

    private void openAssistantActivity(String mode, String utterance, String source, long wakeElapsedMs) {
        Intent launch = new Intent(this, AssistantActivity.class);
        launch.putExtra(AssistantPrefs.EXTRA_MODE, mode);
        launch.putExtra(AssistantPrefs.EXTRA_SOURCE, source);
        launch.putExtra(AssistantPrefs.EXTRA_UNLOCKED, true);
        if (wakeElapsedMs > 0L) {
            launch.putExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, wakeElapsedMs);
        }
        if (utterance != null && !utterance.trim().isEmpty()) {
            launch.putExtra(AssistantPrefs.EXTRA_UTTERANCE, utterance.trim());
        }
        startActivity(launch);
    }

    private void buildBaseLayout() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.BG);
        scroll.setFillViewport(true);

        rootContent = new LinearLayout(this);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 18);
        rootContent.setPadding(pad, UiKit.dp(this, 20), pad, UiKit.dp(this, 36));
        scroll.addView(rootContent);
        setContentView(scroll);
        rebuildHome();
    }

    private void rebuildHome() {
        if (rootContent == null) return;
        rootContent.removeAllViews();

        // Top header row: Memento wordmark + Privacy shortcut
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView brand = UiKit.title(this, "Memento", 24);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(brand, brandLp);

        Button privacyBtn = UiKit.chipButton(this, "Privacy", false);
        privacyBtn.setOnClickListener(v -> startActivity(new Intent(this, PrivacyActivity.class)));
        header.addView(privacyBtn);
        rootContent.addView(header);

        // One-time upgrade migration banner ONLY if prior WebView store exists on disk and isn't validated yet.
        if (LegacyWebViewMigrator.hasPriorWebViewStore(this) && !AssistantPrefs.isMigrationValidated(this)) {
            migrationCard = buildMigrationBanner();
            rootContent.addView(migrationCard, UiKit.matchWrap(16, this));
        }

        // First-run minimal wake-name setup OR active Assistant Home Card
        if (!AssistantPrefs.isWakeNameConfirmed(this)) {
            rootContent.addView(buildFirstRunWakeCard(), UiKit.matchWrap(16, this));
        } else {
            rootContent.addView(buildAssistantHomeCard(), UiKit.matchWrap(16, this));
        }

        // Android Assistant Role & Persistent Wake Setup Card (expandable)
        rootContent.addView(buildAndroidAssistantSetupCard(), UiKit.matchWrap(16, this));

        // Recent confirmed placements
        recentContainer = new LinearLayout(this);
        recentContainer.setOrientation(LinearLayout.VERTICAL);
        rootContent.addView(recentContainer, UiKit.matchWrap(20, this));

        refreshDynamicSections();
    }

    private LinearLayout buildFirstRunWakeCard() {
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.eyebrow(this, "First-run setup"));
        TextView heading = UiKit.title(this, "Choose your assistant's wake name", 21);
        card.addView(heading, UiKit.matchWrap(6, this));

        TextView desc = UiKit.body(
                this,
                "Suggested name is \"Nova\". You can rename it anytime. Memento listens offline only when you talk or enable persistent wake.");
        card.addView(desc, UiKit.matchWrap(8, this));

        EditText nameInput = UiKit.input(this, "Nova");
        nameInput.setText(AssistantPrefs.getWakeName(this));
        nameInput.setSelection(nameInput.getText().length());
        card.addView(nameInput, UiKit.matchWrap(14, this));

        Button saveBtn = UiKit.primaryButton(this, "Use this wake name");
        saveBtn.setOnClickListener(v -> {
            String saved = AssistantPrefs.setWakeName(this, nameInput.getText().toString());
            if (saved.isEmpty()) {
                Toast.makeText(this, "Enter at least two letters (for example, Nova).", Toast.LENGTH_SHORT).show();
                return;
            }
            rebuildHome();
        });
        card.addView(saveBtn, UiKit.matchWrap(12, this));

        // Still allow Type & Library immediately even before confirming wake name
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button typeBtn = UiKit.secondaryButton(this, "Type");
        typeBtn.setOnClickListener(v -> openTypedCommandDialog());
        Button libBtn = UiKit.secondaryButton(this, "Library");
        libBtn.setOnClickListener(v -> startActivity(new Intent(this, LibraryActivity.class)));

        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half.rightMargin = UiKit.dp(this, 6);
        row.addView(typeBtn, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = UiKit.dp(this, 6);
        row.addView(libBtn, half2);
        card.addView(row, UiKit.matchWrap(10, this));

        return card;
    }

    private LinearLayout buildAssistantHomeCard() {
        String wakeName = AssistantPrefs.getWakeName(this);
        LinearLayout card = UiKit.card(this);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(UiKit.eyebrow(this, "Offline Assistant"));
        left.addView(UiKit.title(this, wakeName, 26), UiKit.matchWrap(2, this));
        topRow.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button renameBtn = UiKit.chipButton(this, "Rename", false);
        renameBtn.setOnClickListener(v -> showRenameDialog());
        topRow.addView(renameBtn);
        card.addView(topRow);

        wakeReadinessText = UiKit.body(this, voiceProbe.getReadinessDetail());
        card.addView(wakeReadinessText, UiKit.matchWrap(10, this));

        ttsReadinessText = UiKit.muted(this, ttsProbe.getDetail());
        card.addView(ttsReadinessText, UiKit.matchWrap(4, this));

        // Primary CTA: opens native quiet Camera2 + pulsing mic viewfinder
        Button talkBtn = UiKit.primaryButton(this, "Talk to " + wakeName);
        talkBtn.setOnClickListener(v -> openAssistantActivity("assistant", "", "foreground"));
        card.addView(talkBtn, UiKit.matchWrap(16, this));

        // Secondary row: Type · Library · Teach place
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button typeBtn = UiKit.secondaryButton(this, "Type");
        typeBtn.setOnClickListener(v -> openTypedCommandDialog());

        Button libBtn = UiKit.secondaryButton(this, "Library");
        libBtn.setOnClickListener(v -> startActivity(new Intent(this, LibraryActivity.class)));

        Button teachBtn = UiKit.secondaryButton(this, "Teach");
        teachBtn.setOnClickListener(v -> openAssistantActivity("teach", "", "foreground"));

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = UiKit.dp(this, 6);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = UiKit.dp(this, 3);
        lp2.rightMargin = UiKit.dp(this, 3);
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp3.leftMargin = UiKit.dp(this, 6);

        actions.addView(typeBtn, lp1);
        actions.addView(libBtn, lp2);
        actions.addView(teachBtn, lp3);
        card.addView(actions, UiKit.matchWrap(10, this));

        TextView exampleHint = UiKit.muted(
                this,
                "Try: \"" + wakeName + ", I left my keys on the study table\" or \"" + wakeName + ", where did I leave my keys?\"");
        card.addView(exampleHint, UiKit.matchWrap(10, this));

        return card;
    }

    private LinearLayout buildAndroidAssistantSetupCard() {
        LinearLayout card = UiKit.card(this);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = UiKit.title(this, "Android Assistant & Wake", 16);
        head.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button toggleBtn = UiKit.chipButton(this, showSetupPanel ? "Hide" : "Configure", showSetupPanel);
        toggleBtn.setOnClickListener(v -> {
            showSetupPanel = !showSetupPanel;
            rebuildHome();
        });
        head.addView(toggleBtn);
        card.addView(head);

        assistantRoleText = UiKit.muted(this, "");
        card.addView(assistantRoleText, UiKit.matchWrap(6, this));

        persistentWakeText = UiKit.muted(this, "");
        card.addView(persistentWakeText, UiKit.matchWrap(4, this));

        if (!showSetupPanel) return card;

        // 1. Default Assistant Role button
        Button roleBtn = UiKit.secondaryButton(this, "Choose Memento as default Assistant");
        roleBtn.setOnClickListener(v -> launchAssistantRoleChooser());
        card.addView(roleBtn, UiKit.matchWrap(12, this));

        // 2. Opt-in persistent custom-name microphone foreground service
        TextView wakeHeader = UiKit.eyebrow(this, "Optional persistent wake (microphone foreground service)");
        card.addView(wakeHeader, UiKit.matchWrap(16, this));

        TextView limitsNote = UiKit.muted(
                this,
                "Uses an ordinary Android microphone foreground service with a live mic indicator and Pause/Stop notification. Wake spotting uses a constrained offline Vosk grammar (<name> / Hey <name> + [unk]) with a separate unconstrained command decoder over a bounded RAM buffer; non-wake audio is discarded, TTS echo is suppressed, boot auto-start is off, and locked wakes require normal Android unlock. Wake accuracy remains unproven until real audio/device detector testing.");
        card.addView(limitsNote, UiKit.matchWrap(6, this));

        LinearLayout wakeRow = new LinearLayout(this);
        wakeRow.setOrientation(LinearLayout.HORIZONTAL);

        Button startWake = UiKit.primaryButton(this, "Start wake");
        startWake.setOnClickListener(v -> requestStartPersistentWake());

        Button pauseWake = UiKit.secondaryButton(this, "Pause");
        pauseWake.setOnClickListener(v -> sendWakeServiceAction(MementoWakeService.ACTION_USER_PAUSE));

        Button stopWake = UiKit.secondaryButton(this, "Stop");
        stopWake.setOnClickListener(v -> {
            AssistantPrefs.setPersistentWakeOptedIn(this, false);
            sendWakeServiceAction(MementoWakeService.ACTION_STOP);
            refreshDynamicSections();
        });

        LinearLayout.LayoutParams w1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f);
        w1.rightMargin = UiKit.dp(this, 6);
        LinearLayout.LayoutParams w2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        w2.rightMargin = UiKit.dp(this, 6);
        LinearLayout.LayoutParams w3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        wakeRow.addView(startWake, w1);
        wakeRow.addView(pauseWake, w2);
        wakeRow.addView(stopWake, w3);
        card.addView(wakeRow, UiKit.matchWrap(10, this));

        // 3. Opt-in rearm after bounded conversation
        CheckBox rearmBox = new CheckBox(this);
        rearmBox.setText("Opt in: listen for another turn after answering (bounded)");
        rearmBox.setTextColor(UiKit.INK_SOFT);
        rearmBox.setChecked(AssistantPrefs.isRearmAfterConversation(this));
        rearmBox.setOnCheckedChangeListener((btn, checked) -> AssistantPrefs.setRearmAfterConversation(this, checked));
        card.addView(rearmBox, UiKit.matchWrap(12, this));

        return card;
    }

    private LinearLayout buildMigrationBanner() {
        LinearLayout card = UiKit.card(this);
        card.setBackground(UiKit.rounded(UiKit.EMBER_DARK, UiKit.EMBER, 16, this));
        card.addView(UiKit.eyebrow(this, "Upgrade migration"));
        card.addView(UiKit.title(this, "Previous Memento memories found", 17), UiKit.matchWrap(4, this));
        card.addView(
                UiKit.body(
                        this,
                        "This install contains memories from an earlier Memento version. Import them offline into native storage? Your original store will not be deleted."),
                UiKit.matchWrap(6, this));

        Button importBtn = UiKit.primaryButton(this, migrationRunning ? "Importing & validating…" : "Import memories now");
        importBtn.setEnabled(!migrationRunning);
        importBtn.setOnClickListener(v -> {
            migrationRunning = true;
            rebuildHome();
            LegacyWebViewMigrator.runConsentGatedMigration(this, repository, result -> {
                migrationRunning = false;
                if (result.ok) {
                    Toast.makeText(this, result.summary, Toast.LENGTH_LONG).show();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("Migration could not be validated")
                            .setMessage(result.error + "\n\nYour original store was not cleared. You can retry anytime.")
                            .setPositiveButton("OK", null)
                            .show();
                }
                rebuildHome();
            });
        });
        card.addView(importBtn, UiKit.matchWrap(12, this));
        return card;
    }

    private void refreshDynamicSections() {
        if (wakeReadinessText != null) {
            wakeReadinessText.setText("Voice: " + voiceProbe.getReadinessDetail());
        }
        if (ttsReadinessText != null) {
            ttsReadinessText.setText("Speech: " + ttsProbe.getDetail());
        }
        if (assistantRoleText != null) {
            boolean roleHeld = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager rm = getSystemService(RoleManager.class);
                roleHeld = rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                        && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT);
            }
            String roleStr = roleHeld
                    ? (MementoVoiceInteractionService.isServiceReady()
                            ? "Default Assistant: Active (VoiceInteractionService bound)"
                            : "Default Assistant: Selected (waiting for OS service bind)")
                    : "Default Assistant: Not selected (foreground actions work normally)";
            assistantRoleText.setText(roleStr);
        }
        if (persistentWakeText != null) {
            persistentWakeText.setText(
                    "Persistent wake (" + MementoWakeService.getCurrentState() + "): "
                            + MementoWakeService.getCurrentDetail());
        }
        renderRecentPlacements();
    }

    private void renderRecentPlacements() {
        if (recentContainer == null) return;
        recentContainer.removeAllViews();

        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(
                UiKit.title(this, "Recently confirmed", 18),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(UiKit.muted(
                this,
                snap.locations.size() + " places · " + snap.objects.size() + " items"));
        recentContainer.addView(header);

        List<MemoryModels.PlacementRecord> recent = snap.recentPlacements(5);
        if (recent.isEmpty()) {
            LinearLayout empty = UiKit.card(this);
            empty.addView(UiKit.body(
                    this,
                    "No confirmed memories yet. Tap \"Talk to " + AssistantPrefs.getWakeName(this)
                            + "\", \"Teach\", or \"Type\" to save your first place or item."));
            recentContainer.addView(empty, UiKit.matchWrap(10, this));
            return;
        }

        for (MemoryModels.PlacementRecord p : recent) {
            MemoryModels.ObjectRecord obj = snap.findObject(p.objectId);
            if (obj == null) continue;
            String path = snap.locationPath(p.locationId);

            LinearLayout row = UiKit.card(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setOnClickListener(v -> {
                Intent intent = new Intent(this, LibraryActivity.class);
                intent.putExtra("open_object_id", obj.id);
                startActivity(intent);
            });

            if (p.photo != null) {
                Bitmap bmp = repository.getPhotoStore().decodeBitmap(p.photo.fileName);
                if (bmp != null) {
                    ImageView thumb = new ImageView(this);
                    thumb.setImageBitmap(bmp);
                    thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            UiKit.dp(this, 52), UiKit.dp(this, 52));
                    tlp.rightMargin = UiKit.dp(this, 12);
                    row.addView(thumb, tlp);
                }
            }

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.addView(UiKit.title(this, obj.name, 16));
            textCol.addView(UiKit.body(this, path), UiKit.matchWrap(2, this));
            textCol.addView(
                    UiKit.muted(this, "Confirmed " + UiKit.formatTimestamp(p.recordedAt)),
                    UiKit.matchWrap(2, this));
            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            recentContainer.addView(row, UiKit.matchWrap(10, this));
        }
    }

    private void showRenameDialog() {
        EditText input = UiKit.input(this, "Nova");
        input.setText(AssistantPrefs.getWakeName(this));
        input.setSelection(input.getText().length());

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 20);
        wrap.setPadding(p, p, p, p);
        wrap.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("Rename wake word")
                .setMessage("Old wake names are immediately ignored once changed.")
                .setView(wrap)
                .setPositiveButton("Save", (d, w) -> {
                    String saved = AssistantPrefs.setWakeName(this, input.getText().toString());
                    if (saved.isEmpty()) {
                        Toast.makeText(this, "Use at least two letters.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (MementoWakeService.isServiceRunning()) {
                        sendWakeServiceAction(MementoWakeService.ACTION_UPDATE_WAKE_NAME);
                    }
                    rebuildHome();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Native typed fallback dialog — works with zero camera and zero microphone. */
    private void openTypedCommandDialog() {
        String wakeName = AssistantPrefs.getWakeName(this);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(UiKit.CARD);
        int p = UiKit.dp(this, 18);
        wrap.setPadding(p, p, p, p);

        TextView hint = UiKit.muted(
                this,
                "Type Teach, Remember, or Recall (for example: \"This is my bedroom\", \"I left my keys on the study table\", or \"Where did I leave my keys?\").");
        wrap.addView(hint);

        EditText cmdInput = UiKit.input(this, "Type a command…");
        wrap.addView(cmdInput, UiKit.matchWrap(10, this));

        TextView replyView = UiKit.body(this, "");
        wrap.addView(replyView, UiKit.matchWrap(10, this));

        LinearLayout optionsBox = new LinearLayout(this);
        optionsBox.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(optionsBox, UiKit.matchWrap(8, this));

        final DialogueEngine.State[] stateHolder = new DialogueEngine.State[]{
                DialogueEngine.createInitialState(
                        wakeName,
                        AssistantPrefs.getValidActivePlaceId(this, System.currentTimeMillis()),
                        AssistantPrefs.getActivePlaceConfirmedAtMs(this),
                        false)
        };

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Type a command")
                .setView(wrap)
                .setPositiveButton("Run", null)
                .setNegativeButton("Close", null)
                .create();

        final Runnable[] renderHolder = new Runnable[1];
        renderHolder[0] = () -> {
            DialogueEngine.State st = stateHolder[0];
            replyView.setText(st.message);
            optionsBox.removeAllViews();

            if (st.phase == DialogueEngine.Phase.FOLLOWUP && st.followUp != null) {
                for (DialogueEngine.Option opt : st.followUp.options) {
                    Button b = UiKit.chipButton(this, opt.fullPath, false);
                    b.setOnClickListener(v -> {
                        DialogueEngine.Transition tr = DialogueEngine.selectOption(
                                stateHolder[0], repository.loadSnapshot(), opt.id);
                        stateHolder[0] = tr.state;
                        renderHolder[0].run();
                    });
                    optionsBox.addView(b, UiKit.matchWrap(6, this));
                }
            } else if (st.phase == DialogueEngine.Phase.CONFIRMING && st.proposal != null) {
                Button confirmBtn = UiKit.primaryButton(this, "Confirm & Save");
                confirmBtn.setOnClickListener(v -> {
                    DialogueEngine.Proposal prop = st.proposal;
                    try {
                        long nowMs = System.currentTimeMillis();
                        if (prop.kind == DialogueEngine.ProposalKind.TEACH) {
                            MemoryModels.MemorySnapshot cur = repository.loadSnapshot();
                            MemoryModels.LocationRecord existing = prop.existingLocationId != null
                                    ? cur.findLocation(prop.existingLocationId)
                                    : DialogueEngine.findExactLocation(cur, prop.placeName, prop.parentId);
                            MemoryModels.LocationRecord saved = existing != null
                                    ? existing
                                    : repository.createLocation(prop.placeName, prop.locationKind, prop.parentId, null);
                            AssistantPrefs.setActivePlaceId(this, saved.id, nowMs);
                            stateHolder[0] = DialogueEngine.commitSucceeded(
                                    st, "Saved place \"" + saved.name + "\".", "", saved.id, nowMs).state;
                        } else {
                            repository.recordPlacement(
                                    prop.objectName, prop.existingObjectId, null,
                                    prop.locationId, prop.note, "command", null);
                            stateHolder[0] = DialogueEngine.commitSucceeded(
                                    st, "Saved " + prop.objectName + " at " + prop.locationPath + ".", "", null, nowMs).state;
                        }
                        cmdInput.setText("");
                        refreshDynamicSections();
                        renderHolder[0].run();
                    } catch (Exception err) {
                        replyView.setText(err.getMessage());
                    }
                });
                optionsBox.addView(confirmBtn, UiKit.matchWrap(6, this));

                Button cancelBtn = UiKit.secondaryButton(this, "Cancel");
                cancelBtn.setOnClickListener(v -> {
                    stateHolder[0] = DialogueEngine.abandon(stateHolder[0], "Cancelled. Nothing was saved.").state;
                    renderHolder[0].run();
                });
                optionsBox.addView(cancelBtn, UiKit.matchWrap(6, this));
            }
        };

        dialog.setOnShowListener(d -> {
            Button runBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            runBtn.setOnClickListener(v -> {
                String text = cmdInput.getText().toString().trim();
                if (text.isEmpty()) return;
                DialogueEngine.Transition tr = DialogueEngine.handleUtterance(
                        stateHolder[0],
                        repository.loadSnapshot(),
                        text,
                        DialogueEngine.Source.TYPED,
                        false,
                        false,
                        stateHolder[0].turnId,
                        System.currentTimeMillis(),
                        false,
                        wakeName);
                stateHolder[0] = tr.state;
                if (tr.effect.kind == DialogueEngine.EffectKind.FAREWELL_CLOSE) {
                    dialog.dismiss();
                    return;
                }
                if (tr.effect.kind == DialogueEngine.EffectKind.COMMIT_TEACH && tr.effect.proposal != null) {
                    DialogueEngine.Proposal prop = tr.effect.proposal;
                    try {
                        long nowMs = System.currentTimeMillis();
                        MemoryModels.MemorySnapshot cur = repository.loadSnapshot();
                        MemoryModels.LocationRecord existing = prop.existingLocationId != null
                                ? cur.findLocation(prop.existingLocationId)
                                : DialogueEngine.findExactLocation(cur, prop.placeName, prop.parentId);
                        MemoryModels.LocationRecord saved = existing != null
                                ? existing
                                : repository.createLocation(prop.placeName, prop.locationKind, prop.parentId, null);
                        AssistantPrefs.setActivePlaceId(this, saved.id, nowMs);
                        stateHolder[0] = DialogueEngine.commitSucceeded(
                                tr.state, "Saved place \"" + saved.name + "\".", "", saved.id, nowMs).state;
                        refreshDynamicSections();
                    } catch (Exception err) {
                        replyView.setText(err.getMessage());
                        return;
                    }
                } else if (tr.effect.kind == DialogueEngine.EffectKind.COMMIT_REMEMBER && tr.effect.proposal != null) {
                    DialogueEngine.Proposal prop = tr.effect.proposal;
                    try {
                        repository.recordPlacement(
                                prop.objectName, prop.existingObjectId, null,
                                prop.locationId, prop.note, "command", null);
                        stateHolder[0] = DialogueEngine.commitSucceeded(
                                tr.state, "Saved " + prop.objectName + " at " + prop.locationPath + ".", "", null,
                                System.currentTimeMillis()).state;
                        refreshDynamicSections();
                    } catch (Exception err) {
                        replyView.setText(err.getMessage());
                        return;
                    }
                }
                cmdInput.setText("");
                renderHolder[0].run();
            });
        });
        dialog.show();
    }

    private void launchAssistantRoleChooser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                try {
                    //noinspection deprecation
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), ASSISTANT_ROLE_REQUEST);
                    return;
                } catch (RuntimeException ignored) {
                    // Fall through to voice input settings.
                }
            }
        }
        try {
            //noinspection deprecation
            startActivityForResult(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), ASSISTANT_ROLE_REQUEST);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, "Android Assistant settings are unavailable on this device.", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestStartPersistentWake() {
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), WAKE_PERMISSIONS_REQUEST);
            return;
        }
        startWakeServiceNow();
    }

    private void startWakeServiceNow() {
        Intent intent = new Intent(this, MementoWakeService.class);
        intent.setAction(MementoWakeService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (SecurityException | IllegalStateException restricted) {
            Toast.makeText(
                    this,
                    "Android restricted starting the microphone foreground service right now.",
                    Toast.LENGTH_LONG).show();
        }
        refreshDynamicSections();
    }

    private void sendWakeServiceAction(String action) {
        Intent intent = new Intent(this, MementoWakeService.class);
        intent.setAction(action);
        try {
            startService(intent);
        } catch (RuntimeException ignored) {
            // Service not running.
        }
        refreshDynamicSections();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == WAKE_PERMISSIONS_REQUEST) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startWakeServiceNow();
            } else {
                Toast.makeText(
                        this,
                        "Microphone permission denied. Persistent wake was not started; typed commands still work.",
                        Toast.LENGTH_LONG).show();
                refreshDynamicSections();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ASSISTANT_ROLE_REQUEST) {
            refreshDynamicSections();
        }
    }
}
