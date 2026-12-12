# Memento for Android

The Android app uses native Java views, Camera2 for optional stills, and SQLite for its memory library. You can open a session from the app and use either the keyboard or on-device voice. Recall reports the most recent confirmed placement with its time and any saved photo.

## Build and install

| Requirement | Value |
| --- | --- |
| Application ID | `com.memento.local` |
| Version | `2.0.0` (version code 3) |
| Minimum Android | Android 8.0 (API 26) |
| Compile and target SDK | API 34 |
| APK architecture | ARM64 (`arm64-v8a`) |
| Build tools | JDK 17, Android SDK Platform 34 and Build Tools 34.0.0 |
| Gradle | Wrapper 8.10.2, Android Gradle Plugin 8.7.3 |

Set `JAVA_HOME` and `ANDROID_HOME` to your JDK and SDK locations. From this directory, run the tests and assemble the debug APK.

```bash
bash ./gradlew testDebugUnitTest assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Use `adb install -r` to update an existing installation with the same application ID and signing key. Preserve the existing installation if you need its memories and have a different signing key.

## Permissions and local storage

- **Camera** opens the viewfinder. Review and confirm a still to store it with a place or placement.
- **Microphone** enables voice. Memento uses Android's on-device English recognition when available and otherwise uses the bundled Vosk Small English model. The keyboard works if microphone permission is denied.
- **Notifications** support the ongoing Pause and Stop controls for the optional microphone foreground service on Android 13 and newer. Wake listening is opt-in and stops when you turn it off. It does not restart at boot.

The app keeps memory records and any approved photos in app-private storage. The manifest has no Internet permission and disables OS backup. A consent-gated import is offered when the app detects the earlier Android wrapper's local WebView database. The browser companion has its own library.

## Try the demo on a phone

1. Open a session from Memento. Say “This is my study table.” Choose a parent if prompted and verify that Study Table appears. Optionally confirm a still for its cover. Close the session.
2. Open a second session. Select Study Table as the active place, then say or type “Keys here.” An unambiguous command saves the placement immediately. If the active place has expired, Nova asks which place you mean. Check the saved placement and close the session.
3. Open a third session and ask “Where are my keys?” Check that the answer shows the study table and the saved time. Restart and verify the record still appears in the library.
4. Deny camera and microphone permissions and repeat the flow using text. If testing voice, check that switching to typing, cancelling, and leaving the app release the microphone.

## Assistant integration status

Use the in-app entry point for the demo. Nova's optional wake-name service and Android's default assistant integration are under development. The Android voice interaction descriptor still needs an `android:recognitionService` entry for the system role. The full three-session hands-free flow still needs verification on a physical phone. Android's ordinary unlock is required before accessing the camera or memories from a locked device.

See the [third-party notices](../THIRD_PARTY_NOTICES.md) for the bundled speech model and libraries.
