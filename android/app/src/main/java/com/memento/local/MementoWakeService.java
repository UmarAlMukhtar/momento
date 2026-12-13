package com.memento.local;

import android.Manifest;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Opt-in persistent custom-name wake listener implemented strictly as an
 * ordinary Android microphone foreground service (foregroundServiceType="microphone").
 *
 * Offline wake architecture (RAM-only, zero disk retention):
 * - Stage 1 (Wake spotter): Constrained Vosk recognizer for the wake phrases, [unk],
 *   and known sound-alike phrases for Nova, with word timestamps enabled.
 *   Never uses fuzzy generic "no" / "no met" / "no but", and rejects leading "[unk]"
 *   (mid-sentence mentions or incidental negative audio).
 * - Bounded RAM utterance buffer (RamUtteranceBuffer): Keeps an 800 ms rolling
 *   pre-roll and caps active utterances to 8 seconds (256 KiB in RAM). Non-wake
 *   audio is zeroed and discarded immediately.
 * - Stage 2 (Command decoder): Separate unconstrained Vosk recognizer fed ONLY the
 *   trailing post-wake PCM slice (starting at Stage 1's wakeEndSeconds timestamp)
 *   so single expressions such as "Nova, where did I leave my keys?" preserve the
 *   trailing command cleanly even when unconstrained small-en-us would mishear
 *   the opening wake name.
 * - Early viewfinder: Independently verified "Hey Nova" can start the camera while
 *   this worker finishes capturing the command. It releases AudioRecord before the
 *   viewfinder starts a new voice turn.
 * - Echo & mic arbitration: Pauses wake audio during other foreground microphone
 *   sessions or OfflineTtsManager playback and its settle window.
 */
public final class MementoWakeService extends Service {
    public static final String ACTION_START = "com.memento.local.wake.START";
    public static final String ACTION_USER_PAUSE = "com.memento.local.wake.USER_PAUSE";
    public static final String ACTION_USER_RESUME = "com.memento.local.wake.USER_RESUME";
    public static final String ACTION_STOP = "com.memento.local.wake.STOP";
    static final String EXTRA_EARLY_WAKE = "com.memento.local.wake.EXTRA_EARLY_WAKE";
    public static final String ACTION_PAUSE_FOR_FOREGROUND = "com.memento.local.wake.PAUSE_FG";
    private static final String ACTION_RESUME_PENDING_HANDOFF = "com.memento.local.wake.RESUME_PENDING_HANDOFF";
    public static final String ACTION_RESUME_AFTER_FOREGROUND = "com.memento.local.wake.RESUME_FG";
    public static final String ACTION_PAUSE_FOR_TTS = "com.memento.local.wake.PAUSE_TTS";
    public static final String ACTION_RESUME_AFTER_TTS = "com.memento.local.wake.RESUME_TTS";
    public static final String ACTION_UPDATE_WAKE_NAME = "com.memento.local.wake.UPDATE_NAME";

    private static final String CHANNEL_ID = "memento_wake_channel";
    private static final String HANDOFF_CHANNEL_ID = "memento_wake_handoff";
    private static final int NOTIFICATION_ID = 4301;
    private static final int HANDOFF_NOTIFICATION_ID = 4302;

    private static final int SAMPLE_RATE = 16_000;
    private static final int FRAME_MS = 50;
    private static final int FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000;
    private static final int MIN_RECORD_BUFFER_BYTES = SAMPLE_RATE * 2 * 800 / 1000;
    private static final int PRE_ROLL_FRAMES = 800 / FRAME_MS;
    private static final int MAX_SPEECH_FRAMES = 7000 / FRAME_MS;
    private static final int MAX_UTTERANCE_SAMPLES = SAMPLE_RATE * 8; // 8 s hard RAM cap (256 KiB)
    private static final int MIN_TRAILING_COMMAND_SAMPLES = SAMPLE_RATE / 4; // 250 ms
    private static final int TRAILING_SILENCE_FRAMES = 1000 / FRAME_MS;
    // A complete quiet block prevents verification from opening the viewfinder mid-phrase.
    private static final int EARLY_WAKE_QUIET_FRAMES = 1; // 50 ms
    private static final int EARLY_WAKE_MAX_PREFIX_SAMPLES = SAMPLE_RATE * 4;
    private static final long EARLY_WAKE_EXPIRY_MS = 10_000L;
    private static final double VAD_RMS_THRESHOLD = 320.0;
    private static final String WAKE_MODEL_HOLDER = "wake_service";
    private static final String TIMING_TAG = "MementoTiming";

    private static volatile String currentState = "stopped";
    private static volatile String currentDetail = "Persistent custom-name listening is off.";
    private static volatile boolean serviceRunning;
    private static volatile boolean userPaused;
    private static volatile boolean foregroundPaused;
    private static volatile boolean ttsPaused;
    private static volatile boolean handoffNotificationPending;
    private static volatile MementoWakeService activeInstance;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final WakeHandoff earlyWakeHandoff = new WakeHandoff(mainHandler::post);
    private final Object recordLock = new Object();
    private volatile boolean workerStopRequested;
    private volatile String wakeName = WakeMatcher.DEFAULT_WAKE_NAME;
    private volatile Thread workerThread;
    private volatile AudioRecord activeAudioRecord;
    private Model voskModel;
    private boolean holdsModelLease;
    private BroadcastReceiver screenReceiver;
    private long pendingWakeSessionElapsedMs = -1L;
    private Intent pendingWakeSessionFallbackIntent;
    private String pendingWakeSessionFallbackTitle;
    private String pendingWakeSessionFallbackBody;
    // Main thread owns launch/claim state; the audio worker only reads cancelled.
    private EarlyWake activeEarlyWake;
    private long lastEarlyWakeToken;

    private static final class EarlyWake {
        final long lastVoicedAtMs;
        volatile boolean cancelled;
        long token;
        boolean launched;
        boolean claimed;

        EarlyWake(long lastVoicedAtMs) {
            this.lastVoicedAtMs = lastVoicedAtMs;
        }
    }

    public static String getCurrentState() {
        return currentState;
    }

    public static String getCurrentDetail() {
        return currentDetail;
    }

    public static boolean isServiceRunning() {
        return serviceRunning;
    }

    static boolean claimEarlyWake(long elapsedMs, Consumer<String> callback) {
        MementoWakeService service = activeInstance;
        if (service == null || !service.earlyWakeHandoff.claim(elapsedMs, utterance -> {
            if (service.activeEarlyWake != null && service.activeEarlyWake.token == elapsedMs) {
                service.activeEarlyWake = null;
            }
            callback.accept(utterance);
        })) return false;
        if (service.activeEarlyWake != null && service.activeEarlyWake.token == elapsedMs) {
            service.activeEarlyWake.claimed = true;
        }
        if (service.pendingWakeSessionElapsedMs == elapsedMs) service.clearPendingWakeSessionHandoff();
        return true;
    }

    static void cancelEarlyWake(long elapsedMs) {
        MementoWakeService service = activeInstance;
        if (service != null) service.cancelEarlyWakeInternal(elapsedMs);
    }

    private void cancelEarlyWakeInternal(long elapsedMs) {
        EarlyWake early = activeEarlyWake;
        if (early == null || early.token != elapsedMs) return;
        activeEarlyWake = null;
        early.cancelled = true;
        earlyWakeHandoff.cancel(elapsedMs);
        AudioRecord record = activeAudioRecord;
        if (record != null) {
            try {
                record.stop();
            } catch (RuntimeException alreadyStopped) {
                // The worker may have released the microphone just before cancellation.
            }
        }
    }

    private void clearEarlyWake() {
        if (activeEarlyWake != null) cancelEarlyWakeInternal(activeEarlyWake.token);
        earlyWakeHandoff.clear();
    }

    private boolean cancelUnclaimedEarlyWakeAndResume(EarlyWake early) {
        if (early == null || early.claimed || activeEarlyWake != early) return false;
        cancelEarlyWakeInternal(early.token);
        if (pendingWakeSessionElapsedMs == early.token) clearPendingWakeSessionHandoff();
        resumeAfterAbandonedWake(this);
        return true;
    }

    static void onVoiceInteractionSessionShowFailed(long wakeElapsedMs) {
        MementoWakeService service = activeInstance;
        if (service == null) return;
        service.mainHandler.post(() -> service.handleVoiceInteractionSessionShowFailed(wakeElapsedMs));
    }

    private void handleVoiceInteractionSessionShowFailed(long wakeElapsedMs) {
        if (!serviceRunning || wakeElapsedMs < 0L || wakeElapsedMs != pendingWakeSessionElapsedMs
                || pendingWakeSessionFallbackIntent == null) return;

        Intent target = new Intent(pendingWakeSessionFallbackIntent);
        String title = pendingWakeSessionFallbackTitle;
        String body = pendingWakeSessionFallbackBody;
        cancelEarlyWakeInternal(wakeElapsedMs);
        clearPendingWakeSessionHandoff();
        if (postHandoffNotification(title, body, target)) {
            publishState("restricted", "Tap the notification to open Memento.");
        } else {
            // Leave the service responsive if notifications were revoked.
            resumeAfterAbandonedWake(this);
        }
    }

    private void clearPendingWakeSessionHandoff() {
        pendingWakeSessionElapsedMs = -1L;
        pendingWakeSessionFallbackIntent = null;
        pendingWakeSessionFallbackTitle = null;
        pendingWakeSessionFallbackBody = null;
    }

    static void resumeAfterAbandonedWake(Context context) {
        if (!isServiceRunning()) return;
        Intent resume = new Intent(context, MementoWakeService.class);
        resume.setAction(ACTION_RESUME_AFTER_FOREGROUND);
        try {
            context.startService(resume);
        } catch (IllegalStateException ignored) {
            // The service may have stopped before the acknowledgement closed.
        }
    }

    static void resumePendingHandoffIfVisible(Context context) {
        if (!serviceRunning || !handoffNotificationPending) return;
        Intent resume = new Intent(context, MementoWakeService.class);
        resume.setAction(ACTION_RESUME_PENDING_HANDOFF);
        try {
            context.startService(resume);
        } catch (IllegalStateException ignored) {
            // The home activity may have moved to the background.
        }
    }

    private boolean isPendingHandoffStillPosted() {
        if (!handoffNotificationPending) return false;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return false;
        for (StatusBarNotification notification : manager.getActiveNotifications()) {
            if (notification.getId() == HANDOFF_NOTIFICATION_ID) return true;
        }
        return false;
    }

    private void cancelHandoffNotification() {
        handoffNotificationPending = false;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(HANDOFF_NOTIFICATION_ID);
    }

    private static boolean isAnyPauseActive() {
        return userPaused || foregroundPaused || ttsPaused;
    }

    private static void publishState(String state, String detail) {
        currentState = state;
        currentDetail = detail;
        MainActivity.notifyAssistantStatusChanged();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        wakeName = AssistantPrefs.getWakeName(this);
        ensureChannels();
        registerScreenReceiver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (action == null) action = ACTION_START;

        wakeName = AssistantPrefs.getWakeName(this);

        if (ACTION_STOP.equals(action)) {
            clearEarlyWake();
            clearPendingWakeSessionHandoff();
            cancelHandoffNotification();
            AssistantPrefs.setPersistentWakeOptedIn(this, false);
            stopListeningWorker();
            releaseSharedWakeModel();
            serviceRunning = false;
            userPaused = false;
            foregroundPaused = false;
            ttsPaused = false;
            publishState("stopped", "Persistent custom-name listening is stopped.");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_UPDATE_WAKE_NAME.equals(action)) {
            boolean rearming = cancelUnclaimedEarlyWakeAndResume(activeEarlyWake);
            clearEarlyWake();
            if (serviceRunning) {
                if (!rearming) restartWorkerIfActive();
                updateForegroundNotification();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_USER_PAUSE.equals(action)) {
            clearEarlyWake();
            clearPendingWakeSessionHandoff();
            cancelHandoffNotification();
            userPaused = true;
            stopListeningWorker();
            publishState("paused", "Persistent listening for \"" + wakeName + "\" is paused.");
            updateForegroundNotification();
            return START_NOT_STICKY;
        }

        if (ACTION_USER_RESUME.equals(action)) {
            userPaused = false;
            if (!ensureMicPermissionOrStop()) return START_NOT_STICKY;
            if (!isAnyPauseActive()) {
                startListeningWorker();
            }
            updateForegroundNotification();
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE_FOR_FOREGROUND.equals(action)) {
            clearEarlyWake();
            clearPendingWakeSessionHandoff();
            cancelHandoffNotification();
            foregroundPaused = true;
            if (serviceRunning) {
                stopListeningWorker();
                publishState("paused", "Paused while Memento uses the foreground microphone.");
                updateForegroundNotification();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_RESUME_PENDING_HANDOFF.equals(action)) {
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            if (!serviceRunning || userPaused || !foregroundPaused
                    || !AssistantPrefs.isPersistentWakeOptedIn(this)
                    || (keyguard != null && keyguard.isKeyguardLocked())
                    || !isPendingHandoffStillPosted()) return START_NOT_STICKY;
            action = ACTION_RESUME_AFTER_FOREGROUND;
        }

        if (ACTION_RESUME_AFTER_FOREGROUND.equals(action)) {
            clearEarlyWake();
            clearPendingWakeSessionHandoff();
            cancelHandoffNotification();
            foregroundPaused = false;
            if (serviceRunning && !isAnyPauseActive() && !OfflineTtsManager.isTtsEchoSuppressed()) {
                if (ensureMicPermissionOrStop()) {
                    startListeningWorker();
                    updateForegroundNotification();
                }
            }
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE_FOR_TTS.equals(action)) {
            clearEarlyWake();
            ttsPaused = true;
            if (serviceRunning) {
                stopListeningWorker();
                publishState("paused", "Paused during offline voice playback to suppress TTS echo.");
                updateForegroundNotification();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_RESUME_AFTER_TTS.equals(action)) {
            ttsPaused = false;
            if (serviceRunning && !isAnyPauseActive() && !OfflineTtsManager.isTtsEchoSuppressed()) {
                if (ensureMicPermissionOrStop()) {
                    startListeningWorker();
                    updateForegroundNotification();
                }
            }
            return START_NOT_STICKY;
        }

        // ACTION_START
        clearEarlyWake();
        if (!ensureMicPermissionOrStop()) {
            return START_NOT_STICKY;
        }
        if (!VoskModelCache.hasAsset(this)) {
            publishState("unsupported", "Bundled offline English Vosk model is missing; persistent wake cannot start.");
            stopSelf();
            return START_NOT_STICKY;
        }

        String grammar = WakeMatcher.buildConstrainedVoskGrammarJson(wakeName);
        if (grammar.isEmpty()) {
            publishState("unsupported", "Wake name is empty; choose a valid wake name before starting persistent wake.");
            stopSelf();
            return START_NOT_STICKY;
        }

        userPaused = false;
        foregroundPaused = false;
        ttsPaused = OfflineTtsManager.isTtsEchoSuppressed();
        try {
            Notification notification = buildOngoingNotification(
                    "Listening for \"" + wakeName + "\" offline (constrained grammar, RAM only)", false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (SecurityException | IllegalStateException restricted) {
            serviceRunning = false;
            publishState(
                    "restricted",
                    "Android prevented starting the microphone foreground service from this state ("
                            + restricted.getClass().getSimpleName()
                            + "). Start it from visible setup inside Memento.");
            stopSelf();
            return START_NOT_STICKY;
        }

        serviceRunning = true;
        AssistantPrefs.setPersistentWakeOptedIn(this, true);
        if (!isAnyPauseActive()) {
            startListeningWorker();
        }
        return START_NOT_STICKY;
    }

    private boolean ensureMicPermissionOrStop() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        stopListeningWorker();
        serviceRunning = false;
        userPaused = false;
        foregroundPaused = false;
        ttsPaused = false;
        AssistantPrefs.setPersistentWakeOptedIn(this, false);
        publishState(
                "restricted",
                "Microphone permission was revoked or denied. Persistent listening stopped; typed commands still work.");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        return false;
    }

    private void restartWorkerIfActive() {
        if (!serviceRunning || isAnyPauseActive()) return;
        stopListeningWorker();
        startListeningWorker();
    }

    private synchronized void startListeningWorker() {
        stopListeningWorker();
        workerStopRequested = false;
        workerThread = new Thread(this::runWakeLoop, "memento-wake-audio");
        workerThread.start();
    }

    private synchronized void stopListeningWorker() {
        workerStopRequested = true;
        synchronized (recordLock) {
            AudioRecord record = activeAudioRecord;
            activeAudioRecord = null;
            if (record != null) releaseRecordQuietly(record);
        }
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                workerThread.join(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            workerThread = null;
        }
    }

    private void runWakeLoop() {
        Recognizer wakeRecognizer = null;
        Recognizer commandRecognizer = null;
        AudioRecord audioRecord = null;
        RamUtteranceBuffer ramBuffer = new RamUtteranceBuffer(PRE_ROLL_FRAMES, MAX_UTTERANCE_SAMPLES);
        short[] frame = new short[FRAME_SAMPLES];
        EarlyWake early = null;
        String handoff = null;
        final String activeWakeName = wakeName;
        final Thread captureThread = Thread.currentThread();
        long lastVoicedAtMs = -1L;

        try {
            final String grammarJson = FastWake.verificationGrammar(activeWakeName);
            final String exactWake = FastWake.exactPhrase(activeWakeName);
            if (grammarJson.isEmpty()) {
                publishState("unsupported", "Invalid wake name for constrained offline grammar.");
                return;
            }

            if (voskModel == null) {
                publishState("listening", "Preparing bundled offline English model in memory…");
                VoskModelCache.ModelLease lease = VoskModelCache.acquireSharedModel(this, WAKE_MODEL_HOLDER);
                holdsModelLease = true;
                if (!ownsWakeCapture(captureThread)) return;
                voskModel = lease.model;
                Log.i(TIMING_TAG, "wake_model_ready warm=" + lease.warmReuse + " acquire_ms=" + lease.acquireMs);
            }

            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf * 2, MIN_RECORD_BUFFER_BYTES);

            if (!ownsWakeCapture(captureThread)) return;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                publishState("restricted", "Microphone permission is missing; persistent listening stopped.");
                return;
            }

            audioRecord = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                publishState(
                        "restricted",
                        "Android could not initialize the microphone (another app or OS policy may hold audio).");
                return;
            }

            // Stage 1: Strict wake phrases, [unk], and known alternatives for Nova.
            wakeRecognizer = new Recognizer(voskModel, (float) SAMPLE_RATE, grammarJson);
            wakeRecognizer.setWords(true);

            // Stage 2: Separate unconstrained command decoder for trailing command PCM.
            commandRecognizer = new Recognizer(voskModel, (float) SAMPLE_RATE);

            synchronized (recordLock) {
                if (!ownsWakeCapture(captureThread)) return;
                activeAudioRecord = audioRecord;
                audioRecord.startRecording();
            }
            if (audioRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                publishState(
                        "restricted",
                        "Android blocked microphone capture in the current device state.");
                return;
            }

            publishState(
                    "listening",
                    "Listening for \"" + activeWakeName
                            + "\" via constrained offline grammar in RAM (non-wake audio discarded; detector unproven until device audio tests).");
            updateForegroundNotification();

            boolean speechActive = false;
            boolean rejectedNonWake = false;
            String leadingWakeJson = null;
            int speechFrames = 0;
            int silentFrames = 0;
            int consecutiveErrorReads = 0;
            boolean earlyProbeTried = false;

            while (ownsWakeCapture(captureThread)
                    && (early == null || !early.cancelled)) {
                int read = audioRecord.read(frame, 0, frame.length);
                if (!ownsWakeCapture(captureThread) || (early != null && early.cancelled)) break;
                if (read < 0) {
                    consecutiveErrorReads++;
                    if (consecutiveErrorReads >= 3) {
                        publishState(
                                "restricted",
                                "Microphone capture was interrupted by Android (screen-off, battery, or audio policy).");
                        return;
                    }
                    continue;
                }
                if (read == 0) {
                    continue;
                }
                consecutiveErrorReads = 0;

                // Defense-in-depth TTS echo suppression at frame level.
                if (OfflineTtsManager.isTtsEchoSuppressed()) {
                    if (early != null) break;
                    if (speechActive) {
                        closeQuietly(wakeRecognizer);
                        wakeRecognizer = null;
                        speechActive = false;
                        rejectedNonWake = false;
                        leadingWakeJson = null;
                        speechFrames = 0;
                        silentFrames = 0;
                    }
                    ramBuffer.clearAllAndZero();
                    Arrays.fill(frame, 0, read, (short) 0);
                    continue;
                }

                double rms = computeRms(frame, read);
                boolean voiced = rms >= VAD_RMS_THRESHOLD;
                if (voiced) lastVoicedAtMs = SystemClock.elapsedRealtime();

                if (!speechActive) {
                    ramBuffer.pushPreRoll(frame, read);
                    if (voiced) {
                        speechActive = true;
                        rejectedNonWake = false;
                        leadingWakeJson = null;
                        earlyProbeTried = false;
                        speechFrames = 0;
                        silentFrames = 0;
                        // Wake word timestamps must start with this utterance's PCM. Resetting
                        // a reused recognizer can preserve its earlier input time offset.
                        if (wakeRecognizer == null) {
                            wakeRecognizer = new Recognizer(voskModel, (float) SAMPLE_RATE, grammarJson);
                            wakeRecognizer.setWords(true);
                        }
                        ramBuffer.clearUtteranceAndZero();
                        short[] preRollAudio = ramBuffer.flushPreRollIntoUtterance();
                        if (preRollAudio.length > 0) {
                            wakeRecognizer.acceptWaveForm(preRollAudio, preRollAudio.length);
                            Arrays.fill(preRollAudio, (short) 0);
                        }
                    }
                    Arrays.fill(frame, 0, read, (short) 0);
                    continue;
                }

                // Active speech window (strictly bounded in RAM).
                speechFrames++;
                if (voiced) {
                    silentFrames = 0;
                } else {
                    silentFrames++;
                }

                if (!rejectedNonWake) {
                    ramBuffer.appendUtterance(frame, read);
                    if (leadingWakeJson == null) {
                        boolean segmentEnded = wakeRecognizer.acceptWaveForm(frame, read);
                        if (segmentEnded) {
                            String seg = wakeRecognizer.getResult();
                            if (!jsonField(seg, "text").isEmpty()) {
                                leadingWakeJson = seg;
                                WakeMatcher.ConstrainedWakeMatch probe =
                                        WakeMatcher.parseConstrainedVoskResult(leadingWakeJson, activeWakeName);
                                if (!probe.matched) {
                                    // Early reject: utterance began with [unk] / non-wake -> discard RAM buffer immediately!
                                    rejectedNonWake = true;
                                    ramBuffer.clearUtteranceAndZero();
                                }
                            }
                        }
                    }
                }

                Arrays.fill(frame, 0, read, (short) 0);

                boolean windowClosed = silentFrames >= TRAILING_SILENCE_FRAMES
                        || speechFrames >= MAX_SPEECH_FRAMES
                        || (!rejectedNonWake && ramBuffer.isUtteranceFull());

                if (!windowClosed && !earlyProbeTried && !rejectedNonWake && "hey nova".equals(exactWake)
                        && ramBuffer.utteranceSampleCount() <= EARLY_WAKE_MAX_PREFIX_SAMPLES
                        && (leadingWakeJson != null
                            ? exactWake.equals(jsonField(leadingWakeJson, "text"))
                            : silentFrames >= EARLY_WAKE_QUIET_FRAMES
                                && exactWake.equals(jsonField(wakeRecognizer.getPartialResult(), "partial")))
                        && canShowEarlyWake()) {
                    earlyProbeTried = true;
                    if (verifyEarlyWake(ramBuffer, grammarJson, exactWake)) {
                        EarlyWake attempt = new EarlyWake(lastVoicedAtMs);
                        early = attempt;
                        mainHandler.post(() -> showEarlyWake(attempt, activeWakeName, captureThread));
                    }
                }

                if (!windowClosed) {
                    continue;
                }

                // Close speech window and evaluate Stage 1 + Stage 2.
                if (!rejectedNonWake) {
                    if (leadingWakeJson == null) {
                        leadingWakeJson = wakeRecognizer.getFinalResult();
                    }
                    WakeMatcher.ConstrainedWakeMatch wakeMatch =
                            WakeMatcher.parseConstrainedVoskResult(leadingWakeJson, activeWakeName);

                    if (wakeMatch.matched && !OfflineTtsManager.isTtsEchoSuppressed()) {
                        String trailingCommand = decodeTrailingCommand(
                                commandRecognizer, ramBuffer, wakeMatch, activeWakeName);
                        handoff = WakeMatcher.formatWakeHandoffUtterance(
                                activeWakeName, trailingCommand);
                        return;
                    }
                }

                // An early viewfinder may appear even if the completed phrase is rejected.
                // In that case it receives no command and does not start its mic automatically.
                if (early != null) return;

                // Non-wake utterance: zero RAM buffer and reset immediately.
                ramBuffer.clearUtteranceAndZero();
                closeQuietly(wakeRecognizer);
                wakeRecognizer = null;
                speechActive = false;
                rejectedNonWake = false;
                leadingWakeJson = null;
                speechFrames = 0;
                silentFrames = 0;
            }
        } catch (SecurityException denied) {
            publishState("restricted", "Microphone access was denied or restricted by Android.");
        } catch (Exception failed) {
            if (!workerStopRequested) {
                publishState(
                        "error",
                        "Offline wake listening stopped unexpectedly. Start again from Memento or use foreground Talk/Type.");
            }
        } finally {
            ramBuffer.clearAllAndZero();
            Arrays.fill(frame, (short) 0);
            if (audioRecord != null) {
                releaseRecordQuietly(audioRecord);
            }
            if (activeAudioRecord == audioRecord) {
                activeAudioRecord = null;
            }
            closeQuietly(wakeRecognizer);
            closeQuietly(commandRecognizer);
            if (early != null || handoff != null) {
                EarlyWake attempt = early;
                String validatedHandoff = handoff;
                long voicedAt = lastVoicedAtMs;
                mainHandler.post(() -> finishWakeCapture(
                        attempt, activeWakeName, validatedHandoff, voicedAt, captureThread));
            }
        }
    }

    private boolean ownsWakeCapture(Thread captureThread) {
        return workerThread == captureThread && !workerStopRequested && !captureThread.isInterrupted();
    }

    private boolean verifyEarlyWake(RamUtteranceBuffer buffer, String grammar, String exactWake) {
        short[] snapshot = buffer.copySliceFromSeconds(0.0, SAMPLE_RATE);
        Recognizer verifier = null;
        try {
            verifier = new Recognizer(voskModel, (float) SAMPLE_RATE, grammar);
            verifier.setWords(true);
            boolean ended = verifier.acceptWaveForm(snapshot, snapshot.length);
            return FastWake.verifies(ended ? verifier.getResult() : verifier.getFinalResult(), exactWake);
        } catch (Exception unavailable) {
            // The primary recognizer remains usable when the optional verifier is unavailable.
            return false;
        } finally {
            Arrays.fill(snapshot, (short) 0);
            closeQuietly(verifier);
        }
    }

    private boolean canShowEarlyWake() {
        return serviceRunning && !workerStopRequested && !userPaused && !ttsPaused
                && !OfflineTtsManager.isTtsEchoSuppressed()
                && AssistantPrefs.isPersistentWakeOptedIn(this)
                && AssistantPrefs.isOnboardingComplete(this)
                && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && isUnlockedAndInteractive();
    }

    private boolean isUnlockedAndInteractive() {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        PowerManager power = getSystemService(PowerManager.class);
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isKeyguardLocked();
    }

    /** Opens the screen while the wake worker remains the sole reader of the command tail. */
    private void showEarlyWake(EarlyWake early, String detectedName, Thread captureThread) {
        if (workerThread != captureThread || !canShowEarlyWake() || foregroundPaused
                || early.cancelled || !wakeName.equals(detectedName)) return;
        long detectedAt = SystemClock.elapsedRealtime();
        early.token = Math.max(detectedAt, lastEarlyWakeToken + 1L);
        lastEarlyWakeToken = early.token;
        earlyWakeHandoff.begin(early.token);
        activeEarlyWake = early;
        foregroundPaused = true;
        try {
            early.launched = openWakeSession(detectedName, "", early.token, true);
        } catch (RuntimeException restricted) {
            early.launched = false;
        }
        if (!early.launched) {
            activeEarlyWake = null;
            earlyWakeHandoff.cancel(early.token);
            clearPendingWakeSessionHandoff();
            foregroundPaused = false;
            return;
        }
        Log.i(TIMING_TAG, "wake_detected early=true last_voiced_to_wake_ms="
                + Math.max(0L, detectedAt - early.lastVoicedAtMs));
        markWakeHandoff(detectedName);
        mainHandler.postDelayed(() -> {
            if (!earlyWakeHandoff.isPending(early.token)) return;
            if (pendingWakeSessionElapsedMs == early.token) {
                handleVoiceInteractionSessionShowFailed(early.token);
            } else if (!cancelUnclaimedEarlyWakeAndResume(early)) {
                cancelEarlyWakeInternal(early.token);
            }
        }, EARLY_WAKE_EXPIRY_MS);
    }

    private void finishWakeCapture(EarlyWake early, String detectedName, String handoff,
            long voicedAt, Thread captureThread) {
        if (workerThread != captureThread) return;
        if (early != null && early.launched) {
            if (!earlyWakeHandoff.isPending(early.token) || early.cancelled) return;
            if (handoff == null || !canShowEarlyWake() || !wakeName.equals(detectedName)) {
                if (!cancelUnclaimedEarlyWakeAndResume(early)) cancelEarlyWakeInternal(early.token);
                return;
            }
            Log.i(TIMING_TAG, "wake_capture_released early=true");
            earlyWakeHandoff.complete(early.token, handoff);
        } else if (handoff != null && serviceRunning && !workerStopRequested && !isAnyPauseActive()
                && !OfflineTtsManager.isTtsEchoSuppressed() && wakeName.equals(detectedName)) {
            handleWakeDetected(detectedName, handoff, voicedAt);
        }
    }

    /**
     * Stage 2: Runs the separate unconstrained Vosk recognizer strictly on the
     * post-wake slice of the bounded RAM utterance buffer so one expression such as
     * "Nova, where did I leave my keys?" preserves the trailing command cleanly.
     */
    private static String decodeTrailingCommand(
            Recognizer commandRecognizer,
            RamUtteranceBuffer ramBuffer,
            WakeMatcher.ConstrainedWakeMatch wakeMatch,
            String activeWakeName) {
        if (commandRecognizer == null) return "";

        short[] slice;
        boolean slicedAfterWake;
        if (wakeMatch.wakeEndSeconds > 0.0) {
            slice = ramBuffer.copySliceFromSeconds(wakeMatch.wakeEndSeconds, SAMPLE_RATE);
            slicedAfterWake = true;
            if (slice.length < MIN_TRAILING_COMMAND_SAMPLES) {
                Arrays.fill(slice, (short) 0);
                return "";
            }
        } else if (wakeMatch.hasTrailingAudio) {
            slice = ramBuffer.copySliceFromSeconds(0.0, SAMPLE_RATE);
            slicedAfterWake = false;
        } else {
            return "";
        }

        try {
            if (WakeTail.canSkipDecode(slice, slicedAfterWake, wakeMatch.hasTrailingAudio)) {
                return "";
            }
            commandRecognizer.reset();
            int offset = 0;
            while (offset < slice.length) {
                int chunkLen = Math.min(FRAME_SAMPLES, slice.length - offset);
                short[] chunk = Arrays.copyOfRange(slice, offset, offset + chunkLen);
                commandRecognizer.acceptWaveForm(chunk, chunk.length);
                Arrays.fill(chunk, (short) 0);
                offset += chunkLen;
            }
            String decoded = jsonField(commandRecognizer.getFinalResult(), "text");
            commandRecognizer.reset();
            if (decoded.isEmpty()) return "";

            if (slicedAfterWake) {
                return decoded;
            }
            // If timestamps were unavailable and we decoded the full utterance, require exact
            // leading wake match before keeping remainder (never fuzzy-strip generic "no").
            WakeMatcher.MatchResult exact = WakeMatcher.matchLeadingWake(decoded, activeWakeName);
            return exact.matched ? exact.remainder : "";
        } finally {
            Arrays.fill(slice, (short) 0);
        }
    }

    private void handleWakeDetected(String detectedWakeName, String handoffUtterance, long lastVoicedAtMs) {
        long wakeDetectedElapsedMs = SystemClock.elapsedRealtime();
        Log.i(TIMING_TAG, "wake_detected early=false has_trailing_command=" + !handoffUtterance.isEmpty()
                + " last_voiced_to_wake_ms=" + Math.max(0L, wakeDetectedElapsedMs - lastVoicedAtMs));
        markWakeHandoff(detectedWakeName);
        openWakeSession(detectedWakeName, handoffUtterance, wakeDetectedElapsedMs, false);
    }

    private void markWakeHandoff(String detectedWakeName) {
        foregroundPaused = true;
        publishState("paused", "\"" + detectedWakeName + "\" heard; handing off to Memento.");
        updateForegroundNotification();
    }

    private boolean openWakeSession(String detectedWakeName, String handoffUtterance,
            long wakeDetectedElapsedMs, boolean early) {
        if (!serviceRunning || userPaused || !foregroundPaused) return false;
        if (!AssistantPrefs.isOnboardingComplete(this)) {
            if (!early) resumeAfterAbandonedWake(this);
            return false;
        }

        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean locked = km != null && km.isKeyguardLocked();
        if (early && locked) return false;
        Bundle sessionArgs = new Bundle();
        sessionArgs.putString(AssistantPrefs.EXTRA_SOURCE, "wake_service");
        sessionArgs.putLong(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, wakeDetectedElapsedMs);
        if (early) sessionArgs.putBoolean(EXTRA_EARLY_WAKE, true);
        if (!locked && handoffUtterance != null && !handoffUtterance.trim().isEmpty()) {
            sessionArgs.putString(AssistantPrefs.EXTRA_UTTERANCE, handoffUtterance.trim());
        }
        if (!locked && MainActivity.tryOpenForegroundWake(sessionArgs)) return true;

        // Keep a privacy-safe notification target while Android asynchronously
        // prepares the selected Assistant's VoiceInteractionSession.
        Intent launch = new Intent(this, locked ? LockAckActivity.class : AssistantActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Bundle fallbackArgs = new Bundle(sessionArgs);
        fallbackArgs.remove(AssistantPrefs.EXTRA_UTTERANCE);
        fallbackArgs.remove(EXTRA_EARLY_WAKE);
        launch.putExtras(fallbackArgs);
        String title = detectedWakeName + " heard you";
        String body = locked ? "Tap to unlock and open Memento." : "Tap to open Memento.";

        pendingWakeSessionElapsedMs = wakeDetectedElapsedMs;
        pendingWakeSessionFallbackIntent = launch;
        pendingWakeSessionFallbackTitle = title;
        pendingWakeSessionFallbackBody = body;
        if (MementoVoiceInteractionService.requestShowSession(sessionArgs, 0)) return true;

        clearPendingWakeSessionHandoff();
        if (early) return false; // Give the original, completed wake its ordinary fallback.
        // A foreground service can be denied a background activity start without an
        // exception. An explicit notification tap gives a consistent fallback.
        boolean posted = postHandoffNotification(
                title,
                body,
                launch);
        if (posted) {
            publishState("restricted", "Tap the notification to open Memento.");
        } else {
            // Leave the service responsive if notifications were revoked.
            resumeAfterAbandonedWake(this);
        }
        return false;
    }

    private boolean postHandoffNotification(String title, String body, Intent targetIntent) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        NotificationChannel channel = nm.getNotificationChannel(HANDOFF_CHANNEL_ID);
        if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        PendingIntent pi = PendingIntent.getActivity(
                this,
                4310,
                targetIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent resume = new Intent(this, MementoWakeService.class);
        resume.setAction(ACTION_RESUME_AFTER_FOREGROUND);
        PendingIntent resumeOnDismiss = PendingIntent.getService(
                this, 4311, resume, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, HANDOFF_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title)
                .setContentText(body)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setDeleteIntent(resumeOnDismiss);
        try {
            nm.notify(HANDOFF_NOTIFICATION_ID, builder.build());
            handoffNotificationPending = true;
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    private void updateForegroundNotification() {
        if (!serviceRunning) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        boolean paused = isAnyPauseActive();
        String text = paused
                ? "Paused (" + wakeName + "). Tap Resume or Stop."
                : "Listening offline for \"" + wakeName + "\" (constrained grammar, RAM only).";
        try {
            nm.notify(NOTIFICATION_ID, buildOngoingNotification(text, userPaused));
        } catch (SecurityException ignored) {
            // Notification permission revoked.
        }
    }

    private Notification buildOngoingNotification(String contentText, boolean isUserPaused) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this,
                4301,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent toggleIntent = new Intent(this, MementoWakeService.class);
        toggleIntent.setAction(isUserPaused ? ACTION_USER_RESUME : ACTION_USER_PAUSE);
        PendingIntent togglePi = PendingIntent.getService(
                this,
                4302,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, MementoWakeService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this,
                4303,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Action toggleAction = new Notification.Action.Builder(
                null,
                isUserPaused ? "Resume" : "Pause",
                togglePi).build();
        Notification.Action stopAction = new Notification.Action.Builder(
                null,
                "Stop",
                stopPi).build();

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Memento · " + wakeName)
                .setContentText(contentText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
                .addAction(toggleAction)
                .addAction(stopAction)
                .build();
    }

    private void ensureChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel wakeChannel = new NotificationChannel(
                CHANNEL_ID,
                "Memento offline wake listener",
                NotificationManager.IMPORTANCE_LOW);
        wakeChannel.setDescription("Ongoing status and Pause/Stop controls for opt-in offline wake listening.");
        wakeChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(wakeChannel);

        NotificationChannel handoffChannel = new NotificationChannel(
                HANDOFF_CHANNEL_ID,
                "Memento wake handoff",
                NotificationManager.IMPORTANCE_HIGH);
        handoffChannel.setDescription("Tap to unlock or open Memento when Android restricts background launch.");
        handoffChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(handoffChannel);
    }

    private void registerScreenReceiver() {
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                    cancelUnclaimedEarlyWakeAndResume(activeEarlyWake);
                    clearEarlyWake();
                    if (serviceRunning && !isAnyPauseActive()) {
                        publishState(
                                currentState,
                                "Screen is off. Ordinary Android microphone foreground services may be throttled by Samsung/OS power limits.");
                    }
                } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                    if (serviceRunning && !isAnyPauseActive() && workerThread == null) {
                        if (ensureMicPermissionOrStop()) {
                            startListeningWorker();
                        }
                    }
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenReceiver, filter);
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

    private static String jsonField(String json, String field) {
        if (json == null) return "";
        try {
            return new JSONObject(json).optString(field, "").trim();
        } catch (Exception malformed) {
            return "";
        }
    }

    private static void closeQuietly(Recognizer r) {
        if (r == null) return;
        try {
            r.close();
        } catch (RuntimeException ignored) {
            // Already closed.
        }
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

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        clearEarlyWake();
        clearPendingWakeSessionHandoff();
        stopListeningWorker();
        releaseSharedWakeModel();
        serviceRunning = false;
        userPaused = false;
        foregroundPaused = false;
        ttsPaused = false;
        publishState("stopped", "Persistent listening stopped when Memento was dismissed.");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        clearEarlyWake();
        clearPendingWakeSessionHandoff();
        if (activeInstance == this) activeInstance = null;
        cancelHandoffNotification();
        stopListeningWorker();
        if (screenReceiver != null) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (RuntimeException ignored) {
                // Already unregistered.
            }
            screenReceiver = null;
        }
        releaseSharedWakeModel();
        serviceRunning = false;
        userPaused = false;
        foregroundPaused = false;
        ttsPaused = false;
        if (!"restricted".equals(currentState)) {
            publishState("stopped", "Persistent custom-name listening is stopped.");
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void releaseSharedWakeModel() {
        voskModel = null;
        if (holdsModelLease) {
            holdsModelLease = false;
            VoskModelCache.releaseSharedModel(WAKE_MODEL_HOLDER);
        }
    }
}
