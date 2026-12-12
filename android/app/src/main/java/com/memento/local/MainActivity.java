package com.memento.local;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.webkit.WebViewAssetLoader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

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
 * Microphone, unexpected origins, and all other resource types are denied.
 * Voice transcription is not bundled, so /api/voice/* returns 404 and the web
 * app keeps its typed-command fallback.
 */
public final class MainActivity extends Activity {
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String APP_ORIGIN = "https://" + APP_HOST;
    private static final String START_URL = APP_ORIGIN + "/app";
    private static final int CAMERA_PERMISSION_REQUEST = 4101;

    private WebView webView;
    private PermissionRequest pendingCameraRequest;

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
        settings.setUserAgentString(settings.getUserAgentString() + " MementoAndroid/1.0");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settings.setSafeBrowsingEnabled(true);
        }

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain(APP_HOST)
                .addPathHandler("/", this::serveAsset)
                .build();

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
     * exact bundled origin. A request that asks for audio or any other
     * resource is denied as a whole rather than partially granted.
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
        requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != CAMERA_PERMISSION_REQUEST) return;

        PermissionRequest request = pendingCameraRequest;
        pendingCameraRequest = null;
        if (request == null) return;

        boolean granted = grantResults.length == 1
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
        } else {
            request.deny();
        }
    }

    private WebResourceResponse serveAsset(String path) {
        String clean = Uri.decode(path == null ? "/" : path);
        if (clean.contains("..") || clean.contains("\\") || clean.contains("\u0000")) {
            return notFound();
        }

        // No transcriber is bundled in the APK. The web app treats this as an
        // unavailable on-device service and leaves typed commands usable.
        if (clean.startsWith("/api/voice/")) {
            return notFound();
        }

        String relative;
        if (clean.equals("/") || clean.equals("/app") || clean.equals("/app/")) {
            relative = "index.html";
        } else if (clean.startsWith("/app/")) {
            String sub = clean.substring("/app/".length());
            relative = hasFileExtension(sub) ? sub : "index.html";
        } else {
            relative = clean.startsWith("/") ? clean.substring(1) : clean;
        }

        if (relative.isEmpty()) relative = "index.html";

        try {
            InputStream stream = getAssets().open("www/" + relative);
            String mime = mimeType(relative);
            String encoding = isTextMime(mime) ? "UTF-8" : null;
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

    private static boolean hasFileExtension(String value) {
        int slash = value.lastIndexOf('/');
        int dot = value.lastIndexOf('.');
        return dot > slash && dot >= 0;
    }

    private static String mimeType(String relative) {
        String lower = relative.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".html")) return "text/html";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "text/javascript";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    private static boolean isTextMime(String mime) {
        return mime.startsWith("text/")
                || mime.equals("application/json")
                || mime.equals("image/svg+xml");
    }

    private static WebResourceResponse notFound() {
        byte[] body = "Not found".getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse(
                "text/plain", "UTF-8", 404, "Not Found",
                java.util.Collections.singletonMap("Cache-Control", "no-store"),
                new ByteArrayInputStream(body));
    }

    /**
     * Give the page a last synchronous chance to stop media tracks before the
     * WebView pauses. The camera overlay listens for pagehide.
     */
    @Override
    protected void onPause() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "(function(){try{window.dispatchEvent(new PageTransitionEvent('pagehide',{persisted:false}));}catch(e){}})();",
                    null);
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        if (pendingCameraRequest != null) {
            pendingCameraRequest.deny();
            pendingCameraRequest = null;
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
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
