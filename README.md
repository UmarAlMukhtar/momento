# Memento

Memento helps you remember where you left everyday objects. Use voice or text to teach **Nova** a place, save an item there, and ask about it later. Built for TechX CogniCraft 2026.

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

## Browser companion

The repository also includes a React and TypeScript web app. It keeps a separate library in the current browser's IndexedDB. On desktop, open the [product page preview](screenshots/caro-landing-1440.png) or go directly to `/app`. On narrow screens the product page opens the app automatically. Typed commands and optional camera stills work without a speech server. The browser privacy screen can export a JSON copy. Memento does not encrypt the browser database or import exported JSON. Clearing the site's browser data removes its local records.

With Node.js 20 or newer installed, run the following from the repository root.

```bash
npm ci
npm run dev -- --host 127.0.0.1
```

Open <http://127.0.0.1:3000/app>. For a production build, run `npm run build` and serve `dist/` with `node serve.mjs`.

For browser voice, install the optional Python 3.12 dependencies and pass an existing local faster-whisper-base model directory to the loopback server.

```bash
python3 -m venv .venv
source .venv/bin/activate
python3 -m pip install -r requirements-voice.txt
npm run build
python3 local_voice_server.py --model-dir /path/to/faster-whisper-base --port 8080
```

Open <http://127.0.0.1:8080/app>. The server handles short audio clips in memory. It requires the local model files and does not persist audio or transcripts.

## Checks and documentation

- Run `npm test` and `npm run build` for the web engine and production build. With the optional voice dependencies installed, run `npm run test:python` for the loopback endpoint and decoder.
- Browser acceptance scripts live in `scripts/`. Camera and microphone browser tests use synthetic inputs. See the [browser development notes](DEVELOPMENT.md).
- See the [browser architecture](architecture.md), [design notes](DESIGN.md), and [third-party notices](THIRD_PARTY_NOTICES.md).
