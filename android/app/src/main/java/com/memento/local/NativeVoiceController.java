package com.memento.local;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import com.memento.local.dialogue.VoiceSessionGate;

import org.json.JSONObject;
import org.vosk.Recognizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure native Android offline voice controller (no WebView bridge).
 *
 * - Prefers installed on-device English via SpeechRecognizer.isOnDeviceRecognitionAvailable
 *   and API 33+ checkRecognitionSupport (never generic/cloud or implicit download).
 * - Falls back seamlessly to bundled Apache-2.0 Vosk small-en-us-0.15 running over
 *   direct RAM-only AudioRecord (16 kHz mono, 100 ms frames) + ForegroundEndpointTracker:
 *     * Streams live partial results immediately from t = 0 (never clips first syllable).
 *     * Preserves every acceptWaveForm segment (never discards results before Stop/cap).
 *     * Never finalizes before speech is detected.
 *     * Finalizes promptly on Vosk acceptWaveForm endpoint (+300 ms grace) or
 *       900 ms post-speech silence, keeping 15s strictly as a fallback cap.
 *     * Reuses the warm shared VoskModelCache model across wake -> statement -> follow-up
 *       and releases its lease cleanly when the controller is released.
 * - Uses VoiceSessionGate for unique owner/generation and accept-final-once so
 *   manual typing, cancel/reopen, wake rename, or TTS immediately invalidates
 *   stale/delayed callbacks.
 * - Arbitrates single microphone ownership with MementoWakeService.
 */
public final class NativeVoiceController {
    private static final String TIMING_TAG = "MementoTiming";

    public enum ReadinessState {
        CHECKING, READY_NATIVE, READY_VOSK, UNAVAILABLE
    }

    public interface ReadinessCallback {
        void onReadiness(ReadinessState state, String detail);
    }

    /** Anonymous numeric timing metrics for a single voice turn (zero user content). */
    public static final class TurnTiming {
        public final String engine;
        public final boolean warmModel;
        public final long modelAcquireMs;
        public final long firstPartialMs;
        public final long speechEndToFinalMs;
        public final long totalListenMs;
        public final String finalizeReason;

        public TurnTiming(
                String engine,
                boolean warmModel,
                long modelAcquireMs,
                long firstPartialMs,
                long speechEndToFinalMs,
                long totalListenMs,
                String finalizeReason) {
            this.engine = engine;
            this.warmModel = warmModel;
            this.modelAcquireMs = modelAcquireMs;
            this.firstPartialMs = firstPartialMs;
            this.speechEndToFinalMs = speechEndToFinalMs;
            this.totalListenMs = totalListenMs;
            this.finalizeReason = finalizeReason;
        }
    }

    public interface SessionListener {
        void onPreparing(int generation, String detail);
        void onListening(int generation, String detail);
        void onAudioLevel(int generation, float normalizedLevel);
        void onPartial(int generation, String partial);
        void onProcessing(int generation, String detail);
        void onResult(int generation, String text, TurnTiming timing);
        default void onResultWithSuggestion(int generation, String topText, String suggestion, TurnTiming timing) {
            onResult(generation, topText, timing);
        }
        void onError(int generation, String code, String detail);
        void onCancelled(int generation, String detail);
    }

    private static final List<String> RECOGNITION_HINTS = Arrays.asList(
            "keys here", "my keys are here", "I left my keys here", "where are my keys",
            "study table", "this is my study table", "bedroom", "wallet", "glasses", "goodbye");
    private static final long SPEECH_TIMEOUT_MS = ForegroundEndpointTracker.FALLBACK_CAP_MS;
    private static final int SAMPLE_RATE = 16_000;
    private static final int FRAME_MS = 100;
    private static final int FRAME_SAMPLES = (SAMPLE_RATE * FRAME_MS) / 1000; // 1,600 samples = 100 ms in RAM
    private static final String ENGINE_NATIVE = "native";
    private static final String ENGINE_VOSK = "vosk";

    private final Context appContext;
    private final String modelHolderId = "fg_voice_" + UUID.randomUUID();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final VoiceSessionGate gate = new VoiceSessionGate();

    private String preferredEngine = ENGINE_VOSK;
    private String installedEnglish;
    private ReadinessState readinessState = ReadinessState.CHECKING;
    private String readinessDetail = "Checking installed offline English voice…";

    private SpeechRecognizer speechRecognizer;
    private long nativeListenStartElapsedMs;
    private long nativeFirstPartialElapsedMs;
    private String lastEmittedPartial = "";
    private long lastPartialEmitElapsedMs = Long.MIN_VALUE;

    private volatile boolean voskStopRequested;
    private Thread voskWorkerThread;
    private final Object recordingLock = new Object();
    private AudioRecord activeVoskRecord;
    private volatile boolean released;
    private volatile boolean warmupStarted;

    private SessionListener activeListener;

    private final Runnable nativeTimeoutRunnable = () -> {
        final String owner = gate.currentOwner();
        final int gen = gate.currentGeneration();
        if (speechRecognizer != null) {
            cleanupNativeRecognizer();
            dispatchTerminalError(owner, gen, "timeout",
                    "The 15-second limit was reached. Nothing was saved; try again or type instead.");

        }
    };

    public NativeVoiceController(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public ReadinessState getReadinessState() {
        return readinessState;
    }

    public String getReadinessDetail() {
        return readinessDetail;
    }

    public boolean isReady() {
        return readinessState == ReadinessState.READY_NATIVE || readinessState == ReadinessState.READY_VOSK;
    }

    /** Optional background pre-warm when foreground assistant opens and Vosk will be used. */
    public void warmModelIfNeeded() {
        if (!ENGINE_VOSK.equals(preferredEngine) || !VoskModelCache.hasAsset(appContext)) return;
        if (released || warmupStarted) return;
        warmupStarted = true;
        new Thread(() -> {
            try {
                VoskModelCache.acquireSharedModel(appContext, modelHolderId);
                if (released) VoskModelCache.releaseSharedModel(modelHolderId);
            } catch (Exception ignored) {
                warmupStarted = false;
            }
        }, "memento-vosk-warm").start();
    }

    public void checkSupport(ReadinessCallback callback) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            fallbackToVosk("Android 12+ required for native on-device speech.", callback);
            return;
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            fallbackToVosk("No native on-device speech service is present.", callback);
            return;
        }

        final SpeechRecognizer probe;
        try {
            probe = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext);
        } catch (RuntimeException unavailable) {
            fallbackToVosk("Native on-device speech service could not be opened.", callback);
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            probe.destroy();
            preferredEngine = ENGINE_NATIVE;
            readinessState = ReadinessState.READY_NATIVE;
            readinessDetail = "Native on-device English ready (Android 12). Audio stays on this phone.";
            callback.onReadiness(readinessState, readinessDetail);
            return;
        }

        try {
            Intent supportIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            probe.checkRecognitionSupport(supportIntent, appContext.getMainExecutor(), new RecognitionSupportCallback() {
                @Override
                public void onSupportResult(RecognitionSupport support) {
                    probe.destroy();
                    String installed = preferredEnglish(support.getInstalledOnDeviceLanguages());
                    if (installed != null) {
                        installedEnglish = installed;
                        preferredEngine = ENGINE_NATIVE;
                        readinessState = ReadinessState.READY_NATIVE;
                        readinessDetail = "Native on-device English (" + installed + ") installed. Audio stays offline.";
                        callback.onReadiness(readinessState, readinessDetail);
                        return;
                    }
                    String pending = preferredEnglish(support.getPendingOnDeviceLanguages());
                    if (pending != null) {
                        fallbackToVosk("Native English (" + pending + ") is pending; Memento will not download it.", callback);
                        return;
                    }
                    String supported = preferredEnglish(support.getSupportedOnDeviceLanguages());
                    if (supported != null) {
                        fallbackToVosk("Native English (" + supported + ") is not installed; Memento will not download it.", callback);
                        return;
                    }
                    fallbackToVosk("No native English model is installed.", callback);
                }

                @Override
                public void onError(int error) {
                    probe.destroy();
                    fallbackToVosk("Android could not verify an installed English model.", callback);
                }
            });
        } catch (RuntimeException failed) {
            probe.destroy();
            fallbackToVosk("Android could not verify an installed English model.", callback);
        }
    }

    private void fallbackToVosk(String nativeNote, ReadinessCallback callback) {
        if (!VoskModelCache.hasAsset(appContext)) {
            readinessState = ReadinessState.UNAVAILABLE;
            readinessDetail = nativeNote + " Bundled Vosk model is missing. Typed commands work normally.";
            callback.onReadiness(readinessState, readinessDetail);
            return;
        }
        preferredEngine = ENGINE_VOSK;
        readinessState = ReadinessState.READY_VOSK;
        readinessDetail = "Bundled offline English (Vosk small-en-us 0.15) ready. " + nativeNote;
        callback.onReadiness(readinessState, readinessDetail);
    }

    /**
     * Begins a uniquely owned, generation-scoped listening session. Cancels any
     * prior session and pauses MementoWakeService so only one component holds the mic.
     */
    public int startListening(String owner, SessionListener listener) {
        cancelImmediatelySilently();


        final int generation = gate.beginSession(owner);
        activeListener = listener;
        lastEmittedPartial = "";
        lastPartialEmitElapsedMs = Long.MIN_VALUE;

        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            dispatchTerminalError(owner, generation, "permission",
                    "Microphone permission is not granted. Typed commands still work.");

            return generation;
        }

        if (ENGINE_NATIVE.equals(preferredEngine)
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            beginNativeListening(owner, generation);
        } else {
            beginVoskDirectListening(owner, generation);
        }
        return generation;
    }

    /** Graceful manual Stop: finalizes accumulated audio and returns recognized text. */
    public void stopListening(String owner, int generation) {
        if (!gate.isActive(owner, generation)) return;
        if (voskWorkerThread != null) {
            voskStopRequested = true;
            SessionListener l = activeListener;
            if (l != null) l.onProcessing(generation, "Transcribing…");
            return;
        }
        if (speechRecognizer != null) {
            SessionListener l = activeListener;
            if (l != null) l.onProcessing(generation, "Transcribing…");
            try {
                speechRecognizer.stopListening();
            } catch (RuntimeException failed) {
                cleanupNativeRecognizer();
                dispatchTerminalError(owner, generation, "recognition",
                        "On-device recognition stopped unexpectedly. Type instead or try again.");

            }
        }
    }

    /**
     * Immediately cancels active audio hardware and invalidates the current
     * generation. Called on Cancel, manual typing, rename, TTS start, and background.
     */
    public void cancelListening(String owner, int generation, boolean notifyListener) {
        boolean cancelled = gate.cancelSession(owner, generation);
        if (!cancelled) return;
        SessionListener prevListener = activeListener;
        activeListener = null;
        teardownEngines();
        if (notifyListener && prevListener != null) {
            prevListener.onCancelled(generation, "Voice stopped.");
        }

    }

    public void cancelImmediatelySilently() {
        gate.invalidateAll();
        teardownEngines();
        activeListener = null;
    }

    /** Releases foreground audio AND this controller's shared Vosk model lease. */
    public void release() {
        released = true;
        cancelImmediatelySilently();
        // Model initialization may hold the shared cache lock during asset extraction.
        if (warmupStarted) {
            new Thread(() -> VoskModelCache.releaseSharedModel(modelHolderId),
                    "memento-vosk-release").start();
        }
    }

    private void beginNativeListening(final String owner, final int generation) {
        try {
            speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext);
        } catch (RuntimeException failed) {
            beginVoskDirectListening(owner, generation);
            return;
        }

        nativeListenStartElapsedMs = SystemClock.elapsedRealtime();
        nativeFirstPartialElapsedMs = -1L;

        final SpeechRecognizer recognizer = speechRecognizer;
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                if (activeListener != null) activeListener.onListening(generation, "Listening offline…");
            }

            @Override
            public void onBeginningOfSpeech() {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                if (activeListener != null) activeListener.onListening(generation, "Hearing your voice…");
            }

            @Override
            public void onRmsChanged(float rmsdB) {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                float level = AudioOrbView.normalizeRmsDb(rmsdB);
                if (activeListener != null) activeListener.onAudioLevel(generation, level);
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                if (activeListener != null) activeListener.onProcessing(generation, "Transcribing…");
            }

            @Override
            public void onError(int error) {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                cleanupNativeRecognizer();
                if ((error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                        || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
                        && VoskModelCache.hasAsset(appContext)) {
                    preferredEngine = ENGINE_VOSK;
                    beginVoskDirectListening(owner, generation);
                    return;
                }
                String code = (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        ? "no-match" : "recognition";
                String msg = "no-match".equals(code)
                        ? "No words were recognized. Try again or type instead."
                        : "On-device recognition failed. Try again or type instead.";
                dispatchTerminalError(owner, generation, code, msg);
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                String text = firstResult(partialResults);
                if (!text.isEmpty()) {
                    if (nativeFirstPartialElapsedMs < 0L) {
                        nativeFirstPartialElapsedMs = SystemClock.elapsedRealtime() - nativeListenStartElapsedMs;
                    }
                    emitThrottledPartial(owner, generation, text);
                }
            }

            @Override
            public void onResults(Bundle results) {
                if (speechRecognizer != recognizer || !gate.isActive(owner, generation)) return;
                String text = firstResult(results).trim();
                long totalMs = Math.max(0L, SystemClock.elapsedRealtime() - nativeListenStartElapsedMs);
                TurnTiming timing = new TurnTiming(
                        ENGINE_NATIVE, true, 0L, nativeFirstPartialElapsedMs, 0L, totalMs, "native_endpoint");
                cleanupNativeRecognizer();
                if (text.isEmpty()) {
                    dispatchTerminalError(owner, generation, "no-match",
                            "No words were recognized. Try again or type instead.");
                } else {
                    dispatchTerminalResult(owner, generation, text, timing, editableSuggestion(results));
                }
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
        });

        if (activeListener != null) activeListener.onListening(generation, "Listening offline…");
        try {
            speechRecognizer.startListening(buildSpeechIntent());
            mainHandler.postDelayed(nativeTimeoutRunnable, SPEECH_TIMEOUT_MS);
        } catch (RuntimeException failed) {
            cleanupNativeRecognizer();
            beginVoskDirectListening(owner, generation);
        }
    }

    /**
     * Direct RAM-only AudioRecord + Vosk Recognizer loop with streaming partials,
     * prompt acceptWaveForm endpoint / short post-speech silence finalization,
     * zero syllable clipping, preserved acceptWaveForm results, and warm model reuse.
     */
    private void beginVoskDirectListening(final String owner, final int generation) {
        if (!gate.isActive(owner, generation)) return;
        if (!VoskModelCache.hasAsset(appContext)) {
            dispatchTerminalError(owner, generation, "missing",
                    "No offline English voice model is available. Typed commands still work.");

            return;
        }

        voskStopRequested = false;

        if (!VoskModelCache.isModelWarm() && activeListener != null) {
            activeListener.onPreparing(generation, "Preparing voice…");
        }

        voskWorkerThread = new Thread(() -> runVoskForegroundLoop(owner, generation), "memento-fg-vosk");
        voskWorkerThread.start();
    }

    private void runVoskForegroundLoop(final String owner, final int generation) {
        Recognizer recognizer = null;
        AudioRecord audioRecord = null;
        short[] frame = new short[FRAME_SAMPLES];
        final String workerLeaseId = modelHolderId + "_" + generation;

        try {
            VoskModelCache.ModelLease lease = VoskModelCache.acquireSharedModel(appContext, workerLeaseId);

            if (!gate.isActive(owner, generation)) {
                return;
            }

            if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                postTerminalError(owner, generation, "permission",
                        "Microphone permission is not granted. Typed commands still work.");
                return;
            }

            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf * 2, FRAME_SAMPLES * 2 * 4);

            audioRecord = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                postTerminalError(owner, generation, "busy",
                        "Could not open microphone. Typed commands still work.");
                return;
            }

            recognizer = new Recognizer(lease.model, (float) SAMPLE_RATE);
            synchronized (recordingLock) {
                if (released || !gate.isActive(owner, generation)) return;
                if (voskStopRequested) {
                    postTerminalError(owner, generation, "no-match",
                            "No words were recognized. Try again or type instead.");
                    return;
                }
                audioRecord.startRecording();
                activeVoskRecord = audioRecord;
            }
            if (audioRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                postTerminalError(owner, generation, "busy",
                        "Android blocked microphone capture right now. Typed commands still work.");
                return;
            }

            final long listenStartMs = SystemClock.elapsedRealtime();
            mainHandler.post(() -> {
                if (gate.isActive(owner, generation) && activeListener != null) {
                    activeListener.onListening(generation, "Listening offline (bundled English)…");
                }
            });

            ForegroundEndpointTracker tracker = new ForegroundEndpointTracker();
            ForegroundEndpointTracker.FinalizeReason finalizeReason = ForegroundEndpointTracker.FinalizeReason.MANUAL_STOP;

            while (gate.isActive(owner, generation) && !voskStopRequested && !Thread.currentThread().isInterrupted()) {
                int read = audioRecord.read(frame, 0, frame.length);
                if (read < 0) {
                    closeVoskRecord(audioRecord);
                    audioRecord = null;
                    postTerminalError(owner, generation, "recognition",
                            "Microphone capture was interrupted. Try again or type instead.");
                    return;
                }
                if (read == 0) {
                    continue;
                }

                long frameDurMs = Math.max(1L, (read * 1000L) / SAMPLE_RATE);
                double rms = computeRms(frame, read);
                final float audioLevel = AudioOrbView.normalizePcmRms(rms);
                mainHandler.post(() -> {
                    if (gate.isActive(owner, generation) && activeListener != null) {
                        activeListener.onAudioLevel(generation, audioLevel);
                    }
                });
                boolean acceptEnded = recognizer.acceptWaveForm(frame, read);
                // Immediately zero raw PCM in RAM after feeding Recognizer.
                Arrays.fill(frame, 0, read, (short) 0);

                String segText = acceptEnded ? jsonField(recognizer.getResult(), "text") : "";
                String partialText = acceptEnded ? "" : jsonField(recognizer.getPartialResult(), "partial");

                ForegroundEndpointTracker.StepDecision decision =
                        tracker.onFrame(frameDurMs, rms, acceptEnded, segText, partialText);

                if (decision.partialChanged) {
                    final String display = decision.displayText;
                    mainHandler.post(() -> emitThrottledPartial(owner, generation, display));
                }

                if (decision.shouldFinalize()) {
                    finalizeReason = decision.finalizeReason;
                    break;
                }
            }

            if (!gate.isActive(owner, generation)) {
                return;
            }

            if (voskStopRequested) {
                finalizeReason = ForegroundEndpointTracker.FinalizeReason.MANUAL_STOP;
            }

            // Release microphone BEFORE running final lattice flush.
            closeVoskRecord(audioRecord);
            audioRecord = null;

            mainHandler.post(() -> {
                if (gate.isActive(owner, generation) && activeListener != null) {
                    activeListener.onProcessing(generation, "Transcribing…");
                }
            });

            // Flush final tail from Recognizer and combine with any accumulated acceptWaveForm segments.
            String tail = jsonField(recognizer.getFinalResult(), "text");
            String finalTranscript = tracker.finishWithFinalTail(tail);

            long totalListenMs = Math.max(0L, SystemClock.elapsedRealtime() - listenStartMs);
            TurnTiming timing = new TurnTiming(
                    ENGINE_VOSK,
                    lease.warmReuse,
                    lease.acquireMs,
                    tracker.getFirstPartialElapsedMs(),
                    tracker.getSpeechEndToFinalizeMs(),
                    totalListenMs,
                    finalizeReason.name().toLowerCase(Locale.ROOT));

            Log.i(TIMING_TAG,
                    "voice_turn engine=" + timing.engine
                            + " warm_model=" + timing.warmModel
                            + " model_acquire_ms=" + timing.modelAcquireMs
                            + " first_partial_ms=" + timing.firstPartialMs
                            + " speech_end_to_final_ms=" + timing.speechEndToFinalMs
                            + " total_listen_ms=" + timing.totalListenMs
                            + " reason=" + timing.finalizeReason);

            if (!gate.isActive(owner, generation)) {
                return;
            }

            if (finalTranscript.isEmpty()) {
                postTerminalError(owner, generation, "no-match",
                        "No words were recognized. Try again or type instead.");
            } else {
                mainHandler.post(() -> dispatchTerminalResult(owner, generation, finalTranscript, timing));
            }
        } catch (Exception failed) {
            if (audioRecord != null) {
                closeVoskRecord(audioRecord);
                audioRecord = null;
            }
            if (gate.isActive(owner, generation)) {
                postTerminalError(owner, generation, "recognition",
                        "Bundled offline recognizer failed. Try again or type instead.");
            }
        } finally {
            Arrays.fill(frame, (short) 0);
            if (recognizer != null) {
                try {
                    recognizer.close();
                } catch (RuntimeException ignored) {
                    // Already closed.
                }
            }
            if (audioRecord != null) closeVoskRecord(audioRecord);
            VoskModelCache.releaseSharedModel(workerLeaseId);
            Thread finishedWorker = Thread.currentThread();
            mainHandler.post(() -> {
                if (voskWorkerThread == finishedWorker) voskWorkerThread = null;
            });
        }
    }

    private void postTerminalError(String owner, int generation, String code, String detail) {
        mainHandler.post(() -> dispatchTerminalError(owner, generation, code, detail));
    }

    /** Throttles and dedupes live partials to ~5 updates/s (200 ms interval). */
    private void emitThrottledPartial(String owner, int generation, String rawText) {
        if (!gate.isActive(owner, generation) || activeListener == null) return;
        String clean = rawText == null ? "" : rawText.trim().replaceAll("\\s+", " ");
        if (clean.isEmpty() || clean.equals(lastEmittedPartial)) return;
        long now = SystemClock.elapsedRealtime();
        if (lastPartialEmitElapsedMs != Long.MIN_VALUE
                && (now - lastPartialEmitElapsedMs) < VoiceUiStateTracker.DEFAULT_PARTIAL_THROTTLE_MS) {
            return;
        }
        lastEmittedPartial = clean;
        lastPartialEmitElapsedMs = now;
        activeListener.onPartial(generation, clean);
    }

    private void dispatchTerminalResult(String owner, int generation, String text, TurnTiming timing) {
        dispatchTerminalResult(owner, generation, text, timing, "");
    }

    private void dispatchTerminalResult(String owner, int generation, String text, TurnTiming timing, String suggestion) {
        if (!gate.acceptEvent(owner, generation, true)) return;
        SessionListener listener = activeListener;
        activeListener = null;
        if (listener == null) return;
        if (suggestion.isEmpty()) {
            listener.onResult(generation, text, timing);
        } else {
            listener.onResultWithSuggestion(generation, text, suggestion, timing);
        }
    }

    private void dispatchTerminalError(String owner, int generation, String code, String detail) {
        if (!gate.acceptEvent(owner, generation, true)) return;
        SessionListener l = activeListener;
        activeListener = null;
        if (l != null) l.onError(generation, code, detail);
    }

    private void teardownEngines() {
        mainHandler.removeCallbacks(nativeTimeoutRunnable);
        cleanupNativeRecognizer();
        cancelVoskWorker();
    }

    private void cleanupNativeRecognizer() {
        mainHandler.removeCallbacks(nativeTimeoutRunnable);
        if (speechRecognizer != null) {
            try {
                speechRecognizer.cancel();
            } catch (RuntimeException ignored) {
                // Already stopping.
            }
            try {
                speechRecognizer.destroy();
            } catch (RuntimeException ignored) {
                // Already destroyed.
            }
            speechRecognizer = null;
        }
    }

    private void cancelVoskWorker() {
        voskStopRequested = true;
        synchronized (recordingLock) {
            if (activeVoskRecord != null) {
                try {
                    activeVoskRecord.stop();
                } catch (IllegalStateException ignored) {
                    // Recording has already stopped.
                }
            }
        }
        Thread worker = voskWorkerThread;
        voskWorkerThread = null;
        if (worker != null) worker.interrupt();
    }

    private void closeVoskRecord(AudioRecord record) {
        synchronized (recordingLock) {
            if (activeVoskRecord == record) activeVoskRecord = null;
            releaseRecordQuietly(record);
        }
    }

    private static double computeRms(short[] samples, int count) {
        if (count <= 0) return 0.0;
        double sumSq = 0.0;
        for (int i = 0; i < count; i++) {
            double s = samples[i];
            sumSq += s * s;
        }
        return Math.sqrt(sumSq / count);
    }

    private static void releaseRecordQuietly(AudioRecord record) {
        try {
            record.stop();
        } catch (RuntimeException ignored) {
            // Already stopped.
        }
        try {
            record.release();
        } catch (RuntimeException ignored) {
            // Already released.
        }
    }

    private Intent buildSpeechIntent() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        String english = installedEnglish;
        if (english == null) english = preferredEnglish(null);
        if (english != null) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, english);
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS,
                    new ArrayList<>(RECOGNITION_HINTS));
        }
        return intent;
    }

    private String preferredEnglish(List<String> available) {
        android.os.LocaleList preferences = android.content.res.Resources
                .getSystem().getConfiguration().getLocales();
        for (int index = 0; index < preferences.size(); index++) {
            Locale preferred = preferences.get(index);
            if (!"en".equals(preferred.getLanguage())) continue;
            String tag = preferred.toLanguageTag();
            if (available == null) return tag;
            for (String candidate : available) {
                if (candidate != null && tag.equalsIgnoreCase(candidate.replace('_', '-'))) {
                    return candidate.replace('_', '-');
                }
            }
        }
        if (available == null) return null;
        for (String candidate : available) {
            if (candidate == null) continue;
            String tag = candidate.replace('_', '-');
            if ("en".equals(Locale.forLanguageTag(tag).getLanguage())) return tag;
        }
        return null;
    }

    private static String editableSuggestion(Bundle bundle) {
        return bundle == null ? "" :
                chooseEditableSuggestion(bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
    }

    static String chooseEditableSuggestion(List<String> hypotheses) {
        if (hypotheses == null || hypotheses.isEmpty() || hypotheses.get(0) == null) return "";
        String best = hypotheses.get(0);
        String normalized = normalizeHypothesis(best);
        switch (normalized) {
            case "kiss here":
            case "my kiss are here":
            case "my kiss is here":
            case "i left my kiss here":
            case "i put my kiss here":
                break;
            default:
                return "";
        }

        String expected = normalized.replace("kiss", "keys");
        for (int index = 1; index < hypotheses.size(); index++) {
            String candidate = hypotheses.get(index);
            if (expected.equals(normalizeHypothesis(candidate))) return candidate;
        }
        return "";
    }

    private static String normalizeHypothesis(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT)
                .replaceFirst("[.!?]+$", "").replaceAll("\\s+", " ").trim();
    }

    private static String firstResult(Bundle bundle) {
        if (bundle == null) return "";
        ArrayList<String> list = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty() || list.get(0) == null) return "";
        return list.get(0);
    }

    private static String jsonField(String json, String field) {
        if (json == null) return "";
        try {
            return new JSONObject(json).optString(field, "").trim();
        } catch (Exception ignored) {
            return "";
        }
    }
}
