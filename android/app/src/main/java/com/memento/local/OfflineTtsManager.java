package com.memento.local;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import com.memento.local.dialogue.DialogueEngine;

import java.util.Locale;
import java.util.Set;

/**
 * Strictly local/offline Android TextToSpeech manager.
 *
 * - Selects only installed English voices whose Voice.isNetworkConnectionRequired()
 *   is false and passes KEY_FEATURE_NETWORK_SYNTHESIS="false".
 * - Publishes a process-wide TTS echo suppression guard (playback + settle window)
 *   and pauses/resumes MementoWakeService so app speech can never self-trigger wake.
 */
public final class OfflineTtsManager {
    public interface Listener {
        void onTtsReadyChanged(boolean ready, String detail);
        void onTtsStart(String utteranceId);
        void onTtsDone(String utteranceId);
    }

    private static volatile boolean anyTtsSpeaking;
    private static volatile long suppressWakeUntilEpochMs;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private TextToSpeech tts;
    private boolean ready;
    private volatile boolean speaking;
    private String detail = "Checking installed offline speech synthesis…";
    private String activeUtteranceId = "";

    private final Runnable resumeWakeAfterSettle = () -> notifyWakeService(MementoWakeService.ACTION_RESUME_AFTER_TTS);

    public static boolean isTtsEchoSuppressed() {
        return anyTtsSpeaking || System.currentTimeMillis() < suppressWakeUntilEpochMs;
    }

    public OfflineTtsManager(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        try {
            this.tts = new TextToSpeech(this.appContext, this::onInit);
        } catch (RuntimeException unavailable) {
            this.ready = false;
            this.detail = "Offline text-to-speech could not be initialized. Visual prompts remain active.";
        }
    }

    private void onInit(int status) {
        if (status != TextToSpeech.SUCCESS || tts == null) {
            ready = false;
            detail = "No offline text-to-speech engine is available. Visual prompts remain active.";
            notifyReady();
            return;
        }

        Voice offlineVoice = findOfflineEnglishVoice();
        if (offlineVoice != null) {
            tts.setVoice(offlineVoice);
            ready = true;
            detail = "Offline voice (" + offlineVoice.getLocale().toLanguageTag() + ") ready; network voices disabled.";
        } else {
            int langResult = tts.isLanguageAvailable(Locale.UK);
            if (langResult == TextToSpeech.LANG_AVAILABLE
                    || langResult == TextToSpeech.LANG_COUNTRY_AVAILABLE
                    || langResult == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE) {
                tts.setLanguage(Locale.UK);
                Voice current = tts.getVoice();
                if (current == null || !current.isNetworkConnectionRequired()) {
                    ready = true;
                    detail = "Offline English (en-GB) voice ready; network voices disabled.";
                } else {
                    ready = false;
                    detail = "Only a network TTS voice was reported; Memento keeps TTS silent and shows text instead.";
                }
            } else {
                ready = false;
                detail = "No installed offline English TTS voice found; visual prompts remain active.";
            }
        }

        if (ready) {
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    markGlobalTtsStart();
                    speaking = true;
                    activeUtteranceId = utteranceId == null ? "" : utteranceId;
                    mainHandler.post(() -> listener.onTtsStart(activeUtteranceId));
                }

                @Override
                public void onDone(String utteranceId) {
                    finishUtterance(utteranceId);
                }

                @Override
                public void onError(String utteranceId) {
                    finishUtterance(utteranceId);
                }

                @Override
                public void onStop(String utteranceId, boolean interrupted) {
                    finishUtterance(utteranceId);
                }
            });
        }
        notifyReady();
    }

    private void finishUtterance(String utteranceId) {
        speaking = false;
        String id = utteranceId == null ? "" : utteranceId;
        activeUtteranceId = "";
        markGlobalTtsEnd();
        mainHandler.post(() -> listener.onTtsDone(id));
    }

    private void markGlobalTtsStart() {
        mainHandler.removeCallbacks(resumeWakeAfterSettle);
        anyTtsSpeaking = true;
        suppressWakeUntilEpochMs = System.currentTimeMillis() + 60_000L;
        notifyWakeService(MementoWakeService.ACTION_PAUSE_FOR_TTS);
    }

    private void markGlobalTtsEnd() {
        anyTtsSpeaking = false;
        suppressWakeUntilEpochMs = System.currentTimeMillis() + DialogueEngine.DEFAULT_TTS_SETTLE_MS;
        mainHandler.removeCallbacks(resumeWakeAfterSettle);
        mainHandler.postDelayed(resumeWakeAfterSettle, DialogueEngine.DEFAULT_TTS_SETTLE_MS);
    }

    private void notifyWakeService(String action) {
        if (!MementoWakeService.isServiceRunning()) return;
        Intent intent = new Intent(appContext, MementoWakeService.class);
        intent.setAction(action);
        try {
            appContext.startService(intent);
        } catch (RuntimeException ignored) {
            // Wake service not running.
        }
    }

    private Voice findOfflineEnglishVoice() {
        if (tts == null) return null;
        Set<Voice> voices;
        try {
            voices = tts.getVoices();
        } catch (RuntimeException ignored) {
            return null;
        }
        if (voices == null || voices.isEmpty()) return null;

        Voice fallback = null;
        for (Voice voice : voices) {
            if (voice == null || voice.getLocale() == null) continue;
            if (voice.isNetworkConnectionRequired()) continue;
            Set<String> features = voice.getFeatures();
            if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
                continue;
            }
            String lang = voice.getLocale().toLanguageTag().toLowerCase(Locale.ROOT);
            if (lang.equals("en") || lang.startsWith("en-")) {
                if (lang.startsWith("en-gb")) return voice;
                if (fallback == null) fallback = voice;
            }
        }
        return fallback;
    }

    private void notifyReady() {
        mainHandler.post(() -> listener.onTtsReadyChanged(ready, detail));
    }

    public boolean isReady() {
        return ready;
    }

    public boolean isSpeaking() {
        return speaking;
    }

    public String getDetail() {
        return detail;
    }

    public void speak(String text, String utteranceId) {
        String id = utteranceId == null ? "" : utteranceId;
        if (!ready || tts == null || text == null || text.trim().isEmpty()) {
            mainHandler.post(() -> listener.onTtsDone(id));
            return;
        }
        Bundle params = new Bundle();
        params.putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false");
        markGlobalTtsStart();
        speaking = true;
        activeUtteranceId = id;
        int result = tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, params, id);
        if (result != TextToSpeech.SUCCESS) {
            speaking = false;
            activeUtteranceId = "";
            markGlobalTtsEnd();
            mainHandler.post(() -> listener.onTtsDone(id));
        }
    }

    public void stop() {
        String prevId = activeUtteranceId;
        boolean wasSpeaking = speaking;
        speaking = false;
        activeUtteranceId = "";
        if (tts != null) {
            try {
                tts.stop();
            } catch (RuntimeException ignored) {
                // Already stopped.
            }
        }
        if (wasSpeaking || anyTtsSpeaking) {
            markGlobalTtsEnd();
        }
        if (!prevId.isEmpty()) {
            mainHandler.post(() -> listener.onTtsDone(prevId));
        }
    }

    public void shutdown() {
        mainHandler.removeCallbacks(resumeWakeAfterSettle);
        stop();
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (RuntimeException ignored) {
                // Already shut down.
            }
            tts = null;
        }
        ready = false;
    }
}
