package com.memento.local;

import android.os.Bundle;
import android.service.voice.VoiceInteractionService;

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
        MainActivity.notifyAssistantStatusChanged();
        super.onShutdown();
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
