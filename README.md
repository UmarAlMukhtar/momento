# Memento

Memento helps you remember where you left everyday objects. Use voice or text to teach **Nova** a place, save an item there, and ask about it later. Built for TechX CogniCraft 2026.

[Download the Android preview](https://github.com/UmarAlMukhtar/momento/releases/download/v2.0.9-preview.1/Memento-Android-2.0.9.apk) · [Release notes and checksum](https://github.com/UmarAlMukhtar/momento/releases/tag/v2.0.9-preview.1) · [Memento website](https://memento-nvhrjt3g.manus.space)

![Demo preview showing keys on a study table and the time of the saved placement](screenshots/memento-preview.jpg)

## Try it with your keys

On first launch, keep **Nova** or choose your own assistant name. Set up the camera and microphone if you want a voice session with a viewfinder. To open sessions by voice, tap **Enable hands-free wake** and allow notifications when Android asks. You can also choose **Continue with typing**.

With hands-free wake enabled, start each step by saying “Hey Nova” from the unlocked Memento home screen. Wait for the viewfinder to show **Listening**, then say the command. Let Nova respond, then say “OK, bye Nova” to close the session.

| Step | What you say | What Nova does |
| --- | --- | --- |
| Teach | “This is my chair,” then “This is my workspace.” | Learns each view when you hold the camera steady and teach the place by name. Wait for “Visual cue saved” after each place before moving on. |
| Remember | “Keys here.” | Offers a confident visual match for you to confirm. If the view is unclear, asks which place you mean. |
| Recall | “Where are my keys?” | Reports the latest confirmed placement and when it was saved. Displays any photo you approved for that placement. |

Teach the same place from a second angle to help Nova recognize both views. Visual cues saved in 2.0.2 still work. If a place has no visual cue, teach it once with the camera on.

Say “yes” to confirm a correct suggestion, or “no” or “I don't know” to cancel. You can also choose a place in the viewfinder or name it directly, as in “I left my keys on my chair.” Tap a recall answer to see the full record.

Confirmed places, item locations, approved photos, and placement history stay available across sessions. If you move the keys, tell Nova their new location. When no record exists, Memento tells you it has no saved location.

## Android

The native Android app uses Java, Camera2, and SQLite. You can recall items by name or alias and inspect or delete saved memories.

Use **Talk to Nova** or **Type** to start a session manually. You can give as many commands as you like in one session. If silence stops the mic, tap the globe to resume. To try the experimental voice interruption, say “Nova” by itself during a reply and wait for **Listening** before giving the next command.

For hands-free opening from other apps, enable wake listening and select Memento under **Settings → Choose Android assistant**. Cross-app and lock-screen wake are experimental. Unlock the phone to access the camera and memories. See the [Android build guide](android/README.md).

See how wake-to-camera time is measured in the [wake benchmark](docs/wake-benchmark.md).

Install JDK 17 and Android SDK Platform 34, then build from a checkout. The package targets ARM64 Android devices running Android 8.0 or newer.

```bash
cd android
bash ./gradlew testDebugUnitTest assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Privacy

Android memories and confirmed photos live in app-private storage. The Android manifest omits Internet access and disables Android backup. Voice uses the platform's on-device recognizer when available, with a bundled Vosk English model as a fallback. Audio is processed on the device. Camera and microphone access require runtime permission. A photo is kept only after confirmation.

Visual matching keeps only numerical descriptions on the device. It keeps no camera frames for matching. Deleting a place removes its descriptions, and exports omit them.

If an earlier Android installation has WebView records, the native app offers a one-time import with consent. An in-place update requires the signing key used by the existing installation.

## Download website

The site presents Memento on one responsive page. The two actions open this repository and download a signed Android preview from GitHub Releases. The page does not access the camera, microphone, or browser memory library.

Use Node.js 20 or newer to run it locally.

```bash
npm ci
npm run dev -- --host 127.0.0.1
```

Open <http://127.0.0.1:3000/>. For a static deployment, run `npm run build` and serve the contents of `dist/`. To preview the build locally, run `node serve.mjs` and open <http://127.0.0.1:8080/>.

## Checks and project history

- Run the [Android build and unit tests](android/README.md) from the Android project directory.
- Run `npm test` and `npm run build` from the repository root for the TypeScript tests and website build.
- The [earlier browser prototype](https://github.com/UmarAlMukhtar/momento/tree/5f55c9f) includes its own IndexedDB library, camera capture and optional loopback speech server. Its development notes and browser acceptance scripts describe that version.
- See the [third-party notices](THIRD_PARTY_NOTICES.md) for the offline model and speech libraries.
