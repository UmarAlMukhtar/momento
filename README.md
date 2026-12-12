# Memento

Memento helps you remember where you left everyday objects. Use voice or text to teach **Nova** a place, save an item there, and ask about it later. Built for TechX CogniCraft 2026.

[Download the Android preview](https://github.com/UmarAlMukhtar/momento/releases/download/v2.0.0-preview.1/Memento-Android-2.0.0.apk) · [Release notes and checksum](https://github.com/UmarAlMukhtar/momento/releases/tag/v2.0.0-preview.1)

![Demo preview showing keys on a study table and the time of the saved placement](screenshots/memento-preview.jpg)

## Try it with your keys

| Step | What you do | What Memento remembers |
| --- | --- | --- |
| Teach | Add a bedroom, then a study table inside it. | Bedroom → Study Table |
| Remember | Choose Study Table as the active place, say “Keys here,” and check the saved placement. | The item, place, time, and any photo you approve |
| Recall | Ask “Where are my keys?” | The most recent confirmed placement, including when it was saved |

If you move the keys, tell Nova their new location. Earlier placements stay in the history. When no record exists, Memento tells you it has no saved location.

## Android

The native Android app uses Java, Camera2, and SQLite. You can recall items by name or alias and inspect or delete saved memories.

**Demo status.** Start a session from inside the app. The preview illustrates the intended experience. Background “Hey Nova” wake and the Android assistant role are experimental. See the [Android build guide](android/README.md).

Install JDK 17 and Android SDK Platform 34, then build from a checkout. The package targets ARM64 Android devices running Android 8.0 or newer.

```bash
cd android
bash ./gradlew testDebugUnitTest assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Privacy

Android memories and confirmed photos live in app-private storage. The Android manifest omits Internet access and disables Android backup. Voice uses the platform's on-device recognizer when available, with a bundled Vosk English model as a fallback. Audio is processed on the device. Camera and microphone access require runtime permission. A photo is kept only after confirmation.

If an earlier Android installation has WebView records, the native app offers a one-time import with consent. An in-place update requires the signing key used by the existing installation.

## Download website

The site presents Memento on one responsive page. The two actions open this repository and download the signed Android preview from GitHub Releases. The page does not access the camera, microphone, or browser memory library.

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
