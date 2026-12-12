# Memento Android wrapper

This directory is a complete Gradle Android project that packages the production Memento web build. It is a real APK, not a PWA shortcut or a network-dependent Trusted Web Activity. The app launches the operational `/app` route directly from bundled assets.

## Identity and build inputs

| Item | Value |
| --- | --- |
| Application ID | `com.memento.local` |
| Version | `1.1.0` (versionCode 2) |
| Minimum / target SDK | 26 / 34 |
| Language | Java 17 |
| Android Gradle Plugin | 8.7.3 |
| Gradle | 8.10.2 (wrapper included) |
| WebView support | `androidx.webkit:webkit:1.12.1` |
| Offline voice | Native on-device English first; Vosk `0.3.75` + small English model fallback |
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

`WebViewAssetLoader.addPathHandler("/")` strips the matching slash before calling the handler, so `/app` arrives as `app`. `AssetRoutes.normalize` restores the leading slash before route matching; without it, cold launch and every nested route resolve to a missing `www/app` file and show “Not found”. `AssetRoutesTest` is a JVM regression test for `app`, `/app`, `/app/`, nested routes, real assets, traversal and the removed `/api/voice/*` path. The handler does not call `Uri.decode` because `Uri.getPath` is already decoded.

WebView storage uses the app's private data directory. The app declares `allowBackup="false"`, excludes every data domain from cloud backup and device transfer, disables WebView debugging, file access, content access, mixed content and JavaScript-opened windows, and blocks navigation outside the app-local origin. Each install has its own private IndexedDB data; uninstalling or clearing app data removes it.

The manifest requests `android.permission.CAMERA` and `android.permission.RECORD_AUDIO`. Both are runtime permissions requested only at the moment of an explicit user action. It deliberately has no `INTERNET` permission, so no remote HTTP, WebSocket or asset request can leave the app. `usesCleartextTraffic` is false.

### Camera permission

The web camera remains off until the user taps **Add a photo**, **Add a cover photo** in a place's details, or a primary **Teach a place** action that opens the guided session. At that point `WebChromeClient.onPermissionRequest` accepts only:

- origin exactly `https://appassets.androidplatform.net` (no other host or scheme), and
- exactly one requested resource: `RESOURCE_VIDEO_CAPTURE`.

Any request for audio, both audio and video, another resource, another origin or a malformed origin is denied as a whole. The Android runtime `CAMERA` permission is requested only when that valid browser request arrives, not at launch. Granting the runtime permission grants only the video-capture browser resource; denying it denies the browser request and leaves the web app's typed/text fallback usable.

The guided session requests video first. Only after the camera settles does it ask the voice bridge to start, so first-use Android CAMERA and RECORD_AUDIO sheets are sequential and the session is not dismissed while either sheet is open. Cancelling or leaving while RECORD_AUDIO is pending marks the request cancelled, so a later grant does not start a microphone after the session has ended. The shutdown hook is in `onStop`, not `onPause`: an Android runtime permission sheet only pauses the activity, and dispatching `pagehide` there would invalidate the pending camera request before the user answers. Real backgrounding still reaches `onStop`, dispatches `pagehide`, pauses the WebView and stops any live track. The web overlay also stops on capture, Close, Text only, Escape, visibility change and track end. On resume the camera does not restart automatically.

### Back

`onBackPressed` first asks the page's `window.__mementoHandleBack()` hook. An open camera live/review dialog consumes Back, closes itself and releases its stream before history navigation. If no overlay handles it, `WebView.canGoBack()` goes back; otherwise the activity finishes. Predictive back is disabled in the manifest so this explicit behavior is used on Android 13/14. The web overlay also has a visible Close button and Escape handling, and uses a native `<dialog>` plus an explicit Tab/Shift-Tab trap and restored trigger focus.

### Voice

Speak is explicit and offline. The bridge exposes only `checkSupport`, `startListening`, `stopListening` and `cancelListening` to the bundled page. It never creates a generic `SpeechRecognizer` and never calls a cloud recognizer or a model-download intent.

1. On Android 12+ with `SpeechRecognizer.isOnDeviceRecognitionAvailable`, Memento creates an on-device recognizer and requests `en-GB`.
2. On Android 13+ `checkRecognitionSupport` distinguishes an installed English model from pending, downloadable and missing. Only installed English enables the native path. Pending/downloadable/missing is reported truthfully and never downloaded.
3. If native English is unavailable, or native recognition reports a language error, Memento uses the bundled Vosk small English (US acoustic) model. `en-GB` therefore uses an English acoustic fallback, labelled as such in the UI.
4. If the bundled model cannot load, the web app shows the error and typed commands remain usable.

The 68 MB uncompressed Vosk model (`vosk-model-small-en-us-0.15`, 14 files) is copied once from APK assets into the app's private files directory. `com.alphacephei:vosk-android:0.3.75` and `net.java.dev.jna:jna:5.18.1` provide the engine; all are Apache-2.0 (JNA is dual Apache-2.0/LGPL-2.1). See `THIRD_PARTY_NOTICES.md`. Audio is processed in memory by `SpeechService`; Memento does not write audio to disk or send it anywhere. The 15-second limit, Stop, Cancel, Back, true backgrounding and activity destruction all stop and release the service. In the guided Teach session, the transcript is parsed only as an editable place-name suggestion; it never executes a command or saves a place. The transcript is editable text and still needs the ordinary Run and confirmation flow in the command box.

## Verification performed

The runtime in this task is an `aarch64` Linux sandbox with no `/dev/kvm`, no Android emulator package and no attached ADB device. The APK was therefore compiled and statically verified, but **it was not installed or exercised on a real phone or emulator**. Browser camera, Places and cover behavior was tested separately with Chromium's synthetic video source.

Static checks performed:

- `assembleDebug` completed successfully with JDK 17, AGP 8.7.3 and SDK 34.
- `apksigner verify --print-certs` reports a valid APK Signature Scheme v2 signature and one `Android Debug` signer.
- `aapt dump badging` reports package `com.memento.local`, versionName `1.1.0`, minSdk 26, targetSdk 34 and launchable activity `com.memento.local.MainActivity`.
- `aapt dump permissions` reports `android.permission.CAMERA` and `android.permission.RECORD_AUDIO`; there is no `INTERNET` permission.
- The APK contains `assets/www/index.html`, the production JS/CSS, favicon, both bundled WebP scenes and the Vosk model directory.
- `:app:testDebugUnitTest` passes the asset-route regression tests for the slash-stripped `/app` path.

The final APK SHA-256 and debug certificate digest are reported with the delivered artifact.

## Known limits

- No physical-device camera, runtime-permission dialog, offline speech or Android Back test was possible on this host.
- Debug signing is for installation and demo use, not Play Store distribution.
- Android WebView version varies by device; the wrapper needs a WebView with `getUserMedia` and `WebViewAssetLoader` support (normal on Android 8+ with an updated WebView).
- The app has no import/export bridge; the web Privacy Centre's JSON download stays inside the WebView's app-private storage/download handling.
