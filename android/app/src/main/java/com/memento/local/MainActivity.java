package com.memento.local;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Memento's local Android shell.
 *
 * The production web bundle is read from the APK's assets and served at
 * https://appassets.androidplatform.net/app. That HTTPS origin is app-local,
 * secure, and has no network route because this app declares no INTERNET
 * permission. IndexedDB and other WebView storage therefore remain in this
 * app's private data directory for this install.
 *
 * Camera is opt-in in the web UI. This shell grants only an exact
 * appassets.androidplatform.net request for RESOURCE_VIDEO_CAPTURE, and only
 * after requesting the Android runtime CAMERA permission at that moment.
 *
 * Voice is also opt-in. Speak uses only Android's on-device SpeechRecognizer
 * (API 31+), requests RECORD_AUDIO at that moment, asks for en-GB, and never
 * creates a generic/cloud recognizer or triggers an implicit model download.
 * API 33+ checkRecognitionSupport reports installed, pending, downloadable or
 * missing English models. When unavailable, the web app keeps typed commands.
 */
public final class MainActivity extends Activity {
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String APP_ORIGIN = "https://" + APP_HOST;
    private static final String START_URL = APP_ORIGIN + "/app";
    private static final int CAMERA_PERMISSION_REQUEST = 4101;
    private static final int MIC_PERMISSION_REQUEST = 4102;
    private static final String SPEECH_LANGUAGE = "en-GB";
    private static final long SPEECH_TIMEOUT_MS = 16_000;
    private static final String VOSK_ASSET_DIR = "vosk-model-small-en-us-0.15";
    private static final String VOSK_CACHE_DIR = "vosk-model-small-en-us-0.15";
    private static final String ENGINE_NATIVE = "native";
    private static final String ENGINE_VOSK = "vosk";

    private WebView webView;
    private PermissionRequest pendingCameraRequest;
    private boolean awaitingCameraPermission;
    private boolean webViewPaused;
    private boolean backInFlight;

    private SpeechRecognizer speechRecognizer;
    private boolean speechListening;
    private boolean speechCancelled;
    private boolean awaitingMicPermission;
    private boolean micPermissionCancelled;
    private String preferredEngine = ENGINE_NATIVE;

    private Model voskModel;
    private Recognizer voskRecognizer;
    private SpeechService voskService;
    private boolean voskListening;
    private boolean voskPreparing;
    private boolean voskCancelled;
    private String voskLastText = "";
    private Thread voskPrepareThread;
    private final Handler speechHandler = new Handler(Looper.getMainLooper());
    private final Runnable speechTimeout = new Runnable() {
        @Override
        public void run() {
            if (voskListening) {
                stopVosk();
                return;
            }
            if (!speechListening) return;
            voiceCallback("error", "timeout",
                    "The 15-second limit was reached. Nothing was saved; try again or type your command.", null);
            cleanupSpeech();
        }
    };
    private final Runnable voskFinalTimeout = new Runnable() {
        @Override
        public void run() {
            if (!voskListening) return;
            String text = voskLastText.trim();
            cleanupVosk();
            if (text.isEmpty()) {
                voiceCallback("error", "no-match",
                        "No words were recognized. Nothing was saved; try again or type your command.", null);
            } else {
                voiceCallback("result", null,
                        "Transcript added to the command box. Review or edit it, then press Run.", text);
            }
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(23, 19, 16));
        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(23, 19, 16));
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(webView);
        setContentView(root);

        configureWebView();
        webView.loadUrl(START_URL);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebView.setWebContentsDebuggingEnabled(false);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setGeolocationEnabled(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUserAgentString(settings.getUserAgentString() + " MementoAndroid/1.1");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settings.setSafeBrowsingEnabled(true);
        }

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain(APP_HOST)
                .addPathHandler("/", this::serveAsset)
                .build();

        webView.addJavascriptInterface(new VoiceBridge(), "MementoVoice");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                // Keep every navigation inside the bundled, app-local origin.
                return !isAppAssetUrl(url);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                handleBrowserPermissionRequest(request);
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                // The Android runtime permission dialog pauses the activity.
                // Keep the browser request alive until its result arrives.
                if (awaitingCameraPermission) return;
                if (pendingCameraRequest == request) pendingCameraRequest = null;
            }
        });

        webView.setLongClickable(false);
        webView.setHapticFeedbackEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }

    private boolean isAppAssetUrl(Uri url) {
        if (url == null) return false;
        int port = url.getPort();
        boolean standardPort = port == -1 || port == 443;
        return "https".equalsIgnoreCase(url.getScheme())
                && APP_HOST.equalsIgnoreCase(url.getHost())
                && standardPort;
    }

    /**
     * The only browser permission this app can grant is the camera for the
     * exact bundled origin. Audio permission is handled separately by the
     * native on-device recognizer, so an audio PermissionRequest is denied.
     */
    private void handleBrowserPermissionRequest(PermissionRequest request) {
        Uri origin = request.getOrigin();
        boolean exactOrigin = origin != null
                && "https".equalsIgnoreCase(origin.getScheme())
                && APP_HOST.equalsIgnoreCase(origin.getHost())
                && (origin.getPort() == -1 || origin.getPort() == 443);

        String[] resources = request.getResources();
        boolean videoOnly = resources != null
                && resources.length == 1
                && PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resources[0]);

        if (!exactOrigin || !videoOnly) {
            request.deny();
            return;
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            return;
        }

        if (pendingCameraRequest != null) pendingCameraRequest.deny();
        pendingCameraRequest = request;
        awaitingCameraPermission = true;
        requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            awaitingCameraPermission = false;
            PermissionRequest request = pendingCameraRequest;
            pendingCameraRequest = null;
            if (request == null) return;

            boolean granted = grantResults.length == 1
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            try {
                if (granted) {
                    request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                } else {
                    request.deny();
                }
            } catch (RuntimeException alreadyGone) {
                // WebView may have cancelled the request while the dialog was
                // visible. Nothing else is granted.
            }
            return;
        }

        if (requestCode == MIC_PERMISSION_REQUEST) {
            awaitingMicPermission = false;
            boolean cancelled = micPermissionCancelled;
            micPermissionCancelled = false;
            boolean granted = grantResults.length == 1
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && !cancelled) {
                startSelectedEngine();
            } else if (!granted && !cancelled) {
                voiceCallback("error", "permission",
                        "Microphone permission was not granted. Nothing was recorded; typed commands still work.", null);
            }
        }
    }

    private WebResourceResponse serveAsset(String path) {
        // WebViewAssetLoader.addPathHandler("/") removes the matched slash
        // before calling this handler, so "/app" arrives as "app". Uri.getPath
        // is already decoded; do not decode it a second time.
        String relative = AssetRoutes.relativeAsset(path);
        if (relative == null) return notFound();

        try {
            InputStream stream = getAssets().open("www/" + relative);
            String mime = AssetRoutes.mimeType(relative);
            String encoding = AssetRoutes.isTextMime(mime) ? "UTF-8" : null;
            WebResourceResponse response = new WebResourceResponse(mime, encoding, stream);
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("Cache-Control", relative.equals("index.html") ? "no-store" : "public, max-age=31536000, immutable");
            headers.put("X-Content-Type-Options", "nosniff");
            response.setResponseHeaders(headers);
            return response;
        } catch (IOException missing) {
            return notFound();
        }
    }

    private static WebResourceResponse notFound() {
        byte[] body = "Not found".getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse(
                "text/plain", "UTF-8", 404, "Not Found",
                java.util.Collections.singletonMap("Cache-Control", "no-store"),
                new ByteArrayInputStream(body));
    }

    /** JavaScript-facing on-device voice bridge. */
    private final class VoiceBridge {
        @JavascriptInterface
        public void checkSupport() {
            runOnUiThread(MainActivity.this::checkSpeechSupport);
        }

        @JavascriptInterface
        public void startListening() {
            runOnUiThread(MainActivity.this::startSpeech);
        }

        @JavascriptInterface
        public void stopListening() {
            runOnUiThread(MainActivity.this::stopSpeech);
        }

        @JavascriptInterface
        public void cancelListening() {
            runOnUiThread(MainActivity.this::cancelSpeech);
        }
    }

    private void checkSpeechSupport() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            offerVoskFallback("Android 12 or newer is needed for the native on-device recognizer.");
            return;
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            offerVoskFallback("No native on-device speech recognition service is available.");
            return;
        }

        final SpeechRecognizer recognizer;
        try {
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
        } catch (RuntimeException unavailable) {
            offerVoskFallback("The native on-device speech service could not be opened.");
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            recognizer.destroy();
            preferredEngine = ENGINE_NATIVE;
            voiceStatus("ready", "Native on-device speech recognition is available. English model details cannot be checked on this Android version.");
            return;
        }

        try {
            recognizer.checkRecognitionSupport(buildSpeechIntent(), getMainExecutor(), new RecognitionSupportCallback() {
                @Override
                public void onSupportResult(RecognitionSupport support) {
                    recognizer.destroy();
                    reportSupport(support);
                }

                @Override
                public void onError(int error) {
                    recognizer.destroy();
                    offerVoskFallback("Android could not verify an installed English model.");
                }
            });
        } catch (RuntimeException checkFailed) {
            recognizer.destroy();
            offerVoskFallback("Android could not verify an installed English model.");
        }
    }

    private void reportSupport(RecognitionSupport support) {
        String installed = firstEnglish(support.getInstalledOnDeviceLanguages());
        if (installed != null) {
            preferredEngine = ENGINE_NATIVE;
            voiceStatus("ready", "Native on-device English (" + installed + ") is installed. Audio stays on this phone.");
            return;
        }

        String pending = firstEnglish(support.getPendingOnDeviceLanguages());
        if (pending != null) {
            offerVoskFallback("The native English (" + pending + ") model is pending installation; Memento will not download it.");
            return;
        }

        String supported = firstEnglish(support.getSupportedOnDeviceLanguages());
        if (supported != null) {
            offerVoskFallback("Native English (" + supported + ") is supported but not installed; Memento will not download it.");
            return;
        }

        offerVoskFallback("No native English model is installed; Memento will not download one.");
    }

    private boolean hasVoskModelAsset() {
        try {
            String[] children = getAssets().list(VOSK_ASSET_DIR);
            return children != null && children.length > 0;
        } catch (IOException missing) {
            return false;
        }
    }

    private void offerVoskFallback(String nativeDetail) {
        if (!hasVoskModelAsset()) {
            preferredEngine = ENGINE_NATIVE;
            voiceStatus("missing", nativeDetail + " The bundled English model is also missing. Typed commands work normally.");
            return;
        }
        preferredEngine = ENGINE_VOSK;
        voiceStatus("ready",
                "Bundled English (US acoustic, Vosk small-en-us 0.15) is ready. " +
                        nativeDetail +
                        " en-GB uses the English acoustic model; audio stays on this phone.");
    }

    private static String firstEnglish(List<String> languages) {
        if (languages == null) return null;
        String fallback = null;
        for (String language : languages) {
            if (language == null) continue;
            String tag = language.replace('_', '-').toLowerCase(Locale.ROOT);
            if (tag.equals("en") || tag.startsWith("en-")) {
                if (tag.startsWith("en-gb")) return language;
                if (fallback == null) fallback = language;
            }
        }
        return fallback;
    }

    private Intent buildSpeechIntent() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, SPEECH_LANGUAGE);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, SPEECH_LANGUAGE);
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        return intent;
    }

    private void startSpeech() {
        if (speechListening || speechRecognizer != null || voskListening || voskPreparing) {
            voiceCallback("error", "busy", "Voice recognition is already active. Stop it before starting again.", null);
            return;
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            awaitingMicPermission = true;
            micPermissionCancelled = false;
            voiceCallback("requesting", null, "Waiting for microphone permission…", null);
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION_REQUEST);
            return;
        }

        startSelectedEngine();
    }

    private void startSelectedEngine() {
        if (ENGINE_VOSK.equals(preferredEngine)) {
            startVosk();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            preferredEngine = ENGINE_VOSK;
            startVosk();
            return;
        }
        beginOnDeviceListening();
    }

    private void startVoskFallbackFromNative() {
        cleanupSpeech();
        if (!hasVoskModelAsset()) {
            voiceCallback("error", "missing", "No offline English model is available. Typed commands still work.", null);
            return;
        }
        preferredEngine = ENGINE_VOSK;
        voiceCallback("processing", null, "Switching to the bundled English model on this phone…", null);
        startVosk();
    }

    private void beginOnDeviceListening() {
        if (speechRecognizer != null || speechListening) return;

        try {
            speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
        } catch (RuntimeException unavailable) {
            voiceCallback("error", "missing", "The on-device speech service could not be opened. Typed commands still work.", null);
            return;
        }

        speechCancelled = false;
        speechListening = true;
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                voiceCallback("listening", null, "Listening…", null);
            }

            @Override
            public void onBeginningOfSpeech() {
                voiceCallback("speech", null, "Hearing your command…", null);
            }

            @Override
            public void onRmsChanged(float rmsdB) {
                // No level is displayed or retained.
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
                // Audio stays inside the on-device recognizer.
            }

            @Override
            public void onEndOfSpeech() {
                voiceCallback("processing", null, "Recognizing on this phone…", null);
            }

            @Override
            public void onError(int error) {
                if (speechCancelled) return;
                speechHandler.removeCallbacks(speechTimeout);
                cleanupSpeech();
                if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    startVoskFallbackFromNative();
                } else if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                    startVoskFallbackFromNative();
                } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    voiceCallback("error", "permission", "Microphone permission is missing. Nothing was recorded; typed commands still work.", null);
                } else if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    voiceCallback("error", "no-match", "No words were recognized. Nothing was saved; try again or type your command.", null);
                } else if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    voiceCallback("error", "busy", "The on-device recognizer is busy. Nothing was saved; try again or type your command.", null);
                } else {
                    voiceCallback("error", "recognition", "On-device recognition failed. Nothing was saved; try again or type your command.", null);
                }
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                String text = firstResult(partialResults);
                if (!text.isEmpty()) voiceCallback("partial", null, text, text);
            }

            @Override
            public void onResults(Bundle results) {
                if (speechCancelled) return;
                String text = firstResult(results).trim();
                speechHandler.removeCallbacks(speechTimeout);
                cleanupSpeech();
                if (text.isEmpty()) {
                    voiceCallback("error", "no-match", "No words were recognized. Nothing was saved; try again or type your command.", null);
                } else {
                    voiceCallback("result", null, "Transcript added to the command box. Review or edit it, then press Run.", text);
                }
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
                // No extra event is needed.
            }
        });

        voiceCallback("listening", null, "Listening…", null);
        try {
            speechRecognizer.startListening(buildSpeechIntent());
            speechHandler.postDelayed(speechTimeout, SPEECH_TIMEOUT_MS);
        } catch (RuntimeException failed) {
            startVoskFallbackFromNative();
        }
    }

    private static String firstResult(Bundle bundle) {
        if (bundle == null) return "";
        ArrayList<String> results = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (results == null || results.isEmpty()) return "";
        String value = results.get(0);
        return value == null ? "" : value;
    }

    private void startVosk() {
        if (voskListening || voskPreparing) return;
        if (voskModel != null) {
            beginVoskService();
            return;
        }

        voskCancelled = false;
        voskPreparing = true;
        voiceCallback("processing", null, "Preparing the bundled English model on this phone…", null);
        voskPrepareThread = new Thread(() -> {
            Model loaded = null;
            try {
                File modelDir = ensureVoskModel();
                loaded = new Model(modelDir.getAbsolutePath());
                final Model ready = loaded;
                runOnUiThread(() -> {
                    voskPreparing = false;
                    if (voskCancelled) {
                        try {
                            ready.close();
                        } catch (RuntimeException ignored) {
                            // The model was never handed to the service.
                        }
                        return;
                    }
                    voskModel = ready;
                    beginVoskService();
                });
            } catch (Exception failed) {
                if (loaded != null) {
                    try {
                        loaded.close();
                    } catch (RuntimeException ignored) {
                        // The model was never handed to the service.
                    }
                }
                runOnUiThread(() -> {
                    voskPreparing = false;
                    voiceCallback("error", "missing",
                            "The bundled English model could not be prepared. Nothing was recorded; typed commands still work.", null);
                });
            }
        }, "memento-vosk-model");
        voskPrepareThread.start();
    }

    private void beginVoskService() {
        if (voskListening) return;
        try {
            voskRecognizer = new Recognizer(voskModel, 16000.0f);
            voskService = new SpeechService(voskRecognizer, 16000.0f);
        } catch (Exception failed) {
            cleanupVosk();
            voiceCallback("error", "recognition",
                    "The bundled English recognizer could not start. Nothing was recorded; typed commands still work.", null);
            return;
        }

        voskCancelled = false;
        voskLastText = "";
        voskListening = true;
        try {
            boolean started = voskService.startListening(new org.vosk.android.RecognitionListener() {
                @Override
                public void onPartialResult(String hypothesis) {
                    if (voskCancelled) return;
                    String partial = jsonField(hypothesis, "partial");
                    if (!partial.isEmpty()) voiceCallback("partial", null, partial, partial);
                }

                @Override
                public void onResult(String hypothesis) {
                    if (voskCancelled) return;
                    String text = jsonField(hypothesis, "text");
                    if (!text.isEmpty()) voskLastText = text;
                }

                @Override
                public void onFinalResult(String hypothesis) {
                    if (voskCancelled) return;
                    String text = jsonField(hypothesis, "text");
                    if (!text.isEmpty()) voskLastText = text;
                    finishVosk();
                }

                @Override
                public void onError(Exception exception) {
                    if (voskCancelled) return;
                    cleanupVosk();
                    voiceCallback("error", "recognition",
                            "The bundled English recognizer failed. Nothing was saved; typed commands still work.", null);
                }

                @Override
                public void onTimeout() {
                    if (voskCancelled) return;
                    cleanupVosk();
                    voiceCallback("error", "no-match",
                            "No words were recognized. Nothing was saved; try again or type your command.", null);
                }
            }, 16000);
            if (!started) {
                cleanupVosk();
                voiceCallback("error", "busy",
                        "The bundled English recognizer could not open the microphone. Nothing was recorded; typed commands still work.", null);
                return;
            }
        } catch (Exception failed) {
            cleanupVosk();
            voiceCallback("error", "recognition",
                    "The bundled English recognizer could not start. Nothing was recorded; typed commands still work.", null);
            return;
        }

        voiceCallback("listening", null, "Listening with the bundled English model…", null);
        speechHandler.postDelayed(speechTimeout, SPEECH_TIMEOUT_MS);
    }

    private void stopVosk() {
        if (!voskListening || voskService == null) {
            voiceCallback("error", "idle", "No voice recording is active. Type your command instead.", null);
            return;
        }
        voiceCallback("processing", null, "Recognizing with the bundled English model…", null);
        try {
            voskService.stop();
            speechHandler.postDelayed(voskFinalTimeout, 5000);
        } catch (RuntimeException failed) {
            finishVosk();
        }
    }

    private void finishVosk() {
        String text = voskLastText.trim();
        cleanupVosk();
        if (text.isEmpty()) {
            voiceCallback("error", "no-match",
                    "No words were recognized. Nothing was saved; try again or type your command.", null);
        } else {
            voiceCallback("result", null,
                    "Transcript added to the command box. Review or edit it, then press Run.", text);
        }
    }

    private void cancelVosk() {
        voskCancelled = true;
        speechHandler.removeCallbacks(speechTimeout);
        speechHandler.removeCallbacks(voskFinalTimeout);
        if (voskService != null) {
            try {
                voskService.cancel();
            } catch (RuntimeException ignored) {
                // The service may already be tearing down.
            }
        }
        cleanupVosk();
        voiceCallback("cancelled", null, "Voice stopped. Nothing was saved; typed commands still work.", null);
    }

    private void cleanupVosk() {
        speechHandler.removeCallbacks(speechTimeout);
        speechHandler.removeCallbacks(voskFinalTimeout);
        voskListening = false;
        if (voskService != null) {
            try {
                voskService.shutdown();
            } catch (RuntimeException ignored) {
                // Already shut down.
            }
            voskService = null;
        }
        if (voskRecognizer != null) {
            try {
                voskRecognizer.close();
            } catch (RuntimeException ignored) {
                // Already closed.
            }
            voskRecognizer = null;
        }
        voskLastText = "";
    }

    private static String jsonField(String json, String field) {
        if (json == null) return "";
        try {
            return new JSONObject(json).optString(field, "").trim();
        } catch (Exception malformed) {
            return "";
        }
    }

    private File ensureVoskModel() throws IOException {
        File ready = new File(getFilesDir(), VOSK_CACHE_DIR + ".ready");
        File target = new File(getFilesDir(), VOSK_CACHE_DIR);
        if (ready.isFile() && new File(target, "am/final.mdl").isFile()) return target;

        File temp = new File(getFilesDir(), VOSK_CACHE_DIR + ".tmp");
        deleteRecursive(temp);
        copyAssetDirectory(VOSK_ASSET_DIR, temp);
        if (!new File(temp, "am/final.mdl").isFile()) {
            throw new IOException("Bundled model is incomplete");
        }

        deleteRecursive(target);
        if (!temp.renameTo(target)) throw new IOException("Could not cache the bundled model");
        if (!ready.createNewFile() && !ready.isFile()) throw new IOException("Could not mark the model cache");
        return target;
    }

    private void copyAssetDirectory(String assetPath, File destination) throws IOException {
        String[] children = getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            File parent = destination.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Could not create model cache directory");
            }
            try (InputStream input = getAssets().open(assetPath);
                 FileOutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
            }
            return;
        }

        if (!destination.isDirectory() && !destination.mkdirs()) {
            throw new IOException("Could not create model cache directory");
        }
        for (String child : children) {
            copyAssetDirectory(assetPath + "/" + child, new File(destination, child));
        }
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        // Best effort: a partial cache is rebuilt on the next attempt.
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private void stopSpeech() {
        speechHandler.removeCallbacks(speechTimeout);
        if (awaitingMicPermission) {
            cancelSpeech();
            return;
        }
        if (voskPreparing) {
            cancelSpeech();
            return;
        }
        if (voskListening) {
            stopVosk();
            return;
        }
        if (speechRecognizer == null || !speechListening) {
            voiceCallback("error", "idle", "No voice recording is active. Type your command instead.", null);
            return;
        }
        voiceCallback("processing", null, "Recognizing on this phone…", null);
        try {
            speechRecognizer.stopListening();
        } catch (RuntimeException failed) {
            cleanupSpeech();
            voiceCallback("error", "recognition", "On-device recognition stopped unexpectedly. Typed commands still work.", null);
        }
    }

    private void cancelSpeech() {
        if (awaitingMicPermission) {
            awaitingMicPermission = false;
            micPermissionCancelled = true;
            voiceCallback("cancelled", null, "Voice stopped. Nothing was saved; typed commands still work.", null);
            return;
        }
        if (voskPreparing) {
            voskCancelled = true;
            voskPreparing = false;
            if (voskPrepareThread != null) voskPrepareThread.interrupt();
            voskPrepareThread = null;
            voiceCallback("cancelled", null, "Voice stopped. Nothing was saved; typed commands still work.", null);
            return;
        }
        if (voskListening) {
            cancelVosk();
            return;
        }
        if (speechRecognizer == null && !speechListening) return;
        speechCancelled = true;
        speechHandler.removeCallbacks(speechTimeout);
        try {
            if (speechRecognizer != null) speechRecognizer.cancel();
        } catch (RuntimeException ignored) {
            // The recognizer may already be tearing down.
        }
        cleanupSpeech();
        voiceCallback("cancelled", null, "Voice stopped. Nothing was saved; typed commands still work.", null);
    }

    private void cleanupSpeech() {
        speechHandler.removeCallbacks(speechTimeout);
        speechListening = false;
        if (speechRecognizer != null) {
            try {
                speechRecognizer.destroy();
            } catch (RuntimeException ignored) {
                // Already destroyed.
            }
            speechRecognizer = null;
        }
    }

    private void voiceStatus(String state, String detail) {
        voiceCallback("status", state, detail, null);
    }

    private void voiceCallback(String type, String state, String detail, String text) {
        if (webView == null) return;
        try {
            JSONObject payload = new JSONObject();
            payload.put("type", type);
            if (state != null) payload.put("state", state);
            if (detail != null) payload.put("detail", detail);
            if (text != null) payload.put("text", text);
            String script = "window.__mementoAndroidVoice&&window.__mementoAndroidVoice(" + payload + ")";
            webView.evaluateJavascript(script, null);
        } catch (Exception ignored) {
            // A destroyed WebView needs no callback.
        }
    }

    /**
     * A runtime permission sheet only pauses the activity. Shutdown belongs in
     * onStop, which runs for real backgrounding but not for our own camera or
     * microphone dialog. This keeps a pending capture valid while the user
     * answers the permission prompt.
     */
    @Override
    protected void onStop() {
        boolean permissionPrompt = awaitingCameraPermission || pendingCameraRequest != null || awaitingMicPermission;
        if (!permissionPrompt && speechRecognizer != null) {
            cancelSpeech();
        }
        if (!permissionPrompt && (voskService != null || voskPreparing)) {
            cancelSpeech();
        }
        if (webView != null && !permissionPrompt) {
            webView.evaluateJavascript(
                    "(function(){try{window.dispatchEvent(new PageTransitionEvent('pagehide',{persisted:false}));}catch(e){}})();",
                    null);
            webView.onPause();
            webViewPaused = true;
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null && webViewPaused) {
            webView.onResume();
            webViewPaused = false;
        }
    }

    @Override
    protected void onDestroy() {
        if (pendingCameraRequest != null) {
            pendingCameraRequest.deny();
            pendingCameraRequest = null;
        }
        awaitingCameraPermission = false;
        awaitingMicPermission = false;
        micPermissionCancelled = false;
        speechCancelled = true;
        voskCancelled = true;
        if (voskPrepareThread != null) voskPrepareThread.interrupt();
        cleanupSpeech();
        cleanupVosk();
        if (voskModel != null) {
            try {
                voskModel.close();
            } catch (RuntimeException ignored) {
                // Already closed.
            }
            voskModel = null;
        }
        if (webView != null) {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView == null) {
            finish();
            return;
        }
        if (backInFlight) return;
        backInFlight = true;
        webView.evaluateJavascript(
                "(function(){try{return window.__mementoHandleBack?window.__mementoHandleBack():false;}catch(e){return false;}})()",
                value -> runOnUiThread(() -> {
                    backInFlight = false;
                    if ("true".equals(value)) return;
                    if (webView != null && webView.canGoBack()) {
                        webView.goBack();
                    } else {
                        finish();
                    }
                }));
    }
}
