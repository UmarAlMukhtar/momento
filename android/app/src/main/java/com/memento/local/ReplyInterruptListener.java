package com.memento.local;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.vosk.Recognizer;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Short-lived, on-device wake-word capture while a foreground reply plays. */
final class ReplyInterruptListener {
    private static final int SAMPLE_RATE = 16_000;
    private static final int FRAME_SAMPLES = SAMPLE_RATE * 60 / 1000;
    private static final long MAX_CAPTURE_MS = 12_000;
    private static final long EMPTY_READ_DELAY_MS = 10;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final String modelHolder = "reply-interrupt-" + UUID.randomUUID();
    private volatile long generation;
    private boolean closed;

    ReplyInterruptListener(Context context) {
        appContext = context.getApplicationContext();
    }

    void start(String wakeName, String spokenReply, Runnable onInterrupted) {
        stop();
        if (closed || appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        ReplyInterruptGate gate = new ReplyInterruptGate(wakeName, spokenReply);
        String grammar = gate.grammarJson();
        if (!gate.isEnabled() || grammar.isEmpty()) return;

        long expectedGeneration = generation;
        long deadline = SystemClock.elapsedRealtime() + MAX_CAPTURE_MS;
        worker.execute(() -> {
            if (captureWake(gate, grammar, expectedGeneration, deadline)) {
                mainHandler.post(() -> {
                    if (expectedGeneration == generation) {
                        stop();
                        onInterrupted.run();
                    }
                });
            }
        });
    }

    void stop() {
        generation++;
    }

    void close() {
        if (closed) return;
        closed = true;
        stop();
        worker.shutdownNow();
    }

    private boolean captureWake(ReplyInterruptGate gate, String grammar,
            long expectedGeneration, long deadline) {
        if (!isCurrent(expectedGeneration, deadline)) return false;
        int minimumBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimumBuffer <= 0) return false;

        boolean hasModel = false;
        AudioRecord recorder = null;
        AcousticEchoCanceler echoCanceler = null;
        short[] samples = new short[FRAME_SAMPLES];
        try {
            VoskModelCache.ModelLease lease = VoskModelCache.acquireSharedModel(appContext, modelHolder);
            hasModel = true;
            if (!isCurrent(expectedGeneration, deadline)) return false;
            try (Recognizer recognizer = new Recognizer(lease.model, SAMPLE_RATE, grammar)) {
                recognizer.setWords(true);
                if (!isCurrent(expectedGeneration, deadline)) return false;
                recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minimumBuffer, FRAME_SAMPLES * Short.BYTES * 4));
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) return false;
                echoCanceler = tryEnableEchoCancellation(recorder.getAudioSessionId());
                if (!isCurrent(expectedGeneration, deadline)) return false;
                recorder.startRecording();
                if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return false;
                return listen(recorder, recognizer, gate, samples, expectedGeneration, deadline);
            }
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return false;
        } finally {
            Arrays.fill(samples, (short) 0);
            if (recorder != null) {
                try {
                    recorder.stop();
                } catch (RuntimeException ignored) {
                    // Initialization or capture may have failed before recording started.
                }
            }
            releaseEchoCanceler(echoCanceler);
            if (recorder != null) {
                try {
                    recorder.release();
                } catch (RuntimeException ignored) {
                    // Continue releasing the model lease even if Android closed the recorder.
                }
            }
            if (hasModel) VoskModelCache.releaseSharedModel(modelHolder);
        }
    }

    private boolean listen(AudioRecord recorder, Recognizer recognizer, ReplyInterruptGate gate,
            short[] samples, long expectedGeneration, long deadline) {
        int buffered = 0;
        long samplesConsumed = 0;
        while (isCurrent(expectedGeneration, deadline)) {
            int read = recorder.read(samples, buffered, samples.length - buffered,
                    AudioRecord.READ_NON_BLOCKING);
            if (read < 0) return false;
            if (read == 0) {
                SystemClock.sleep(EMPTY_READ_DELAY_MS);
                continue;
            }
            buffered += read;
            if (buffered < samples.length) continue;

            boolean isFinal = recognizer.acceptWaveForm(samples, buffered);
            samplesConsumed += buffered;
            Arrays.fill(samples, (short) 0);
            buffered = 0;
            String result = isFinal ? recognizer.getResult() : recognizer.getPartialResult();
            long audioMs = samplesConsumed * 1000L / SAMPLE_RATE;
            if (gate.accept(result, isFinal, audioMs)) return true;
        }
        return false;
    }

    private boolean isCurrent(long expectedGeneration, long deadline) {
        return generation == expectedGeneration && !Thread.currentThread().isInterrupted()
                && SystemClock.elapsedRealtime() < deadline;
    }

    private static AcousticEchoCanceler tryEnableEchoCancellation(int sessionId) {
        AcousticEchoCanceler effect = null;
        try {
            if (!AcousticEchoCanceler.isAvailable()) return null;
            effect = AcousticEchoCanceler.create(sessionId);
            if (effect != null && effect.setEnabled(true) == AcousticEchoCanceler.SUCCESS) {
                return effect;
            }
        } catch (RuntimeException ignored) {
            // The playback phrase guard remains in use on devices without this effect.
        }
        releaseEchoCanceler(effect);
        return null;
    }

    private static void releaseEchoCanceler(AcousticEchoCanceler effect) {
        if (effect == null) return;
        try {
            effect.release();
        } catch (RuntimeException ignored) {
            // The recording session still closes if the effect disappeared.
        }
    }
}
