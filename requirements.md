# Memento — Requirements (Phase 1)

Source: TechX CogniCraft 2026 hackathon brief. No plan.md was supplied; this file is the authoritative product record for Phase 1.

## Vision

A privacy-first spatial memory assistant that helps people — particularly neurodivergent individuals with cognitive or executive-function difficulties — remember where they placed their belongings. Experience: Teach → Remember → Recall → Protect.

## Functional requirements

### 1. Teach environment
- Register rooms, landmarks, furniture and containers.
- Support hierarchical locations (e.g. Home → Bedroom → Study Table).
- Rename and delete locations.
- Show the full path of each location.
- Deleting a location must warn exactly what will be removed (descendant places and placements).

### 2. Remember objects
- Register objects with a name and optional aliases.
- Associate an object with a registered location.
- Support a contextual description (e.g. “beside the blue notebook”).
- Require explicit confirmation before a placement is saved.
- Record the timestamp and provenance (form or command).
- Preserve relocation history when an object moves.

### 3. Recall
- Accept natural-language text queries (“Where are my keys?”).
- Return the most recent confirmed placement using deterministic logic.
- Show when and how the location was recorded.
- Never imply that the recorded location is necessarily current.
- Respond honestly when the object is unknown.
- Support aliases and common variations (plural/singular, minor typos).
- Ask which object is meant when a query is ambiguous.

### 4. Memory library
- View registered locations and objects.
- Inspect individual placement histories.
- Search memories.
- Correct a placement (location or note) and edit object names/aliases.
- Delete individual placements, objects (with history) and locations (with descendants).
- Provide a clear-all-data action with confirmation.

### 5. Command interface
- Deterministic parsing of at least:
  - “This is my bedroom.”
  - “Remember my keys are on the study table.”
  - “Where are my keys?”
  - “Forget my keys.”
- Ask for missing information rather than guessing.
- Provide form-based alternatives for every command.
- Destructive commands require confirmation.

## Privacy requirements
- Store personal memory data exclusively in the user’s browser (IndexedDB).
- No telemetry, analytics or external AI requests.
- Camera and microphone access are optional and start only after a deliberate user tap; no continuous camera or always-listening mode. Voice recording is capped at 15 seconds and stops all tracks on stop, timeout, cancel, error, tab hide, navigation or unmount.
- At most one bounded JPEG/WebP still (640 px maximum dimension, 96 KB maximum decoded size) may be stored locally inside a confirmed placement. Photos are never uploaded or analyzed; cancelling leaves no image.
- Voice audio is sent only to an optional same-origin loopback runner on the user's computer, processed in memory with a local faster-whisper model directory, and discarded. No cloud speech, browser Web Speech service, telemetry, audio logging, transcript logging or model-weight download is permitted. Transcripts are editable input and never auto-run or auto-save.
- Do not claim encryption or complete security.
- Explain that clearing browser data may remove memories.
- Provide genuine deletion (individual and clear-all).
- Personal memory content must never appear in application logs or external requests.

## UI and design requirements
- Mobile-first, responsive layout.
- Warm off-white background, dark charcoal typography, muted teal accents.
- Clear hierarchy, generous whitespace, large touch targets, minimal cognitive load.
- Accessible contrast, keyboard navigation and semantic labels.
- No excessive animation, gradients, glassmorphism or cluttered dashboards.
- Three prominent primary actions: Teach, Remember, Recall.
- Secondary screens: Memory Library and Privacy Centre.
- Design must leave room for camera and voice in Phase 2.
- No non-functional buttons and no simulated AI responses.

## Architecture requirements
- React, TypeScript, Tailwind CSS, IndexedDB.
- Memory engine independent of the presentation layer.
- Deterministic engine remains functional without any AI component.
- Use getUserMedia only for the opt-in, bounded photo-context still and the opt-in, bounded voice recording. Prepare clean integration points for Ollama + Qwen3-VL, text-to-speech, object identification and live guidance without implementing them. Keep the deterministic parser and typed commands fully usable without any local runner.

## Acceptance tests (must run on persisted data)
1. Register Bedroom.
2. Register Study Table under Bedroom.
3. Record Keys on Study Table.
4. Ask “Where are my keys?”
5. Verify location, timestamp and provenance.
6. Register another location and move Keys there.
7. Verify recall returns the latest placement.
8. Inspect the previous placement history.
9. Refresh the application and verify memories persist.
10. Delete Keys and its placement history.
11. Verify recall returns an unknown-object response.
12. Inspect network requests to verify no personal memory data is transmitted.

## Out of scope for Phase 1
Cognitive bookmarks, departure checklists, continuous surveillance, vector databases, 3D mapping, complex spatial graphs, cloud AI, autonomous voice commands, always-listening capture, automatic object recognition and live present-day verification.
