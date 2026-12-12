# Memento — Caro-inspired visual direction

Memento is a local spatial-memory aid. This direction replaces the earlier porcelain/cobalt editorial site with a warm, photographic product page and a camera-like operational tool. The jobs do not change: teach a place, confirm where an object was left, and recall the last confirmed placement rather than a guess.

The page and the app share one identity but have different jobs. `/` is a desktop product page built around a physical phone. `/app` and `/app/*` are the working mobile-first tool at every width. A phone visit to `/` replaces the address with `/app` before paint.

## References, viewed directly

| Reference | What was used | What was not carried over |
| --- | --- | --- |
| [Caro three-screen board](https://cdn.dribbble.com/userupload/45015994/file/f22063180be4083376fc783b2fb69c64.png) | Three-screen composition showing the central live camera, restrained controls and dated archive rhythm | No Caro asset, wildlife copy, logo or exact layout |
| [Caro handheld shot](https://cdn.dribbble.com/userupload/45015991/file/af8fe98a7aaf6132bc40308784f9ae48.png) | Warm near-black stage, one large phone with a thin dark bezel and side buttons, full-bleed natural scene, sparse off-white type, translucent controls, a small ember accent | No fake detection, recording badge or live-camera claim |
| [Caro archive](https://cdn.dribbble.com/userupload/45015993/file/3defb71ae42bc7d9efa401ae0a743861.png) | Date-organised history, dark cards and image thumbnails, motion-calendar rhythm | No wildlife archive, map or fabricated thumbnails |
| [Nikon gallery](https://cdn.dribbble.com/userupload/33881298/file/original-fd397263e7b78910b8ff67a3404b4493.png) | Media-first gallery and rounded dark/light frames as a secondary reference | No camera-brand chrome or remote-control model |
| [Gemini Live](https://support.google.com/gemini/answer/15274899) | Independent, explicit media controls; stop when leaving | No always-on assistant or cloud media path |

The product uses no reference images at runtime. The two scenes are original nano-banana-3 generations bundled locally as WebP:

- `public/images/wood-keys-hero.webp` — 1920 × 1280 horizontal walnut table with brass keys, olive notebook and dish.
- `public/images/wood-keys-detail.webp` — 1080 × 1920 vertical close-up of the same everyday objects.

## Before and after

| Area | Previous direction (`e98f439`) | Current direction |
| --- | --- | --- |
| Palette | Porcelain `#F6F7FA`, ink `#182033`, cobalt `#294BC5` | Warm charcoal `#171310`, smoked brown/olive shadows, off-white `#F4EFE6`, sparing ember `#D47443` |
| Desktop `/` | Full-width editorial site with horizontal header, split hero, wide workspace and no phone | Product page: large physical phone on a dark wood/photo stage, top-left brand, small useful nav, one **Open Memento** action |
| App shell | Responsive site that became a desktop workspace | Camera-style app at all sizes: compact header, one primary capture action, safe-area four-tab bar, centred 46 rem canvas |
| Empty state | Porcelain cards, feature explanation, large hero and secondary copy | Full-bleed example photo, one **Example photo** label, one instruction, two concrete actions |
| History | Library-first list | Date-grouped recent placements with a thumbnail only when a real photo exists |
| Media | Familiar shutter controls inside a light card system | Dark camera surround, separate camera/mic, visible Stop/Retake/Use, same framing in live and review |

There is no cobalt or porcelain left in the product. Warm utility class names such as `teal` and `paper` are retained internally for compatibility, but their values are ember and charcoal.

## Tokens

| Token | Value | Use |
| --- | --- | --- |
| `paper` | `#171310` | Page and app canvas |
| `paper-raised` | `#221C17` | Cards, dialogs, raised controls |
| `paper-sunken` | `#100D0B` | Inputs, quiet wells |
| `paper-line` | `#3A3128` | Borders and dividers |
| `paper-field` | `#7A6958` | Interactive input outlines |
| `ink` | `#F4EFE6` | Primary text |
| `ink-soft` | `#D8CFC1` | Secondary copy |
| `ink-muted` | `#A99E8F` | Help, metadata |
| `ink-faint` | `#95887B` | Placeholder and quiet counts |
| `teal` (ember) | `#D47443` | Primary actions, focus companion, active accent |
| `teal-deep` (bright ember) | `#F0A06D` | Active tab text, links, hover |
| `teal-soft` | `#35251C` | Selected tab pill, ember callouts |
| `olive` | `#8C9272` | Restrained secondary accent |
| `clay` | `#E0785E` | Destructive actions and validation |

Primary button label is `#1B120D` on ember, not white. Measured contrast:

| Pair | Ratio |
| --- | --- |
| `#F4EFE6` on `#171310` | 16.13:1 |
| `#D8CFC1` on `#171310` | 11.97:1 |
| `#A99E8F` on `#171310` | 7.01:1 |
| `#95887B` on `#221C17` | 4.88:1 |
| `#95887B` on `#171310` | 5.35:1 |
| `#95887B` on `#100D0B` | 5.61:1 |
| `#7A6958` input outline on `#221C17` | 3.20:1 |
| `#7A6958` input outline on `#100D0B` | 3.68:1 |
| `#1B120D` on `#D47443` | 5.60:1 |
| `#F0A06D` focus on `#171310` | 8.75:1 |

Interactive text inputs and selects use the warm `#7A6958` outline rather than the decorative `#3A3128` divider, measuring 3.20:1 against a raised card and 3.68:1 against a sunken field. Focus switches the border to ember `#D47443` (6.38:1 against the field surround) and adds a four-pixel translucent ring, so focus remains distinct from the resting outline.

Typography uses local Avenir/Helvetica-class system sans only. Display headings are tightly tracked; body copy stays at comfortable line height. The layout uses a 4/8 px rhythm and 44 px minimum interactive targets.

## Desktop product page (`/`)

At 900 px and wider the page is a two-column product composition:

- top-left ring mark and Memento wordmark;
- small **How it works** anchor and **Privacy** link;
- headline “Put it down. Find it later.” with the second line in muted off-white;
- short privacy/local-memory copy and one ember **Open Memento** action to `/app`;
- a large original photographic plate of a hand holding a slim phone, cropped to 700 × 1540 and bundled as `public/images/aerium-held-phone.webp`;
- below-fold “A memory, not a monitor.” explanation only.

The phone screen is a passive, non-interactive instance. A 390 × 812 `EmptyMemoryScene` is placed inside the measured screen rectangle of the photograph (`left 23.3%`, `top 12.35%`, `width 53%`, `height 50.25%`) and scaled to the plate. It uses `compact` sizing, inert spans instead of links, no IndexedDB read, no iframe and no sensors. The page labels it “Illustrative interface · no personal data”. This shared component is the single source of truth for the scene image, label, instruction, action order and bottom-tab order, so the marketing phone cannot drift from `/app`.

At 900 px the stage is 403 × 620 and the phone plate is 440 px wide. At 1440 px the stage is 647 × 730 and the plate is 560 px wide. The whole composition is rotated 8° clockwise; the screen overlay rotates with it. The stage remains inside the first viewport at both sizes, with no horizontal overflow.

## Operational app (`/app`)

At every width `/app` uses the same camera-like shell: a sticky 64 px header with the ring/wordmark at top left and a labelled **Search** shortcut at top right, a centred 46 rem main column, and a fixed safe-area four-tab bar: Home, Teach, Recall, Library. Desktop does not switch to a different product shell; it simply gives the same tool more room.

The first-run Home is one immersive example scene, not a dashboard. It contains:

1. a full-height, full-bleed locally bundled photo;
2. one small **Example photo** label;
3. one instruction, “Teach a place to save your first object.”;
4. **Teach a place** and **Speak or type a command** as the two concrete actions;
5. the persistent bottom tabs.

There is no repeated “illustrative scene” caption, explanatory paragraph, fake detection, dummy control or automatic camera/mic. The image fills `calc(100svh - 11.5rem)` with a 26 rem minimum so it behaves like a camera view rather than a card.

Returning Home replaces the example with real records grouped by day (Today, Yesterday, then a date). Rows show object, place and relative time; a thumbnail appears only when that placement has a real user-confirmed photo. A text-only placement gets no thumbnail.

## Shared states and components

| Component | Default | Hover / active | Unavailable |
| --- | --- | --- | --- |
| Primary button | Ember fill, dark label, 48 px minimum | Bright ember | 50% opacity, no pointer |
| Secondary button | Translucent white, warm border, off-white label | Slightly stronger translucent surface | 50% opacity |
| Quiet action | Muted off-white, 44 px minimum | Off-white text and subtle warm fill | 50% opacity |
| Input / select / textarea | Sunken charcoal, visible warm border | Ember border plus soft ring | Clay border and alert text |
| Card | Raised charcoal, 24 px radius, thin warm border, soft black shadow | Whole-row links only | — |
| Mobile tab | 68 px row, icon plus label, 44 px target | Ember-soft pill and bright ember label | — |
| Search | Labelled 44 px pill at top right | Translucent warm surface and bright ember | — |
| Photo thumbnail | Real saved JPEG only, 48 px square | Row hover | Neutral icon, never a stock memory |

Focus is a visible 3 px `#F0A06D` outline with 3 px offset. `prefers-reduced-motion: reduce` reduces animation, transitions and smooth scrolling. Native dialogs keep focus trapping and Escape handling.

## Workflows

**Teach** keeps the hierarchical place form and its visible parent context. A primary action labelled **Teach a place** enters a one-shot guided session through router state; the neutral Teach tab and direct `/app/teach` stay sensor-off and keep the manual form plus a clear **Teach with camera and voice** launcher. The guided overlay opens the real portrait viewfinder first, then arms the existing local or Android on-device name recognizer. It has one large microphone, a 15-second bound, Stop/Retry, separate Camera off, Type instead, optional shutter/review/Use cover, and a visible Review place / Save place confirmation. The microphone pulses only while recognition is actually listening and the pulse becomes static under reduced motion. Camera denial continues with voice or typing; microphone denial continues with camera and typing; both unavailable leaves typing. Hide, Back, Cancel and unmount release both sensors and invalidate late events. Speech is parsed only as an editable place-name suggestion and never executes a command or saves automatically. **Remember** orders object and place first, then optional camera photo, note and aliases, then Review placement. The camera stays off until **Add a photo**; the live preview and captured review use the same framing, with Stop, Shutter, Use, Retake and Cancel. Tracks stop on capture, cancel, error, navigation, tab hide, page hide and unmount.

**Recall** puts the answer before help. The answer shows the confirmed place, time, provenance, uncertainty notice and any real photo labelled **User-confirmed photo** with “not object recognition” and “not a live or present-day view”.

**Library** is searchable and remains the full history. Object and place detail pages keep the existing correction and deletion paths. **Privacy** states the local-only boundary, export and clear-all behavior honestly.

**Command** remains deterministic. Its secondary action is labelled **Speak or type a command**, not a generic “Command box”; voice still requires an explicit tap, is capped at 15 seconds and produces editable text that never runs itself.

## Responsive behavior

| Width | Behavior |
| --- | --- |
| 320 × 700 | `/` replaces to `/app`; header brand at 16 px, Search at right, four 44 px tabs, example instruction and primary action above the tab bar, no overflow |
| 390 × 844 | Same app shell; primary action visible before the tab bar; scene fills the viewport |
| 768 × 1024 | `/` still replaces to `/app`; wider 24 px gutters; same tabs and max-width canvas |
| 900 × 800 | Desktop product page; 403 × 620 photographic held-phone stage; no bottom bar; **Open Memento** enters `/app` |
| 1440 × 900 | Desktop product page; 647 × 730 held-phone stage; headline and CTA at left; stage fully inside first viewport |

The mobile redirect is decided before paint by a route-level media-query wrapper, not by a landing component side effect. It uses `history.replace`, so a phone never sees the desktop page flash and cannot create a redirect loop. Direct `/app` and a reload of the replaced `/app` URL both render the same first-run screen.

## URL and data boundary

The IndexedDB schema is unchanged: one `memory` record with key `all`. Navigation keeps typed payloads in transient router state, not URLs. Clean routes are `/app/recall`, `/app/remember`, `/app/library/object` and `/app/library/location`. Legacy `/recall?q=…`, `/remember?objectName=…` and `/library/objects/:id` URLs are replaced at boot and on navigation without reading or echoing their contents. A legacy document request still reaches the host before JavaScript runs; the Privacy Centre documents that limitation.

There are no accounts, cloud services, external fonts, runtime remote images, analytics, background capture, AI vision or always-listening modes. The only optional network calls are same-origin loopback voice status/transcription requests on `127.0.0.1`.

## Mobile camera and Places gallery (newest approved direction)

The CARO three-screen board was viewed before this increment. Memento does not ship or reproduce its artwork. The shared qualities are structural: a quiet portrait live view, restrained corner guides, a dark thumb bar with one obvious shutter, and a staggered two-column archive rather than a dashboard.

### Add a photo

The optional camera is now a fixed, full-screen portal over the form rather than an inline card. It keeps the operational form underneath but locks body scroll and moves focus to a visible Close button.

| State | What the user sees | What is stored |
| --- | --- | --- |
| Closed | An optional camera row and **Add a photo**, or the primary guided **Teach a place** action | Nothing |
| Requesting | Dark screen, “Waiting for camera permission…” and **Cancel camera** | Nothing |
| Live | Portrait preview, centred “Frame the spot”, subtle corner and centre guides, dark bar with **Text only**, **Cancel camera** and one ember shutter. The guided Teach session adds a large microphone, editable name, **Camera off** and **Type instead** | Nothing |
| Review | The captured still, “Review photo”, **Retake**, **Use this photo**, **Cancel and keep text only** | A page-memory draft only |
| Confirmed placement | The normal review dialog shows the chosen still | A bounded JPEG inside the confirmed placement |

The still is centre-cropped to the displayed video aspect before downscaling, so the saved photo matches the live frame rather than silently showing extra scene. The overlay stops tracks on capture, Close, Text only, Escape, page hide, visibility change, track end and unmount. Late permission results are ignored after cancellation. The web and Android wrappers use the same overlay.

At 390 × 844 the preview is full-height within a 30 rem maximum column, with safe-area top/bottom padding, 44 px controls and a 72 px shutter target. The header stays dark and sparse; no feature cards, telemetry or fake detection are added.

### Library > Places

Places is a compact masonry contact sheet using CSS `columns-2` at phone widths and a slightly larger gap from 640 px. Each tile is a real place, not an album.

Image priority is deliberately narrow:

1. the place's own explicitly confirmed **Place cover**;
2. otherwise, the newest surviving confirmed placement photo at that **exact** place;
3. otherwise, a named text-first tile.

A child place's photo is never borrowed for its parent. There is no stock image, placeholder, generated memory or fabricated date. Image tiles show the real confirmed date and place name over a strong bottom scrim; cover tiles add “Place cover ·”. Text-only tiles use the raised charcoal surface, a faint olive radial light, a layers icon, the place name, parent path and counts. Tiles open the existing location detail; search, history, relocation and deletion continue through the real engine.

### Optional place cover

A place can now have its own real cover without inventing an object placement. The existing Place detail has a **Place cover** section:

- **Add a cover photo** or **Replace cover photo** opens the same immersive camera/review;
- **Use this photo** only creates a page-memory draft;
- **Save cover** is the explicit confirm that writes `cover.photo` and `cover.confirmedAt` into the location record;
- **Discard selected cover** drops the draft; cancel, retake, Back, background or navigation store nothing and release the camera;
- **Remove cover** asks for confirmation, releases the image and lets the gallery fall back to an exact-place placement photo.

The JSON export includes covers because they live inside `locations`. Clear-all and place deletion remove them. Existing places without a cover remain valid and render as placement-photo or text-first tiles.

### Before / after

Before this increment, Add a photo was an inline preview inside the Remember card, and Places was a vertical list of rows. After it, Add a photo is an immersive portrait viewfinder and Places is a two-column photo/text contact sheet. The deterministic engine, IndexedDB schema, clean URLs, desktop product page and loopback voice behavior are unchanged. The two approved screens intentionally supersede the earlier no-visual-change constraint for those screens only.

### Desktop Aerium-style held phone (newest desktop increment)

The desktop `/` hero uses an original generated photograph: a warm low-key hand rising from the bottom of a smoked inset stage, holding a slim phone with a matte-black screen. The plate is bundled locally and is not the Aerium artwork; no reference asset ships in the product.

Layering follows the reference's structure rather than its artwork: a smoked panel border, a faint 46 px grid, a radial ember/olive glow, a translucent offset glass plate, the photographic phone and a bottom vignette. The real Memento first-run screen is live HTML inside the measured screen rectangle, so the interface cannot drift from the operational app. `DesktopHeldPhoneHero.tsx`, the plate and the `.desktop-*` rules are desktop-only; the operational `/app` routes and mobile assets are untouched.

Copy, header, nav and the single **Open Memento** action remain outside the stage and usable at 900 and 1440. No forms, dead downloads or new sections were added; the below-fold “A memory, not a monitor.” section and footer remain.

### Android delivery and offline voice

The production build is bundled into `android/app/src/main/assets/www` and served from the secure app-local origin `https://appassets.androidplatform.net/app`. The asset handler normalizes the slash stripped by `WebViewAssetLoader.addPathHandler("/")`, so cold `/app`, nested routes and reloads no longer resolve to a literal `www/app` file. The APK has no `INTERNET` permission, app-private WebView storage and Android Back navigation.

The Android wrapper requests `CAMERA` and `RECORD_AUDIO` only at explicit user actions. Camera shutdown moved to `onStop`, so an Android permission sheet does not fire synthetic `pagehide` and invalidate the pending capture. An open live/review dialog consumes Android Back before history navigation.

Speak uses native on-device English first (`SpeechRecognizer.createOnDeviceSpeechRecognizer`, `en-GB`, `checkRecognitionSupport` on API 33+). Pending, downloadable or missing native English is never downloaded. The fallback is the bundled Vosk small English (US acoustic) model `vosk-model-small-en-us-0.15` with `vosk-android:0.3.75` and `jna:5.18.1`; it is copied once into private app storage. The model is 68 MB uncompressed, Apache-2.0, and no audio is written to disk or sent over a network. The editable transcript still needs Run and confirmation. See `android/README.md` and `THIRD_PARTY_NOTICES.md`.
