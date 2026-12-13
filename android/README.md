# Memento for Android

The Android app uses native Java views, Camera2 for optional stills, and SQLite for its memory library. You can open a session from the app and use either the keyboard or on-device voice. Recall reports the most recent confirmed placement with its time and any saved photo.

## Build and install

| Requirement | Value |
| --- | --- |
| Application ID | `com.memento.local` |
| Version | `2.0.9` (version code 13) |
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

Confirmed places, item locations, approved photos, and placement history persist across sessions. The 10-minute safeguard applies only to using the last confirmed place for a new command like “Keys here.” After that, name or select a place again when needed. Saved records remain available for recall.

Visual matching stores numerical descriptions on the device without saving the camera frames used to create them. Deleting a place removes its descriptions. Exports omit these descriptions.

## Try the demo on a phone

Keep **Nova** or choose a wake name during setup. Allow the microphone for voice and the camera for the viewfinder. Tap **Enable hands-free wake** if you want to open each session by saying “Hey Nova” from the unlocked Memento home screen. You can make these choices later in settings.

1. Say “Hey Nova” and wait for the viewfinder. Point the camera at your chair, hold it steady, and say “This is my chair.” Wait for “Visual cue saved.” Point at your workspace, let the view settle, then say “This is my workspace.” Wait for “Visual cue saved” again and say “OK, bye Nova” to close.
2. Say “Hey Nova” again. Point at the chair and say “Keys here.” If Nova recognizes the view, it suggests the chair and asks you to confirm. If the view is unclear, Nova asks which place you mean. Say “yes” to a correct suggestion, name the place if asked, or say “no” or “I don't know” to cancel. You can also select a place manually or say “I left my keys on my chair.” Say “OK, bye Nova” to close.
3. Say “Hey Nova” and wait for the viewfinder. Ask “Where are my keys?” Check the saved place and local time. Tap the answer to see the full record. Say “OK, bye Nova.”

To teach a second angle, point the camera at the same place from a different position, repeat its name, and wait for “Visual cue saved.” Nova keeps up to three views from the latest framing plus one previous view when it’s distinct. Visual cues saved in 2.0.2 still work. For a place without a visual cue, teach it once with the camera on.

Tap the amber globe to start or stop listening, the keyboard icon to type, or the camera icon to capture a photo for review. Tap the current place to change it or **×** to close the session. Use the upper-right menu to turn off the camera or mute and unmute replies. Spoken replies use the phone's media volume and require an installed offline English text-to-speech voice.

Open the place dropdown at the top of the viewfinder. The checkmark shows your current place. Select **No place** to clear it, or use the full path to distinguish similar names.

Use **Talk to Nova** to start a voice session manually or **Type** to run the same commands with the keyboard. Restart the app and check that the placement still appears in the memory library.

You can give as many commands as you like in one session. The microphone may stop after silence. Tap the globe to start listening again.

Voice interruption is experimental. In an unlocked voice session, say “Nova” by itself early in the reply, then wait for **Listening**. If speaker playback masks your voice, tap the globe instead. Interrupting by name stops the reply and discards any unanswered follow-up question. Memento ignores commands spoken over the reply, so ask again once **Listening** appears. During a reply, the mic listens locally only for the chosen name. Interruption pauses when the reply contains that name and is unavailable in typing-only sessions.

## Assistant integration status

With wake listening enabled, Memento can open the viewfinder directly from its own unlocked home screen. For hands-free opening outside Memento, turn on **Enable hands-free wake** and use **Settings → Choose Android assistant** to make Memento the system assistant. Android may show a wake notification you can tap if it cannot start an assistant session directly. A locked device requires normal Android unlock before accessing the camera or memories. Cross-app and lock-screen wake are experimental, and the full spoken flow still needs a live handset check.

If the phone is already unlocked and both camera and microphone access are allowed, a clear “Hey Nova” can open the viewfinder while the wake listener finishes verifying the same phrase offline. The mic passes from the wake listener to the voice session once. Other wake names and uncertain matches use regular verification. Measure wake-to-camera time from the end of the phrase to the first fresh camera frame.

To check the handoff after background speech, let the listener reject an unrelated phrase. Say “Hey Nova,” pause briefly, then ask “Where are my keys?” Check that you get one answer. The wake recognizer starts a fresh timing window for each phrase so the previous audio cannot shift where the command begins.

See the [third-party notices](../THIRD_PARTY_NOTICES.md) for the bundled speech model and libraries.
