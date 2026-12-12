# Memento — Development Report (Phase 1)

Status: Phase 1 complete, plus an authorized opt-in photo-context increment. The application is functional, tested against a production build, and stopped before any AI vision or voice work.

## What is implemented

### Teach

The Teach screen registers places with a name, a kind (home/building, room, furniture, container, landmark, other) and an optional parent. Places nest to any depth and are shown with full paths such as `Bedroom → Study Table`. The form keeps the newly added place as the next parent so a room can be filled with furniture in a few steps, with a visible “Adding inside …” notice and a “Make top level” reset. Every place can be renamed inline or deleted; deletion lists the exact number of descendant places and placements that will be removed before proceeding. The command box can teach a place directly, using the selected place context as its parent.

### Remember

The Remember form captures an object name, comma-separated aliases, a location chosen from the hierarchy, and an optional contextual note. Submitting opens a review dialog showing the object, place, note, time and provenance; nothing is written until **Confirm and save** is pressed. If the name already matches a saved object, the form says so and adds a new placement to that object instead of duplicating it. If the name matches more than one object, it directs the user to the library rather than guessing. Saving records a timestamp and `provenance` (`form` or `command`) and appends to history; earlier placements are never overwritten. The form also offers an optional **Photo context** field. The camera remains off until **Add a photo** is tapped; a live preview then appears, one still is captured, every media track is stopped immediately, and the review dialog shows the still. Retake, cancel or closing the dialog retains nothing; only an explicit **Use this photo** followed by **Confirm and save** stores it.

### Recall

The Recall screen accepts free-text questions. The deterministic parser extracts the object phrase; matching uses exact names, aliases, plural/singular variants, whole-word containment and one-character typos. The engine returns the most recent placement by timestamp, with the full location path, note, provenance and placement count. Answers always carry a visible notice: “This is a memory, not a live location.” Unknown objects produce “I don’t have a memory for ‘…’ yet. I won’t guess.” with options to remember or teach. Ambiguous matches list the candidate objects and ask which one is meant.

### Photo context

Photo context is deliberately narrow. A placement may carry one still of the spot or landmark the user chose at that moment. The capture helper requests video only, prefers the environment-facing camera, and retries without the hint only if the browser reports an over-constrained request. It draws the current frame to a canvas, scales the long edge to at most 640 px, encodes JPEG at quality 0.72, and refuses anything above 96 KB of decoded bytes. Re-encoding through canvas also drops EXIF metadata such as GPS coordinates. `track.stop()` is called on every track as soon as a frame is captured, and again on cancel, error, tab hide, `pagehide` and component unmount. There is no interval, no background capture and no recording.

The engine validates the data URL and recomputed byte length before accepting it. The photo is nested inside the placement record, so deleting that placement, its object, its location or all data removes the image with the same operation. The JSON export includes attached photos. Recall and object history display the actual stored still with the label **User-confirmed photo** and the time it was captured, followed by: “not object recognition, and not a live or present-day view.” The UI never describes the photo as verification, recognition or a current camera view.

### Memory Library

Searchable tabs list objects and places. Object pages show the latest placement, every historical placement (newest first, marked “Latest”), and actions to correct a placement’s location or note, delete a single placement, edit names and aliases, record a new placement, or forget the object and its entire history. Place pages show the path, child places, objects last recorded directly there, rename/delete controls and links to record something there. Deleting a place removes its descendant places and their placements, with counts in the confirmation.

### Command interface

A single text box parses four intents with regular expressions and no model. It handles “This is my bedroom.”, “Remember my keys are on the study table.”, “Keys, here.”, “Where are my keys?”, “Forget my keys.” and their common variants. Placements and deletions always show an inline confirmation before committing; cancellation writes nothing. Unknown places produce a “Teach ‘garden bench’” action prefilled with the phrase and current parent, plus a form alternative. The transcript is session-only and is not persisted.

### Privacy Centre

Counts of stored places, objects and placements; plain-language limits (no encryption claim, clearing browser data can erase memories, this browser only); a list of things the app does not do; a local JSON export; and a clear-all action requiring the word `DELETE`. Individual deletion is available throughout the library. It also explains that names, aliases, notes, questions and IDs never enter the address bar, and that an old bookmarked URL can reach a host before JavaScript sanitizes it. Camera text is explicit: the camera is optional, off by default, started only by a tap, captures one bounded still, and never uploads or analyzes it. The app makes no `fetch`, `XMLHttpRequest`, `WebSocket`, `sendBeacon` or geolocation calls, does not use `MediaRecorder`, and calls `getUserMedia` only for video after the opt-in tap — verified by the browser network audit and fake-camera checks.

### URL privacy

Navigation never writes memory content or private identifiers into a URL. The “Recall it”, “Record a new location”, “Remember it now”, “View history” and related shortcuts pass typed payloads through React Router's local navigation state to clean routes such as `/recall`, `/remember`, `/library/object` and `/library/location`. Prefill is consumed once and the history entry is replaced with empty state, so a reload gives an empty form. Detail views keep only an opaque object or place ID in local state; a direct visit or refresh without that state shows a safe “choose it from the library” message. No form uses a GET method, and the four forms call `preventDefault()`.

At boot, `scrubLegacyAddressBar()` runs before `BrowserRouter` mounts. It removes every query string, drops content hashes (preserving only `#main` for the skip link) and collapses legacy `/library/objects/:id` or `/library/locations/:id` paths to `/library`, without reading, decoding or displaying what was removed. A `UrlPrivacyBoundary` repeats the sanitization on every router navigation. The document declares `<meta name="referrer" content="no-referrer">`, and the standalone server sends `Referrer-Policy: no-referrer`.

The residual risk is explicit: a browser must request a bookmarked URL before any JavaScript runs. If an old bookmark contains `?q=…` or an ID path, the host or proxy can see it in its access log even though the app immediately replaces the address. The Privacy Centre tells users to remove old bookmarks or use a local standalone build.

## Architecture summary

Pages talk to a React context, which calls `MemoryEngine`. The engine validates and mutates a snapshot obtained through the `MemoryRepository` interface and writes it back. In the browser that repository is IndexedDB (one object store, one record); in tests it is either an in-memory double or `fake-indexeddb`. Mutations are serialized with a promise queue. The engine imports no React, DOM or network code, so the same methods can be called by future capture adapters. Full detail is in [architecture.md](architecture.md).

## Automated tests

Run with `npm test`. Last result: **7 test files, 63 tests, all passing.**

| Suite | Tests | Coverage |
| --- | --- | --- |
| `src/engine/parser.test.ts` | 20 | All four command intents, prepositions, aliases, punctuation, filler, unknown/empty/help, kind inference |
| `src/engine/engine.test.ts` | 11 | Full acceptance flow at engine level, hierarchy, duplicates, rename, cascading delete, aliases, typos, ambiguity, latest-placement ordering, corrections, object editing, clear-all |
| `src/engine/photo.test.ts` | 8 | Photo storage and recall, retention on correction, deletion with placement/object/location/clear-all, oversized and non-image rejection |
| `src/storage/indexedDb.test.ts` | 4 | Persistence across a simulated refresh, clear-all, photo persistence/deletion, empty profile |
| `src/lib/urlPrivacy.test.ts` | 7 | Query strings, content hashes, legacy ID paths, clean detail routes, skip-link preservation |
| `src/lib/photo.test.ts` | 7 | Bounds and byte recomputation, no upscaling, missing frame, invalid types and capture times |
| `src/lib/camera.test.ts` | 6 | Track shutdown, video-only constraints, over-constrained retry, permission denial, honest errors |

TypeScript passes with strict mode, `noUnusedLocals` and `noUnusedParameters` (`npm run typecheck`). The production build succeeds (`npm run build`).

## Browser acceptance results

The script `scripts/acceptance.mjs` runs the production build in headless Chromium with a fresh browser profile and a 390 × 844 viewport. Last result: **52 of 52 checks passed**, including camera checks C1–C14.

| Brief step | Result | Evidence from the run |
| --- | --- | --- |
| 1. Register Bedroom | Pass | Bedroom appears in Your places |
| 2. Register Study Table under Bedroom | Pass | Row path reads `Bedroom → Study Table` |
| 3. Record Keys on Study Table | Pass | Review dialog shown; saved only after Confirm and save |
| 4. Ask “Where are my keys?” | Pass | Answer shows Keys at `Bedroom → Study Table` |
| 5. Verify location, timestamp, provenance | Pass | “Recorded just now · Dec 12, 2026, 7:58 AM”, “Recorded with the form”, honesty notice |
| 6. Register another place and move Keys | Pass | Kitchen → Counter created; second placement confirmed |
| 7. Recall returns latest placement | Pass | `Kitchen → Counter` returned, previous location absent from answer |
| 8. Inspect previous placement history | Pass | Both placements listed, newest first, “2 confirmed” |
| 9. Refresh and verify persistence | Pass | After full reload, recall still returns `Kitchen → Counter` with 2 placements |
| 10. Delete Keys and history | Pass | Confirmation names object and 2 placements; library shows it gone |
| 11. Recall unknown object | Pass | “I don’t have a memory for ‘keys’ yet” + “I won’t guess” |
| 12. Inspect network requests | Pass | All requests were same-origin application assets; no personal content in URLs or console; 0 page errors |
| 13. Opt-in photo context | Pass | Camera off until tap; one `getUserMedia`; preview; capture stops all tracks; bounded 640×360 photo stored only after confirmation; labelled on recall/history; removed with placement, object and clear-all |

URL-privacy regressions use the unique markers `ZirconHarbor` (object), `cobaltlantern9` (alias), `brass-heron-42` (note) and `MarlinNook` (place). They verify that the production Recall shortcut lands on `/recall` with no query and no marker in history state; reload gives an empty form; object detail lands on `/library/object` with no ID; reload still works from local state; the prefilled Remember form uses local state and clears on reload; a legacy `?q=ZirconHarbor&note=…` URL is replaced before rendering while its initial HTTP 200 document GET is recorded as the documented host exposure; a legacy ID path collapses to `/library`; normal request URLs, bodies and headers contain no markers or UUIDs; and there are no WebSockets or frames.

Additional command-interface checks in the same run: teaching “This is my reading nook.” under Bedroom, confirming “Remember my glasses are on the study table.”, recalling it with “Recorded through the command box”, and asking for a missing place (“garden bench”) instead of guessing.

Camera acceptance uses Chromium’s `--use-fake-device-for-media-stream` and `--use-fake-ui-for-media-stream` flags. Those are synthetic sensor and permission fixtures: they verify the app’s lifecycle and storage logic, not image quality or behavior on a physical camera. A real-camera benchmark is left to the user’s own machine. The same distinction applies to the separate production audit, which passed **43 of 43 checks** with the fake camera: one opt-in `getUserMedia`, all tracks stopped, a bounded photo persisted and deleted, no uploads, no external requests, no WebSockets, no request bodies and clean URLs.

The network audit uses the production build, so no Vite HMR socket is present. All requests were for the HTML document, the bundled JS/CSS and the favicon from the app’s own origin.

## Manual verification and screenshots

Screenshots from the run are stored in `screenshots/`: `home-mobile.png`, `recall-bedroom.png`, `object-history.png`, `command.png` and `recall-desktop.png`. They were reviewed for layout, contrast and mobile spacing. Text colors were adjusted to meet WCAG AA contrast for normal text (muted `#5C5B53` at 5.9:1 and faint `#6F6E65` at 4.7:1 on the paper background).

Keyboard use was exercised through the acceptance script’s form and button interactions; native `<dialog>` provides focus trapping and Escape handling, and a skip link is the first focusable element.

A separate responsive check loaded all seven main routes at 320, 390, 768 and 1280 px and found no horizontal overflow.

## Limitations

- **Single browser only.** There is no sync, account or server backup. Memories do not transfer between browsers or devices.
- **No encryption claim.** IndexedDB content is not encrypted by Memento. Anyone with access to the unlocked browser profile may be able to read it.
- **Data can be erased by the browser.** Clearing site data, private windows or profile resets may remove everything. The JSON export is a manual record; importing it is not implemented.
- **English-only deterministic parser.** It recognizes a fixed set of English sentence shapes. Unusual phrasing may return “I couldn’t tell what you wanted to do” rather than acting.
- **Conservative matching.** Typos are tolerated only for single words of five or more characters with edit distance 1. Synonyms that were not saved as aliases are not inferred.
- **Timestamp ties.** Two placements with the identical ISO timestamp are ordered by insertion; in normal use timestamps differ.
- **Location deletion is cascading.** Deleting a place removes descendant places and all placements recorded in them. Objects remain, but their histories lose those entries.
- **No undo.** Deletions are immediate after confirmation. There is no recycle bin.
- **Photos are optional, unencrypted and not evidence.** A stored still is a user-chosen JPEG at most 640 px and 96 KB, kept inside its placement. It is not encrypted, not proof of an object’s identity, not object recognition and not a present-day view. It is removed when its placement, object, location or all data is deleted.
- **Old bookmarks can reach the host first.** A URL saved by an earlier build may contain a query or ID. The browser sends that document request before JavaScript can replace the address, so a host or proxy may log it. The app removes the value before reading it and never displays it; removing old bookmarks or running the standalone build locally avoids the exposure.

## Phase 2 integration points

The intended Phase 2 work is local and optional; the deterministic engine remains the fallback when every AI component is unavailable.

1. **Camera capture (`getUserMedia`).** The opt-in photo-context capture is implemented for one bounded still. Continuous preview, video recording and model-fed frames remain future work; any future use must keep capture off by default and stop tracks when it ends.
2. **Local vision-language inference (Ollama + Qwen3-VL).** An adapter would take the local frame and a prompt and return a proposed place or object name, location and confidence. It would not write to storage.
3. **Whisper speech recognition.** A local transcription adapter would turn a spoken command into text and feed the existing deterministic parser first, using AI only for phrases the parser cannot handle.
4. **Text-to-speech.** A local TTS adapter would read recall answers aloud, with a visible transcript and mute control.
5. **Visual object identification and live guidance.** Object bounding boxes and guidance prompts could be displayed over the camera view, but placement confirmation would remain human-controlled.
6. **Photographic evidence.** If added, images would be stored as IndexedDB blobs with explicit size limits, a delete control and a clear statement that they are unencrypted and local.

The integration contract is `LocationDraft` and `RememberDraft`: an adapter proposes, the review form displays, and only an explicit user confirmation calls `MemoryEngine.remember()`. Recall itself needs no AI at all.

## Key implementation decisions

- **No server or database** was configured, because the brief forbids storing personal memories on hosting infrastructure. A static build is both simpler and stronger for the privacy claim.
- **A single JSON record in IndexedDB** keeps writes atomic and snapshots cheap for a personal memory library, rather than spreading objects across many stores.
- **Native `<dialog>`** provides reliable focus management and Escape behaviour with less custom code.
- **A single bounded still, not a stream.** Photo context stores one canvas-encoded JPEG inside the placement record, which makes deletion atomic and keeps the privacy claim simple. No blob store or orphan sweep is needed.
- **System fonts only** avoid external font requests, keeping the network audit clean and the app usable offline.
- **The command transcript is not persisted**; only confirmed placements become memories. This keeps the memory library intentional rather than a log of everything typed.
