# Memento

**Remember your world. Without recording your life.**

Memento is a privacy-first, mobile-first spatial memory assistant built for TechX CogniCraft 2026. It helps people — especially neurodivergent people with cognitive or executive-function difficulties — keep track of where everyday objects were last placed. Teach it a room, tell it where your keys are, and ask later. Everything stays in your browser.

![Memento home screen](screenshots/home-mobile.png)

## What it does

The primary flow is **Teach → Remember → Recall**. You can register hierarchical places such as *Home → Bedroom → Study Table*, save an object with aliases and a note, and ask “Where are my keys?” in plain language. Memento answers with the most recent **confirmed** placement, its timestamp and how it was recorded. It is explicit that this is a memory, not a live location.

The **Memory Library** lets you search, inspect placement histories, correct mistakes, and delete individual placements, objects or whole places. The **Privacy Centre** explains the storage model honestly, counts what is stored, exports a local JSON copy and can permanently clear everything.

A deterministic **command box** understands four kinds of sentence — “This is my bedroom.”, “Remember my keys are on the study table.”, “Where are my keys?” and “Forget my keys.” — and every action also has a conventional form. Missing or ambiguous information produces a question, never a guess.

## Privacy

Memento has no backend. The project is configured with no server and no database; all memories live in this browser’s IndexedDB. There is no telemetry, analytics, external AI, camera or microphone access, and no image or audio storage in this version.

Two limits are stated plainly in the app: browser-local storage is **not encrypted by Memento**, and clearing browser data can erase every memory. The Privacy Centre offers a JSON download for your own records. (Importing a backup is not implemented in Phase 1.)

## Tech stack

React 18, TypeScript, Tailwind CSS 3, IndexedDB, React Router and Vite. The memory engine is plain TypeScript with no React or network dependency, and Vitest covers it with unit, integration and IndexedDB persistence tests.

## Run locally

Requirements: Node.js 20 or newer, npm.

```bash
npm install
npm run dev
```

Open <http://localhost:3000>. The app starts empty; begin on **Teach**.

Other commands:

```bash
npm test          # engine, parser, search and IndexedDB tests (Vitest)
npm run typecheck # TypeScript project check
npm run build     # production build into dist/
npm run preview   # serve the production build on port 3000
```

## Browser acceptance test

`scripts/acceptance.mjs` drives the production build through all twelve acceptance steps, plus the command interface, using Playwright and the system Chromium. It checks persistence after reload, placement history, deletion, unknown-object responses, and inspects every network request and console message.

```bash
npm run build
npx vite preview --host 127.0.0.1 --port 4173 &
CHROME_PATH=/usr/bin/chromium BASE_URL=http://127.0.0.1:4173 npm run test:e2e
```

`CHROME_PATH` is optional; the script defaults to `/usr/bin/chromium`. Screenshots are written to `screenshots/`. The last run passed 23 of 23 checks against a fresh browser profile; see [DEVELOPMENT.md](DEVELOPMENT.md) for the results and the network audit.

## Project structure

```
src/engine/     Deterministic domain layer (types, parser, matching, engine, search)
src/storage/    Repository interface, in-memory test double, IndexedDB implementation
src/state/      React context that loads data and exposes engine actions
src/components/ Reusable accessible UI (dialogs, fields, location picker, recall answer)
src/pages/      Home, Teach, Remember, Recall, Library, object/location detail, Command, Privacy
scripts/        Browser acceptance test
```

## Documentation

- [architecture.md](architecture.md) — system design, data model, recall algorithm, design direction, Phase 2 integration points.
- [requirements.md](requirements.md) — Phase 1 product requirements and constraints.
- [DEVELOPMENT.md](DEVELOPMENT.md) — implemented functionality, test results, limitations and Phase 2 notes.
- [PHASE2.md](PHASE2.md) — integration architecture for local Qwen3-VL vision and Whisper speech (design only).
