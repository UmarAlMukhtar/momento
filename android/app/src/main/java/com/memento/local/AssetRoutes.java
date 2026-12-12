package com.memento.local;

import java.util.Locale;

/**
 * Pure path policy for the WebViewAssetLoader. The loader removes the matched
 * "/" prefix, so "/app" arrives as "app"; normalize it before route matching.
 * Uri.getPath is already decoded, so this class never decodes a second time.
 */
final class AssetRoutes {
    private AssetRoutes() {}

    static String normalize(String path) {
        String clean = path == null ? "" : path;
        return clean.startsWith("/") ? clean : "/" + clean;
    }

    /** Return the bundled asset path, or null for traversal and unsupported APIs. */
    static String relativeAsset(String path) {
        String clean = normalize(path);
        if (clean.contains("..") || clean.contains("\\") || clean.contains("\u0000")) {
            return null;
        }
        if (clean.startsWith("/api/voice/")) {
            return null;
        }
        if (clean.equals("/") || clean.equals("/app") || clean.equals("/app/")) {
            return "index.html";
        }
        if (clean.startsWith("/app/")) {
            String sub = clean.substring("/app/".length());
            return hasFileExtension(sub) ? sub : "index.html";
        }
        String relative = clean.substring(1);
        return relative.isEmpty() ? "index.html" : relative;
    }

    static boolean hasFileExtension(String value) {
        int slash = value.lastIndexOf('/');
        int dot = value.lastIndexOf('.');
        return dot > slash && dot >= 0;
    }

    static String mimeType(String relative) {
        String lower = relative.toLowerCase(Locale.ROOT);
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

    static boolean isTextMime(String mime) {
        return mime.startsWith("text/")
                || mime.equals("application/json")
                || mime.equals("image/svg+xml");
    }
}
