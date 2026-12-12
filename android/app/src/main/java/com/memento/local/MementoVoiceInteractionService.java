package com.memento.local;

import android.os.Build;
import android.os.Bundle;
import android.service.voice.VoiceInteractionService;
import android.service.voice.VoiceInteractionSession;

import java.lang.ref.WeakReference;

/**
 * Public Android default Assistant service (RoleManager.ROLE_ASSISTANT).
 *
 * Tracks genuine system binding state (onReady / onShutdown) and provides
 * role-mediated showSession(...) when Memento is actually selected as the
 * phone's default Assistant. Never claims privileged DSP or always-on hotword
 * APIs.
 */
public final class MementoVoiceInteractionService extends VoiceInteractionService {
    private static volatile WeakReference<MementoVoiceInteractionService> activeInstance =
            new WeakReference<>(null);
    private static volatile boolean ready;
    private static volatile int pendingWakeShowSessionId = -1;
    private static volatile long pendingWakeShowElapsedMs = -1L;

    @Override
    public void onReady() {
        super.onReady();
        ready = true;
        activeInstance = new WeakReference<>(this);
        MainActivity.notifyAssistantStatusChanged();
    }

    @Override
    public void onShutdown() {
        ready = false;
        activeInstance = new WeakReference<>(null);
        clearPendingWakeShow();
        MainActivity.notifyAssistantStatusChanged();
        super.onShutdown();
    }

    @Override
    public void onPrepareToShowSession(Bundle args, int flags) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            clearPendingWakeShow();
            return;
        }
        if (args != null && "wake_service".equals(args.getString(AssistantPrefs.EXTRA_SOURCE))) {
            int showSessionId = args.getInt(VoiceInteractionSession.KEY_SHOW_SESSION_ID, -1);
            long wakeElapsedMs = args.getLong(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, -1L);
            if (showSessionId >= 0 && wakeElapsedMs >= 0L) {
                pendingWakeShowSessionId = showSessionId;
                pendingWakeShowElapsedMs = wakeElapsedMs;
                return;
            }
        }
        clearPendingWakeShow();
    }

    @Override
    public void onShowSessionFailed(Bundle args) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return;
        int failedSessionId = args == null
                ? -1
                : args.getInt(VoiceInteractionSession.KEY_SHOW_SESSION_ID, -1);
        if (failedSessionId < 0 || failedSessionId != pendingWakeShowSessionId) return;

        long wakeElapsedMs = pendingWakeShowElapsedMs;
        clearPendingWakeShow();
        MementoWakeService.onVoiceInteractionSessionShowFailed(wakeElapsedMs);
    }

    private static void clearPendingWakeShow() {
        pendingWakeShowSessionId = -1;
        pendingWakeShowElapsedMs = -1L;
    }

    public static boolean isServiceReady() {
        return ready && activeInstance.get() != null;
    }

    /**
     * Requests a real role-mediated VoiceInteractionSession when Memento is the
     * active default Assistant. Returns false if the role is not held or the OS
     * rejects the request.
     */
    public static boolean requestShowSession(Bundle args, int flags) {
        MementoVoiceInteractionService service = activeInstance.get();
        if (!ready || service == null) return false;
        try {
            service.showSession(args == null ? new Bundle() : args, flags);
            return true;
        } catch (RuntimeException rejected) {
            return false;
        }
    }
}
