# Memento Phase 2 — Local Vision and Speech Architecture

Status: design document for the remaining AI work. The optional camera still and the loopback faster-whisper voice command are now implemented in the Phase 1 app; local Qwen3-VL vision, alternative in-browser speech stacks and text-to-speech are not. This document describes how those additions would fit without changing the memory engine's rules, confirmation gate or privacy model.

## 1. Design principle: perception proposes, the human confirms

Phase 2 must not turn Memento into a system that watches and records on its own. The boundary is:

```
Camera / microphone  →  local model adapter  →  structured proposal
                                                        ↓
                                              deterministic resolution
                                                        ↓
                                       editable review screen (human)
                                                        ↓
                                         MemoryEngine (unchanged rules)
```

The model never writes to IndexedDB. It never executes a command. It returns a proposal that is validated, resolved against existing memories with the same deterministic matchers used today, and shown to the user for correction and confirmation. The existing `Remember` review dialog remains the only path to `MemoryEngine.remember()`.

This preserves three Phase 1 guarantees: recall stays deterministic, the app remains fully usable with every model unavailable, and no personal content is saved without explicit confirmation.

## 2. Deployment topologies

"Local" means different things on different devices, so the architecture separates the **model runtime** from the **application**.

| Topology | Vision | Speech | Best for | Honest constraint |
| --- | --- | --- | --- | --- |
| **A. Desktop companion** | Ollama serving `qwen3-vl:2b` or `:4b` on the same machine | Whisper via Transformers.js in the browser, or a local `whisper.cpp` server | Hackathon demo and desktop use | The browser sends the frame to `127.0.0.1:11434`; nothing leaves the machine, but it is still an HTTP boundary. |
| **B. Fully in-browser** | Qwen3-VL 2B/4B through a WebGPU runtime, if a compatible quantized build is available | Transformers.js Whisper (`Xenova/whisper-base`) in a Web Worker | Privacy-maximal desktop and high-end tablets | 2B vision in a browser tab is heavy and experimental; expect multi-second latency and high RAM. Not realistic on most phones today. |
| **C. Native Android shell** | Qwen3-VL 2B Q4 through llama.cpp or MLC in a Capacitor/React Native wrapper | `whisper.cpp` / `whisper.rn` on-device | The user's current Android context, offline use | 2B Q4 needs roughly 1.5–3 GB of free RAM; Android may kill the app on low-memory devices. 4B is only for flagship phones. |

Recommended sequencing: build **Topology A** first because it exercises the full contract with a real Qwen3-VL in an afternoon, then add **B** for speech immediately (Whisper Tiny/Base is small enough for browsers), and treat **C** as a separate packaging milestone. The interfaces below are identical in all three, so only the adapter changes.

Important honesty point: an Android phone running the web app cannot reach a laptop's `127.0.0.1`. A LAN endpoint would send images over Wi-Fi to another machine. That is still "local network", not cloud, but it is a materially different privacy claim and must be presented as such — never described as "stays on this device".

## 3. New module layout

```
src/
  perception/
    types.ts              VisionProvider, SpeechProvider, proposals, capabilities
    vision/
      ollamaVision.ts     Qwen3-VL through a local Ollama endpoint (HTTP)
      browserVision.ts    Optional WebGPU/WASM runtime adapter
      nativeVision.ts     Capacitor bridge adapter (Phase 2C)
      prompt.ts           Versioned prompt + JSON schema + response validator
    speech/
      transformersWhisper.ts  Transformers.js in a Web Worker
      nativeWhisper.ts        whisper.cpp / whisper.rn bridge (Phase 2C)
    capture/
      camera.ts           getUserMedia lifecycle, still-frame capture, track shutdown
      microphone.ts       Push-to-talk recording, 16 kHz mono PCM, VAD, hard stop
    resolve.ts            Model output → existing drafts (uses engine matchers)
  evidence/
    repository.ts         EvidenceStore interface
    indexedDbEvidence.ts  Blob store in the same IndexedDB database
  pages/ModelSettings.tsx  Model consent, status, download/remove, endpoint config
  workers/
    whisper.worker.ts
    vision.worker.ts      Only for in-browser runtimes
```

Nothing in `src/engine/` imports `src/perception/`. The dependency arrow is one-way: perception and UI may call the engine; the engine never calls a model.

## 4. Provider contracts

The contracts are deliberately small and abortable, because model calls can be slow, fail, or need to be cancelled when the user leaves the screen.

```ts
// src/perception/types.ts
import type { LocationKind, Location, RememberDraft, LocationDraft } from "../engine/types";

export type ModelStamp = {
  provider: string;        // "ollama" | "transformers-whisper" | "llama.cpp"
  model: string;           // "qwen3-vl:4b" | "Xenova/whisper-base.en"
  version: string;         // Ollama digest or HF revision
  quantization?: string;   // "q4_K_M"
  latencyMs: number;
};

export type Capability =
  | { available: true; reason?: never }
  | { available: false; reason: "no-webgpu" | "not-configured" | "insufficient-memory" | "permission-denied" };

export interface VisionRequest {
  image: Blob;                         // re-encoded, EXIF-stripped JPEG
  mode: "teach" | "remember";
  hint?: string;                       // optional spoken or typed context
  knownLocations: Array<{ id: string; path: string; kind: LocationKind }>;
  signal: AbortSignal;
}

export interface VisionProposal {
  kind: "location" | "placement";
  location: {
    name: string;
    kind: LocationKind;
    parentPath?: string;               // e.g. "Home → Bedroom"
    confidence: number;                // 0–1, a routing signal only
  };
  object?: {
    name: string;
    aliases: string[];
    note?: string;
    confidence: number;
  };
  evidence?: { blob: Blob; width: number; height: number };  // only if evidence is enabled
}

export interface VisionProvider {
  id: string;
  stamp(): Promise<Omit<ModelStamp, "latencyMs">>;
  capability(): Promise<Capability>;
  load(onProgress?: (pct: number) => void): Promise<void>;
  analyze(request: VisionRequest): Promise<VisionProposal>;
  dispose(): Promise<void>;
}

export interface SpeechRequest {
  pcm: Float32Array;                   // mono, 16 kHz
  language?: string;                   // "en" by default
  signal: AbortSignal;
}

export interface SpeechResult {
  text: string;
  durationMs: number;
  model: ModelStamp;
}

export interface SpeechProvider {
  id: string;
  capability(): Promise<Capability>;
  load(onProgress?: (pct: number) => void): Promise<void>;
  transcribe(request: SpeechRequest): Promise<SpeechResult>;
  dispose(): Promise<void>;
}
```

A `ModelRegistry` chooses an adapter from user settings and device capability. It exposes a fake provider in development and tests, so every UI path can be exercised without a model.

## 5. Vision flow (Qwen3-VL through Ollama)

### 5.1 Capture

`camera.ts` opens `getUserMedia({ video: { facingMode: "environment" } })` only after a tap on **Use camera**, draws one frame to a canvas at a maximum of 1024 px on the long edge, encodes JPEG at quality 0.8, and immediately calls `track.stop()` on every track. The preview is visible while the camera is active; there is no background capture, no interval, no continuous stream. Re-encoding through canvas also drops EXIF metadata such as GPS coordinates.

### 5.2 Inference

The Ollama adapter posts to `POST /api/chat` on the configured endpoint, normally `http://127.0.0.1:11434`, with `stream: false`, a 45-second abort timeout and `format` set to the proposal JSON schema (Ollama supports structured outputs; the response is validated anyway). The model receives:

- a fixed system prompt describing Memento's four intents and the required JSON shape;
- the current place list as paths (names only, no object memories unless the user is placing an object);
- the image as a base64 data URL;
- the optional user hint.

The prompt asks for **one** location and at most **one** object, a short note, and a confidence score. It explicitly forbids inventing places that are not in the list; when unsure it must return `null`. Thinking output is disabled for latency; the proposal is a perception task, not a reasoning task.

### 5.3 Validation and deterministic resolution

Model output is untrusted. `prompt.ts` parses JSON with a hand-written validator (no schema library needed) and rejects: unknown location kind, empty names, more than one object, confidence outside 0–1, oversized strings (names ≤ 80 chars, note ≤ 200), or non-JSON text. Invalid output becomes a friendly failure, not a partial save.

`resolve.ts` then maps the proposal onto existing memories:

- `parentPath` is matched with `matchLocation()`; if not found, the review screen asks the user to choose a parent instead of creating one silently.
- For `remember`, the object name and aliases are matched with `matchObject()`; a match adds a placement to the existing object, ambiguity asks which object, no match creates a new object only after confirmation.
- Confidence is never displayed as a percentage or treated as truth. It only routes: below 0.6 the review screen starts with an empty location picker and the suggestion collapsed; at or above 0.6 the suggestion is preselected but still editable.

### 5.4 Review and save

The same `Remember` review dialog is reused, extended with a small “Suggested by Qwen3-VL — check this” line and the evidence thumbnail if enabled. On confirm, the UI calls `MemoryEngine.remember({ ..., provenance: "vision" })`; on cancel, nothing is written. Location creation through **Teach** follows the same pattern: the proposed name, kind and parent populate the form, and the user presses **Add this place**.

### 5.5 Failure handling

| Failure | Behaviour |
| --- | --- |
| Ollama not running / endpoint unreachable | “The local model isn't responding. You can still enter this by hand.” Keep the image in memory for one retry; never auto-retry with personal data. |
| Timeout | Abort the request, release the image, show the form. |
| Invalid JSON | One repair attempt with the validator error appended; then fall back to the form. |
| Model invents a place not in the list | Resolution fails; the user is asked to choose or teach it. |
| Out of memory | Adapter reports `insufficient-memory`; offer a smaller model (`2b`) or manual entry. |

The manual forms remain reachable at every step, and the engine is untouched by all of these failures.

## 6. Speech flow (Whisper)

### 6.1 Capture

`microphone.ts` uses `getUserMedia({ audio: true })` only while the user holds **Speak**. It records with an `AudioContext`/`AudioWorklet` (or `MediaRecorder` plus decode) to mono 16 kHz `Float32Array`, applies a simple voice-activity gate, and stops after 15 seconds. The microphone track is stopped on release, on navigation, and on permission denial. Audio lives in a JavaScript buffer and is never written to IndexedDB.

### 6.2 Transcription

Topology A/B use Transformers.js in a Web Worker:

```ts
const transcriber = await pipeline(
  "automatic-speech-recognition",
  "Xenova/whisper-base.en",
  { device: "webgpu", dtype: "q8" },
);
const result = await transcriber(pcm, {
  language: "en",
  task: "transcribe",
  chunk_length_s: 30,
});
```

`whisper-tiny.en` is the fallback for low-memory devices, `whisper-small` an opt-in for accuracy on desktops. Model files are downloaded once from a pinned revision and cached by the browser; they contain no personal data. For a strict offline build, the ONNX files are self-hosted under `/models/` and the CSP allows only that origin. Topology C swaps in `whisper.rn` or a `whisper.cpp` Capacitor bridge behind the same `SpeechProvider` interface.

### 6.3 From transcript to action

The transcript appears in an editable field before anything happens. Then:

1. `parseCommand(transcript)` runs first, exactly as today.
2. A recognised command enters the existing command flow, including confirmations.
3. An unrecognised transcript stays in the box with a request to edit it. No text LLM is added in this phase.

This ordering means the model is only a keyboard replacement. It cannot bypass the parser, the missing-information questions or the confirmation gate. Recall by voice is read-only and needs no confirmation, but the question is still shown as text.

## 7. Engine and schema changes

Phase 1 types are extended, not replaced. Existing records stay valid.

```ts
export type Provenance = "command" | "form" | "vision" | "voice";

export interface Placement {
  // existing fields ...
  provenance: Provenance;
  model?: ModelStamp;          // omitted for manual and command placements
  evidenceId?: string;         // optional photographic evidence
}
```

No recall logic changes: the engine still sorts by `recordedAt`, resolves aliases deterministically and reports provenance with a new label (“Suggested by local vision, confirmed by you”). The one rule worth preserving verbatim: a placement is always a **confirmed** placement, regardless of which modality proposed it.

IndexedDB moves to version 2:

- the existing `memory` object store is untouched;
- a new `evidence` store holds `{ id, blob, width, height, createdAt }` keyed by `evidenceId`;
- an upgrade callback creates the store; no destructive migration is needed.

`MemoryEngine` gains an optional `EvidenceStore` dependency so deletions stay consistent: deleting a placement, object, location or all data also deletes the associated evidence blobs. A startup sweep removes orphaned blobs whose placement no longer exists. This keeps “delete” genuine, which is a Phase 1 promise.

## 8. Privacy architecture for Phase 2

The Phase 1 claims must be rewritten precisely, not stretched. The Privacy Centre becomes a **model settings and privacy** screen with explicit states.

| Concern | Phase 2 rule |
| --- | --- |
| Model downloads | Only after an explicit **Download model** action, with size shown (Qwen3-VL 2B ≈ 1.9 GB, 4B ≈ 3.3 GB, Whisper Base ≈ 150 MB). Pinned revision, progress bar, remove button. |
| Vision endpoint | Default `127.0.0.1`; only loopback or private-LAN addresses accepted; no arbitrary public URLs. The UI labels the exact destination and warns when it is another device. |
| Network | No telemetry. The only new requests are to the configured local model endpoint or to fetch model files. A visible “Local model” badge and an offline switch that disables both. |
| Images | Processed in memory; persisted only when **Keep a photo with this memory** is explicitly enabled, and then only in IndexedDB. Never uploaded. |
| Audio | Never persisted; discarded after transcription. |
| Logs | Transcripts, object names, prompts and model responses are never logged. Debug mode, if added, must be opt-in and local-only. |
| Camera/mic | Only during a visible capture session; no background access, no periodic capture, no wake-word listening. A persistent indicator is shown while active. |
| Deletion | Evidence blobs are deleted with their placement; clear-all clears both stores. |
| Security claims | Still no encryption claim. On-device models do not make the browser storage encrypted. |

A useful invariant to test: with all models disabled or unreachable, every Phase 1 flow still passes unchanged.

## 9. UI integration points

The Phase 1 layout already leaves room for this:

- **Teach**: a secondary “Use camera” button next to the form opens a capture sheet; the result fills the form.
- **Remember**: a “Suggest with camera” button above the form; the review dialog gains the suggestion line and optional photo.
- **Recall**: an optional “Speak” button next to the search field; the transcript lands in the same input.
- **Command**: a microphone button on the command box; transcripts remain editable.
- **Privacy Centre**: model status cards (installed / not installed / downloading / unavailable), endpoint configuration, evidence retention toggle, storage usage, remove-model actions.

No new primary action is introduced. The three large actions stay Teach, Remember and Recall; camera and voice are secondary aids attached to them.

## 10. Performance budgets

| Task | Target on a mid-range laptop | Target on a flagship phone |
| --- | --- | --- |
| Whisper Base, 10 s audio | 1–3 s (WebGPU), 3–8 s (WASM) | 2–5 s with native whisper.cpp |
| Qwen3-VL 2B, one 1024 px frame | 2–6 s with a GPU; more on CPU | 4–12 s native Q4; browser VLM not recommended |
| Model load | Cached after first load; show progress | First-run download is the dominant cost |

The UI must always show a cancellable progress state; a spinner without cancel is not acceptable for a multi-gigabyte download or a 45-second inference.

## 11. Testing strategy

1. **Contract tests** for `VisionProvider` and `SpeechProvider` using fake adapters: valid proposal, invalid JSON, timeout, abort, low confidence, unknown location, ambiguous object.
2. **Resolution tests** that feed realistic Qwen3-VL outputs into `resolve.ts` and assert the resulting `RememberDraft`; these run without a model.
3. **Schema migration tests** with `fake-indexeddb` v1 data upgraded to v2, asserting old placements survive and evidence is optional.
4. **Deletion tests** proving evidence blobs are removed with placements, objects, locations and clear-all, plus orphan sweeping.
5. **Privacy tests**: a local mock Ollama server records requests; assert images only go to the configured local endpoint, audio never leaves the worker, and no personal strings appear in console output.
6. **Browser E2E with fake providers**: camera capture, review, cancel, confirm, voice command, missing information, model failure fallback. No real model is needed in CI.
7. **Real-model smoke tests**, manually gated: a small fixture set of room/object photos and command recordings, scoring location-name accuracy and transcript word error rate. These results belong in a dated report, not in marketing copy.

Phase 1's acceptance suite must keep passing untouched; it is the regression contract for “the engine still works without AI”.

## 12. Rollout plan

**Phase 2A — contracts and speech.** Add the provider interfaces, fake adapters, Transformers.js Whisper in a worker, the microphone button and transcript review. Ship value with zero vision risk and a small download.

**Phase 2B — local vision on desktop.** Add camera capture, the Ollama adapter for `qwen3-vl:2b`/`:4b`, the JSON prompt, deterministic resolution and the review UI. This is the hackathon demo path.

**Phase 2C — Android packaging.** Wrap the app in Capacitor, add `whisper.rn` and a llama.cpp vision bridge for 2B Q4, handle memory pressure and app lifecycle, and test on real devices. Treat 4B as opt-in.

**Phase 2D — evidence and accessibility.** Optional photos with quota controls, thumbnail review, TTS for recall answers, and a full privacy copy update. Live object guidance is explicitly out of scope until these are solid.

## 13. Acceptance criteria for Phase 2

- With every model removed or unreachable, all Phase 1 acceptance tests still pass.
- A camera session starts only after a tap, shows a preview, and stops all tracks when it ends.
- A microphone session stops on release, navigation or permission denial; no audio is stored.
- No placement is written without the review dialog and an explicit confirm.
- Invalid, low-confidence or invented model output never produces a saved memory.
- The only network destinations are the configured local model endpoint and model-file downloads, both visible in the UI.
- Deleting a memory, object, place or all data removes its evidence and leaves no orphaned blobs.
- The Privacy Centre states exactly what is processed, where it goes, what is stored, and what remains unencrypted.

## References

- Ollama Qwen3-VL model page (sizes 2B–235B, text/image input, requires Ollama ≥ 0.12.7): <https://ollama.com/library/qwen3-vl>
- Transformers.js automatic speech recognition pipeline (`Xenova/whisper-*` models, WebGPU/WASM): <https://huggingface.co/docs/transformers.js/en/api/pipelines>
- whisper.rn, React Native bindings for whisper.cpp: <https://github.com/mybigday/whisper.rn>
