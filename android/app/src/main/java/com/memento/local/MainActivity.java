package com.memento.local;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.memento.local.data.LegacyWebViewMigrator;
import com.memento.local.data.MemoryModels;
import com.memento.local.data.SqliteMemoryRepository;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** First-run setup and the native entry point for Memento sessions. */
public final class MainActivity extends Activity {
    private static final int WAKE_PERMISSIONS_REQUEST = 4103;
    private static final int ASSISTANT_ROLE_REQUEST = 4104;
    private static final int SETUP_PERMISSIONS_REQUEST = 4105;

    private static volatile WeakReference<MainActivity> activeInstance = new WeakReference<>(null);

    private SqliteMemoryRepository repository;
    private LinearLayout rootContent;
    private EditText setupNameInput;
    private String setupNameDraft;
    private TextView assistantRoleText;
    private TextView persistentWakeText;
    private TextView homeWakeHint;
    private LinearLayout recentContainer;
    private boolean showSetupPanel;
    private boolean migrationRunning;
    private boolean resumed;

    static boolean tryOpenForegroundWake(Bundle sessionArgs) {
        MainActivity activity = activeInstance.get();
        if (activity == null || !activity.canOpenForegroundWake()) return false;
        Intent launch = new Intent(activity, AssistantActivity.class);
        if (sessionArgs != null) launch.putExtras(sessionArgs);
        launch.putExtra(AssistantPrefs.EXTRA_MODE, "assistant");
        activity.startActivity(launch);
        return true;
    }

    private boolean canOpenForegroundWake() {
        if (!resumed || !hasWindowFocus() || isFinishing() || isDestroyed()
                || !AssistantPrefs.isOnboardingComplete(this)) return false;
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isKeyguardLocked();
    }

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
        if (savedInstanceState != null) {
            setupNameDraft = savedInstanceState.getString("setup_name_draft");
            showSetupPanel = savedInstanceState.getBoolean("show_settings");
        }
        buildBaseLayout();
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
        resumed = true;
        activeInstance = new WeakReference<>(this);
        refreshDynamicSections();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && canOpenForegroundWake()) {
            MementoWakeService.resumePendingHandoffIfVisible(this);
        }
    }

    @Override
    protected void onDestroy() {
        if (activeInstance.get() == this) {
            activeInstance = new WeakReference<>(null);
        }
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (setupNameInput != null) {
            outState.putString("setup_name_draft", setupNameInput.getText().toString());
        }
        outState.putBoolean("show_settings", showSetupPanel);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_ASSIST.equals(intent.getAction())
                || !AssistantPrefs.isOnboardingComplete(this)) return;

        // MainActivity is exported. System and external invocations enter the same
        // blank session and cannot supply an utterance, mode or unlock state.
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard != null && keyguard.isKeyguardLocked()) {
            startActivity(new Intent(this, LockAckActivity.class));
        } else {
            openAssistantActivity("assistant");
        }
    }

    private void openAssistantActivity(String mode) {
        Intent launch = new Intent(this, AssistantActivity.class);
        launch.putExtra(AssistantPrefs.EXTRA_MODE, mode);
        launch.putExtra(AssistantPrefs.EXTRA_SOURCE, "foreground");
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
        recentContainer = null;
        assistantRoleText = null;
        persistentWakeText = null;
        homeWakeHint = null;
        setupNameInput = null;

        boolean setupComplete = AssistantPrefs.isOnboardingComplete(this);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(UiKit.title(this, "Memento", 24),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (setupComplete) {
            Button settings = UiKit.secondaryButton(this, showSetupPanel ? "Done" : "Settings");
            settings.setOnClickListener(v -> {
                showSetupPanel = !showSetupPanel;
                rebuildHome();
            });
            header.addView(settings);
        }
        rootContent.addView(header);

        if (!setupComplete) {
            LinearLayout step;
            if (!AssistantPrefs.isWakeNameConfirmed(this)) {
                step = buildFirstRunWakeCard();
            } else if (AssistantPrefs.isOnboardingWakeOffer(this)) {
                step = buildOnboardingWakeCard();
            } else {
                step = buildSetupPermissions();
            }
            rootContent.addView(step, UiKit.matchWrap(24, this));
            return;
        }

        if (showSetupPanel) {
            rootContent.addView(buildSettingsCard(), UiKit.matchWrap(16, this));
        } else {
            rootContent.addView(buildAssistantHomeCard(), UiKit.matchWrap(24, this));
            recentContainer = new LinearLayout(this);
            recentContainer.setOrientation(LinearLayout.VERTICAL);
            rootContent.addView(recentContainer, UiKit.matchWrap(20, this));
        }

        if (LegacyWebViewMigrator.hasPriorWebViewStore(this) && !AssistantPrefs.isMigrationValidated(this)) {
            rootContent.addView(buildMigrationBanner(), UiKit.matchWrap(16, this));
        }
        refreshDynamicSections();
    }

    private LinearLayout buildFirstRunWakeCard() {
        LinearLayout card = UiKit.card(this);
        AudioOrbView orb = new AudioOrbView(this);
        orb.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams orbSize = new LinearLayout.LayoutParams(
                UiKit.dp(this, 68), UiKit.dp(this, 68));
        orbSize.bottomMargin = UiKit.dp(this, 10);
        card.addView(orb, orbSize);
        card.addView(UiKit.title(this, "Name your assistant", 24));
        card.addView(UiKit.body(this, "Nova is ready to use. You can change the name anytime."),
                UiKit.matchWrap(8, this));

        setupNameInput = UiKit.input(this, "Assistant name");
        setupNameInput.setSingleLine(true);
        setupNameInput.setText(setupNameDraft == null ? AssistantPrefs.getWakeName(this) : setupNameDraft);
        setupNameInput.setSelection(setupNameInput.getText().length());
        card.addView(setupNameInput, UiKit.matchWrap(16, this));

        Button next = UiKit.primaryButton(this, "Continue");
        next.setOnClickListener(v -> {
            String saved = AssistantPrefs.setWakeName(this, setupNameInput.getText().toString());
            if (saved.isEmpty()) {
                setupNameInput.setError("Enter a name with at least two letters.");
                setupNameInput.requestFocus();
                return;
            }
            setupNameDraft = null;
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(setupNameInput.getWindowToken(), 0);
            rebuildHome();
        });
        card.addView(next, UiKit.matchWrap(14, this));
        return card;
    }

    private LinearLayout buildSetupPermissions() {
        String name = AssistantPrefs.getWakeName(this);
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.title(this, "Talk to " + name, 24));
        card.addView(UiKit.body(this, "The microphone hears your commands. Teaching with the camera on "
                + "saves a visual fingerprint on this device without keeping the viewfinder frame. "
                + "Photos are saved only if you confirm. Both permissions are optional."),
                UiKit.matchWrap(8, this));

        Button allow = UiKit.primaryButton(this, "Set up camera and microphone");
        allow.setOnClickListener(v -> requestSetupPermissions());
        card.addView(allow, UiKit.matchWrap(16, this));

        Button skip = UiKit.secondaryButton(this, "Continue with typing");
        skip.setOnClickListener(v -> finishOnboarding(true));
        card.addView(skip, UiKit.matchWrap(8, this));
        return card;
    }

    private void requestSetupPermissions() {
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (needed.isEmpty()) {
            finishSetupPermissions();
        } else {
            requestPermissions(needed.toArray(new String[0]), SETUP_PERMISSIONS_REQUEST);
        }
    }

    private void finishSetupPermissions() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            finishOnboarding(true);
            return;
        }
        AssistantPrefs.offerOnboardingWake(this);
        rebuildHome();
    }

    private LinearLayout buildOnboardingWakeCard() {
        String name = AssistantPrefs.getWakeName(this);
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.title(this, "Open with “Hey " + name + "”", 24));
        card.addView(UiKit.body(this, "If enabled, Memento listens for your wake name on this device. "
                + "Allow notifications to get Pause and Stop controls while it listens."),
                UiKit.matchWrap(8, this));
        Button enable = UiKit.primaryButton(this, "Enable hands-free wake");
        enable.setOnClickListener(v -> requestStartPersistentWake());
        card.addView(enable, UiKit.matchWrap(16, this));
        Button skip = UiKit.secondaryButton(this, "Maybe later");
        skip.setOnClickListener(v -> finishOnboarding(false));
        card.addView(skip, UiKit.matchWrap(8, this));
        return card;
    }

    private void finishOnboarding(boolean openTyping) {
        AssistantPrefs.completeOnboarding(this);
        rebuildHome();
        if (openTyping) openAssistantActivity("type");
    }

    private LinearLayout buildAssistantHomeCard() {
        String name = AssistantPrefs.getWakeName(this);
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.title(this, "What should " + name + " remember?", 24));
        card.addView(UiKit.body(this, "Try “This is my study table,” “Keys here,” or “Where are my keys?”"),
                UiKit.matchWrap(10, this));

        Button talk = UiKit.primaryButton(this, "Talk to " + name);
        talk.setOnClickListener(v -> openAssistantActivity("assistant"));
        card.addView(talk, UiKit.matchWrap(18, this));

        Button type = UiKit.secondaryButton(this, "Type");
        type.setOnClickListener(v -> openAssistantActivity("type"));
        card.addView(type, UiKit.matchWrap(8, this));
        homeWakeHint = UiKit.muted(this, "");
        card.addView(homeWakeHint, UiKit.matchWrap(12, this));
        return card;
    }

    private LinearLayout buildSettingsCard() {
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.title(this, "Assistant settings", 21));

        Button rename = UiKit.secondaryButton(this, "Change assistant name");
        rename.setOnClickListener(v -> showRenameDialog());
        card.addView(rename, UiKit.matchWrap(12, this));

        card.addView(UiKit.title(this, "Hands-free wake", 17), UiKit.matchWrap(20, this));
        String name = AssistantPrefs.getWakeName(this);
        card.addView(UiKit.body(this, "Say “Hey " + name + "” to open a session. When enabled, "
                + "Memento listens on your device and shows a notification with Pause and Stop. "
                + "Camera and saved memories require Android unlock."),
                UiKit.matchWrap(6, this));
        persistentWakeText = UiKit.muted(this, "");
        card.addView(persistentWakeText, UiKit.matchWrap(8, this));

        Button start = UiKit.primaryButton(this, "Enable hands-free wake");
        start.setOnClickListener(v -> requestStartPersistentWake());
        card.addView(start, UiKit.matchWrap(8, this));
        Button stop = UiKit.secondaryButton(this, "Turn off hands-free wake");
        stop.setOnClickListener(v -> {
            AssistantPrefs.setPersistentWakeOptedIn(this, false);
            if (MementoWakeService.isServiceRunning()) {
                sendWakeServiceAction(MementoWakeService.ACTION_STOP);
            }
        });
        card.addView(stop, UiKit.matchWrap(8, this));

        assistantRoleText = UiKit.muted(this, "");
        card.addView(assistantRoleText, UiKit.matchWrap(16, this));
        Button role = UiKit.secondaryButton(this, "Choose Android assistant");
        role.setOnClickListener(v -> launchAssistantRoleChooser());
        card.addView(role, UiKit.matchWrap(8, this));

        Button privacy = UiKit.secondaryButton(this, "Privacy");
        privacy.setOnClickListener(v -> startActivity(new Intent(this, PrivacyActivity.class)));
        card.addView(privacy, UiKit.matchWrap(8, this));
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
                rebuildHome();
                if (result.ok) {
                    AppNotice.show(this, result.summary, Toast.LENGTH_LONG);
                } else {
                    new AppDialog.Builder(this)
                            .setTitle("Migration could not be validated")
                            .setMessage(result.error + "\n\nYour original store was not cleared. You can retry anytime.")
                            .setPositiveButton("OK", null)
                            .show();
                }
            });
        });
        card.addView(importBtn, UiKit.matchWrap(12, this));
        return card;
    }

    private void refreshDynamicSections() {
        if (assistantRoleText != null) {
            boolean roleHeld = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager rm = getSystemService(RoleManager.class);
                roleHeld = rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                        && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT);
            }
            assistantRoleText.setText(roleHeld
                    ? "Memento is your Android assistant. Enable hands-free wake to open it from Home or other apps."
                    : "Optional: Choose Memento as your Android assistant and enable hands-free wake to open it from Home or other apps. Without assistant selection, hands-free wake uses a notification.");
        }
        if (persistentWakeText != null) {
            persistentWakeText.setText(MementoWakeService.isServiceRunning()
                    ? MementoWakeService.getCurrentDetail() : "Hands-free wake is off.");
        }
        if (homeWakeHint != null) {
            String name = AssistantPrefs.getWakeName(this);
            String state = MementoWakeService.getCurrentState();
            homeWakeHint.setText(switch (state) {
                case "listening" -> "Hands-free wake · “Hey " + name + "”";
                case "paused" -> "Hands-free wake is paused.";
                default -> "Enable “Hey " + name + "” in Settings.";
            });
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
        Button library = UiKit.secondaryButton(this, "Library");
        library.setOnClickListener(v -> startActivity(new Intent(this, LibraryActivity.class)));
        header.addView(library);
        recentContainer.addView(header);

        List<MemoryModels.PlacementRecord> recent = snap.recentPlacements(1);
        if (recent.isEmpty()) {
            recentContainer.addView(UiKit.muted(this, "Saved items will appear here."),
                    UiKit.matchWrap(8, this));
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

        new AppDialog.Builder(this)
                .setTitle("Change wake name")
                .setMessage("Your old wake name will stop working.")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String saved = AssistantPrefs.setWakeName(this, input.getText().toString());
                    if (saved.isEmpty()) {
                        AppNotice.show(this, "Use at least two letters.", Toast.LENGTH_SHORT);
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

    private void launchAssistantRoleChooser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                if (rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                    AppNotice.show(this, "Memento is already your Android assistant.", Toast.LENGTH_SHORT);
                    return;
                }
                try {
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), ASSISTANT_ROLE_REQUEST);
                    return;
                } catch (RuntimeException ignored) {
                    // Fall through to settings on devices without the role request screen.
                }
            }
        }
        try {
            startActivityForResult(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), ASSISTANT_ROLE_REQUEST);
            return;
        } catch (RuntimeException unavailable) {
            // Some devices do not expose the voice input settings screen.
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
            return;
        } catch (RuntimeException unavailable) {
            // The device does not expose the role or Default Apps settings.
        }
        AppNotice.show(this, "Android Assistant settings are unavailable on this device.", Toast.LENGTH_SHORT);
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
        } else {
            startWakeServiceNow();
        }
    }

    private void startWakeServiceNow() {
        if (AssistantPrefs.isOnboardingWakeOffer(this)) finishOnboarding(false);
        Intent intent = new Intent(this, MementoWakeService.class);
        intent.setAction(MementoWakeService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (SecurityException | IllegalStateException restricted) {
            AppNotice.show(
                    this,
                    "Android restricted starting the microphone foreground service right now.",
                    Toast.LENGTH_LONG);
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
        if (requestCode == SETUP_PERMISSIONS_REQUEST) {
            finishSetupPermissions();
        } else if (requestCode == WAKE_PERMISSIONS_REQUEST) {
            boolean microphoneGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
            boolean notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                    || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
            if (microphoneGranted && notificationsGranted) {
                startWakeServiceNow();
            } else {
                if (AssistantPrefs.isOnboardingWakeOffer(this)) finishOnboarding(false);
                AppNotice.show(this, "Allow microphone and notifications to enable hands-free wake.",
                        Toast.LENGTH_LONG);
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
