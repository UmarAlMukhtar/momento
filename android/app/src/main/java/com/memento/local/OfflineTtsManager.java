package com.memento.local;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;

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
        default void onTtsError(String utteranceId) {
            onTtsDone(utteranceId);
        }
    }

    private static volatile boolean anyTtsSpeaking;
    private static volatile long suppressWakeUntilElapsedMs;
    // Playback and settle transitions run on the main thread across all managers.
    private static final Handler WAKE_HANDLER = new Handler(Looper.getMainLooper());
    private static Object activePlaybackOwner;
    private static Runnable pendingWakeResume;

    private final Context appContext;
    private final Object playbackOwner = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private TextToSpeech tts;
    private boolean ready;
    private boolean initializing = true;
    private volatile boolean speaking;
    private String detail = "Checking installed offline speech synthesis…";
    private String activeUtteranceId = "";

    public static boolean isTtsEchoSuppressed() {
        return anyTtsSpeaking || SystemClock.elapsedRealtime() < suppressWakeUntilElapsedMs;
    }

    public OfflineTtsManager(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        try {
            this.tts = new TextToSpeech(this.appContext, status -> mainHandler.post(() -> onInit(status)));
        } catch (RuntimeException unavailable) {
            this.initializing = false;
            this.ready = false;
            this.detail = "Offline text-to-speech could not be initialized. Visual prompts remain active.";
            notifyReady();
        }
    }

    private void onInit(int status) {
        if (!initializing) return;
        initializing = false;
        if (status != TextToSpeech.SUCCESS || tts == null) {
            ready = false;
            detail = "No offline text-to-speech engine is available. Visual prompts remain active.";
            notifyReady();
            return;
        }

        Voice offlineVoice = selectOfflineEnglishVoice();
        ready = offlineVoice != null;
        detail = ready
                ? "Offline voice (" + offlineVoice.getLocale().toLanguageTag() + ") ready."
                : "Install an offline English voice in Android settings to hear replies.";

        if (ready) {
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    mainHandler.post(() -> {
                        if (utteranceId != null && utteranceId.equals(activeUtteranceId)) {
                            Log.i("MementoTts", "started");
                            listener.onTtsStart(utteranceId);
                        }
                    });
                }

                @Override
                public void onDone(String utteranceId) {
                    finishUtterance(utteranceId, false);
                }

                @Override
                public void onError(String utteranceId) {
                    finishUtterance(utteranceId, true);
                }

                @Override
                public void onStop(String utteranceId, boolean interrupted) {
                    finishUtterance(utteranceId, true);
                }
            });
        }
        notifyReady();
    }

    private void finishUtterance(String utteranceId, boolean failed) {
        mainHandler.post(() -> {
            if (utteranceId == null || !utteranceId.equals(activeUtteranceId)) return;
            speaking = false;
            activeUtteranceId = "";
            markGlobalTtsEnd();
            Log.i("MementoTts", failed ? "error" : "done");
            if (failed) listener.onTtsError(utteranceId);
            else listener.onTtsDone(utteranceId);
        });
    }

    private void markGlobalTtsStart() {
        if (pendingWakeResume != null) {
            WAKE_HANDLER.removeCallbacks(pendingWakeResume);
            pendingWakeResume = null;
        }
        activePlaybackOwner = playbackOwner;
        anyTtsSpeaking = true;
        suppressWakeUntilElapsedMs = SystemClock.elapsedRealtime() + 60_000L;
        notifyWakeService(appContext, MementoWakeService.ACTION_PAUSE_FOR_TTS);
    }

    private void markGlobalTtsEnd() {
        if (activePlaybackOwner != playbackOwner) return;
        activePlaybackOwner = null;
        anyTtsSpeaking = false;
        suppressWakeUntilElapsedMs = SystemClock.elapsedRealtime() + DialogueEngine.DEFAULT_TTS_SETTLE_MS;
        Context context = appContext;
        pendingWakeResume = () -> {
            pendingWakeResume = null;
            notifyWakeService(context, MementoWakeService.ACTION_RESUME_AFTER_TTS);
        };
        WAKE_HANDLER.postDelayed(pendingWakeResume, DialogueEngine.DEFAULT_TTS_SETTLE_MS);
    }

    private static void notifyWakeService(Context appContext, String action) {
        if (!MementoWakeService.isServiceRunning()) return;
        Intent intent = new Intent(appContext, MementoWakeService.class);
        intent.setAction(action);
        try {
            appContext.startService(intent);
        } catch (RuntimeException ignored) {
            // Wake service not running.
        }
    }

    private Voice selectOfflineEnglishVoice() {
        Set<Voice> voices;
        try {
            voices = tts.getVoices();
        } catch (RuntimeException ignored) {
            return null;
        }
        if (voices == null) return null;

        for (boolean preferBritish : new boolean[]{true, false}) {
            for (Voice voice : voices) {
                if (voice == null || voice.getLocale() == null || voice.isNetworkConnectionRequired()) continue;
                String lang = voice.getLocale().toLanguageTag().toLowerCase(Locale.ROOT);
                if (!(lang.equals("en") || lang.startsWith("en-"))
                        || preferBritish != lang.startsWith("en-gb")) continue;
                Set<String> features = voice.getFeatures();
                if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                try {
                    if (tts.setVoice(voice) == TextToSpeech.SUCCESS) return voice;
                } catch (RuntimeException ignored) {
                    // The engine can reject individual installed voices.
                }
            }
        }
        return null;
    }

    private void notifyReady() {
        Log.i("MementoTts", ready ? "ready" : "unavailable");
        mainHandler.post(() -> listener.onTtsReadyChanged(ready, detail));
    }

    public boolean isInitializing() {
        return initializing;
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
            mainHandler.post(() -> listener.onTtsError(id));
            return;
        }
        Bundle params = new Bundle();
        params.putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false");
        markGlobalTtsStart();
        speaking = true;
        activeUtteranceId = id;
        int result;
        try {
            result = tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, params, id);
        } catch (RuntimeException unavailable) {
            result = TextToSpeech.ERROR;
        }
        if (result != TextToSpeech.SUCCESS) {
            speaking = false;
            activeUtteranceId = "";
            markGlobalTtsEnd();
            Log.i("MementoTts", "error");
            mainHandler.post(() -> listener.onTtsError(id));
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
        if (wasSpeaking) {
            markGlobalTtsEnd();
        }
        if (!prevId.isEmpty()) {
            mainHandler.post(() -> listener.onTtsDone(prevId));
        }
    }

    public void shutdown() {
        initializing = false;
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
