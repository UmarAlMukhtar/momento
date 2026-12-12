package com.memento.local;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.memento.local.data.MemoryModels;
import com.memento.local.data.SqliteMemoryRepository;
import com.memento.local.dialogue.CommandParser;
import com.memento.local.dialogue.DialogueEngine;
import com.memento.local.vision.PlaceVision;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
    private ReplyInterruptListener replyInterruptListener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private DialogueEngine.State dialogueState;
    private boolean teachOnlyMode;
    private boolean typedOnlyMode;
    private boolean foreground;
    private boolean sessionInitialized;
    private boolean voiceSupportComplete;
    private int voiceSupportWaitTurnId = -1;
    private boolean voiceSupportWaitRequestsPermission;
    private boolean initialCameraReady;
    private boolean earlyWakeClaimed;
    private boolean earlyWakePending;
    private int earlyWakeTurnId;
    private String earlyWakeName;
    private boolean firstPreviewMeasured;
    private String speakingId;
    private String speakingReply;
    private long replyInterruptGeneration;
    private boolean resumed;
    private int resumeVoiceTurnId = -1;
    private boolean resumeVoiceRequestsPermission;
    private String pendingInitialUtterance;
    private Runnable deferredReply;
    private Runnable playbackTimeout;
    private Runnable followUpTimer;
    private boolean followUpRequestsPermission;
    private String coverLocationId; // non-null when launched strictly to capture a place cover
    private boolean cameraWanted = true;
    private boolean previewReady;
    private String explicitlySelectedPlace;
    private static final int VISION_FRAME_SIZE = 224;
    private static final int VISION_MAX_FRAME_EDGE = 448;
    private static final long ENROLLMENT_WAIT_MS = 1000L;
    private static final long PREVIEW_WAIT_MS = 450L;
    private static final long MATCH_TIMEOUT_MS = 1400L;
    private final ExecutorService visionExecutor = Executors.newSingleThreadExecutor();
    // Accessed only on visionExecutor, including shutdown.
    private PlaceVision placeVision;
    private Runnable frameWait;
    private Runnable enrollWait;
    private boolean pendingVisualPlacement;
    private Runnable matchTimeout;
    private long matchToken;
    private boolean matchingPlace;
    private boolean awaitingPermission;
    private boolean micListening;
    private int activeVoiceGeneration;
    private String voiceCaptureWakeName = "";
    private boolean ttsSpeaking;
    private boolean ttsPlaybackStarted;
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
    private TextView activePlaceBtn;
    private TextView replyView;
    private TextView recallTimeView;
    private LinearLayout liveVoiceRow;
    private TextView livePartialLine;
    private ImageView recallPhotoView;
    private LinearLayout dynamicActionBox;
    private AudioOrbView audioOrbView;
    private ImageButton shutterButton;
    private LinearLayout voiceControls;
    private LinearLayout keyboardControls;
    private ScrollView dialogueScroll;
    private boolean keyboardOpen;
    private EditText typeInput;
    private boolean suppressTypeCancel;
    private boolean closingViaFarewell;
    private long wakeDetectedElapsedMs = -1L;
    private long sessionOpenedElapsedMs;
    private int voiceTurnsMeasured;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        boolean requiresEarlyWake = getIntent().getBooleanExtra(MementoWakeService.EXTRA_EARLY_WAKE, false);

        // Enforce lock-screen boundary defensively before creating camera or reading DB.
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            if (requiresEarlyWake) {
                finish();
                return;
            }
            Intent lockIntent = new Intent(this, LockAckActivity.class);
            lockIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(lockIntent);
            finish();
            return;
        }

        repository = SqliteMemoryRepository.getInstance(this);
        sessionOpenedElapsedMs = SystemClock.elapsedRealtime();
        wakeDetectedElapsedMs = getIntent().getLongExtra(AssistantPrefs.EXTRA_WAKE_DETECTED_ELAPSED_MS, -1L);
        String mode = getIntent().getStringExtra(AssistantPrefs.EXTRA_MODE);
        teachOnlyMode = "teach".equals(mode);
        typedOnlyMode = "type".equals(mode);
        cameraWanted = !typedOnlyMode;
        coverLocationId = getIntent().getStringExtra(AssistantPrefs.EXTRA_COVER_LOCATION_ID);

        long nowMs = System.currentTimeMillis();
        String activePlaceId = AssistantPrefs.getValidActivePlaceId(this, nowMs);
        long activeConfirmedAt = activePlaceId == null ? 0L : AssistantPrefs.getActivePlaceConfirmedAtMs(this);
        boolean missingActivePlace = activePlaceId != null && repository.loadSnapshot().findLocation(activePlaceId) == null;
        if (missingActivePlace) {
            activePlaceId = null;
            activeConfirmedAt = 0L;
        }

        dialogueState = DialogueEngine.createInitialState(
                AssistantPrefs.getWakeName(this),
                activePlaceId,
                activeConfirmedAt,
                AssistantPrefs.isRearmAfterConversation(this));

        if (requiresEarlyWake && !claimEarlyWake()) {
            finish();
            return;
        }
        if (missingActivePlace) AssistantPrefs.clearActivePlace(this);
        if (wakeDetectedElapsedMs > 0L) {
            long wakeToUiMs = Math.max(0L, sessionOpenedElapsedMs - wakeDetectedElapsedMs);
            Log.i(TIMING_TAG, "wake_to_ui_ms=" + wakeToUiMs);
        }

        cameraController = new NativeCameraController(this, repository.getPhotoStore(), new NativeCameraController.Listener() {
            @Override
            public void onCameraReady() {
                previewReady = true;
                cameraOffCurtain.setVisibility(View.GONE);
                shutterButton.setVisibility(View.VISIBLE);
                proceedToVoiceAfterCamera();
            }

            @Override
            public void onFirstPreviewFrame(long frameElapsedMs) {
                if (firstPreviewMeasured || !foreground) return;
                firstPreviewMeasured = true;
                long fromWake = wakeDetectedElapsedMs > 0L
                        ? Math.max(0L, frameElapsedMs - wakeDetectedElapsedMs) : -1L;
                Log.i(TIMING_TAG, "first_preview wake_to_frame_ms=" + fromWake
                        + " ui_to_frame_ms=" + Math.max(0L, frameElapsedMs - sessionOpenedElapsedMs));
            }

            @Override
            public void onCameraStopped() {
                previewReady = false;
                cameraOffCurtain.setVisibility(View.VISIBLE);
                shutterButton.setVisibility(View.INVISIBLE);
            }

            @Override
            public void onCameraError(String message) {
                cameraWanted = false;
                previewReady = false;
                cameraOffCurtain.setVisibility(View.VISIBLE);
                shutterButton.setVisibility(View.INVISIBLE);
                setStatusLabel("Camera off", UiKit.INK_MUTED);
                if (coverLocationId != null) {
                    AppNotice.show(AssistantActivity.this, message, Toast.LENGTH_LONG);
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
        replyInterruptListener = new ReplyInterruptListener(this);
        ttsManager = new OfflineTtsManager(this, new OfflineTtsManager.Listener() {
            @Override
            public void onTtsReadyChanged(boolean ready, String detail) {
                if (deferredReply != null) deferredReply.run();
            }

            @Override
            public void onTtsStart(String utteranceId) {
                if (!utteranceId.equals(speakingId) || !foreground) return;
                ttsSpeaking = true;
                ttsPlaybackStarted = true;
                // Only the dedicated name detector may listen during playback.
                stopActiveMicSilently();
                setStatusLabel("Speaking", UiKit.EMBER);
                startReplyInterruption(utteranceId);
            }

            @Override
            public void onTtsDone(String utteranceId) {
                if (!utteranceId.equals(speakingId) || !foreground) return;
                stopReplyInterruption();
                clearPlaybackTimeout();
                speakingId = null;
                speakingReply = null;
                ttsSpeaking = false;
                ttsPlaybackStarted = false;
                dialogueState = DialogueEngine.markTtsFinished(
                        dialogueState, System.currentTimeMillis(), DialogueEngine.DEFAULT_TTS_SETTLE_MS);
                if (!closingViaFarewell && pendingListenAfterTts && pendingListenTurnId == dialogueState.turnId) {
                    pendingListenAfterTts = false;
                    scheduleFollowUp(dialogueState.turnId, DialogueEngine.DEFAULT_TTS_SETTLE_MS);
                } else {
                    setStatusLabel("Ready", UiKit.READY_GREEN);
                }
            }

            @Override
            public void onTtsError(String utteranceId) {
                if (!utteranceId.equals(speakingId) || !foreground) return;
                showVoiceNotice(dialogueState.wakeName + " couldn’t speak. The reply is on screen.");
                onTtsDone(utteranceId);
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
        if (!earlyWakeClaimed && coverLocationId == null) {
            pendingInitialUtterance = getIntent().getStringExtra(AssistantPrefs.EXTRA_UTTERANCE);
        }
        startCameraFlow();
        if (coverLocationId != null) return;
        voiceController.checkSupport((state, detail) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            voiceSupportComplete = true;
            voiceController.warmModelIfNeeded();
            int waitingTurnId = voiceSupportWaitTurnId;
            voiceSupportWaitTurnId = -1;
            if (waitingTurnId == dialogueState.turnId) {
                if (voiceSupportWaitRequestsPermission) requestMicAndListen();
                else startListeningTurn();
            } else {
                tryInitialVoiceRequest();
            }
        }));
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF101010);
        root.setFocusableInTouchMode(true);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        viewfinder = new TextureView(this);
        root.addView(viewfinder, full);
        cameraOffCurtain = new View(this);
        cameraOffCurtain.setBackgroundColor(0xFF101010);
        root.addView(cameraOffCurtain, new FrameLayout.LayoutParams(full));

        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB5000000, 0x00000000, 0x00000000, 0xB9000000, 0xFA000000}));
        root.addView(scrim, new FrameLayout.LayoutParams(full));

        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        root.addView(overlay, new FrameLayout.LayoutParams(full));
        overlay.addView(createTopBar());

        // A long reply or keyboard can take space without pushing the controls offscreen.
        dialogueScroll = new ScrollView(this);
        dialogueScroll.setFillViewport(true);
        dialogueScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        dialogueScroll.setVerticalScrollBarEnabled(false);

        LinearLayout dialogue = new LinearLayout(this);
        dialogue.setOrientation(LinearLayout.VERTICAL);
        dialogue.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int margin = UiKit.dp(this, 24);
        dialogue.setPadding(margin, UiKit.dp(this, 8), margin, UiKit.dp(this, 10));
        replyView = sessionText(22, Color.WHITE);
        replyView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        dialogue.addView(replyView, UiKit.matchWrap(0, this));
        recallTimeView = sessionText(13, 0xFFD0D0D0);
        recallTimeView.setVisibility(View.GONE);
        dialogue.addView(recallTimeView, UiKit.matchWrap(5, this));

        recallPhotoView = new ImageView(this);
        recallPhotoView.setContentDescription("Saved placement photo");
        recallPhotoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        recallPhotoView.setBackground(UiKit.rounded(0xFF191919, 0, 14, this));
        recallPhotoView.setClipToOutline(true);
        recallPhotoView.setVisibility(View.GONE);
        LinearLayout.LayoutParams photoParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 100));
        photoParams.topMargin = UiKit.dp(this, 12);
        dialogue.addView(recallPhotoView, photoParams);

        dynamicActionBox = new LinearLayout(this);
        dynamicActionBox.setOrientation(LinearLayout.VERTICAL);
        dialogue.addView(dynamicActionBox, UiKit.matchWrap(0, this));
        dialogueScroll.addView(dialogue);
        overlay.addView(dialogueScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(UiKit.dp(this, 16), 0, UiKit.dp(this, 16), UiKit.dp(this, 18));
        if (!typedOnlyMode) {
            liveVoiceRow = new LinearLayout(this);
            liveVoiceRow.setOrientation(LinearLayout.VERTICAL);
            livePartialLine = sessionText(17, Color.WHITE);
            livePartialLine.setMaxLines(2);
            livePartialLine.setEllipsize(TextUtils.TruncateAt.START);
            livePartialLine.setVisibility(View.GONE);
            liveVoiceRow.addView(livePartialLine, UiKit.matchWrap(0, this));
            statusBadge = sessionText(13, 0xFFD7D7D7);
            statusBadge.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            liveVoiceRow.addView(statusBadge, UiKit.matchWrap(5, this));
            bottom.addView(liveVoiceRow, UiKit.matchWrap(0, this));
        }

        voiceControls = new LinearLayout(this);
        voiceControls.setGravity(Gravity.CENTER);
        shutterButton = SessionIcons.button(this, "camera", "Take a photo");
        shutterButton.setVisibility(View.INVISIBLE);
        shutterButton.setOnClickListener(v -> {
            discardInitialVoice();
            cancelSpokenReply();
            stopActiveMicSilently();
            cameraController.captureStill();
        });
        addControl(voiceControls, shutterButton, 48);
        if (!typedOnlyMode && coverLocationId == null) {
            audioOrbView = new AudioOrbView(this);
            audioOrbView.setFocusable(true);
            audioOrbView.setContentDescription("Start listening");
            audioOrbView.setOnClickListener(v -> {
                if (micListening) {
                    voiceController.stopListening("assistant", activeVoiceGeneration);
                } else if (activeVoiceGeneration == 0) {
                    startManualVoiceTurn();
                }
            });
            addControl(voiceControls, audioOrbView, 88);
            ImageButton keyboard = SessionIcons.button(this, "keyboard", "Type a command");
            keyboard.setOnClickListener(v -> showKeyboard(true));
            addControl(voiceControls, keyboard, 48);
        }
        if (!typedOnlyMode) bottom.addView(voiceControls, UiKit.matchWrap(3, this));
        if (coverLocationId == null) {
            buildKeyboardControls();
            bottom.addView(keyboardControls, UiKit.matchWrap(3, this));
        }
        overlay.addView(bottom, UiKit.matchWrap(0, this));

        reviewOverlay = buildReviewOverlay();
        reviewOverlay.setVisibility(View.GONE);
        root.addView(reviewOverlay, new FrameLayout.LayoutParams(full));
        setContentView(root);

        if (coverLocationId != null) {
            showReply("Frame the place and take a photo.");
        } else if (teachOnlyMode) {
            showReply("What do you call this place?");
        } else {
            showReply("");
        }
        setStatusLabel("Ready", UiKit.INK_SOFT);
        if (typedOnlyMode) {
            keyboardOpen = true;
            keyboardControls.setVisibility(View.VISIBLE);
        }
    }

    private LinearLayout createTopBar() {
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 10),
                UiKit.dp(this, 14), UiKit.dp(this, 6));
        ImageButton close = SessionIcons.button(this, "close", "Close session");
        close.setOnClickListener(v -> closeSessionCleanly());
        toolbar.addView(close, square(48));

        activePlaceBtn = sessionText(15, Color.WHITE);
        activePlaceBtn.setSingleLine(true);
        activePlaceBtn.setEllipsize(TextUtils.TruncateAt.END);
        activePlaceBtn.setMinHeight(UiKit.dp(this, 48));
        activePlaceBtn.setGravity(Gravity.CENTER);
        activePlaceBtn.setPadding(UiKit.dp(this, 8), 0, UiKit.dp(this, 8), 0);
        if (coverLocationId == null) {
            activePlaceBtn.setText(formatActivePlaceLabel());
            activePlaceBtn.setOnClickListener(v -> pickActivePlace());
            activePlaceBtn.setFocusable(true);
            Drawable pin = SessionIcons.glyph(this, "pin");
            Drawable chevron = SessionIcons.glyph(this, "chevron");
            int size = UiKit.dp(this, 18);
            pin.setBounds(0, 0, size, size);
            chevron.setBounds(0, 0, size, size);
            activePlaceBtn.setCompoundDrawablePadding(UiKit.dp(this, 4));
            activePlaceBtn.setCompoundDrawables(pin, null, chevron, null);
        } else {
            activePlaceBtn.setText("Place photo");
        }
        // Wrap the selected location so the pin and chevron remain next to its text.
        FrameLayout place = new FrameLayout(this);
        place.addView(activePlaceBtn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        toolbar.addView(place, new LinearLayout.LayoutParams(0, UiKit.dp(this, 48), 1f));

        if (typedOnlyMode) {
            toolbar.addView(new View(this), square(48));
        } else {
            ImageButton more = SessionIcons.button(this, "more", "Session options");
            more.setOnClickListener(v -> showSessionMenu(more));
            toolbar.addView(more, square(48));
        }
        return toolbar;
    }

    private void showSessionMenu(View anchor) {
        String cameraAction = cameraWanted ? "Turn camera off" : "Turn camera on";
        String[] labels = coverLocationId != null
                ? new String[] {cameraAction}
                : new String[] {cameraAction,
                        (AssistantPrefs.isMuted(this) ? "Unmute " : "Mute ") + dialogueState.wakeName};
        PlaceMenu.show(anchor, labels, -1, true, index -> {
            if (index == 0) toggleCamera();
            else toggleMute();
        });
    }

    private void buildKeyboardControls() {
        keyboardControls = new LinearLayout(this);
        keyboardControls.setGravity(Gravity.CENTER_VERTICAL);
        keyboardControls.setVisibility(View.GONE);
        if (!typedOnlyMode) {
            ImageButton back = SessionIcons.button(this, "back", "Back to voice");
            back.setOnClickListener(v -> showKeyboard(false));
            keyboardControls.addView(back, square(48));
        }

        typeInput = UiKit.input(this, "Type a command");
        typeInput.setSingleLine(true);
        typeInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        typeInput.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            submitTypedCommand();
            return true;
        });
        typeInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!suppressTypeCancel && count > 0) pauseVoiceForTyping();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        keyboardControls.addView(typeInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageButton send = SessionIcons.button(this, "send", "Send command");
        send.setOnClickListener(v -> submitTypedCommand());
        keyboardControls.addView(send, square(48));
    }

    private void showKeyboard(boolean open) {
        if (typedOnlyMode || keyboardControls == null) return;
        keyboardOpen = open;
        pauseVoiceForTyping();
        voiceControls.setVisibility(open ? View.GONE : View.VISIBLE);
        liveVoiceRow.setVisibility(open ? View.GONE : View.VISIBLE);
        keyboardControls.setVisibility(open ? View.VISIBLE : View.GONE);
        InputMethodManager input = getSystemService(InputMethodManager.class);
        if (open) {
            typeInput.requestFocus();
            typeInput.post(() -> {
                if (keyboardOpen && foreground && input != null) {
                    input.showSoftInput(typeInput, InputMethodManager.SHOW_IMPLICIT);
                }
            });
        } else {
            if (input != null) input.hideSoftInputFromWindow(typeInput.getWindowToken(), 0);
            typeInput.clearFocus();
            setStatusLabel("Ready", UiKit.INK_SOFT);
        }
    }

    private void submitTypedCommand() {
        String typed = typeInput.getText().toString().trim();
        if (typed.isEmpty()) return;
        cancelSpokenReply();
        stopActiveMicSilently();
        suppressTypeCancel = true;
        typeInput.setText("");
        suppressTypeCancel = false;
        processUtterance(typed, DialogueEngine.Source.TYPED, false);
    }

    private TextView sessionText(int size, int color) {
        TextView label = new TextView(this);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        label.setTextColor(color);
        label.setGravity(Gravity.CENTER);
        label.setShadowLayer(UiKit.dp(this, 3), 0, UiKit.dp(this, 1), Color.BLACK);
        return label;
    }

    private LinearLayout.LayoutParams square(int dp) {
        int size = UiKit.dp(this, dp);
        return new LinearLayout.LayoutParams(size, size);
    }

    private void addControl(LinearLayout row, View control, int size) {
        LinearLayout.LayoutParams params = square(size);
        params.setMargins(UiKit.dp(this, 12), 0, UiKit.dp(this, 12), 0);
        row.addView(control, params);
    }

    private void showReply(String message) {
        replyView.setText(message);
        replyView.setVisibility(TextUtils.isEmpty(message) ? View.GONE : View.VISIBLE);
        dialogueScroll.post(() -> dialogueScroll.scrollTo(0, dialogueScroll.getChildAt(0).getHeight()));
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
        discardInitialVoice();
        stopReplyInterruption();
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
            setResult(RESULT_OK);
            finish();
            return;
        }

        if (attachedPhoto != null && !attachedPhoto.fileName.equals(chosen.fileName)) {
            repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
        }
        attachedPhoto = chosen;
        dialogueState = DialogueEngine.attachPhoto(dialogueState, chosen);
        AppNotice.show(this, "Photo ready to attach when you confirm saving.", Toast.LENGTH_SHORT);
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
    private long initialVoiceRequestAt;

    private void proceedToVoiceAfterCamera() {
        initialCameraReady = true;
        tryInitialVoiceRequest();
    }

    private void tryInitialVoiceRequest() {
        if (initialVoiceStarted || !initialCameraReady || earlyWakePending
                || coverLocationId != null || awaitingPermission || keyboardOpen || typedOnlyMode
                || !canAcceptVoiceInput() || reviewOverlay.getVisibility() == View.VISIBLE) return;
        if (earlyWakeClaimed && !isCurrentEarlyWakeTurn()) {
            discardInitialVoice();
            return;
        }
        String utterance = pendingInitialUtterance;
        if (utterance != null && !utterance.trim().isEmpty()) {
            pendingInitialUtterance = null;
            initialVoiceStarted = true;
            voiceCaptureWakeName = dialogueState.wakeName;
            processUtterance(utterance.trim(), DialogueEngine.Source.VOICE, false);
            return;
        }
        if (!voiceSupportComplete) return;
        if (!earlyWakeClaimed) {
            if (initialVoiceRequestAt == 0L) {
                // The unclaimed wake worker may still be releasing AudioRecord.
                initialVoiceRequestAt = SystemClock.uptimeMillis() + 180L;
                mainHandler.postAtTime(this::tryInitialVoiceRequest, initialVoiceRequestAt);
                return;
            }
            if (SystemClock.uptimeMillis() < initialVoiceRequestAt) return;
        }
        initialVoiceStarted = true;
        initialVoiceRequestAt = 0L;
        if (typeInput == null || !typeInput.isFocused()) requestMicAndListen();
    }

    private void startManualVoiceTurn() {
        if (!canAcceptVoiceInput()) return;
        boolean workerWasListening = earlyWakePending;
        discardInitialVoice();
        boolean audibleReply = ttsPlaybackStarted;
        cancelSpokenReply();
        long delayMs = audibleReply ? DialogueEngine.DEFAULT_TTS_SETTLE_MS
                : Math.max(0L, dialogueState.readyForResponseAt - System.currentTimeMillis());
        if (workerWasListening) delayMs = Math.max(delayMs, 180L);
        if (delayMs > 0L) {
            setStatusLabel("Ready", UiKit.READY_GREEN);
            scheduleFollowUp(dialogueState.turnId, delayMs, true);
        } else {
            requestMicAndListen();
        }
    }

    private void requestMicAndListen() {
        if (coverLocationId != null || awaitingPermission || earlyWakePending || typedOnlyMode
                || keyboardOpen || closingViaFarewell) return;
        if (!canAcceptVoiceInput()) {
            if (!resumed && !isFinishing()) deferVoiceUntilResumed(true);
            return;
        }
        if (!voiceSupportComplete) {
            deferVoiceUntilSupport(true);
            return;
        }
        if (!voiceController.isReady()) {
            setStatusLabel("Typed only", UiKit.INK_MUTED);
            showReply("Voice is unavailable. You can type a command.");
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
        if (!foreground || typedOnlyMode || keyboardOpen || matchingPlace || isFinishing() || closingViaFarewell || awaitingPermission
                || reviewOverlay.getVisibility() == View.VISIBLE
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        if (ttsSpeaking || activeVoiceGeneration != 0 || earlyWakePending) return;
        if (!canAcceptVoiceInput()) {
            if (!resumed) deferVoiceUntilResumed(false);
            return;
        }
        if (!voiceSupportComplete) {
            deferVoiceUntilSupport(false);
            return;
        }
        if (!voiceController.isReady()) return;
        voiceCaptureWakeName = dialogueState.wakeName;
        final int captureTurnId = dialogueState.turnId;
        activeVoiceGeneration = voiceController.startListening("assistant", new NativeVoiceController.SessionListener() {
            @Override
            public void onPreparing(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                setStatusLabel("Preparing voice…", UiKit.INK_SOFT);
                showCompactVoicePhase("Preparing voice…", "");
            }

            @Override
            public void onListening(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = true;
                setStatusLabel("Listening", UiKit.EMBER);
                showCompactVoicePhase("Listening…", "");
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
                showCompactVoicePhase("Listening", partial);
            }

            @Override
            public void onProcessing(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                micListening = false;
                setOrbInactive();
                setStatusLabel("Transcribing…", UiKit.INK_SOFT);
                String keptPartial = livePartialLine == null ? "" : livePartialLine.getText().toString();
                showCompactVoicePhase("Transcribing…", keptPartial);
            }

            @Override
            public void onResult(int generation, String text, NativeVoiceController.TurnTiming timing) {
                handleVoiceResult(generation, text, text, timing);
            }

            @Override
            public void onResultWithSuggestion(int generation, String topText, String suggestion,
                    NativeVoiceController.TurnTiming timing) {
                String editable = suggestion == null || suggestion.trim().isEmpty() ? topText : suggestion;
                handleVoiceResult(generation, topText, editable, timing);
            }

            private void handleVoiceResult(int generation, String text, String editable,
                    NativeVoiceController.TurnTiming timing) {
                if (generation != activeVoiceGeneration) return;
                activeVoiceGeneration = 0;
                micListening = false;
                setOrbInactive();
                clearLiveVoiceRow();
                setStatusLabel("Ready", UiKit.READY_GREEN);
                if (!canAcceptVoiceInput() || captureTurnId != dialogueState.turnId) return;

                // Suggestions prefill the editor. The original transcript drives voice confirmation.
                if (typeInput != null) {
                    suppressTypeCancel = true;
                    typeInput.setText(editable);
                    typeInput.setSelection(editable.length());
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
                activeVoiceGeneration = 0;
                micListening = false;
                setOrbInactive();
                clearLiveVoiceRow();
                setStatusLabel("Stopped", UiKit.INK_MUTED);
                if (dialogueState.recallResult == null
                        && dialogueState.phase != DialogueEngine.Phase.ANSWERED
                        && dialogueState.phase != DialogueEngine.Phase.FOLLOWUP) {
                    showReply("I didn’t catch that. Try again or type.");
                }
            }

            @Override
            public void onCancelled(int generation, String detail) {
                if (generation != activeVoiceGeneration) return;
                activeVoiceGeneration = 0;
                micListening = false;
                setOrbInactive();
                clearLiveVoiceRow();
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
        if (eventTurnId != dialogueState.turnId || !foreground || isFinishing()
                || (source == DialogueEngine.Source.VOICE && !canAcceptVoiceInput())) return;
        cancelVisualMatch();
        WakeMatcher.MatchResult wake = WakeMatcher.matchLeadingWake(text, dialogueState.wakeName);
        CommandParser.ParsedCommand parsed = CommandParser.parse(wake.matched ? wake.remainder : text);
        if (typedOnlyMode || !parsed.deicticHere || teachOnlyMode) {
            dispatchUtterance(text, source, requireWake, eventTurnId, null);
            return;
        }
        String selectedPlace = explicitlySelectedPlace;
        explicitlySelectedPlace = null;
        if (selectedPlace != null && selectedPlace.equals(dialogueState.activePlaceId)
                && DialogueEngine.isActivePlaceValid(dialogueState, repository.loadSnapshot(), System.currentTimeMillis())) {
            dispatchUtterance(text, source, requireWake, eventTurnId, null);
            return;
        }

        matchingPlace = true;
        long token = matchToken;
        long previewDeadline = SystemClock.elapsedRealtime() + PREVIEW_WAIT_MS;
        frameWait = new Runnable() {
            @Override
            public void run() {
                if (frameWait != this || token != matchToken || !foreground || isFinishing()
                        || eventTurnId != dialogueState.turnId) return;
                if (cameraWanted && !cameraController.hasFreshPreviewFrame()
                        && SystemClock.elapsedRealtime() < previewDeadline) {
                    mainHandler.postDelayed(this, 45L);
                    return;
                }
                frameWait = null;
                matchVisiblePlace(text, source, requireWake, eventTurnId, token);
            }
        };
        frameWait.run();
    }

    private void dispatchUtterance(String text, DialogueEngine.Source source, boolean requireWake,
            int eventTurnId, DialogueEngine.VisualPlacement visualPlacement) {
        if (source == DialogueEngine.Source.VOICE && !canAcceptVoiceInput()) return;
        if (visualPlacement != null) pendingVisualPlacement = true;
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
                source == DialogueEngine.Source.VOICE ? voiceCaptureWakeName : dialogueState.wakeName,
                visualPlacement);
        applyTransition(tr);
    }

    private void matchVisiblePlace(String text, DialogueEngine.Source source,
            boolean requireWake, int turnId, long token) {
        long previewGeneration = cameraController.getPreviewGeneration();
        Bitmap frame = captureVisionFrame();
        if (frame == null) {
            finishVisualMatch(text, source, requireWake, turnId, token, null);
            return;
        }
        setStatusLabel("Checking place", UiKit.INK_SOFT);
        matchTimeout = () -> finishVisualMatch(text, source, requireWake, turnId, token, null);
        mainHandler.postDelayed(matchTimeout, MATCH_TIMEOUT_MS);
        visionExecutor.execute(() -> {
            long started = SystemClock.elapsedRealtime();
            String suggestion = null;
            try {
                suggestion = vision().suggestFromFrame(frame, repository.loadPlaceSignatures());
            } catch (RuntimeException unavailable) {
                // Safe fallback is a place question.
            } finally {
                frame.recycle();
            }
            Log.i("MementoVision", "match_ms=" + (SystemClock.elapsedRealtime() - started)
                    + " suggested=" + (suggestion != null));
            String matchedId = suggestion;
            mainHandler.post(() -> {
                String result = cameraWanted && previewGeneration == cameraController.getPreviewGeneration()
                        ? matchedId : null;
                finishVisualMatch(text, source, requireWake, turnId, token, result);
            });
        });
    }

    private void finishVisualMatch(String text, DialogueEngine.Source source, boolean requireWake,
            int turnId, long token, String suggestion) {
        if (!foreground || isFinishing() || token != matchToken || turnId != dialogueState.turnId) return;
        cancelVisualMatch();
        setStatusLabel("Ready", UiKit.INK_SOFT);
        dispatchUtterance(text, source, requireWake, turnId,
                new DialogueEngine.VisualPlacement(suggestion));
    }

    private void cancelVisualMatch() {
        matchToken++;
        if (matchingPlace) setStatusLabel("Ready", UiKit.INK_SOFT);
        matchingPlace = false;
        if (frameWait != null) mainHandler.removeCallbacks(frameWait);
        if (matchTimeout != null) mainHandler.removeCallbacks(matchTimeout);
        frameWait = null;
        matchTimeout = null;
    }

    private Bitmap captureVisionFrame() {
        if (!previewReady || !cameraWanted || !foreground || typedOnlyMode || !viewfinder.isAvailable()
                || !cameraController.hasFreshPreviewFrame() || reviewOverlay.getVisibility() == View.VISIBLE) return null;
        int width = viewfinder.getWidth();
        int height = viewfinder.getHeight();
        if (width <= 0 || height <= 0) return null;
        float scale = Math.min(VISION_FRAME_SIZE / (float) Math.min(width, height),
                VISION_MAX_FRAME_EDGE / (float) Math.max(width, height));
        try {
            return viewfinder.getBitmap(Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)));
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private PlaceVision vision() {
        if (placeVision == null) placeVision = new PlaceVision(getApplicationContext());
        return placeVision;
    }

    private void enrollVisiblePlace(String placeId) {
        if (typedOnlyMode) return;
        cancelEnrollmentWait();
        int turnId = dialogueState.turnId;
        long deadline = SystemClock.elapsedRealtime() + ENROLLMENT_WAIT_MS;
        enrollWait = new Runnable() {
            @Override
            public void run() {
                if (enrollWait != this) return;
                if (!foreground || isFinishing() || turnId != dialogueState.turnId) {
                    enrollWait = null;
                    return;
                }
                Bitmap frame = captureVisionFrame();
                if (frame != null) {
                    enrollWait = null;
                    saveVisualCue(placeId, turnId, frame);
                } else if (cameraWanted && SystemClock.elapsedRealtime() < deadline) {
                    mainHandler.postDelayed(this, 70L);
                } else {
                    enrollWait = null;
                    showVisualCueResult(turnId, false);
                }
            }
        };
        enrollWait.run();
    }

    private void cancelEnrollmentWait() {
        if (enrollWait == null) return;
        mainHandler.removeCallbacks(enrollWait);
        enrollWait = null;
    }

    private void saveVisualCue(String placeId, int turnId, Bitmap frame) {
        visionExecutor.execute(() -> {
            long started = SystemClock.elapsedRealtime();
            boolean saved = false;
            float[] signature = null;
            try {
                signature = vision().embedEnrollment(frame);
                if (signature != null) {
                    saved = repository.savePlaceEnrollment(placeId, signature);
                }
            } catch (RuntimeException unavailable) {
                // The explicitly taught name remains usable without a visual cue.
            } finally {
                if (signature != null) Arrays.fill(signature, 0f);
                frame.recycle();
            }
            Log.i("MementoVision", "teach_ms=" + (SystemClock.elapsedRealtime() - started) + " saved=" + saved);
            boolean cueSaved = saved;
            mainHandler.post(() -> showVisualCueResult(turnId, cueSaved));
        });
    }

    private void showVisualCueResult(int turnId, boolean saved) {
        if (foreground && !isFinishing() && dialogueState.turnId == turnId) {
            AppNotice.show(this, saved ? "Visual cue saved"
                    : "Name saved. Point the camera at the place and teach it again to save a visual cue.",
                    Toast.LENGTH_SHORT);
        }
    }

    private void applyTransition(DialogueEngine.Transition tr) {
        dialogueState = tr.state;
        if (dialogueState.proposal != null && attachedPhoto != null && dialogueState.proposal.photo == null) {
            dialogueState = DialogueEngine.attachPhoto(dialogueState, attachedPhoto);
        }

        if (tr.effect.kind == DialogueEngine.EffectKind.COMMIT_TEACH && tr.effect.proposal != null) {
            pendingVisualPlacement = false;
            commitTeachProposal(tr.effect.proposal);
            return;
        }
        if (tr.effect.kind == DialogueEngine.EffectKind.COMMIT_REMEMBER && tr.effect.proposal != null) {
            boolean updatePlace = pendingVisualPlacement;
            pendingVisualPlacement = false;
            commitRememberProposal(tr.effect.proposal, updatePlace);
            return;
        }
        if (dialogueState.phase != DialogueEngine.Phase.FOLLOWUP
                && dialogueState.phase != DialogueEngine.Phase.CONFIRMING) {
            pendingVisualPlacement = false;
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
            String msg = reusedExisting ? "You’re at " + saved.name + "."
                    : "I’ll remember this as " + saved.name + ".";
            DialogueEngine.Transition done = DialogueEngine.commitSucceeded(
                    dialogueState, msg, msg, saved.id, nowMs);
            dialogueState = done.state;
            explicitlySelectedPlace = null;
            enrollVisiblePlace(saved.id);
            if (activePlaceBtn != null) activePlaceBtn.setText(formatActivePlaceLabel());
            renderDialogueState();
            speakReply(done.effect.speakText, done.effect.listenAfter, done.effect.turnId);
        } catch (Exception err) {
            showReply("Couldn’t save that place. Try again.");
        }
    }

    private void commitRememberProposal(DialogueEngine.Proposal prop, boolean updatePlace) {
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
            String msg = "Saved your " + prop.objectName + " at " + prop.locationPath + ".";
            String spoken = msg.replace(" → ", ", ");
            long now = System.currentTimeMillis();
            String confirmedPlace = updatePlace ? prop.locationId : null;
            if (confirmedPlace != null) AssistantPrefs.setActivePlaceId(this, confirmedPlace, now);
            DialogueEngine.Transition done = DialogueEngine.commitSucceeded(
                    dialogueState, msg, spoken, confirmedPlace, now);
            dialogueState = done.state;
            if (activePlaceBtn != null) activePlaceBtn.setText(formatActivePlaceLabel());
            renderDialogueState();
            speakReply(done.effect.speakText, done.effect.listenAfter, done.effect.turnId);
        } catch (Exception err) {
            showReply("Couldn’t save that location. Try again.");
        }
    }

    private void speakReply(String text, boolean listenAfter, int turnId) {
        if (typedOnlyMode) {
            dialogueState = DialogueEngine.markTtsFinished(dialogueState, System.currentTimeMillis(), 0L);
            return;
        }
        clearDeferredReply();
        if (ttsManager.isInitializing() && !AssistantPrefs.isMuted(this)) {
            deferredReply = () -> {
                clearDeferredReply();
                if (foreground && !isFinishing() && dialogueState.turnId == turnId) {
                    playReply(text, listenAfter, turnId);
                }
            };
            mainHandler.postDelayed(deferredReply, 1400L);
            return;
        }
        playReply(text, listenAfter, turnId);
    }

    private void playReply(String text, boolean listenAfter, int turnId) {
        AudioManager audio = getSystemService(AudioManager.class);
        boolean muted = AssistantPrefs.isMuted(this);
        boolean volumeOff = audio != null && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
        if (muted || volumeOff || !ttsManager.isReady() || text == null || text.trim().isEmpty()) {
            if (muted) {
                Log.i("MementoTts", "muted");
            } else if (volumeOff) {
                Log.i("MementoTts", "muted_media");
                showVoiceNotice("Turn up media volume to hear " + dialogueState.wakeName + ".");
            } else if (!ttsManager.isReady()) {
                showVoiceNotice("Offline voice is unavailable. The reply is on screen.");
            }
            dialogueState = DialogueEngine.markTtsFinished(dialogueState, System.currentTimeMillis(), 50L);
            if (listenAfter
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                scheduleFollowUp(turnId, 200L);
            }
            return;
        }
        pendingListenAfterTts = listenAfter;
        pendingListenTurnId = turnId;
        stopActiveMicSilently();
        stopReplyInterruption();
        speakingId = UUID.randomUUID().toString();
        speakingReply = text;
        ttsSpeaking = true;
        ttsPlaybackStarted = false;
        ttsManager.speak(text, speakingId);
        playbackTimeout = () -> {
            stopReplyInterruption();
            Log.i("MementoTts", "error_timeout");
            showVoiceNotice(dialogueState.wakeName + " couldn’t speak. The reply is on screen.");
            ttsManager.stop();
        };
        // Release the turn even if the speech engine never returns a callback.
        mainHandler.postDelayed(playbackTimeout, 12000L);
    }

    private void showVoiceNotice(String notice) {
        AppNotice.show(this, notice, Toast.LENGTH_SHORT);
    }

    private void clearDeferredReply() {
        if (deferredReply == null) return;
        mainHandler.removeCallbacks(deferredReply);
        deferredReply = null;
    }

    private void clearPlaybackTimeout() {
        if (playbackTimeout == null) return;
        mainHandler.removeCallbacks(playbackTimeout);
        playbackTimeout = null;
    }

    private void cancelSpokenReply() {
        stopReplyInterruption();
        clearFollowUpTimer();
        resumeVoiceTurnId = -1;
        voiceSupportWaitTurnId = -1;
        cancelVisualMatch();
        clearDeferredReply();
        clearPlaybackTimeout();
        pendingListenTurnId = -1;
        pendingListenAfterTts = false;
        speakingId = null;
        speakingReply = null;
        boolean audibleReply = ttsPlaybackStarted;
        ttsPlaybackStarted = false;
        if (ttsSpeaking) {
            ttsSpeaking = false;
            ttsManager.stop();
            if (audibleReply) {
                dialogueState = DialogueEngine.markTtsFinished(
                        dialogueState, System.currentTimeMillis(), DialogueEngine.DEFAULT_TTS_SETTLE_MS);
            }
        }
    }

    private void scheduleFollowUp(int turnId, long delayMs) {
        scheduleFollowUp(turnId, delayMs, false);
    }

    private void scheduleFollowUp(int turnId, long delayMs, boolean requestPermission) {
        clearFollowUpTimer();
        pendingListenTurnId = turnId;
        followUpRequestsPermission = requestPermission;
        followUpTimer = () -> {
            followUpTimer = null;
            if (pendingListenTurnId == turnId && dialogueState.turnId == turnId) {
                if (requestPermission) requestMicAndListen();
                else startListeningTurn();
            }
        };
        mainHandler.postDelayed(followUpTimer, delayMs);
    }

    private boolean canAcceptVoiceInput() {
        if (!resumed || !foreground || isFinishing() || isDestroyed()) return false;
        return isDeviceUnlocked();
    }

    private boolean isDeviceUnlocked() {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        return keyguard == null || !keyguard.isKeyguardLocked();
    }

    private void deferVoiceUntilSupport(boolean requestPermission) {
        if (voiceSupportWaitTurnId != dialogueState.turnId) voiceSupportWaitRequestsPermission = false;
        voiceSupportWaitTurnId = dialogueState.turnId;
        voiceSupportWaitRequestsPermission |= requestPermission;
    }

    private void deferVoiceUntilResumed(boolean requestPermission) {
        if (dialogueState == null || typedOnlyMode || keyboardOpen || closingViaFarewell) return;
        if (resumeVoiceTurnId != dialogueState.turnId) resumeVoiceRequestsPermission = false;
        resumeVoiceTurnId = dialogueState.turnId;
        resumeVoiceRequestsPermission |= requestPermission;
    }

    private boolean claimEarlyWake() {
        if (wakeDetectedElapsedMs <= 0L || typedOnlyMode || teachOnlyMode || coverLocationId != null
                || getIntent().getStringExtra(AssistantPrefs.EXTRA_UTTERANCE) != null
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        earlyWakeTurnId = dialogueState.turnId;
        earlyWakeName = dialogueState.wakeName;
        earlyWakeClaimed = MementoWakeService.claimEarlyWake(wakeDetectedElapsedMs, utterance -> {
            if (!earlyWakePending) return;
            earlyWakePending = false;
            if (utterance == null || !foreground || isFinishing() || keyboardOpen
                    || reviewOverlay.getVisibility() == View.VISIBLE || !isCurrentEarlyWakeTurn()) {
                discardInitialVoice();
                return;
            }
            pendingInitialUtterance = utterance;
            tryInitialVoiceRequest();
        });
        earlyWakePending = earlyWakeClaimed;
        return earlyWakeClaimed;
    }

    private boolean isCurrentEarlyWakeTurn() {
        return earlyWakeTurnId == dialogueState.turnId
                && earlyWakeName.equals(dialogueState.wakeName)
                && earlyWakeName.equals(AssistantPrefs.getWakeName(this));
    }

    private void discardInitialVoice() {
        initialVoiceStarted = true;
        initialVoiceRequestAt = 0L;
        pendingInitialUtterance = null;
        if (earlyWakePending) {
            earlyWakePending = false;
            MementoWakeService.cancelEarlyWake(wakeDetectedElapsedMs);
        }
    }

    private void discardInitialVoiceOnPause() {
        if (initialVoiceStarted) return;
        if (earlyWakeClaimed || (hasPendingInitialUtterance()
                && (!awaitingPermission || !isDeviceUnlocked()))) {
            discardInitialVoice();
        }
    }

    private boolean hasPendingInitialUtterance() {
        return pendingInitialUtterance != null && !pendingInitialUtterance.trim().isEmpty();
    }

    private void clearFollowUpTimer() {
        if (followUpTimer == null) return;
        mainHandler.removeCallbacks(followUpTimer);
        followUpTimer = null;
    }

    private boolean canListenForReplyInterruption() {
        return canAcceptVoiceInput() && !typedOnlyMode && !keyboardOpen && !closingViaFarewell && !awaitingPermission
                && coverLocationId == null && !AssistantPrefs.isMuted(this)
                && reviewOverlay != null && reviewOverlay.getVisibility() != View.VISIBLE
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void startReplyInterruption(String utteranceId) {
        if (!canListenForReplyInterruption() || speakingReply == null) return;
        long generation = ++replyInterruptGeneration;
        int turnId = dialogueState.turnId;
        String wakeName = dialogueState.wakeName;
        replyInterruptListener.start(wakeName, speakingReply, () -> {
            if (replyInterruptGeneration != generation || !utteranceId.equals(speakingId)
                    || dialogueState.turnId != turnId || !wakeName.equals(dialogueState.wakeName)
                    || !wakeName.equals(AssistantPrefs.getWakeName(this))
                    || !ttsSpeaking || !canListenForReplyInterruption()) return;
            Log.i("MementoTts", "reply_interrupted_by_voice");
            cancelSpokenReply();
            if (dialogueState.followUp != null || dialogueState.proposal != null) {
                dialogueState = DialogueEngine.abandon(dialogueState, "Listening for a new command.").state;
                pendingVisualPlacement = false;
                if (attachedPhoto != null) {
                    repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
                    attachedPhoto = null;
                }
                renderDialogueState();
            }
            dialogueState = DialogueEngine.markTtsFinished(
                    dialogueState, System.currentTimeMillis(), DialogueEngine.DEFAULT_TTS_SETTLE_MS);
            setStatusLabel("Ready", UiKit.READY_GREEN);
            scheduleFollowUp(dialogueState.turnId, DialogueEngine.DEFAULT_TTS_SETTLE_MS);
        });
    }

    private void stopReplyInterruption() {
        ++replyInterruptGeneration;
        if (replyInterruptListener != null) replyInterruptListener.stop();
    }

    private void pauseVoiceForTyping() {
        discardInitialVoice();
        cancelSpokenReply();
        if (micListening || activeVoiceGeneration > 0) stopActiveMicSilently();
        setStatusLabel("Typing", UiKit.INK_SOFT);
    }

    private void renderDialogueState() {
        showReply(dialogueState.message);
        dynamicActionBox.removeAllViews();

        MemoryModels.PlacementRecord placement = dialogueState.recallResult == null
                ? null : dialogueState.recallResult.placement;
        recallTimeView.setVisibility(View.GONE);
        recallPhotoView.setVisibility(View.GONE);
        recallPhotoView.setImageDrawable(null);
        replyView.setOnClickListener(null);
        replyView.setClickable(placement != null);
        replyView.setFocusable(placement != null);
        if (placement != null) {
            String timestamp = UiKit.friendlyTime(placement.recordedAt);
            if (!TextUtils.isEmpty(timestamp)) {
                recallTimeView.setText(timestamp);
                recallTimeView.setVisibility(View.VISIBLE);
            }
            replyView.setOnClickListener(v -> {
                cancelSpokenReply();
                stopActiveMicSilently();
                Intent intent = new Intent(this, LibraryActivity.class);
                intent.putExtra("open_object_id", placement.objectId);
                startActivity(intent);
            });
            if (placement.photo != null) {
                Bitmap bitmap = repository.getPhotoStore().decodeBitmap(placement.photo.fileName);
                if (bitmap != null) {
                    recallPhotoView.setImageBitmap(bitmap);
                    recallPhotoView.setVisibility(View.VISIBLE);
                }
            }
        }

        if (dialogueState.phase == DialogueEngine.Phase.FOLLOWUP && dialogueState.followUp != null) {
            renderFollowUpChoices();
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

    private void renderFollowUpChoices() {
        int turnId = dialogueState.turnId;
        LinearLayout choices = new LinearLayout(this);
        choices.setGravity(Gravity.CENTER);
        if (dialogueState.followUp.suggestedLocationId() != null) {
            addChoiceChip(choices, "Yes", true, () -> respondToSuggestion(turnId, "yes"));
            addChoiceChip(choices, "No", false, () -> respondToSuggestion(turnId, "no"));
            dynamicActionBox.addView(choices, UiKit.matchWrap(8, this));
            return;
        }

        for (DialogueEngine.Option option : dialogueState.followUp.options) {
            addChoiceChip(choices, option.fullPath, false, () -> {
                if (dialogueState.turnId != turnId) return;
                cancelSpokenReply();
                stopActiveMicSilently();
                applyTransition(DialogueEngine.selectOption(dialogueState, repository.loadSnapshot(), option.id));
            });
        }
        addChoiceChip(choices, "Cancel", false, this::stopAndAbandon);
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setFillViewport(true);
        strip.setHorizontalScrollBarEnabled(false);
        strip.addView(choices);
        dynamicActionBox.addView(strip, UiKit.matchWrap(8, this));
    }

    private void addChoiceChip(LinearLayout row, String text, boolean highlighted, Runnable action) {
        Button chip = UiKit.chipButton(this, text, highlighted);
        chip.setMinimumHeight(UiKit.dp(this, 48));
        chip.setSingleLine(true);
        chip.setMaxWidth(UiKit.dp(this, 200));
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 48));
        params.setMarginEnd(UiKit.dp(this, 8));
        row.addView(chip, params);
    }

    private void respondToSuggestion(int turnId, String response) {
        if (dialogueState.turnId != turnId) return;
        cancelSpokenReply();
        stopActiveMicSilently();
        processUtteranceWithTurn(response, DialogueEngine.Source.TYPED, false, turnId);
    }

    private void pickActivePlace() {
        if (activePlaceBtn == null || !activePlaceBtn.isAttachedToWindow() || dialogueState == null) return;
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        List<MemoryModels.LocationNode> nodes = snap.flattenLocations();
        String selectedId = DialogueEngine.isActivePlaceValid(dialogueState, snap, System.currentTimeMillis())
                ? dialogueState.activePlaceId : null;
        String[] labels = new String[nodes.size() + 1];
        int selectedIndex = nodes.size();
        for (int i = 0; i < nodes.size(); i++) {
            MemoryModels.LocationNode node = nodes.get(i);
            labels[i] = node.path;
            if (node.location.id.equals(selectedId)) selectedIndex = i;
        }
        labels[nodes.size()] = "No place";
        PlaceMenu.showPlaces(activePlaceBtn, labels, selectedIndex,
                index -> chooseActivePlace(index == nodes.size() ? null : nodes.get(index).location.id));
    }

    private void chooseActivePlace(String chosenId) {
        long nowMs = System.currentTimeMillis();
        if (chosenId == null) {
            AssistantPrefs.clearActivePlace(this);
        } else {
            AssistantPrefs.setActivePlaceId(this, chosenId, nowMs);
        }
        cancelVisualMatch();
        explicitlySelectedPlace = chosenId;
        dialogueState = DialogueEngine.setActivePlace(dialogueState, chosenId, nowMs);
        if (activePlaceBtn != null) activePlaceBtn.setText(formatActivePlaceLabel());
    }

    private String formatActivePlaceLabel() {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        if (dialogueState == null || !DialogueEngine.isActivePlaceValid(dialogueState, snap, System.currentTimeMillis())) {
            return "Choose place";
        }
        String path = snap.locationPath(dialogueState.activePlaceId);
        return path.isEmpty() ? "Choose place" : path;
    }

    private void toggleCamera() {
        cameraWanted = !cameraWanted;
        if (cameraWanted) {
            initialCameraReady = false;
            startCameraFlow();
        } else {
            if (earlyWakeClaimed && !initialVoiceStarted) discardInitialVoice();
            cameraController.stop();
            proceedToVoiceAfterCamera();
        }
    }

    private void toggleMute() {
        boolean nextMuted = !AssistantPrefs.isMuted(this);
        AssistantPrefs.setMuted(this, nextMuted);
        if (nextMuted) {
            boolean shouldContinue = pendingListenAfterTts || deferredReply != null;
            cancelSpokenReply();
            if (shouldContinue) {
                long remainingSettle = dialogueState.readyForResponseAt - System.currentTimeMillis();
                scheduleFollowUp(dialogueState.turnId, Math.max(200L, remainingSettle));
            }
        }
    }

    private void stopAndAbandon() {
        discardInitialVoice();
        pendingVisualPlacement = false;
        cancelSpokenReply();
        stopActiveMicSilently();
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
    }

    private void showCompactVoicePhase(String phaseLabel, String partialText) {
        if (liveVoiceRow == null || keyboardOpen) return;
        setStatusLabel(phaseLabel, UiKit.INK_SOFT);
        String preview = partialText == null ? "" : partialText.trim();
        livePartialLine.setText(preview);
        livePartialLine.setVisibility(preview.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void clearLiveVoiceRow() {
        if (livePartialLine == null) return;
        livePartialLine.setText("");
        livePartialLine.setVisibility(View.GONE);
    }

    private void closeSessionCleanly() {
        discardInitialVoice();
        cancelEnrollmentWait();
        cancelSpokenReply();
        stopActiveMicSilently();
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
        if (statusBadge == null) return;
        String label;
        switch (text) {
            case "Listening":
            case "Listening…":
                label = "Listening";
                break;
            case "Preparing voice…":
                label = "Getting ready";
                break;
            case "Transcribing…":
                label = "Transcribing";
                break;
            case "Checking place":
                label = "Checking place";
                break;
            case "Speaking":
                label = "Speaking";
                break;
            case "Mic denied":
            case "Typed only":
                label = "Type a command";
                break;
            default:
                label = coverLocationId == null ? "Tap to speak" : "";
        }
        if (!label.contentEquals(statusBadge.getText())) statusBadge.setText(label);
        if (audioOrbView != null) {
            audioOrbView.setContentDescription(micListening ? "Finish listening" : "Start listening");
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
                previewReady = false;
                cameraOffCurtain.setVisibility(View.VISIBLE);
                setStatusLabel("Camera off", UiKit.INK_MUTED);
                if (coverLocationId != null) {
                    setResult(RESULT_FIRST_USER);
                    finish();
                } else {
                    proceedToVoiceAfterCamera();
                }
            }
            return;
        }

        if (requestCode == REQ_AUDIO) {
            if (granted) {
                if (resumed) startListeningTurn();
                else deferVoiceUntilResumed(false);
            } else {
                setStatusLabel("Mic denied", UiKit.INK_MUTED);
                showReply("Allow microphone access to speak, or type a command.");
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!isDeviceUnlocked() && hasPendingInitialUtterance()) discardInitialVoice();
        int turnId = resumeVoiceTurnId;
        boolean needsPermission = resumeVoiceRequestsPermission;
        resumeVoiceTurnId = -1;
        if (dialogueState != null && turnId == dialogueState.turnId && canAcceptVoiceInput()) {
            long remainingSettle = Math.max(0L,
                    dialogueState.readyForResponseAt - System.currentTimeMillis());
            scheduleFollowUp(turnId, remainingSettle, needsPermission);
        } else {
            tryInitialVoiceRequest();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        if (!initialVoiceStarted && hasPendingInitialUtterance()) {
            discardInitialVoice();
        }
        super.onUserLeaveHint();
    }

    @Override
    protected void onPause() {
        resumed = false;
        discardInitialVoiceOnPause();
        stopReplyInterruption();
        if (followUpTimer != null) deferVoiceUntilResumed(followUpRequestsPermission);
        else if (activeVoiceGeneration > 0) deferVoiceUntilResumed(false);
        clearFollowUpTimer();
        if (voiceController != null && (activeVoiceGeneration > 0 || micListening)) stopActiveMicSilently();
        if (matchingPlace) cancelVisualMatch();
        super.onPause();
    }

    @Override
    protected void onStop() {
        foreground = false;
        discardInitialVoiceOnPause();
        if (cameraWanted) initialCameraReady = false;
        previewReady = false;
        explicitlySelectedPlace = null;
        if (matchingPlace || pendingVisualPlacement) {
            dialogueState = DialogueEngine.abandon(dialogueState, "Try that again with the camera open.").state;
            renderDialogueState();
        }
        pendingVisualPlacement = false;
        cancelEnrollmentWait();
        cancelSpokenReply();
        if (cameraController != null && !awaitingPermission) {
            stopActiveMicSilently();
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
        if (sessionInitialized || !earlyWakeClaimed) {
            notifyWakeService(MementoWakeService.ACTION_PAUSE_FOR_FOREGROUND);
        }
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
        if (keyboardOpen && !typedOnlyMode) {
            showKeyboard(false);
            return;
        }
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
        discardInitialVoice();
        cancelEnrollmentWait();
        cancelVisualMatch();
        visionExecutor.execute(() -> {
            if (placeVision != null) placeVision.close();
        });
        visionExecutor.shutdown();
        mainHandler.removeCallbacksAndMessages(null);
        setOrbInactive();
        if (cameraController != null) cameraController.stop();
        if (voiceController != null) voiceController.release();
        if (replyInterruptListener != null) replyInterruptListener.close();
        if (ttsManager != null) ttsManager.shutdown();
        discardReviewPhoto();
        if (attachedPhoto != null) {
            repository.getPhotoStore().deleteQuietly(attachedPhoto.fileName);
            attachedPhoto = null;
        }
        super.onDestroy();
    }
}
