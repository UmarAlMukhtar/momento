package com.memento.local;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Privacy-safe lock-screen wake acknowledgement.
 *
 * When Memento is woken while the device is locked, this activity displays ONLY
 * the chosen wake name and a prompt to unlock the phone. It never opens the
 * camera, never loads WebView/IndexedDB, never displays any saved place or
 * object, and never attempts to bypass Android's keyguard.
 *
 * Only after KeyguardManager.requestDismissKeyguard reports onDismissSucceeded
 * does it launch MainActivity with EXTRA_UNLOCKED=true.
 */
public final class LockAckActivity extends Activity {
    private String pendingUtterance = "";
    private String pendingSource = "wake_service";
    private long pendingWakeElapsedMs = -1L;
    private boolean unlockRequested;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            //noinspection deprecation
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }

        extractLaunchExtras(getIntent());

        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) {
            forwardUnlocked();
            return;
        }

        buildUi();
    }

    private void extractLaunchExtras(Intent intent) {
        if (intent == null) return;
        String utterance = intent.getStringExtra(AssistantPrefs.EXTRA_UTTERANCE);
        String source = intent.getStringExtra(AssistantPrefs.EXTRA_SOURCE);
        pendingUtterance = utterance == null ? "" : utterance.trim();
        pendingSource = (source == null || source.trim().isEmpty()) ? "wake_service" : source.trim();
        pendingWakeElapsedMs = intent.getLongExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, -1L);
    }

    private void buildUi() {
        String wakeName = AssistantPrefs.getWakeName(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.rgb(23, 19, 16));
        int pad = dp(28);
        root.setPadding(pad, pad, pad, pad);

        TextView eyebrow = new TextView(this);
        eyebrow.setText("MEMENTO LOCKED");
        eyebrow.setTextColor(Color.rgb(212, 116, 67));
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        eyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        eyebrow.setGravity(Gravity.CENTER);
        root.addView(eyebrow);

        TextView title = new TextView(this);
        title.setText(wakeName + " heard you.");
        title.setTextColor(Color.rgb(245, 240, 234));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = dp(12);
        root.addView(title, titleParams);

        TextView body = new TextView(this);
        body.setText("Unlock your phone to open Memento. No memories or camera are shown while locked.");
        body.setTextColor(Color.rgb(196, 188, 178));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        body.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = dp(12);
        root.addView(body, bodyParams);

        Button unlockBtn = new Button(this);
        unlockBtn.setText("Unlock to continue");
        unlockBtn.setAllCaps(false);
        unlockBtn.setTextColor(Color.rgb(23, 19, 16));
        unlockBtn.setBackgroundColor(Color.rgb(212, 116, 67));
        unlockBtn.setMinHeight(dp(48));
        unlockBtn.setOnClickListener(v -> requestSystemUnlock());
        LinearLayout.LayoutParams unlockParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unlockParams.topMargin = dp(28);
        root.addView(unlockBtn, unlockParams);

        Button cancelBtn = new Button(this);
        cancelBtn.setText("Cancel");
        cancelBtn.setAllCaps(false);
        cancelBtn.setTextColor(Color.rgb(245, 240, 234));
        cancelBtn.setBackgroundColor(Color.rgb(46, 39, 34));
        cancelBtn.setMinHeight(dp(48));
        cancelBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelParams.topMargin = dp(12);
        root.addView(cancelBtn, cancelParams);

        setContentView(root);
    }

    private void requestSystemUnlock() {
        if (unlockRequested) return;
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) {
            forwardUnlocked();
            return;
        }
        unlockRequested = true;
        km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override
            public void onDismissSucceeded() {
                runOnUiThread(() -> {
                    unlockRequested = false;
                    forwardUnlocked();
                });
            }

            @Override
            public void onDismissCancelled() {
                runOnUiThread(() -> {
                    unlockRequested = false;
                    finish();
                });
            }

            @Override
            public void onDismissError() {
                runOnUiThread(() -> {
                    unlockRequested = false;
                    finish();
                });
            }
        });
    }

    private void forwardUnlocked() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            // Defensive double-check: never open MainActivity while still locked.
            return;
        }
        Intent launch = new Intent(this, MainActivity.class);
        launch.setAction(AssistantPrefs.ACTION_WAKE_LAUNCH);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        launch.putExtra(AssistantPrefs.EXTRA_UNLOCKED, true);
        launch.putExtra(AssistantPrefs.EXTRA_SOURCE, pendingSource);
        if (pendingWakeElapsedMs > 0L) {
            launch.putExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, pendingWakeElapsedMs);
        }
        if (!pendingUtterance.isEmpty()) {
            launch.putExtra(AssistantPrefs.EXTRA_UTTERANCE, pendingUtterance);
        }
        startActivity(launch);
        finish();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
