package com.memento.local.data;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.memento.local.AssistantPrefs;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * Isolated, one-time, private, OFFLINE legacy IndexedDB migrator.
 *
 * - Never drives any operating UI or business logic.
 * - On fresh installs, hasPriorWebViewStore(context) returns false and NO WebView
 *   is ever instantiated.
 * - On in-place upgrades after explicit user consent, opens an offscreen WebView
 *   gated strictly to main-frame https://appassets.androidplatform.net/migrate.html
 *   (every other origin, path, or subframe is denied with 404).
 * - Reads IndexedDB database "memento" v1, store "memory", key "all" strictly in
 *   readonly mode, never clearing or mutating the prior store.
 * - Validates and writes atomically/idempotently via MigrationImporter before
 *   marking migration complete.
 */
public final class LegacyWebViewMigrator {
    private static final String LEGACY_HOST = "appassets.androidplatform.net";
    private static final String MIGRATE_PATH = "/migrate.html";
    private static final String MIGRATE_URL = "https://" + LEGACY_HOST + MIGRATE_PATH;
    private static final String LEGACY_IDB_DIR = "https_appassets.androidplatform.net_0.indexeddb.leveldb";
    private static final long TIMEOUT_MS = 12_000;

    public interface Callback {
        void onComplete(MigrationImporter.ValidationResult result);
    }

    private LegacyWebViewMigrator() {
    }

    /**
     * Checks private app storage on disk for the prior v1/v2 WebView IndexedDB
     * directory WITHOUT instantiating a WebView. Returns false on fresh installs.
     */
    public static boolean hasPriorWebViewStore(Context context) {
        File dataDir = context.getApplicationContext().getDataDir();
        if (dataDir == null || !dataDir.isDirectory()) return false;
        File[] candidates = new File[]{
                new File(dataDir, "app_webview/Default/IndexedDB/" + LEGACY_IDB_DIR),
                new File(dataDir, "app_webview/IndexedDB/" + LEGACY_IDB_DIR)
        };
        for (File candidate : candidates) {
            if (candidate.isDirectory()) {
                File[] files = candidate.listFiles();
                if (files != null && files.length > 0) return true;
            }
        }
        return false;
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void runConsentGatedMigration(
            Context context,
            SqliteMemoryRepository repository,
            Callback callback) {
        final Context app = context.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final boolean[] finished = new boolean[]{false};

        final WebView webView = new WebView(context);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);

        final Runnable cleanupAndFailTimeout = () -> {
            if (finished[0]) return;
            finished[0] = true;
            destroyQuietly(webView);
            callback.onComplete(MigrationImporter.ValidationResult.failure(
                    "Timed out reading prior IndexedDB store. Original data was not changed."));
        };

        Runnable finishWith = null;
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onLegacyDump(String json) {
                mainHandler.post(() -> {
                    if (finished[0]) return;
                    finished[0] = true;
                    mainHandler.removeCallbacks(cleanupAndFailTimeout);
                    destroyQuietly(webView);
                    new Thread(() -> {
                        MigrationImporter.ValidationResult result = MigrationImporter.importAndValidate(
                                json, repository, repository.getPhotoStore());
                        if (result.ok) {
                            AssistantPrefs.setMigrationValidated(app, true, result.summary);
                        }
                        mainHandler.post(() -> callback.onComplete(result));
                    }, "memento-migrate-import").start();
                });
            }

            @JavascriptInterface
            public void onLegacyEmpty(String detail) {
                mainHandler.post(() -> {
                    if (finished[0]) return;
                    finished[0] = true;
                    mainHandler.removeCallbacks(cleanupAndFailTimeout);
                    destroyQuietly(webView);
                    AssistantPrefs.setMigrationValidated(
                            app, true, "Prior store had no saved memories to import. Original store kept intact.");
                    callback.onComplete(MigrationImporter.ValidationResult.success(0, 0, 0, 0));
                });
            }

            @JavascriptInterface
            public void onLegacyError(String message) {
                mainHandler.post(() -> {
                    if (finished[0]) return;
                    finished[0] = true;
                    mainHandler.removeCallbacks(cleanupAndFailTimeout);
                    destroyQuietly(webView);
                    callback.onComplete(MigrationImporter.ValidationResult.failure(
                            message == null ? "Could not read prior IndexedDB store." : message));
                });
            }
        }, "MementoMigrationSink");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request == null ? null : request.getUrl();
                boolean allowed = request != null
                        && request.isForMainFrame()
                        && url != null
                        && "https".equalsIgnoreCase(url.getScheme())
                        && LEGACY_HOST.equalsIgnoreCase(url.getHost())
                        && (url.getPort() == -1 || url.getPort() == 443)
                        && MIGRATE_PATH.equals(url.getPath());
                if (!allowed) {
                    return denied404();
                }
                try {
                    InputStream stream = app.getAssets().open("migrate/migrate.html");
                    return new WebResourceResponse(
                            "text/html",
                            "UTF-8",
                            200,
                            "OK",
                            Collections.singletonMap("Cache-Control", "no-store"),
                            stream);
                } catch (IOException missing) {
                    return denied404();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // Never navigate away from the single isolated migration document.
            }
        });

        mainHandler.postDelayed(cleanupAndFailTimeout, TIMEOUT_MS);
        webView.loadUrl(MIGRATE_URL);
    }

    private static WebResourceResponse denied404() {
        byte[] body = "Denied".getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                Collections.singletonMap("Cache-Control", "no-store"),
                new ByteArrayInputStream(body));
    }

    private static void destroyQuietly(WebView webView) {
        try {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.removeJavascriptInterface("MementoMigrationSink");
            webView.destroy();
        } catch (RuntimeException ignored) {
            // Already destroyed.
        }
    }
}
