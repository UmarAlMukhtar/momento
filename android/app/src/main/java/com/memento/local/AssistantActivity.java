package com.memento.local;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.memento.local.data.MemoryModels;
import com.memento.local.data.SqliteMemoryRepository;
import com.memento.local.dialogue.DialogueEngine;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Full-screen quiet native Android Camera2 + pulsing microphone offline assistant.
 *
 * Guarantees:
 * - Never opens while keyguard is locked (redirects to LockAckActivity).
 * - Sequences CAMERA then RECORD_AUDIO consent cleanly without losing session.
 * - Pulsing ring animates ONLY while actually listening (respects reduced motion).
 * - Explicit Shutter -> Review -> Retake / Use / Discard (never auto-captures).
 * - Offline TTS suppresses microphone during playback + settle window.
 * - Manual typing immediately cancels active audio and invalidates prior generation.
 * - Unscoped "here"/"there" uses ONLY explicitly confirmed active place.
 * - Releases camera, mic, and TTS on Stop, Cancel, Back, background (onStop), and destroy.
 */
public final class AssistantActivity extends Activity {
    private static final int REQ_CAMERA = 4201;
    private static final int REQ_AUDIO = 4202;
    private static final String TIMING_TAG = "MementoTiming";

    private SqliteMemoryRepository repository;
    private NativeCameraController cameraController;
    private NativeVoiceController voiceController;
    private OfflineTtsManager ttsManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private DialogueEngine.State dialogueState;
    private boolean teachOnlyMode;
    private boolean typedOnlyMode;
    private boolean foreground;
    private boolean sessionInitialized;
    private boolean handoffUtteranceHandled;
    private String speakingId;
    private String coverLocationId; // non-null when launched strictly to capture a place cover
    private boolean cameraWanted = true;
    private boolean awaitingPermission;
    private boolean micListening;
    private int activeVoiceGeneration;
    private String voiceCaptureWakeName = "";
    private boolean ttsSpeaking;
    private boolean pendingListenAfterTts;
    private int pendingListenTurnId;

    private MemoryModels.PhotoContext reviewingPhoto;
    private MemoryModels.PhotoContext attachedPhoto;

    // Views
    private TextureView viewfinder;
    private View cameraOffCurtain;
    private FrameLayout reviewOverlay;
    private ImageView reviewImageView;
    private TextView statusBadge;
    private Button cameraToggleBtn;
    private Button muteBtn;
    private Button activePlaceBtn;
    private TextView transcriptView;
    private TextView replyView;
    private LinearLayout liveVoiceRow;
    private ProgressBar voiceSpinner;
    private TextView voiceReducedDots;
    private TextView voicePhaseText;
    private TextView livePartialLine;
    private ImageView recallPhotoView;
    private LinearLayout dynamicActionBox;
    private AudioOrbView audioOrbView;
    private Button micButton;
    private Button shutterButton;
    private EditText typeInput;
    private boolean suppressTypeCancel;
    private boolean closingViaFarewell;
    private long wakeDetectedElapsedMs = -1L;
    private long sessionOpenedElapsedMs;
    private int voiceTurnsMeasured;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Enforce lock-screen boundary defensively before creating camera or reading DB.
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            Intent lockIntent = new Intent(this, LockAckActivity.class);
            lockIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(lockIntent);
            finish();
            return;
        }

        repository = SqliteMemoryRepository.getInstance(this);
        sessionOpenedElapsedMs = SystemClock.elapsedRealtime();
        wakeDetectedElapsedMs = getIntent().getLongExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, -1L);
        if (wakeDetectedElapsedMs > 0L) {
            long wakeToUiMs = Math.max(0L, sessionOpenedElapsedMs - wakeDetectedElapsedMs);
            Log.i(TIMING_TAG, "wake_to_ui_ms=" + wakeToUiMs);
        }
        String mode = getIntent().getStringExtra(AssistantPrefs.EXTRA_MODE);
        teachOnlyMode = "teach".equals(mode);
        typedOnlyMode = "type".equals(mode);
        cameraWanted = !typedOnlyMode;
        coverLocationId = getIntent().getStringExtra(AssistantPrefs.EXTRA_COVER_LOCATION_ID);

        long nowMs = System.currentTimeMillis();
        String activePlaceId = AssistantPrefs.getValidActivePlaceId(this, nowMs);
        long activeConfirmedAt = activePlaceId == null ? 0L : AssistantPrefs.getActivePlaceConfirmedAtMs(this);
        if (activePlaceId != null && repository.loadSnapshot().findLocation(activePlaceId) == null) {
            AssistantPrefs.clearActivePlace(this);
            activePlaceId = null;
            activeConfirmedAt = 0L;
        }

        dialogueState = DialogueEngine.createInitialState(
                AssistantPrefs.getWakeName(this),
                activePlaceId,
                activeConfirmedAt,
                AssistantPrefs.isRearmAfterConversation(this));

        cameraController = new NativeCameraController(this, repository.getPhotoStore(), new NativeCameraController.Listener() {
            @Override
            public void onCameraReady() {
                cameraOffCurtain.setVisibility(View.GONE);
                shutterButton.setVisibility(View.VISIBLE);
                cameraToggleBtn.setText("Camera off");
                proceedToVoiceAfterCamera();
            }

            @Override
            public void onCameraStopped() {
                cameraOffCurtain.setVisibility(View.VISIBLE);
                shutterButton.setVisibility(View.GONE);
                cameraToggleBtn.setText("Camera on");
            }

            @Override
            public void onCameraError(String message) {
                cameraWanted = false;
                cameraOffCurtain.setVisibility(View.VISIBLE);
                shutterButton.setVisibility(View.GONE);
                cameraToggleBtn.setText("Camera on");
                setStatusLabel("Camera off", UiKit.INK_MUTED);
                if (coverLocationId != null) {
                    Toast.makeText(AssistantActivity.this, message, Toast.LENGTH_LONG).show();
                } else {
                    proceedToVoiceAfterCamera();
                }
            }

            @Override
            public void onStillCaptured(MemoryModels.PhotoContext photo) {
                showPhotoReview(photo);
            }
        });

        voiceController = new NativeVoiceController(this);
        ttsManager = new OfflineTtsManager(this, new OfflineTtsManager.Listener() {
            @Override
            public void onTtsReadyChanged(boolean ready, String detail) {
            }

            @Override
            public void onTtsStart(String utteranceId) {
                if (!utteranceId.equals(speakingId) || !foreground) return;
                ttsSpeaking = true;
                // Strictly suppress mic self-listening while Memento speaks.
                stopActiveMicSilently();
                setStatusLabel("Speaking", UiKit.EMBER);
            }

            @Override
            public void onTtsDone(String utteranceId) {
                if (!utteranceId.equals(speakingId) || !foreground) return;
                speakingId = null;
                ttsSpeaking = false;
                dialogueState = DialogueEngine.markTtsFinished(
                        dialogueState, System.currentTimeMillis(), DialogueEngine.DEFAULT_TTS_SETTLE_MS);
                if (!closingViaFarewell && pendingListenAfterTts && pendingListenTurnId == dialogueState.turnId) {
                    pendingListenAfterTts = false;
                    scheduleFollowUp(dialogueState.turnId, DialogueEngine.DEFAULT_TTS_SETTLE_MS);
                } else {
                    setStatusLabel("Ready", UiKit.READY_GREEN);
                }
            }
        });

        buildUi();
        if (typedOnlyMode) {
            setStatusLabel("Typing", UiKit.INK_SOFT);
            typeInput.requestFocus();
            getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            return;
        }
    }

    private void prepareSession() {
        voiceController.checkSupport((state, detail) -> runOnUiThread(() -> {
            if (!foreground || isFinishing()) return;
            voiceController.warmModelIfNeeded();
            if (coverLocationId != null) {
                startCameraFlow();
                return;
            }
            String initialUtterance = getIntent().getStringExtra(AssistantPrefs.EXTRA_UTTERANCE);
            if (!handoffUtteranceHandled && initialUtterance != null && !initialUtterance.trim().isEmpty()) {
                handoffUtteranceHandled = true;
                initialVoiceStarted = true;
                startCameraFlow();
                voiceCaptureWakeName = dialogueState.wakeName;
                processUtterance(initialUtterance.trim(), DialogueEngine.Source.VOICE, false);
            } else {
                startCameraFlow();
            }
        }));
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiKit.BG);
        root.setFocusableInTouchMode(true);

        // 1. Edge-to-edge native Camera2 TextureView
        viewfinder = new TextureView(this);
        root.addView(viewfinder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Subtle dark curtain when camera is off
        cameraOffCurtain = new View(this);
        cameraOffCurtain.setBackgroundColor(UiKit.BG);
        root.addView(cameraOffCurtain, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Warm dark gradient scrim for calm Caro readability
        View scrim = new View(this);
        GradientDrawable scrimGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x99171310, 0x22171310, 0xDD171310, 0xFA171310});
        scrim.setBackground(scrimGrad);
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Top control bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 10));

        statusBadge = UiKit.badge(this, "Waiting", UiKit.INK, UiKit.CARD);
        statusBadge.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        topBar.addView(statusBadge);

        View spacer = new View(this);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        cameraToggleBtn = UiKit.chipButton(this, "Camera off", false);
        cameraToggleBtn.setOnClickListener(v -> toggleCamera());
        if (!typedOnlyMode) topBar.addView(cameraToggleBtn);

        muteBtn = UiKit.chipButton(this, AssistantPrefs.isMuted(this) ? "Unmute" : "Mute", AssistantPrefs.isMuted(this));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.leftMargin = UiKit.dp(this, 6);
        muteBtn.setOnClickListener(v -> toggleMute());
        if (!typedOnlyMode) topBar.addView(muteBtn, mlp);

        Button closeBtn = UiKit.chipButton(this, "Close", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = UiKit.dp(this, 6);
        closeBtn.setOnClickListener(v -> closeSessionCleanly());
        topBar.addView(closeBtn, clp);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(topBar, topLp);

        // 3. Bottom interactive Caro sheet
        LinearLayout bottomSheet = new LinearLayout(this);
        bottomSheet.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 16);
        bottomSheet.setPadding(pad, UiKit.dp(this, 12), pad, UiKit.dp(this, 20));

        // Active place chip (explicitly confirmed ONLY — never guessed from camera)
        if (coverLocationId == null) {
            activePlaceBtn = UiKit.chipButton(this, formatActivePlaceLabel(), false);
            activePlaceBtn.setOnClickListener(v -> pickActivePlace());
            bottomSheet.addView(activePlaceBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // Dialogue card
        LinearLayout dialogCard = UiKit.card(this);
        dialogCard.setBackground(UiKit.rounded(0xE6221C18, UiKit.BORDER, 18, this));

        String headerText = coverLocationId != null
                ? "Capture place cover photo"
                : (teachOnlyMode
                        ? "Teach a place · say the place name"
                        : dialogueState.wakeName + " · offline assistant");
        dialogCard.addView(UiKit.eyebrow(this, headerText));

        transcriptView = UiKit.muted(this, "");
        transcriptView.setVisibility(View.GONE);
        dialogCard.addView(transcriptView, UiKit.matchWrap(6, this));

        replyView = UiKit.body(
                this,
                coverLocationId != null
                        ? "Frame the place and tap Shutter to take one still photo."
                        : (teachOnlyMode
                                ? "Say \"Bedroom\" or \"This is my study table in the bedroom\". Nothing saves until you confirm."
                                : dialogueState.message));
        dialogCard.addView(replyView, UiKit.matchWrap(6, this));

        recallPhotoView = new ImageView(this);
        recallPhotoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        recallPhotoView.setVisibility(View.GONE);
        LinearLayout.LayoutParams rplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 140));
        rplp.topMargin = UiKit.dp(this, 10);
        dialogCard.addView(recallPhotoView, rplp);

        dynamicActionBox = new LinearLayout(this);
        dynamicActionBox.setOrientation(LinearLayout.VERTICAL);
        dialogCard.addView(dynamicActionBox, UiKit.matchWrap(8, this));

        bottomSheet.addView(dialogCard, UiKit.matchWrap(10, this));

        // Quiet single-line live partial + compact native loading state right by the mic
        if (coverLocationId == null) {
            liveVoiceRow = new LinearLayout(this);
            liveVoiceRow.setOrientation(LinearLayout.HORIZONTAL);
            liveVoiceRow.setGravity(Gravity.CENTER_VERTICAL);
            liveVoiceRow.setBackground(UiKit.rounded(0xCC221C18, UiKit.BORDER, 14, this));
            int lvPadH = UiKit.dp(this, 12);
            int lvPadV = UiKit.dp(this, 8);
            liveVoiceRow.setPadding(lvPadH, lvPadV, lvPadH, lvPadV);
            liveVoiceRow.setVisibility(View.GONE);

            voiceSpinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
            voiceSpinner.setIndeterminate(true);
            voiceSpinner.setContentDescription("Processing voice");
            voiceSpinner.setVisibility(View.GONE);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    UiKit.dp(this, 18), UiKit.dp(this, 18));
            spLp.rightMargin = UiKit.dp(this, 8);
            liveVoiceRow.addView(voiceSpinner, spLp);

            voiceReducedDots = new TextView(this);
            voiceReducedDots.setText("···");
            voiceReducedDots.setTextColor(UiKit.EMBER);
            voiceReducedDots.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            voiceReducedDots.setVisibility(View.GONE);
            LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dtLp.rightMargin = UiKit.dp(this, 8);
            liveVoiceRow.addView(voiceReducedDots, dtLp);

            // Polite accessibility announcements for phase transitions ONLY.
            voicePhaseText = new TextView(this);
            voicePhaseText.setTextColor(UiKit.INK_SOFT);
            voicePhaseText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            voicePhaseText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            voicePhaseText.setSingleLine(true);
            LinearLayout.LayoutParams phLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            phLp.rightMargin = UiKit.dp(this, 8);
            liveVoiceRow.addView(voicePhaseText, phLp);

            // Quiet single-line live partial transcript: LIVE_REGION_NONE so TalkBack
            // NEVER auto-reads every incoming partial token.
            livePartialLine = new TextView(this);
            livePartialLine.setTextColor(UiKit.INK);
            livePartialLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            livePartialLine.setSingleLine(true);
            livePartialLine.setEllipsize(TextUtils.TruncateAt.START);
            livePartialLine.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            livePartialLine.setContentDescription("Live speech preview");
            liveVoiceRow.addView(livePartialLine, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            bottomSheet.addView(liveVoiceRow, UiKit.matchWrap(8, this));
        }

        // Central controls row: Shutter · Pulsing Mic · Stop
        LinearLayout controlsRow = new LinearLayout(this);
        controlsRow.setOrientation(LinearLayout.HORIZONTAL);
        controlsRow.setGravity(Gravity.CENTER);

        shutterButton = UiKit.secondaryButton(this, "Shutter");
        shutterButton.setVisibility(View.GONE);
        shutterButton.setOnClickListener(v -> {
            pendingListenTurnId = -1;
            pendingListenAfterTts = false;
            stopActiveMicSilently();
            cameraController.captureStill();
        });
        controlsRow.addView(shutterButton);

        // Pulsing mic container
        if (coverLocationId == null && !typedOnlyMode) {
            int orbSize = UiKit.dp(this, 56);
            audioOrbView = new AudioOrbView(this);
            LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(orbSize, orbSize);
            orbLp.leftMargin = UiKit.dp(this, 10);
            orbLp.rightMargin = UiKit.dp(this, 8);
            controlsRow.addView(audioOrbView, orbLp);

            micButton = UiKit.primaryButton(this, "Speak");
            micButton.setBackground(UiKit.rounded(UiKit.EMBER, 0, 34, this));
            micButton.setContentDescription("Start or stop offline voice input");
            micButton.setOnClickListener(v -> {
                if (typeInput != null) typeInput.clearFocus();
                if (micListening) {
                    voiceController.stopListening("assistant", activeVoiceGeneration);
                } else {
                    requestMicAndListen();
                }
            });
            LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(
                    UiKit.dp(this, 68), UiKit.dp(this, 68));
            micLp.rightMargin = UiKit.dp(this, 12);
            controlsRow.addView(micButton, micLp);

        }

        if (!typedOnlyMode) bottomSheet.addView(controlsRow, UiKit.matchWrap(12, this));

        // Type instead fallback (manual edit IMMEDIATELY cancels active audio + invalidates generation!)
        if (coverLocationId == null) {
            LinearLayout typeRow = new LinearLayout(this);
            typeRow.setOrientation(LinearLayout.HORIZONTAL);
            typeRow.setGravity(Gravity.CENTER_VERTICAL);

            typeInput = UiKit.input(this, typedOnlyMode ? "Type a command…" : "Type instead…");
            typeInput.setOnFocusChangeListener((v, focused) -> {
                if (focused) pauseVoiceForTyping();
            });
            typeInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (!suppressTypeCancel && count > 0) {
                        pauseVoiceForTyping();
                    }
                }

                @Override
                public void afterTextChanged(Editable s) {
                }
            });
            typeRow.addView(typeInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button sendBtn = UiKit.secondaryButton(this, "Send");
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = UiKit.dp(this, 8);
            sendBtn.setOnClickListener(v -> {
                String typed = typeInput.getText().toString().trim();
                if (typed.isEmpty()) return;
                stopActiveMicSilently();
                if (ttsSpeaking) ttsManager.stop();
                suppressTypeCancel = true;
                typeInput.setText("");
                suppressTypeCancel = false;
                processUtterance(typed, DialogueEngine.Source.TYPED, false);
            });
            typeRow.addView(sendBtn, slp);
            bottomSheet.addView(typeRow, UiKit.matchWrap(10, this));
        }

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(bottomSheet, bottomLp);

        // 4. Explicit photo Review overlay (Retake / Use still / Discard)
        reviewOverlay = buildReviewOverlay();
        reviewOverlay.setVisibility(View.GONE);
        root.addView(reviewOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private FrameLayout buildReviewOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(UiKit.BG);

        reviewImageView = new ImageView(this);
        reviewImageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        overlay.addView(reviewImageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xE8171310);
        int p = UiKit.dp(this, 18);
        bar.setPadding(p, p, p, UiKit.dp(this, 26));
        bar.addView(UiKit.title(this, "Review still photo", 18));
        bar.addView(
                UiKit.muted(this, "Stored locally only if you choose Use photo and confirm saving."),
                UiKit.matchWrap(4, this));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);

        Button retakeBtn = UiKit.secondaryButton(this, "Retake");
        retakeBtn.setOnClickListener(v -> {
            discardReviewPhoto();
            reviewOverlay.setVisibility(View.GONE);
            if (cameraWanted) cameraController.start(viewfinder);
        });

        Button useBtn = UiKit.primaryButton(this, coverLocationId != null ? "Save cover" : "Use photo");
        useBtn.setOnClickListener(v -> acceptReviewedPhoto());

        Button discardBtn = UiKit.secondaryButton(this, "Cancel");
        discardBtn.setOnClickListener(v -> {
            discardReviewPhoto();
            reviewOverlay.setVisibility(View.GONE);
            if (coverLocationId != null) {
                finish();
            } else if (cameraWanted) {
                cameraController.start(viewfinder);
            }
        });

        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1.rightMargin = UiKit.dp(this, 6);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f);
        b2.rightMargin = UiKit.dp(this, 6);
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btns.addView(retakeBtn, b1);
        btns.addView(useBtn, b2);
        btns.addView(discardBtn, b3);
        bar.addView(btns, UiKit.matchWrap(14, this));

        overlay.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        return overlay;
    }

    private void showPhotoReview(MemoryModels.PhotoContext photo) {
        discardReviewPhoto();
        reviewingPhoto = photo;
        Bitmap bmp = repository.getPhotoStore().decodeBitmap(photo.fileName);
        if (bmp != null) reviewImageView.setImageBitmap(bmp);
        reviewOverlay.setVisibility(View.VISIBLE);
    }

    private void acceptReviewedPhoto() {
        if (reviewingPhoto == null) {
            reviewOverlay.setVisibility(View.GONE);
            return;
        }
        MemoryModels.PhotoContext chosen = reviewingPhoto;
        reviewingPhoto = null;
        reviewOverlay.setVisibility(View.GONE);

        if (coverLocationId != null) {
            repository.setLocationCover(
                    coverLocationId,
                    new MemoryModels.PlaceCover(chosen, Instant.now().toString()));
            Toast.makeText(this, "Saved user-confirmed place cover.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (attachedPhoto != null && !attachedPhoto.fileName.equals(chosen.fileName)) {
            repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
        }
        attachedPhoto = chosen;
        dialogueState = DialogueEngine.attachPhoto(dialogueState, chosen);
        Toast.makeText(this, "Photo ready to attach when you confirm saving.", Toast.LENGTH_SHORT).show();
        renderDialogueState();
        if (cameraWanted) cameraController.start(viewfinder);
    }

    private void discardReviewPhoto() {
        if (reviewingPhoto != null) {
            repository.getPhotoStore().deleteQuietly(reviewingPhoto.fileName);
            reviewingPhoto = null;
        }
    }

    private void startCameraFlow() {
        if (!cameraWanted) {
            proceedToVoiceAfterCamera();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            setStatusLabel("Opening camera", UiKit.INK_SOFT);
            cameraController.start(viewfinder);
        } else {
            awaitingPermission = true;
            setStatusLabel("Permission", UiKit.EMBER);
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    private boolean initialVoiceStarted;

    private void proceedToVoiceAfterCamera() {
        if (coverLocationId != null || initialVoiceStarted) return;
        initialVoiceStarted = true;
        String initialUtterance = getIntent().getStringExtra(AssistantPrefs.EXTRA_UTTERANCE);
        if (initialUtterance != null && !initialUtterance.trim().isEmpty()) {
            return;
        }
        // The wake worker releases AudioRecord during the foreground handoff.
        mainHandler.postDelayed(() -> {
            if (foreground && !isFinishing() && (typeInput == null || !typeInput.isFocused())) {
                requestMicAndListen();
            }
        }, 180L);
    }

    private void requestMicAndListen() {
        if (coverLocationId != null) return;
        if (!voiceController.isReady()) {
            setStatusLabel("Typed only", UiKit.INK_MUTED);
            replyView.setText(voiceController.getReadinessDetail());
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            awaitingPermission = true;
            setStatusLabel("Permission", UiKit.EMBER);
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        startListeningTurn();
    }

    private void startListeningTurn() {
        if (!foreground || typedOnlyMode || isFinishing() || closingViaFarewell || awaitingPermission
                || reviewOverlay.getVisibility() == View.VISIBLE
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        if (ttsSpeaking) return;
        voiceCaptureWakeName = dialogueState.wakeName;
        final int captureTurnId = dialogueState.turnId;
        activeVoiceGeneration = voiceController.startListening("assistant", new NativeVoiceController.SessionListener() {
            @Override
            public void onPreparing(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                setStatusLabel("Preparing voice…", UiKit.INK_SOFT);
                showCompactVoicePhase("Preparing voice…", "", true);
            }

            @Override
            public void onListening(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = true;
                setStatusLabel("Listening", UiKit.EMBER);
                if (micButton != null) micButton.setText("Done");
                showCompactVoicePhase("Listening…", "", false);
                if (audioOrbView != null) audioOrbView.setListening(true);
            }

            @Override
            public void onAudioLevel(int generation, float normalizedLevel) {
                if (generation != activeVoiceGeneration || !micListening) return;
                if (audioOrbView != null) audioOrbView.setRealAudioLevel(normalizedLevel);
            }

            @Override
            public void onPartial(int generation, String partial) {
                if (generation != activeVoiceGeneration) return;
                // Quiet single-line live preview by mic; never executes, saves, or overrides manual edit.
                showCompactVoicePhase("Listening", partial, false);
            }

            @Override
            public void onProcessing(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                setStatusLabel("Transcribing…", UiKit.INK_SOFT);
                String keptPartial = livePartialLine == null ? "" : livePartialLine.getText().toString();
                showCompactVoicePhase("Transcribing…", keptPartial, true);
                if (micButton != null) micButton.setText("Speak");
            }

            @Override
            public void onResult(int generation, String text, NativeVoiceController.TurnTiming timing) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                clearLiveVoiceRow();
                if (micButton != null) micButton.setText("Speak");
                setStatusLabel("Ready", UiKit.READY_GREEN);
                transcriptView.setText("Heard: \"" + text + "\"");
                transcriptView.setVisibility(View.VISIBLE);

                // Retain editable final transcript without triggering manual-edit cancel.
                if (typeInput != null) {
                    suppressTypeCancel = true;
                    typeInput.setText(text);
                    typeInput.setSelection(text.length());
                    suppressTypeCancel = false;
                }

                // Anonymous numeric timing across wake -> statement -> one follow-up (zero user words logged).
                voiceTurnsMeasured++;
                String stage = voiceTurnsMeasured == 1 ? "statement"
                        : (dialogueState.phase == DialogueEngine.Phase.FOLLOWUP ? "followup" : "turn_" + voiceTurnsMeasured);
                if (timing != null) {
                    long sinceWakeMs = wakeDetectedElapsedMs > 0L
                            ? Math.max(0L, SystemClock.elapsedRealtime() - wakeDetectedElapsedMs)
                            : -1L;
                    Log.i(TIMING_TAG,
                            "assistant_turn stage=" + stage
                                    + " engine=" + timing.engine
                                    + " warm=" + timing.warmModel
                                    + " model_ms=" + timing.modelAcquireMs
                                    + " first_partial_ms=" + timing.firstPartialMs
                                    + " end_to_final_ms=" + timing.speechEndToFinalMs
                                    + " total_listen_ms=" + timing.totalListenMs
                                    + " since_wake_ms=" + sinceWakeMs
                                    + " reason=" + timing.finalizeReason);
                }
                processUtteranceWithTurn(text, DialogueEngine.Source.VOICE, false, captureTurnId);
            }

            @Override
            public void onError(int generation, String code, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                clearLiveVoiceRow();
                if (micButton != null) micButton.setText("Speak");
                setStatusLabel("Stopped", UiKit.INK_MUTED);
                if (dialogueState.recallResult == null
                        && dialogueState.phase != DialogueEngine.Phase.ANSWERED
                        && dialogueState.phase != DialogueEngine.Phase.FOLLOWUP) {
                    replyView.setText(detail);
                }
            }

            @Override
            public void onCancelled(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                clearLiveVoiceRow();
                if (micButton != null) micButton.setText("Speak");
                setStatusLabel("Stopped", UiKit.INK_MUTED);
            }
        });
    }

    private void processUtterance(String text, DialogueEngine.Source source, boolean requireWake) {
        processUtteranceWithTurn(text, source, requireWake, dialogueState.turnId);
    }

    private void processUtteranceWithTurn(
            String text,
            DialogueEngine.Source source,
            boolean requireWake,
            int eventTurnId) {
        DialogueEngine.Transition tr = DialogueEngine.handleUtterance(
                dialogueState,
                repository.loadSnapshot(),
                text,
                source,
                requireWake,
                teachOnlyMode,
                eventTurnId,
                System.currentTimeMillis(),
                ttsSpeaking,
                source == DialogueEngine.Source.VOICE ? voiceCaptureWakeName : dialogueState.wakeName);
        applyTransition(tr);
    }

    private void applyTransition(DialogueEngine.Transition tr) {
        dialogueState = tr.state;
        if (dialogueState.proposal != null && attachedPhoto != null && dialogueState.proposal.photo == null) {
            dialogueState = DialogueEngine.attachPhoto(dialogueState, attachedPhoto);
        }

        if (tr.effect.kind == DialogueEngine.EffectKind.COMMIT_TEACH && tr.effect.proposal != null) {
            commitTeachProposal(tr.effect.proposal);
            return;
        }
        if (tr.effect.kind == DialogueEngine.EffectKind.COMMIT_REMEMBER && tr.effect.proposal != null) {
            commitRememberProposal(tr.effect.proposal);
            return;
        }
        if (tr.effect.kind == DialogueEngine.EffectKind.FAREWELL_CLOSE) {
            // Immediate clean close on "OK, bye Nova": release Camera2 + mic right now,
            // discard pending questions, keep saved memories and 10-min active-place context,
            // and rearm only explicitly opted-in wake service.
            closingViaFarewell = true;
            closeSessionCleanly();
            return;
        }

        renderDialogueState();

        if (tr.effect.kind == DialogueEngine.EffectKind.SPEAK && !tr.effect.speakText.isEmpty()) {
            speakReply(tr.effect.speakText, tr.effect.listenAfter, tr.effect.turnId);
        }
    }

    private void commitTeachProposal(DialogueEngine.Proposal prop) {
        try {
            long nowMs = System.currentTimeMillis();
            MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
            MemoryModels.LocationRecord existing = prop.existingLocationId != null
                    ? snap.findLocation(prop.existingLocationId)
                    : DialogueEngine.findExactLocation(snap, prop.placeName, prop.parentId);

            final MemoryModels.LocationRecord saved;
            final boolean reusedExisting;
            if (existing != null) {
                saved = existing;
                reusedExisting = true;
                if (prop.photo != null) {
                    repository.setLocationCover(
                            saved.id, new MemoryModels.PlaceCover(prop.photo, Instant.now().toString()));
                }
            } else {
                MemoryModels.PlaceCover cover = prop.photo == null
                        ? null
                        : new MemoryModels.PlaceCover(prop.photo, Instant.now().toString());
                saved = repository.createLocation(
                        prop.placeName, prop.locationKind, prop.parentId, cover);
                reusedExisting = false;
            }

            attachedPhoto = null; // Ownership transferred to DB
            AssistantPrefs.setActivePlaceId(this, saved.id, nowMs);
            String fullPath = repository.loadSnapshot().locationPath(saved.id);
            String spokenPath = fullPath.replace(" → ", " in ");
            String msg = reusedExisting
                    ? "Selected existing place \"" + fullPath + "\" (Here · " + saved.name + ")."
                    : (prop.parentPath == null
                            ? "Saved place \"" + saved.name + "\" (Here · " + saved.name + ")."
                            : "Saved \"" + saved.name + "\" inside " + prop.parentPath + ".");
            String spoken = reusedExisting
                    ? "Here is " + spokenPath + "."
                    : "Saved " + spokenPath + ".";

            DialogueEngine.Transition done = DialogueEngine.commitSucceeded(
                    dialogueState, msg, spoken, saved.id, nowMs);
            dialogueState = done.state;
            if (activePlaceBtn != null) activePlaceBtn.setText(formatActivePlaceLabel());
            renderDialogueState();
            speakReply(done.effect.speakText, done.effect.listenAfter, done.effect.turnId);
        } catch (Exception err) {
            replyView.setText(err.getMessage() == null ? "Could not save place." : err.getMessage());
        }
    }

    private void commitRememberProposal(DialogueEngine.Proposal prop) {
        try {
            repository.recordPlacement(
                    prop.objectName,
                    prop.existingObjectId,
                    null,
                    prop.locationId,
                    prop.note,
                    "command",
                    prop.photo);
            attachedPhoto = null; // Ownership transferred to DB
            String msg = "Saved " + prop.objectName + " at " + prop.locationPath + ".";
            String spoken = "Saved " + prop.objectName + " at " + prop.locationPath.replace(" → ", " in ") + ".";
            DialogueEngine.Transition done = DialogueEngine.commitSucceeded(
                    dialogueState, msg, spoken, null, System.currentTimeMillis());
            dialogueState = done.state;
            if (activePlaceBtn != null) activePlaceBtn.setText(formatActivePlaceLabel());
            renderDialogueState();
            speakReply(done.effect.speakText, done.effect.listenAfter, done.effect.turnId);
        } catch (Exception err) {
            replyView.setText(err.getMessage() == null ? "Could not save placement." : err.getMessage());
        }
    }

    private void speakReply(String text, boolean listenAfter, int turnId) {
        if (typedOnlyMode) {
            dialogueState = DialogueEngine.markTtsFinished(dialogueState, System.currentTimeMillis(), 0L);
            return;
        }
        if (AssistantPrefs.isMuted(this) || !ttsManager.isReady() || text == null || text.trim().isEmpty()) {
            dialogueState = DialogueEngine.markTtsFinished(dialogueState, System.currentTimeMillis(), 50L);
            if (listenAfter && voiceController.isReady()
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                scheduleFollowUp(turnId, 200L);
            }
            return;
        }
        pendingListenAfterTts = listenAfter;
        pendingListenTurnId = turnId;
        stopActiveMicSilently();
        speakingId = UUID.randomUUID().toString();
        ttsSpeaking = true;
        ttsManager.speak(text, speakingId);
    }

    private void scheduleFollowUp(int turnId, long delayMs) {
        pendingListenTurnId = turnId;
        mainHandler.postDelayed(() -> {
            if (pendingListenTurnId == turnId && dialogueState.turnId == turnId) {
                startListeningTurn();
            }
        }, delayMs);
    }

    private void pauseVoiceForTyping() {
        pendingListenTurnId = -1;
        pendingListenAfterTts = false;
        if (micListening || activeVoiceGeneration > 0) stopActiveMicSilently();
        if (ttsSpeaking) {
            ttsManager.stop();
        }
        setStatusLabel("Typing", UiKit.INK_SOFT);
    }

    private void renderDialogueState() {
        replyView.setText(dialogueState.message);
        dynamicActionBox.removeAllViews();

        // Recall photo context (only if real user-confirmed photo exists)
        recallPhotoView.setVisibility(View.GONE);
        if (dialogueState.recallResult != null
                && dialogueState.recallResult.placement != null
                && dialogueState.recallResult.placement.photo != null) {
            Bitmap bmp = repository.getPhotoStore().decodeBitmap(dialogueState.recallResult.placement.photo.fileName);
            if (bmp != null) {
                recallPhotoView.setImageBitmap(bmp);
                recallPhotoView.setVisibility(View.VISIBLE);
                TextView caption = UiKit.muted(
                        this,
                        "User-confirmed photo from "
                                + UiKit.formatTimestamp(dialogueState.recallResult.placement.photo.capturedAt)
                                + " (not a live check)");
                dynamicActionBox.addView(caption, UiKit.matchWrap(4, this));
            }
        }

        if (dialogueState.phase == DialogueEngine.Phase.FOLLOWUP && dialogueState.followUp != null) {
            for (DialogueEngine.Option opt : dialogueState.followUp.options) {
                Button optBtn = UiKit.chipButton(this, opt.fullPath, false);
                optBtn.setOnClickListener(v -> {
                    stopActiveMicSilently();
                    applyTransition(DialogueEngine.selectOption(dialogueState, repository.loadSnapshot(), opt.id));
                });
                dynamicActionBox.addView(optBtn, UiKit.matchWrap(6, this));
            }
            Button skipBtn = UiKit.secondaryButton(this, "Skip / Cancel");
            skipBtn.setOnClickListener(v -> stopAndAbandon());
            dynamicActionBox.addView(skipBtn, UiKit.matchWrap(8, this));
            return;
        }

        if (dialogueState.phase == DialogueEngine.Phase.CONFIRMING && dialogueState.proposal != null) {
            if (dialogueState.proposal.photo != null) {
                dynamicActionBox.addView(
                        UiKit.badge(this, "Confirmed photo attached", UiKit.EMBER, UiKit.EMBER_DARK),
                        UiKit.matchWrap(4, this));
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            Button confirmBtn = UiKit.primaryButton(this, "Confirm & Save");
            confirmBtn.setOnClickListener(v -> {
                stopActiveMicSilently();
                applyTransition(DialogueEngine.confirmProposalButton(
                        dialogueState, dialogueState.proposal.confirmationId));
            });

            Button cancelBtn = UiKit.secondaryButton(this, "Cancel");
            cancelBtn.setOnClickListener(v -> stopAndAbandon());

            LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
            l1.rightMargin = UiKit.dp(this, 6);
            LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
            row.addView(confirmBtn, l1);
            row.addView(cancelBtn, l2);
            dynamicActionBox.addView(row, UiKit.matchWrap(8, this));
        }
    }

    private void pickActivePlace() {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        List<MemoryModels.LocationNode> nodes = snap.flattenLocations();
        String[] labels = new String[nodes.size() + 1];
        labels[0] = "None (do not guess)";
        for (int i = 0; i < nodes.size(); i++) {
            labels[i + 1] = nodes.get(i).path;
        }
        new AlertDialog.Builder(this)
                .setTitle("Confirmed active place (for \"here\" / \"there\")")
                .setItems(labels, (d, which) -> {
                    String chosenId = which == 0 ? null : nodes.get(which - 1).location.id;
                    long nowMs = System.currentTimeMillis();
                    if (chosenId == null) {
                        AssistantPrefs.clearActivePlace(this);
                    } else {
                        AssistantPrefs.setActivePlaceId(this, chosenId, nowMs);
                    }
                    dialogueState = DialogueEngine.setActivePlace(dialogueState, chosenId, nowMs);
                    if (activePlaceBtn != null) activePlaceBtn.setText(formatActivePlaceLabel());
                })
                .show();
    }

    private String formatActivePlaceLabel() {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        if (dialogueState == null || !DialogueEngine.isActivePlaceValid(dialogueState, snap, System.currentTimeMillis())) {
            return "Here · None (won't guess)";
        }
        String path = snap.locationPath(dialogueState.activePlaceId);
        return path.isEmpty() ? "Here · None (won't guess)" : "Here · " + path;
    }

    private void toggleCamera() {
        cameraWanted = !cameraWanted;
        if (cameraWanted) {
            startCameraFlow();
        } else {
            cameraController.stop();
        }
    }

    private void toggleMute() {
        boolean nextMuted = !AssistantPrefs.isMuted(this);
        AssistantPrefs.setMuted(this, nextMuted);
        if (nextMuted) {
            pendingListenAfterTts = false;
            ttsManager.stop();
        }
        muteBtn.setText(nextMuted ? "Unmute" : "Mute");
    }

    private void stopAndAbandon() {
        pendingListenAfterTts = false;
        stopActiveMicSilently();
        if (ttsSpeaking) ttsManager.stop();
        if (attachedPhoto != null) {
            repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
            attachedPhoto = null;
        }
        dialogueState = DialogueEngine.abandon(dialogueState, "Stopped. Nothing was saved.").state;
        setStatusLabel("Stopped", UiKit.INK_MUTED);
        renderDialogueState();
    }

    private void stopActiveMicSilently() {
        micListening = false;
        setOrbInactive();
        clearLiveVoiceRow();
        voiceController.cancelImmediatelySilently();
        activeVoiceGeneration = 0;
        if (micButton != null) micButton.setText("Speak");
    }

    private void showCompactVoicePhase(String phaseLabel, String partialText, boolean loading) {
        if (liveVoiceRow == null) return;
        boolean reducedMotion = Settings.Global.getFloat(
                getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        liveVoiceRow.setVisibility(View.VISIBLE);
        if (voiceSpinner != null) {
            voiceSpinner.setVisibility(loading && !reducedMotion ? View.VISIBLE : View.GONE);
        }
        if (voiceReducedDots != null) {
            voiceReducedDots.setVisibility(loading && reducedMotion ? View.VISIBLE : View.GONE);
        }
        if (voicePhaseText != null) {
            String nextPhase = phaseLabel == null ? "" : phaseLabel;
            if (!nextPhase.equals(voicePhaseText.getText().toString())) {
                voicePhaseText.setText(nextPhase);
            }
        }
        if (livePartialLine != null) {
            String preview = partialText == null ? "" : partialText.trim();
            livePartialLine.setText(preview);
            livePartialLine.setVisibility(preview.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private void clearLiveVoiceRow() {
        if (liveVoiceRow == null) return;
        liveVoiceRow.setVisibility(View.GONE);
        if (voiceSpinner != null) voiceSpinner.setVisibility(View.GONE);
        if (voiceReducedDots != null) voiceReducedDots.setVisibility(View.GONE);
        if (voicePhaseText != null) voicePhaseText.setText("");
        if (livePartialLine != null) livePartialLine.setText("");
    }

    private void closeSessionCleanly() {
        pendingListenAfterTts = false;
        stopActiveMicSilently();
        if (ttsManager != null) ttsManager.stop();
        cameraController.stop();
        discardReviewPhoto();
        if (attachedPhoto != null) {
            repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
            attachedPhoto = null;
        }
        finish();
    }

    private void setOrbInactive() {
        if (audioOrbView != null) {
            audioOrbView.setListening(false);
        }
    }

    private void setStatusLabel(String text, int color) {
        if (statusBadge != null) {
            statusBadge.setText(text);
            statusBadge.setTextColor(color);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        awaitingPermission = false;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;

        if (requestCode == REQ_CAMERA) {
            if (granted) {
                cameraController.start(viewfinder);
            } else {
                cameraWanted = false;
                cameraOffCurtain.setVisibility(View.VISIBLE);
                cameraToggleBtn.setText("Camera on");
                setStatusLabel("Camera off", UiKit.INK_MUTED);
                if (coverLocationId != null) {
                    Toast.makeText(this, "Camera permission denied. No cover photo was saved.", Toast.LENGTH_LONG).show();
                    finish();
                } else {
                    proceedToVoiceAfterCamera();
                }
            }
            return;
        }

        if (requestCode == REQ_AUDIO) {
            if (granted) {
                startListeningTurn();
            } else {
                setStatusLabel("Mic denied", UiKit.INK_MUTED);
                replyView.setText("Microphone permission was denied. Camera and typed commands still work.");
            }
        }
    }

    @Override
    protected void onStop() {
        foreground = false;
        pendingListenTurnId = -1;
        speakingId = null;
        ttsSpeaking = false;
        if (cameraController != null && !awaitingPermission) {
            pendingListenAfterTts = false;
            stopActiveMicSilently();
            if (ttsManager != null) ttsManager.stop();
            cameraController.stop();
            notifyWakeService(MementoWakeService.ACTION_RESUME_AFTER_FOREGROUND);
        }
        super.onStop();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (cameraController == null) return;
        foreground = true;
        notifyWakeService(MementoWakeService.ACTION_PAUSE_FOR_FOREGROUND);
        if (typedOnlyMode || awaitingPermission) return;
        if (!sessionInitialized) {
            sessionInitialized = true;
            prepareSession();
        } else if (cameraWanted && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            cameraController.start(viewfinder);
        }
    }

    private void notifyWakeService(String action) {
        if (!MementoWakeService.isServiceRunning()) return;
        Intent intent = new Intent(this, MementoWakeService.class);
        intent.setAction(action);
        try {
            startService(intent);
        } catch (RuntimeException ignored) {
            // Wake service not active.
        }
    }

    @Override
    public void onBackPressed() {
        if (reviewOverlay != null && reviewOverlay.getVisibility() == View.VISIBLE) {
            discardReviewPhoto();
            reviewOverlay.setVisibility(View.GONE);
            if (cameraWanted) cameraController.start(viewfinder);
            return;
        }
        closeSessionCleanly();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        setOrbInactive();
        if (cameraController != null) cameraController.stop();
        if (voiceController != null) voiceController.release();
        if (ttsManager != null) ttsManager.shutdown();
        discardReviewPhoto();
        if (attachedPhoto != null) {
            repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
            attachedPhoto = null;
        }
        super.onDestroy();
    }
}
