# Memento for Android

The Android app uses native Java views, Camera2 for optional stills, and SQLite for its memory library. You can open a session from the app and use either the keyboard or on-device voice. Recall reports the most recent confirmed placement with its time and any saved photo.

## Build and install

| Requirement | Value |
| --- | --- |
| Application ID | `com.memento.local` |
| Version | `2.0.1` (version code 5) |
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
- **Microphone** enables voice. Memento uses Android's on-device English recognition when available and otherwise uses the bundled Vosk Small English model. Choose **Continue with typing** to use the same commands without mic or camera access.
- **Notifications** let you pause or stop the optional wake listener. On Android 13 and newer, allow notifications to enable hands-free wake. Wake listening starts only after you opt in and stays off after a phone restart until you enable it again.

The app keeps memory records and any approved photos in app-private storage. The manifest has no Internet permission and disables OS backup. A consent-gated import is offered when the app detects the earlier Android wrapper's local WebView database. The browser companion has its own library.

## Try the demo on a phone

Keep **Nova** or choose a wake name during setup. Allow the microphone for voice and the camera for the viewfinder. Tap **Enable hands-free wake** if you want to open each session by saying “Hey Nova” from the unlocked Memento home screen. You can make these choices later in settings.

1. Say “Hey Nova” and wait for the viewfinder. Say “This is my study table.” Wait for the saved place to appear, then say “OK, bye Nova.”
2. Say “Hey Nova” again. Wait for the viewfinder, then say “Keys here.” Nova can save the placement directly while the confirmed place is active, for up to 10 minutes. If Nova asks “Did you mean keys here?”, answer “yes” or “no.” You can also try “I left my keys here.” If it asks where, answer “Study Table” or say “I don't know” to end the follow-up. Say “OK, bye Nova” to close.
3. Say “Hey Nova” and wait for the viewfinder. Ask “Where are my keys?” Check the saved place and local time. Tap the answer to see the full record. If you captured and approved a photo for that placement, check that it appears. Say “OK, bye Nova.”

Tap the amber globe to start or stop listening, the keyboard icon to type, or the camera icon to capture a photo for review. Tap the current place to change it or **×** to close the session. Use the upper-right menu to turn off the camera or mute and unmute replies. Spoken replies use the phone's media volume and require an installed offline English text-to-speech voice.

Use **Talk to Nova** to start a voice session manually or **Type** to run the same commands with the keyboard. Restart the app and check that the placement still appears in the memory library.

## Assistant integration status

With wake listening enabled, Memento can open the viewfinder directly from its own unlocked home screen. To try wake from another app, use **Settings → Choose Android assistant**. Android may show a wake notification you can tap if it cannot start an assistant session directly. A locked device requires normal Android unlock before accessing the camera or memories. Cross-app and lock-screen wake are experimental, and the full spoken flow still needs a live handset check.

See the [third-party notices](../THIRD_PARTY_NOTICES.md) for the bundled speech model and libraries.
