# Memento — Architecture

## Product in one line

Memento is a privacy-first spatial memory assistant for neurodivergent users: teach places, remember object placements with confirmation, and recall the most recent confirmed location — with everything stored locally in the browser.

Tagline: **Remember your world. Without recording your life.**

## System shape

Memento is a client-first React application with no remote backend, database or managed storage. Vite builds plain HTML, CSS and JavaScript; IndexedDB is the only persistence layer for memories and photos. An optional Python process, bound to `127.0.0.1`, can serve that static build and transcribe one explicitly started voice recording in memory. It is not a cloud service and does not store memories or audio.

```
src/
  engine/            Domain layer — no React, no DOM, no network
    types.ts         Locations, objects, placements, recall results, errors
    text.ts          Normalization, light singularization, fuzzy scoring
    parser.ts        Deterministic command grammar (teach/remember/recall/forget)
    locations.ts     Hierarchy traversal: paths, descendants, latest placements
    engine.ts        MemoryEngine — the only mutation and recall authority
    search.ts        Local library search
  storage/
    repository.ts    MemoryRepository interface + in-memory implementation
    indexedDb.ts     Browser IndexedDB implementation (single local store)
  state/
    MemoryProvider.tsx  React context: loads data, exposes engine actions, refreshes
  components/        Reusable, accessible presentation components
  pages/             Route-level screens
  lib/time.ts        Locale-aware timestamp formatting
```

### Dependency direction

Pages → provider → engine → repository → IndexedDB.

The engine imports only domain modules and the repository interface. It never imports React, the DOM, or anything network-related. This keeps the memory logic testable in Node and reusable by future camera/vision/voice integrations.

### Mutation flow

Every mutation follows the same path:

1. UI collects a draft (form or parsed command).
2. The UI asks for explicit confirmation where required (placements, destructive deletes).
3. `MemoryEngine` reads the current snapshot, validates, mutates and writes it back through `MemoryRepository`.
4. The provider reloads the snapshot and re-renders.
5. A local toast or inline message confirms the outcome.

Mutations are serialized inside the engine with a promise queue so two fast taps cannot interleave writes.

### Data model

```ts
Location  { id, name, kind, parentId | null, createdAt, updatedAt }
Object    { id, name, aliases[], createdAt, updatedAt }
Placement { id, objectId, locationId, note, recordedAt, provenance }
```

- `parentId` forms the place hierarchy (`Home → Bedroom → Study Table`).
- Placements are append-only by design; a correction edits an existing record, and a move adds a new record, preserving history.
- `provenance` records whether a placement came from the form or the command box.
- No images, audio, coordinates or device identifiers are stored.

### Recall algorithm (deterministic)

1. Parse the question into an object phrase (`parseCommand`).
2. Normalize the phrase and compare it against every object name and alias using:
   - exact normalized match (score 1.0),
   - whole-word containment, e.g. “blue notebook” vs “notebook” (0.8),
   - one-character typo on single words of five or more letters (0.6).
3. If the best score is shared by more than one object, return `ambiguous` with candidates; never pick silently.
4. If nothing scores, return `unknown` and say so.
5. Otherwise sort placements by `recordedAt` descending (insertion order breaks ties) and return the newest one with its location path, note, timestamp and provenance.

The answer always states that this is the last confirmed placement, not a live location.

### Command grammar

The parser is a fixed set of regular expressions, not a model:

- **Teach:** “This is my bedroom.”, “Teach me that this is the kitchen”, “Add location Top Drawer”
- **Remember:** “Remember my keys are on the study table.”, “My passport is in the top drawer”, “Keys, here.”, “Put my wallet on the desk”
- **Recall:** “Where are my keys?”, “Where’s my passport?”, “Where did I put my wallet?”, “Find my headphones”
- **Forget:** “Forget my keys.”, “Delete my keys from memory”

Ambiguous or incomplete commands produce a follow-up request. Nothing is guessed.

### Privacy architecture

- No remote backend service or managed database is configured. The optional local voice runner is a loopback-only process shipped with the standalone package; it serves `dist/` and the bounded transcription endpoint.
- No analytics, telemetry, fonts, scripts or AI endpoints are loaded; the page depends only on its own bundled assets.
- The app never calls `getUserMedia`, `getDisplayMedia`, `MediaRecorder`, `navigator.geolocation`, `fetch`, `XMLHttpRequest`, `WebSocket` or `sendBeacon`.
- Personal content is never written to `console`.
- The Privacy Centre explains IndexedDB limits honestly: data is not encrypted by Memento, and clearing browser data removes it.

## Design direction

**Design movement:** Warm modern editorial — the calm of a well-set notebook, not a dashboard.

**Core principles**

1. One clear decision per screen; the three primary actions are always Teach, Remember and Recall.
2. Memory, not surveillance: language and visuals always distinguish a recorded placement from a live location.
3. Large targets, generous whitespace and restrained decoration reduce executive load.
4. Every state is inspectable and reversible until the user explicitly confirms a deletion.

**Color philosophy**

Warm off-white paper (`#F7F4EE`) and raised cream (`#FFFDF9`) reduce glare and feel domestic rather than clinical. Charcoal ink (`#23231F`) carries strong contrast without pure black. Muted teal (`#2F6159`) is the single accent: trust, calm and a quiet signal for primary actions. Clay (`#A8543C`) appears only for destructive actions. No gradients, glass or neon.

**Layout paradigm**

A mobile-first single column with a persistent three-item bottom bar (Home, Library, Privacy) and a slim header. Primary screens use a two-column editorial split on desktop (task on the left, guidance on the right) instead of a dense dashboard. Cards sit on paper with hairline borders and one soft shadow.

**Signature elements**

1. The teal ring-and-pin mark, used as logo, favicon and icon motif.
2. Place paths written with arrows (`Bedroom → Study Table`) as the primary spatial language.
3. A parchment-toned “memory, not a live location” notice on every recall answer.

**Interaction philosophy**

Nothing personal is saved without a review step. Destructive actions use a distinct clay treatment and name exactly what will be removed. Missing information produces a question, never a guess. Forms exist for every command.

**Animation**

Almost none. 150 ms color transitions on buttons and links; no entrance animations, parallax or auto-advancing content. `prefers-reduced-motion` disables transitions.

**Typography system**

Display: Iowan Old Style / Palatino / Georgia serif for headings and place names, giving a printed, human feel. Body: system sans (Inter where available) for clarity at small sizes. Eyebrows: 12 px uppercase with wide tracking. Base body 16 px, line height 1.6.

**Brand essence**

A private memory companion for people who lose track of everyday objects; different because it remembers only what you confirm and never watches you. Personality: calm, honest, precise.

**Brand voice**

Plain, reassuring and exact. Never promises certainty it does not have.

- “This is a memory, not a live location.”
- “I don’t have a memory for ‘spectacles’ yet. I won’t guess.”

**Wordmark and logo**

“Memento” set in the display serif with a small teal ring-and-pin mark: a circle of memory above a map pin. The mark doubles as the favicon and project icon.

**Signature brand color**

Memento teal — `#2F6159`.

## Phase 2 integration points

The engine boundary is the integration surface. Camera capture, the local voice transcript, future local vision (Ollama + Qwen3-VL), text-to-speech and photo context all create or consume `LocationDraft` and `RememberDraft` objects and call the same methods the forms call. The implemented capture UIs keep the same rule: an adapter proposes, the user reviews, and only confirmation writes. A future capture UI would:

1. obtain an image locally (never uploaded),
2. propose a place or object name and location,
3. pre-fill a review form,
4. require the same explicit confirmation before `remember()`.

Because recall is deterministic, it keeps working when every AI component is unavailable.
