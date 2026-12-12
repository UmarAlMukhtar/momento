# Memento — Development Report (Phase 1)

Status: Phase 1 complete, plus authorized opt-in photo-context and local-voice increments. The application is functional, tested against a production build, and stopped before any AI vision or cloud speech work.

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

A single text box parses four intents with regular expressions and no model. It handles “This is my bedroom.”, “Remember my keys are on the study table.”, “Keys, here.”, “Where are my keys?”, “Forget my keys.” and their common variants. Placements and deletions always show an inline confirmation before committing; cancellation writes nothing. Unknown places produce a “Teach ‘garden bench’” action prefilled with the phrase and current parent, plus a form alternative. The command transcript is session-only and is not persisted.

An optional **Speak a command** control records one short voice clip only after an explicit tap. The resulting text is inserted into the ordinary command box as editable input and is never run automatically. A spoken Remember command opens the same review card as typed commands, with the optional PhotoContextField; one confirmation saves the placement text and photo together. Typed commands remain the primary path and work without any local runner.

### Local voice command

Voice is deliberately narrow and opt-in. `VoiceCommandField` first checks `/api/voice/status` only when the page hostname is loopback (`127.0.0.1`, `localhost` or `::1`). On a hosted preview it makes no status request and explains that the local demo is required. If the runner is missing, loading or unavailable, typed commands remain usable.

After **Speak a command** is tapped, the component requests audio only and records WebM/Opus with `MediaRecorder`. A visible countdown caps the clip at 15 seconds. Every track is stopped on stop, timeout, cancel, recorder error, device end, tab hide, `pagehide`, navigation and unmount. Cancel discards the blob without a request. There is no always-listening mode, no background capture and no microphone access before the tap.

The blob is posted to the same-origin `/api/voice/transcribe` endpoint with a 2 MB client/server cap. The optional `local_voice_server.py` binds `127.0.0.1` only, rejects foreign Host/Origin values, requires the local request header, accepts only `audio/webm`, and caps both request bytes and decoded duration. It decodes `av.open(BytesIO(...), mode="r")`, resamples to mono 16 kHz float32 with PyAV, and passes the ndarray to faster-whisper. This avoids faster-whisper's broken direct file decoding with PyAV 19. `WhisperModel` uses `device="cpu"`, `compute_type="int8"` and `local_files_only=True` against the explicit `--model-dir`; no weights are downloaded or bundled. Audio, the decoded array and the transcript are kept in RAM for the request only. The server logs no requests, bodies or transcripts and discards the body in a `finally` block.

The endpoint returns editable text. It does not save a placement, place, deletion or transcript; the existing deterministic parser, review card and confirmation still control every mutation. The transcript stays in the tab and in the session-only command entries. Recall and history show the confirmed placement with command provenance and any attached photo.

### Privacy Centre

Counts of stored places, objects and placements; plain-language limits (no encryption claim, clearing browser data can erase memories, this browser only); a list of things the app does not do; a local JSON export; and a clear-all action requiring the word `DELETE`. Individual deletion is available throughout the library. It also explains that names, aliases, notes, questions and IDs never enter the address bar, and that an old bookmarked URL can reach a host before JavaScript sanitizes it. Camera text is explicit: the camera is optional, off by default, started only by a tap, captures one bounded still, and never uploads or analyzes it. Voice text is equally explicit: the microphone is optional, off by default, capped at 15 seconds, sent only to this computer's loopback runner, decoded and transcribed in memory, and never logged or stored. The app makes no `XMLHttpRequest`, `WebSocket`, `sendBeacon` or geolocation calls. Its only `fetch` is the same-origin voice status/transcribe call; it does not use Web Speech or a cloud speech service. `getUserMedia` is called only after the relevant camera or microphone opt-in tap — verified by the browser acceptance and production audit.

### URL privacy

Navigation never writes memory content or private identifiers into a URL. The “Recall it”, “Record a new location”, “Remember it now”, “View history” and related shortcuts pass typed payloads through React Router's local navigation state to clean routes such as `/app/recall`, `/app/remember`, `/app/library/object` and `/app/library/location`. Prefill is consumed once and the history entry is replaced with empty state, so a reload gives an empty form. Detail views keep only an opaque object or place ID in local state; a direct visit or refresh without that state shows a safe “choose it from the library” message. No form uses a GET method, and the four forms call `preventDefault()`.

At boot, `scrubLegacyAddressBar()` runs before `BrowserRouter` mounts. It removes every query string, drops content hashes (preserving only `#main` for the skip link) and collapses legacy `/library/objects/:id` or `/library/locations/:id` paths to `/app/library`, without reading, decoding or displaying what was removed. A `UrlPrivacyBoundary` repeats the sanitization on every router navigation. The document declares `<meta name="referrer" content="no-referrer">`, and the standalone server sends `Referrer-Policy: no-referrer`.

The residual risk is explicit: a browser must request a bookmarked URL before any JavaScript runs. If an old bookmark contains `?q=…` or an ID path, the host or proxy can see it in its access log even though the app immediately replaces the address. The Privacy Centre tells users to remove old bookmarks or use a local standalone build.

## Architecture summary

Pages talk to a React context, which calls `MemoryEngine`. The engine validates and mutates a snapshot obtained through the `MemoryRepository` interface and writes it back. In the browser that repository is IndexedDB (one object store, one record); in tests it is either an in-memory double or `fake-indexeddb`. Mutations are serialized with a promise queue. The engine imports no React, DOM or network code, so the same methods can be called by future capture adapters. Full detail is in [architecture.md](architecture.md).

## Automated tests

Run with `npm test`. Last result: **8 test files, 70 tests, all passing.** The Python decoder/endpoint suite passed **10/10** with `python3 -m unittest discover -s tests -v`.

| Suite | Tests | Coverage |
| --- | --- | --- |
| `src/engine/parser.test.ts` | 20 | All four command intents, prepositions, aliases, punctuation, filler, unknown/empty/help, kind inference |
| `src/engine/engine.test.ts` | 11 | Full acceptance flow at engine level, hierarchy, duplicates, rename, cascading delete, aliases, typos, ambiguity, latest-placement ordering, corrections, object editing, clear-all |
| `src/engine/photo.test.ts` | 8 | Photo storage and recall, retention on correction, deletion with placement/object/location/clear-all, oversized and non-image rejection |
| `src/storage/indexedDb.test.ts` | 4 | Persistence across a simulated refresh, clear-all, photo persistence/deletion, empty profile |
| `src/lib/urlPrivacy.test.ts` | 7 | Query strings, content hashes, legacy ID paths, clean detail routes, skip-link preservation |
| `src/lib/photo.test.ts` | 7 | Bounds and byte recomputation, no upscaling, missing frame, invalid types and capture times |
| `src/lib/camera.test.ts` | 6 | Track shutdown, video-only constraints, over-constrained retry, permission denial, honest errors |
| `src/lib/voice.test.ts` | 7 | Loopback-only status checks, WebM/Opus support, countdown formatting, HTML/network fallbacks, bounded endpoint errors |
| `tests/test_local_voice_server.py` | 10 | Synthetic WebM/Opus decode and duration cap, endpoint host/origin/header/size/type rejection, in-memory fake transcription, missing-model 503, static headers |

TypeScript passes with strict mode, `noUnusedLocals` and `noUnusedParameters` (`npm run typecheck`). The production build succeeds (`npm run build`).

## Browser acceptance results

The script `scripts/acceptance.mjs` runs the production build in headless Chromium with a fresh browser profile and a 390 × 844 viewport. Last result: **54 of 54 checks passed**, including camera checks C1–C14. `scripts/voice-acceptance.mjs` separately passed **15 of 15** voice checks.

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

URL-privacy regressions use the unique markers `ZirconHarbor` (object), `cobaltlantern9` (alias), `brass-heron-42` (note) and `MarlinNook` (place). They verify that the production Recall shortcut lands on `/app/recall` with no query and no marker in history state; reload gives an empty form; object detail lands on `/app/library/object` with no ID; reload still works from local state; the prefilled Remember form uses local state and clears on reload; a legacy `?q=ZirconHarbor&note=…` URL is replaced before rendering while its initial HTTP 200 document GET is recorded as the documented host exposure; a legacy ID path collapses to `/app/library`; normal request URLs, bodies and headers contain no markers or UUIDs; and there are no WebSockets or frames.

Additional command-interface checks in the same run: teaching “This is my reading nook.” under Bedroom, confirming “Remember my glasses are on the study table.”, recalling it with “Recorded through the command box”, and asking for a missing place (“garden bench”) instead of guessing.

Voice acceptance uses the same fake media flags and a mocked same-origin transcription endpoint. It verifies the opt-in lifecycle, editable non-autonomous transcript, 15-second auto-stop, track shutdown, cancel-without-request, spoken placement plus photo with one confirmation, denied microphone fallback and missing-runner fallback. The mocked endpoint is not real speech recognition. A separate browser integration run used the real Python HTTP endpoint with a fake transcriber and Chromium's synthetic microphone: the WebM/Opus body was decoded by PyAV and returned editable text. No local model weights were available in this sandbox, so actual faster-whisper inference was not run here; the user can run it with their existing model directory. The production audit against the Python server passed **46 of 46 checks**: camera, bounded photo, static/no-runner fallback, typed fallback, same-origin requests, no third-party assets, no WebSockets, no request bodies and clean URLs. Camera and microphone evidence is synthetic, not physical-sensor evidence.

The network audit uses the production build, so no Vite HMR socket is present. All requests were for the HTML document, the bundled JS/CSS and the favicon from the app’s own origin.

## Manual verification and screenshots

Screenshots from the run are stored in `screenshots/`: `home-mobile.png`, `recall-bedroom.png`, `object-history.png`, `command.png` and `recall-desktop.png`. They were reviewed for layout, contrast and mobile spacing. Text colors were adjusted to meet WCAG AA contrast for normal text (muted `#5C5B53` at 5.9:1 and faint `#6F6E65` at 4.7:1 on the paper background).

Keyboard use was exercised through the acceptance script’s form and button interactions; native `<dialog>` provides focus trapping and Escape handling, and a skip link is the first focusable element.

A separate responsive check loaded all seven main routes at 320, 390, 768 and 1280 px and found no horizontal overflow.

## Caro-direction verification

The warm direction was built in the existing project without changing the IndexedDB schema, clean-URL boundary, deterministic engine, camera lifecycle or loopback voice path. `/` is now a desktop product page with a large physical phone mockup on a dark wood stage. `/app` and `/app/*` are the operational mobile-first tool at every width. The old porcelain/cobalt shell, editorial desktop workspace and stock feature cards are gone.

The desktop phone and the real app share `src/components/EmptyMemoryScene.tsx`. The mockup uses the same locally bundled `wood-keys-detail.webp`, **Example photo** label, instruction and action order as `/app`, but passes `compact` and renders inert spans rather than links. It performs no IndexedDB read, starts no sensor, embeds no iframe and exposes no interactive controls. This shared passive view prevents the marketing phone from drifting from the operational first-run screen.

The mobile `/` → `/app` replace is decided before paint by a route-level `matchMedia("(max-width: 899px)")` wrapper and `history.replace`. Fresh 320, 390 and 768 px contexts landed on `/app` with the app heading visible, no desktop headline flash, no camera/mic request and no redirect loop. Direct `/app` and reloading the replaced URL render the same scene. `history.length` remains the initial document plus the replace, not an extra pushed entry.

`scripts/responsive-acceptance.mjs` passed **81 of 81** checks across 320 × 700, 390 × 844, 768 × 1024, 900 × 800 and 1440 × 900. It verified:

- zero horizontal overflow at every width;
- top-left brand, top-right labelled Search and four safe-area tabs at 320/390;
- 44 px minimum targets, primary action in the first viewport and concise example copy;
- visible 3 px focus outline and skip-link focus transfer;
- reduced-motion transitions at or below 0.01 ms;
- 900/1440 product page with one **Open Memento** action, no bottom bar and no external asset request;
- a 288 × 623 phone at 900 and 338 × 732 at 1440, aspect ratio 2.16, fully inside the first viewport;
- the phone’s passive screen matching the real app copy/order, with no interactive controls;
- **Open Memento** entering `/app` at both desktop widths.

The bundled scenes are original nano-banana-3 generations served locally: `public/images/wood-keys-hero.webp` (1920 × 1280) and `public/images/wood-keys-detail.webp` (1080 × 1920). The old `study-table.webp` is no longer referenced. Final screenshots are stored in `screenshots/caro-landing-900.png`, `caro-landing-1440.png`, `caro-app-320.png`, `caro-app-390.png`, `caro-app-tablet.png`, `caro-app-desktop-900.png`, `caro-app-desktop-1440.png`, `caro-teach-390.png`, `caro-recall-390.png`, `caro-library-390.png` and `caro-privacy-390.png`.

The hosted Vite dev server and clean compiled Vite preview were both restarted after the direction change. At 1440 × 900 the computed body background was `rgb(23, 19, 16)`, heading `rgb(244, 239, 230)`, body copy `rgb(216, 207, 193)`, CTA background `rgb(212, 116, 67)` with label `rgb(27, 18, 13)`, and the phone screen `rgb(23, 19, 16)`. At 390 × 844 the body, heading, header, nav and both actions used the same warm values. No cobalt or porcelain value was present. Measured contrast was 16.13:1 for primary text, 11.97:1 for secondary copy, 7.01:1 for muted copy and 5.60:1 for the primary button label.

All regression suites were rerun after the direction change: **54/54** main browser checks, **15/15** voice checks, **81/81** responsive checks, **70/70** Vitest checks in 8 files, **10/10** Python decoder/endpoint checks and the production audit. The production audit used the Python loopback server serving `dist/` on port 8080 and recorded only same-origin GETs, no request bodies, no WebSockets, no external scripts/styles/fonts and clean URLs. The only marker-bearing document GETs remained the two documented legacy URLs that necessarily reach the host before JavaScript runs.

## Android APK and approved mobile screens

The Android wrapper in `android/` compiles to an installable debug APK. It bundles the identical production `dist/` tree in `app/src/main/assets/www`, serves it from `https://appassets.androidplatform.net/app` through `WebViewAssetLoader`, and falls back to the bundled `index.html` for nested `/app` routes. The manifest has only the `CAMERA` runtime permission, no `INTERNET` permission, `allowBackup=false`, app-private WebView storage, disabled debugging/file/content access, and no cleartext traffic. The activity starts directly at `/app`.

`WebChromeClient.onPermissionRequest` grants only an exact app-local HTTPS origin requesting only `RESOURCE_VIDEO_CAPTURE`. It requests the Android `CAMERA` permission at that moment and denies audio, mixed resources, other origins and denial. `onPause` dispatches `pagehide` before pausing the WebView so live tracks stop; `onBackPressed` goes back when the WebView can, otherwise finishes. `/api/voice/*` returns 404, so Android voice is explicitly unavailable and typed commands remain usable.

The runtime has no `/dev/kvm`, no emulator package and no attached ADB device. The APK was built and statically verified with `apksigner` and `aapt`, but **no real-device or emulator install, runtime permission dialog, IndexedDB round-trip or Android Back test was possible**. The README and Android README state that limit rather than implying device coverage.

The approved mobile screens are implemented:

- `PhotoContextField` is a full-screen portal with requesting/live/review modes, a centred “Frame the spot” title, subtle guides, 44 px Close/Text only/Cancel controls, one ember shutter, Retake/Use/Cancel review actions and safe-area padding. It centre-crops the still to the displayed video aspect. It stops tracks on capture, cancel, Escape, page hide, visibility change, track end and unmount, and ignores late permission results after cancellation.
- Library > Places is a two-column staggered contact sheet. Each tile shows an explicit place cover first, otherwise the newest surviving confirmed placement photo at that **exact** place, otherwise a named text-first tile. It never borrows a child place's photo, never uses stock/placeholder imagery and never fabricates a date. Tiles show the real confirmed date and open the existing location detail; search, history and deletion still use the real engine.
- A place can set its own optional cover from the existing Place detail. **Use this photo** creates a page-memory draft; **Save cover** is the explicit persistence action. **Discard selected cover** drops the draft. **Remove cover** asks for confirmation and releases the image. The gallery then falls back to an exact-place placement photo. Covers live inside `locations`, so JSON export includes them and place deletion/clear-all remove them. Existing places without covers remain valid.

`src/pages/Library.tsx` was the only screen rewritten for this increment; `src/components/PhotoContextField.tsx`, `src/lib/photo.ts`, `src/engine/locations.ts`, `src/engine/types.ts`, `src/engine/engine.ts`, `src/state/MemoryProvider.tsx`, `src/storage/indexedDb.ts`, `src/pages/LocationDetail.tsx` and the privacy copy carry the supporting data and lifecycle changes. The desktop product page, deterministic parser, clean-URL boundary and loopback voice path were not redesigned.

Final regression totals after this increment:

| Suite | Result |
| --- | --- |
| Main browser acceptance | 54 / 54 |
| Mobile design acceptance | 19 / 19 |
| Voice acceptance | 15 / 15 |
| Responsive acceptance | 81 / 81 |
| Vitest | 79 / 79 in 9 files |
| Python decoder/endpoint | 10 / 10 |

The mobile design run used Chromium's synthetic fake video source and Memento's own original keys artwork as the fixture. The two 390 px screenshots are explicitly captioned **simulated camera input** and **test data**; they are not physical-sensor evidence. The APK signature, package, entry activity, permissions and bundled assets were verified statically only.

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
- **Voice needs the local runner and a local model.** Hosted previews and static-only serving keep typed commands but cannot transcribe. The runner is Python 3.12 with faster-whisper 1.2.1, CTranslate2 4.9.2, PyAV 19.1 and NumPy; it binds loopback only and loads weights from an explicit existing directory with no download. Recognition is English-only and limited to 15 seconds. The transcript can be wrong or hallucinate words; it is editable and never auto-run. Real microphone quality and real Whisper accuracy were not benchmarked in this sandbox.
- **Old bookmarks can reach the host first.** A URL saved by an earlier build may contain a query or ID. The browser sends that document request before JavaScript can replace the address, so a host or proxy may log it. The app removes the value before reading it and never displays it; removing old bookmarks or running the standalone build locally avoids the exposure.

## Phase 2 integration points

The intended Phase 2 work is local and optional; the deterministic engine remains the fallback when every AI component is unavailable.

1. **Camera capture (`getUserMedia`).** The opt-in photo-context capture is implemented for one bounded still. Continuous preview, video recording and model-fed frames remain future work; any future use must keep capture off by default and stop tracks when it ends.
2. **Local vision-language inference (Ollama + Qwen3-VL).** An adapter would take the local frame and a prompt and return a proposed place or object name, location and confidence. It would not write to storage.
3. **Local Whisper speech recognition.** The opt-in command recorder and loopback faster-whisper adapter are implemented. Future work could add language selection, longer bounded clips, a model download/setup UI and richer transcript correction, while keeping the deterministic parser as the first path.
4. **Text-to-speech.** A local TTS adapter would read recall answers aloud, with a visible transcript and mute control.
5. **Visual object identification and live guidance.** Object bounding boxes and guidance prompts could be displayed over the camera view, but placement confirmation would remain human-controlled.
6. **Photographic evidence.** The optional bounded JPEG context is implemented inside each placement with a delete path and explicit unencrypted/local language. A future version could add export/import for photos and richer evidence controls, but it must not imply recognition or present-day verification.

The integration contract is `LocationDraft` and `RememberDraft`: an adapter proposes, the review form displays, and only an explicit user confirmation calls `MemoryEngine.remember()`. Recall itself needs no AI at all.

## Key implementation decisions

- **No remote server or database** was configured, because the brief forbids storing personal memories on hosting infrastructure. The optional Python process is loopback-only, serves the static build, and never stores memories; IndexedDB remains the source of truth.
- **A single JSON record in IndexedDB** keeps writes atomic and snapshots cheap for a personal memory library, rather than spreading objects across many stores.
- **Native `<dialog>`** provides reliable focus management and Escape behaviour with less custom code.
- **A single bounded still, not a stream.** Photo context stores one canvas-encoded JPEG inside the placement record, which makes deletion atomic and keeps the privacy claim simple. No blob store or orphan sweep is needed.
- **System fonts only** avoid external font requests, keeping the network audit clean and the app usable offline.
- **The command transcript is not persisted**; only confirmed placements become memories. Voice transcripts are likewise editable input, not records, and only confirmation writes a placement.
- **Loopback voice, not cloud speech.** A same-origin local endpoint keeps audio on the machine, allows explicit size/duration bounds, and avoids handing microphone content to a browser speech service. Model weights stay in a user-supplied directory and are never bundled or downloaded by the runner.
