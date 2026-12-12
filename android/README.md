# Memento Android wrapper

This directory is a complete Gradle Android project that packages the production Memento web build. It is a real APK, not a PWA shortcut or a network-dependent Trusted Web Activity. The app launches the operational `/app` route directly from bundled assets.

## Identity and build inputs

| Item | Value |
| --- | --- |
| Application ID | `com.memento.local` |
| Version | `1.0.0` (versionCode 1) |
| Minimum / target SDK | 26 / 34 |
| Language | Java 17 |
| Android Gradle Plugin | 8.7.3 |
| Gradle | 8.10.2 (wrapper included) |
| WebView support | `androidx.webkit:webkit:1.12.1` |
| Bundled app | `app/src/main/assets/www` |

The committed `assets/www` copy is the reproducible build input. It is byte-for-byte the same UI build used for the web standalone archive. No Node.js installation is needed to compile the APK from a clean checkout.

## Build

Install JDK 17 and Android SDK platform 34 plus build-tools 34.0.0, then:

```bash
cd android
JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk ./gradlew assembleDebug
```

The APK is written to:

```text
android/app/build/outputs/apk/debug/app-debug.apk
```

To refresh the bundled copy after a new web build:

```bash
cd /path/to/memento
npm run build
cd android
./gradlew syncWebAssets assembleDebug
```

`syncWebAssets` is intentionally not part of the default build. A source checkout can therefore reproduce the committed APK input without requiring `dist/` or Node.

## Install

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

Or copy the APK to the phone and allow installation for the file manager. This is a debug/demo build signed by the standard Android debug key. It is installable and updateable on a device that trusts that key. It is not a Play Store production signing setup, and no private production key is included.

## What the wrapper does

The web files are served through `WebViewAssetLoader` at `https://appassets.androidplatform.net/app`. That HTTPS origin is app-local and secure, so `getUserMedia`, IndexedDB and the rest of the web app work without a network route. The activity starts at `/app`; nested routes such as `/app/library` fall back to the bundled `index.html` so a reload or Android process restart still lands in the app.

WebView storage uses the app's private data directory. The app declares `allowBackup="false"`, excludes every data domain from cloud backup and device transfer, disables WebView debugging, file access, content access, mixed content and JavaScript-opened windows, and blocks navigation outside the app-local origin. Each install has its own private IndexedDB data; uninstalling or clearing app data removes it.

The manifest requests only `android.permission.CAMERA`. It deliberately has no `INTERNET` permission, so no remote HTTP, WebSocket or asset request can leave the app. `usesCleartextTraffic` is false.

### Camera permission

The web camera remains off until the user taps **Add a photo** (or **Add a cover photo** in a place's details). At that point `WebChromeClient.onPermissionRequest` accepts only:

- origin exactly `https://appassets.androidplatform.net` (no other host or scheme), and
- exactly one requested resource: `RESOURCE_VIDEO_CAPTURE`.

Any request for audio, both audio and video, another resource, another origin or a malformed origin is denied as a whole. The Android runtime `CAMERA` permission is requested only when that valid browser request arrives, not at launch. Granting the runtime permission grants only the video-capture browser resource; denying it denies the browser request and leaves the web app's typed/text fallback usable.

`onPause` dispatches a `pagehide` event before pausing the WebView, which stops any live camera track. The web overlay also stops on capture, Close, Text only, Escape, visibility change and track end. On resume the camera does not restart automatically.

### Back

`onBackPressed` calls `WebView.canGoBack()` and goes back when possible; otherwise the activity finishes. Predictive back is disabled in the manifest so this explicit behavior is used on Android 13/14. The web overlay also has a visible Close button and Escape handling.

### Voice

The APK does not bundle a speech model or a transcriber. The asset handler returns 404 for `/api/voice/*`, so the web app shows its honest unavailable state and keeps typed commands usable. No audio is sent anywhere. There is no microphone permission and no remote speech service.

## Verification performed

The runtime in this task is an `aarch64` Linux sandbox with no `/dev/kvm`, no Android emulator package and no attached ADB device. The APK was therefore compiled and statically verified, but **it was not installed or exercised on a real phone or emulator**. Browser camera, Places and cover behavior was tested separately with Chromium's synthetic video source.

Static checks performed:

- `assembleDebug` completed successfully with JDK 17, AGP 8.7.3 and SDK 34.
- `apksigner verify --print-certs` reports a valid APK Signature Scheme v2 signature and one `Android Debug` signer.
- `aapt dump badging` reports package `com.memento.local`, versionName `1.0.0`, minSdk 26, targetSdk 34 and launchable activity `com.memento.local.MainActivity`.
- `aapt dump permissions` reports only `android.permission.CAMERA`; there is no `INTERNET` permission.
- The APK contains `assets/www/index.html`, the production JS/CSS, favicon and both bundled WebP scenes.

The final APK SHA-256 and debug certificate digest are reported with the delivered artifact.

## Known limits

- No physical-device camera, runtime-permission dialog or Android Back test was possible on this host.
- Debug signing is for installation and demo use, not Play Store distribution.
- Android WebView version varies by device; the wrapper needs a WebView with `getUserMedia` and `WebViewAssetLoader` support (normal on Android 8+ with an updated WebView).
- The app has no import/export bridge; the web Privacy Centre's JSON download stays inside the WebView's app-private storage/download handling.
