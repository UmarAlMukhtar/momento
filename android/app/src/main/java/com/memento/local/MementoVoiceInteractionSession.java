package com.memento.local;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Public Android VoiceInteractionSession for Memento.
 *
 * Security & privacy boundary:
 * - When the phone is locked, displays ONLY a minimal locked acknowledgement
 *   with the chosen wake name and an explicit "Unlock to continue" action that
 *   hands off to LockAckActivity (normal OS KeyguardManager unlock). No memory,
 *   no camera, and no private content are ever rendered while locked.
 * - When unlocked, performs an authorized foreground handoff to AssistantActivity
 *   with EXTRA_UNLOCKED=true and closes the overlay cleanly.
 */
public final class MementoVoiceInteractionSession extends VoiceInteractionSession {
    private String pendingUtterance = "";
    private String pendingSource = "assistant_role";
    private long pendingWakeElapsedMs = -1L;
    private boolean handedOff;

    public MementoVoiceInteractionSession(Context context) {
        super(context);
    }

    @Override
    public View onCreateContentView() {
        Context ctx = getContext();
        String wakeName = AssistantPrefs.getWakeName(ctx);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackgroundColor(Color.rgb(23, 19, 16));
        int pad = dp(ctx, 24);
        card.setPadding(pad, pad, pad, pad);

        TextView eyebrow = new TextView(ctx);
        eyebrow.setText("MEMENTO OFFLINE ASSISTANT");
        eyebrow.setTextColor(Color.rgb(212, 116, 67));
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        eyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(eyebrow);

        TextView title = new TextView(ctx);
        title.setText(wakeName + " heard you.");
        title.setTextColor(Color.rgb(245, 240, 234));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = dp(ctx, 10);
        card.addView(title, titleParams);

        TextView body = new TextView(ctx);
        body.setText("Unlock your phone to open Memento. No memories or camera are shown while locked.");
        body.setTextColor(Color.rgb(196, 188, 178));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        body.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = dp(ctx, 8);
        card.addView(body, bodyParams);

        Button unlockBtn = new Button(ctx);
        unlockBtn.setText("Unlock to continue");
        unlockBtn.setAllCaps(false);
        unlockBtn.setTextColor(Color.rgb(23, 19, 16));
        unlockBtn.setBackgroundColor(Color.rgb(212, 116, 67));
        unlockBtn.setMinHeight(dp(ctx, 48));
        unlockBtn.setOnClickListener(v -> openLockAck());
        LinearLayout.LayoutParams unlockParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unlockParams.topMargin = dp(ctx, 20);
        card.addView(unlockBtn, unlockParams);

        Button dismissBtn = new Button(ctx);
        dismissBtn.setText("Cancel");
        dismissBtn.setAllCaps(false);
        dismissBtn.setTextColor(Color.rgb(245, 240, 234));
        dismissBtn.setBackgroundColor(Color.rgb(46, 39, 34));
        dismissBtn.setMinHeight(dp(ctx, 48));
        dismissBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams dismissParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dismissParams.topMargin = dp(ctx, 10);
        card.addView(dismissBtn, dismissParams);

        return card;
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        handedOff = false;
        pendingUtterance = args == null ? "" : args.getString(AssistantPrefs.EXTRA_UTTERANCE, "");
        if (pendingUtterance == null) pendingUtterance = "";
        pendingUtterance = pendingUtterance.trim();
        String src = args == null ? null : args.getString(AssistantPrefs.EXTRA_SOURCE, "assistant_role");
        pendingSource = (src == null || src.trim().isEmpty()) ? "assistant_role" : src.trim();
        pendingWakeElapsedMs = args == null ? -1L : args.getLong(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, -1L);

        KeyguardManager km = getContext().getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            pendingUtterance = "";
            // Stay on the privacy-safe locked acknowledgement view until user taps Unlock.
            return;
        }

        launchUnlockedAssistant();
    }

    @Override
    public void onHide() {
        if (!handedOff) MementoWakeService.resumeAfterAbandonedWake(getContext());
        super.onHide();
    }

    private void openLockAck() {
        Intent lockAck = new Intent(getContext(), LockAckActivity.class);
        lockAck.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        lockAck.putExtra(AssistantPrefs.EXTRA_SOURCE, pendingSource);
        if (pendingWakeElapsedMs > 0L) {
            lockAck.putExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, pendingWakeElapsedMs);
        }
        if (!pendingUtterance.isEmpty()) {
            lockAck.putExtra(AssistantPrefs.EXTRA_UTTERANCE, pendingUtterance);
        }
        try {
            startAssistantActivity(lockAck);
        } catch (RuntimeException fallback) {
            try {
                getContext().startActivity(lockAck);
            } catch (RuntimeException ignored) {
                // Leave the safe screen visible so the user can retry or cancel.
                return;
            }
        }
        handedOff = true;
        finish();
    }

    private void launchUnlockedAssistant() {
        boolean setupComplete = AssistantPrefs.isOnboardingComplete(getContext());
        Intent launch = new Intent(getContext(), setupComplete ? AssistantActivity.class : MainActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        launch.putExtra(AssistantPrefs.EXTRA_UNLOCKED, true);
        launch.putExtra(AssistantPrefs.EXTRA_SOURCE, pendingSource);
        if (pendingWakeElapsedMs > 0L) {
            launch.putExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, pendingWakeElapsedMs);
        }
        if (setupComplete && !pendingUtterance.isEmpty()) {
            launch.putExtra(AssistantPrefs.EXTRA_UTTERANCE, pendingUtterance);
        }
        try {
            startAssistantActivity(launch);
        } catch (RuntimeException fallback) {
            try {
                getContext().startActivity(launch);
            } catch (RuntimeException ignored) {
                return;
            }
        }
        handedOff = true;
        finish();
    }

    private static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }
}
