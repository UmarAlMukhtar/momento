# Memento

**Remember your world. Without recording your life.**

Memento is a privacy-first spatial memory assistant built for TechX CogniCraft 2026. It helps people — especially neurodivergent people with cognitive or executive-function difficulties — keep track of where everyday objects were last placed. Teach it a room, tell it where your keys are, and ask later. Everything stays in your browser.

The redesigned interface uses a persistent, familiar mobile shell with a top-left wordmark, a labelled Search shortcut and four safe-area tabs. At 900 px and wider it becomes a full-width editorial site with a horizontal header, a far-right Search action, split hero and functional workspace. The bundled photograph of silver keys on a cobalt notebook and pale oak is captioned “Example placement · Keys on a study table”; it appears only in the empty state and is not a saved memory or live view. Returning users see their real recent placements in that space instead.

![Memento desktop home](screenshots/redesign-desktop.png)

## What it does

The primary flow is **Teach → Remember → Recall**. You can register hierarchical places such as *Home → Bedroom → Study Table*, save an object with aliases and a note, and ask “Where are my keys?” in plain language. Memento answers with the most recent **confirmed** placement, its timestamp and how it was recorded. It is explicit that this is a memory, not a live location.

The **Memory Library** lets you search, inspect placement histories, correct mistakes, and delete individual placements, objects or whole places. The **Privacy Centre** explains the storage model honestly, counts what is stored, exports a local JSON copy and can permanently clear everything.

A confirmed placement can optionally include one **photo context** still. The camera stays off until you tap, shows a live preview, captures one frame, stops every track immediately, and asks you to review, retake, cancel or use it. A cancelled or retaken photo is not saved. Recall and history show the saved still labelled “User-confirmed photo”, with an explicit note that it is not object recognition and not a live or present-day view.

A deterministic **command box** understands four kinds of sentence — “This is my bedroom.”, “Remember my keys are on the study table.”, “Where are my keys?” and “Forget my keys.” — and every action also has a conventional form. Missing or ambiguous information produces a question, never a guess.

The command box can also accept an explicitly started voice recording of up to 15 seconds. The transcript is editable text in the normal command box and never runs or saves itself. A spoken Remember command uses the same review card, where you can optionally attach the existing photo context, and one confirmation saves the placement.

## Privacy

Memento has no remote backend, account or cloud database; all memories and photos live in this browser’s IndexedDB. There is no telemetry, analytics or external AI. The camera is optional and stays off until you deliberately tap **Add a photo**; it is used for one still only, never continuously, and the bounded JPEG is stored inside the confirmed placement. Voice is optional and starts only after you tap **Speak a command**. Its short WebM/Opus recording goes only to an optional same-origin loopback runner on this computer, which decodes it in memory and transcribes it with faster-whisper from a local model directory. There is no cloud speech, Web Speech fallback, always-listening mode or audio/transcript storage. Photos and audio are never uploaded to a remote service.

Two limits are stated plainly in the app: browser-local storage is **not encrypted by Memento**, and clearing browser data can erase every memory. The Privacy Centre offers a JSON download for your own records. (Importing a backup is not implemented in Phase 1.)

## Tech stack

React 18, TypeScript, Tailwind CSS 3, IndexedDB, React Router and Vite. The memory engine is plain TypeScript with no React or network dependency, and Vitest covers it with unit, integration and IndexedDB persistence tests. The optional voice runner is Python 3.12 with faster-whisper 1.2.1, CTranslate2 4.9.2, PyAV 19.1 and NumPy; it binds to `127.0.0.1` only.

## Run locally

Requirements: Node.js 20 or newer and npm. Typed commands, forms, camera context and the static build work without Python. Voice additionally needs Python 3.12, the packages in `requirements-voice.txt`, and an existing local faster-whisper-base model directory.

```bash
npm install
npm run dev
```

Open <http://localhost:3000>. The app starts empty; begin on **Teach**. On a Vite preview or hosted page, voice reports that the local runner is unavailable and typed commands remain usable.

Other commands:

```bash
npm test          # engine, parser, photo bounds, camera/voice helpers and IndexedDB tests (Vitest)
npm run typecheck # TypeScript project check
npm run build     # production build into dist/
npm run preview   # serve the production build on port 3000
npm run test:responsive # 320/390/tablet/900/desktop layouts, focus, motion and camera presentation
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

`scripts/acceptance.mjs` drives the production build through all twelve acceptance steps, the command interface and the optional camera flow, using Playwright and the system Chromium. `scripts/voice-acceptance.mjs` adds the opt-in recording lifecycle, editable transcript, spoken placement with photo context, denied microphone and missing-runner fallbacks, using a mocked same-origin transcription endpoint. `scripts/responsive-acceptance.mjs` checks 320, 390, 768, 900 and 1440 px layouts, navigation, target sizes, focus visibility, reduced motion and the dark camera review. All use Chromium's fake media devices: they are synthetic sensor evidence, not proof from a physical camera or microphone.

```bash
npm run build
npx vite preview --host 127.0.0.1 --port 4173 &
CHROME_PATH=/usr/bin/chromium BASE_URL=http://127.0.0.1:4173 npm run test:e2e
```

`CHROME_PATH` is optional; the script defaults to `/usr/bin/chromium`. Screenshots are written to `screenshots/`. The redesign runs passed 52 of 52 main acceptance checks, 15 of 15 voice checks and 77 of 77 responsive checks against fresh browser profiles, 70 Vitest checks in 8 files, 10 Python decoder/endpoint checks, and 45 of 45 production audit checks; see [DEVELOPMENT.md](DEVELOPMENT.md) for the results and the real-versus-synthetic evidence distinction.

## Project structure

```
src/engine/     Deterministic domain layer (types, parser, matching, engine, search)
src/storage/    Repository interface, in-memory test double, IndexedDB implementation
src/state/      React context that loads data and exposes engine actions
src/components/ Reusable accessible UI (dialogs, fields, location picker, photo context, recall answer)
src/pages/      Home, Teach, Remember, Recall, Library, object/location detail, Command, Privacy
scripts/        Browser acceptance tests (main, voice and responsive)
tests/          Python decoder and loopback endpoint tests
local_voice_server.py  Static app + bounded local transcription endpoint
serve.mjs       Dependency-free static fallback server (camera only, no voice)
```

## Documentation

- [architecture.md](architecture.md) — system design, data model, recall algorithm, design direction, Phase 2 integration points.
- [requirements.md](requirements.md) — Phase 1 product requirements and constraints.
- [DESIGN.md](DESIGN.md) — porcelain/cobalt tokens, responsive shell, components, states and cited design rationales.
- [DEVELOPMENT.md](DEVELOPMENT.md) — implemented functionality, test results, limitations and Phase 2 notes.
- [PHASE2.md](PHASE2.md) — integration architecture for local Qwen3-VL vision and further speech work (design).
