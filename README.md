# Memento

**Put it down. Find it later.**

Memento is a privacy-first spatial memory assistant built for TechX CogniCraft 2026. It helps people — especially neurodivergent people with cognitive or executive-function difficulties — keep track of where everyday objects were last placed. Teach it a room, tell it where your keys are, and ask later. Everything stays in your browser.

The Caro-inspired interface uses warm charcoal, smoked brown/olive shadows, off-white type and a sparing ember accent. Desktop `/` is a product page built around a large physical phone mockup on a dark wood/photo stage, with one **Open Memento** action. The phone screen and the real `/app` first-run screen share the same passive scene component: a locally bundled example photo, one **Example photo** label, “Teach a place to save your first object.”, and the same action order. It is explicitly illustrative and reads no personal data.

At widths below 900 px, `/` replaces directly with `/app` before paint. `/app` and `/app/*` are the operational mobile-first tool at every size: compact header, labelled Search shortcut, one primary capture action and safe-area Home/Teach/Recall/Library tabs. Returning users see real placements grouped by day, with a thumbnail only when a real user-confirmed photo exists.

![Memento desktop product page](screenshots/caro-landing-1440.png)

## What it does

The primary flow is **Teach → Remember → Recall**. You can register hierarchical places such as *Home → Bedroom → Study Table*, save an object with aliases and a note, and ask “Where are my keys?” in plain language. Memento answers with the most recent **confirmed** placement, its timestamp and how it was recorded. It is explicit that this is a memory, not a live location.

The **Memory Library** lets you search, inspect placement histories, correct mistakes, and delete individual placements, objects or whole places. The **Privacy Centre** explains the storage model honestly, counts what is stored, exports a local JSON copy and can permanently clear everything.

A confirmed placement can optionally include one **photo context** still. The camera stays off until you tap, shows a live preview, captures one frame, stops every track immediately, and asks you to review, retake, cancel or use it. A cancelled or retaken photo is not saved. Recall and history show the saved still labelled “User-confirmed photo”, with an explicit note that it is not object recognition and not a live or present-day view.

A deterministic **command box** understands four kinds of sentence — “This is my bedroom.”, “Remember my keys are on the study table.”, “Where are my keys?” and “Forget my keys.” — and every action also has a conventional form. Missing or ambiguous information produces a question, never a guess.

The command box can also accept an explicitly started voice recording of up to 15 seconds. The transcript is editable text in the normal command box and never runs or saves itself. A spoken Remember command uses the same review card, where you can optionally attach the existing photo context, and one confirmation saves the placement.

## Privacy

Memento has no remote backend, account or cloud database; all memories, placement photos and optional place covers live in this browser’s IndexedDB. There is no telemetry, analytics or external AI. The camera is optional and stays off until you deliberately tap **Add a photo** or **Add a cover photo**; it is used for one still only, never continuously, and the bounded JPEG is stored inside the confirmed placement or place cover. Voice is optional and starts only after you tap **Speak a command**. Its short WebM/Opus recording goes only to an optional same-origin loopback runner on this computer, which decodes it in memory and transcribes it with faster-whisper from a local model directory. There is no cloud speech, Web Speech fallback, always-listening mode or audio/transcript storage. Photos and audio are never uploaded to a remote service.

Two limits are stated plainly in the app: browser-local storage is **not encrypted by Memento**, and clearing browser data can erase every memory. The Privacy Centre offers a JSON download for your own records. (Importing a backup is not implemented in Phase 1.)

## Tech stack

React 18, TypeScript, Tailwind CSS 3, IndexedDB, React Router and Vite. The memory engine is plain TypeScript with no React or network dependency, and Vitest covers it with unit, integration and IndexedDB persistence tests. The optional voice runner is Python 3.12 with faster-whisper 1.2.1, CTranslate2 4.9.2, PyAV 19.1 and NumPy; it binds to `127.0.0.1` only.

## Run locally

Requirements: Node.js 20 or newer and npm. Typed commands, forms, camera context and the static build work without Python. Voice additionally needs Python 3.12, the packages in `requirements-voice.txt`, and an existing local faster-whisper-base model directory.

```bash
npm install
npm run dev
```

Open <http://localhost:3000>. On desktop, `/` is the product page; **Open Memento** enters `/app`. On a phone, `/` replaces with `/app`. The app starts empty; begin on **Teach**. On a Vite preview or hosted page, voice reports that the local runner is unavailable and typed commands remain usable.

Other commands:

```bash
npm test          # engine, parser, photo bounds, camera/voice helpers and IndexedDB tests (Vitest)
npm run typecheck # TypeScript project check
npm run build     # production build into dist/
npm run preview   # serve the production build on port 3000
npm run test:responsive # 320/390/tablet/900/desktop layouts, focus, motion and camera presentation
npm run test:mobile     # 390px viewfinder + Places contact sheet + place cover lifecycle
```

For a production build without Vite or Python, `node serve.mjs` serves `dist/`
at <http://127.0.0.1:8080> with camera support and microphone disabled.

## Local voice runner

The production app must be served by the loopback runner for voice. It serves `dist/` and the bounded endpoint on the same origin, binds only `127.0.0.1`, and does not download model weights.

```bash
python3 -m pip install -r requirements-voice.txt
npm run build
python3 local_voice_server.py --model-dir /path/to/faster-whisper-base --port 8080
```

Open <http://127.0.0.1:8080>. Point `--model-dir` at an existing faster-whisper-base directory containing `model.bin` and its tokenizer/config files. The runner reports model loading through `/api/voice/status`; until it is ready, the UI explains that voice is unavailable and typed commands still work. The endpoint accepts only same-origin loopback POSTs with a bounded WebM/Opus body, checks Host and Origin, decodes with `av.open(BytesIO(...))`, resamples to mono 16 kHz float32, and passes the array to `WhisperModel.transcribe` with `local_files_only=True`. Audio and transcripts are never logged or written to disk.

## Browser acceptance test

`scripts/acceptance.mjs` drives the production build through the twelve acceptance steps, the command interface, URL privacy and the optional camera flow, using Playwright and the system Chromium. `scripts/voice-acceptance.mjs` adds the opt-in recording lifecycle, editable transcript, spoken placement with photo context, denied microphone and missing-runner fallbacks, using a mocked same-origin transcription endpoint. `scripts/responsive-acceptance.mjs` checks the mobile `/` → `/app` replace, 320/390/768/900/1440 layouts, shared mockup/app scene, targets, focus, reduced motion and route captures. All media runs use Chromium's fake devices: they are synthetic sensor evidence, not proof from a physical camera or microphone.

```bash
npm run build
npx vite preview --host 127.0.0.1 --port 4173 &
CHROME_PATH=/usr/bin/chromium BASE_URL=http://127.0.0.1:4173 npm run test:e2e
```

`CHROME_PATH` is optional; the script defaults to `/usr/bin/chromium`. Screenshots are written to `screenshots/`. The final runs passed 54 of 54 main acceptance checks, 19 of 19 mobile design checks, 15 of 15 voice checks and 81 of 81 responsive checks against fresh browser profiles, 79 Vitest checks in 9 files, and 10 Python decoder/endpoint checks; see [DEVELOPMENT.md](DEVELOPMENT.md) for the exact totals and the real-versus-synthetic evidence distinction.

## Android APK

The installable debug/demo APK and complete Gradle source are in [`android/`](android/README.md). The wrapper bundles this exact production build in `android/app/src/main/assets/www`, launches `/app` at all widths from the secure app-local origin `https://appassets.androidplatform.net`, keeps IndexedDB in private per-install storage, requests camera permission only after an explicit Add photo/cover tap, and has no `INTERNET` permission. Android voice is explicitly unavailable and typed commands remain usable.

```bash
cd android
JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

This sandbox has no KVM, emulator package or attached ADB device, so the APK was compiled and statically verified but not installed on a physical phone or emulator. That limitation is reported explicitly in the Android README.

## Project structure

```
src/engine/     Deterministic domain layer (types, parser, matching, engine, search)
src/storage/    Repository interface, in-memory test double, IndexedDB implementation
src/state/      React context that loads data and exposes engine actions
src/components/ Reusable accessible UI (shared EmptyMemoryScene, dialogs, fields, location picker, photo context, recall answer)
src/pages/      Landing product page plus Home, Teach, Remember, Recall, Library, object/location detail, Command, Privacy
scripts/        Browser acceptance tests (main, mobile design, voice and responsive)
android/        Complete Gradle WebView wrapper, bundled assets and build instructions
tests/          Python decoder and loopback endpoint tests
local_voice_server.py  Static app + bounded local transcription endpoint
serve.mjs       Dependency-free static fallback server (camera only, no voice)
```

## Documentation

- [architecture.md](architecture.md) — system design, data model, recall algorithm, design direction, Phase 2 integration points.
- [requirements.md](requirements.md) — Phase 1 product requirements and constraints.
- [DESIGN.md](DESIGN.md) — actual Caro/Nikon references, warm tokens, shared mockup/app scene, before/after, responsive behavior and privacy.
- [DEVELOPMENT.md](DEVELOPMENT.md) — implemented functionality, test results, limitations and Phase 2 notes.
- [PHASE2.md](PHASE2.md) — integration architecture for local Qwen3-VL vision and further speech work (design).
