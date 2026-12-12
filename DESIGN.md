# Memento redesign

Memento is a local spatial-memory aid. The redesign keeps the product’s existing jobs and makes the two everyday actions — recording a placement and asking where something was last confirmed — unmistakable on the first screen. It borrows familiar web conventions rather than inventing a novel navigation model, and it keeps the memory language honest: an answer is a confirmed past placement, never a live location or object recognition.

## Design direction

The system is porcelain, ink and cobalt: a cool, quiet surface for reading, a strong single action colour, and slate for secondary information. Typography is a local system sans so the production build never requests a remote font. Corners are softly squared, spacing follows a 4/8 px rhythm, and all primary controls meet at least a 44 px target.

| Token | Value | Use |
| --- | --- | --- |
| `paper` | `#F6F7FA` | Page canvas |
| `paper-raised` | `#FFFFFF` | Cards, header, controls |
| `paper-sunken` | `#EDF0F5` | Quiet wells, icon tiles, hover |
| `paper-line` | `#D7DEE9` | Borders and dividers |
| `ink` | `#182033` | Primary text |
| `ink-soft` | `#35425A` | Secondary text |
| `ink-muted` | `#526078` | Body copy and help |
| `ink-faint` | `#637089` | Metadata and placeholder |
| `cobalt` / `teal` utility | `#294BC5` | Primary actions, active navigation, focus |
| `cobalt-deep` / `teal-deep` | `#1C369F` | Hover and active state, active tab text |
| `cobalt-soft` / `teal-soft` | `#E9EEFC` | Selected navigation, quiet callouts |
| `clay` | `#A23D2B` | Destructive action and validation |

Text colours were chosen for normal-size AA contrast on porcelain and white. The deeper cobalt is used for active text where the lighter cobalt would be marginal on a soft background. Focus is always a visible 3 px cobalt outline with 3 px offset, not a colour change alone.

## Responsive shell

| Width | Shell |
| --- | --- |
| 320–899 px | Sticky 64 px header: clickable Memento mark and wordmark at top left; labelled **Search** shortcut to Recall at top right. A persistent four-tab bar sits at the bottom with Home, Remember, Recall and Library, plus `env(safe-area-inset-bottom)` padding. Main content has 16 px side padding and bottom clearance above the tabs. |
| 390 × 844 reference | The headline, short explanation, full-width Remember and Recall actions, Teach shortcut and local-only note are visible before scrolling. With no saved data, the captioned example illustration follows; once real placements exist, a compact real-memory panel replaces it and the illustration is not rendered. |
| 768 px tablet | Same mobile navigation and four-tab bar, with wider gutters and two-column utility cards. Workflow pages use their natural two-column layout only when space is sufficient. |
| 900 px and up | Full-width desktop header with the clickable wordmark, a horizontal Home, Teach, Remember, Library, Command and Privacy navigation, and a clearly labelled Search action at the far right wired to `/recall`. No bottom bar. Home becomes an editorial split hero with the illustration on the right and a wide two-column workspace below. |

Teach and Command remain one tap from the mobile Home page in a “More ways in” strip. On desktop they are direct header items and footer links. The mobile header deliberately does not hide the wordmark behind a menu icon.

## Components and states

| Component | Default | Hover / active | Disabled / unavailable | Notes |
| --- | --- | --- | --- | --- |
| Primary button | Cobalt fill, white label, 48 px minimum | Deeper cobalt | 50% opacity, no pointer | Used for Remember, Ask, Review, Use photo and confirmations |
| Secondary button | White, porcelain border, ink label | Cobalt-soft surface and cobalt border | 50% opacity | Recall, Retake and safe alternatives |
| Quiet button | No fill, slate label, 44 px minimum | Porcelain sunken surface | 50% opacity | History, cancel and tertiary links |
| Input / select / textarea | White, 48 px minimum, visible border | Cobalt border plus 4 px soft focus ring | Error uses clay border and alert text | Labels remain visible; hints are associated in the existing implementation |
| Card | White, 18 px radius, 1 px border, low shadow | Used for whole-row links only | — | No glassmorphism or decorative gradients |
| Mobile tab | Icon plus text, 68 px row, 44 px target | Cobalt-soft icon pill and deep-cobalt label | — | Safe-area padding always applied |
| Search action | Bordered 44 px control with icon and visible “Search”; mobile shortcut at top right, desktop action at far right | Cobalt-soft surface and deep-cobalt label, including `aria-current` on Recall | — | Always links to clean `/recall`, never carries a query; keyboard reachable after the nav items |
| Photo thumbnail | Real saved photo only, 48 px square | Row hover | Generic box icon when no photo exists | Never a stock image or fabricated memory |

Motion is limited to short colour transitions. `prefers-reduced-motion: reduce` removes non-essential animation, smooth scrolling and transition duration. Dialogs retain their native focus management and visible backdrop.

## Workflow hierarchy

Home puts **Remember something** and **Recall a location** first. The empty-state hero illustration has one visible caption, “Example placement · Keys on a study table”, plus a screen-reader-only disclaimer; it is never presented as a saved memory, live camera view or present-day verification. Returning users see their actual recent placements in that space instead, and the example illustration is not rendered while real memories exist.

Remember orders the form as object name, place, optional camera photo, optional note and aliases, then Review placement. The camera is off by default. Its live view uses a near-black surround with a labelled shutter, visible **Stop camera**, and a separate review state with **Use this photo**, **Retake** and **Cancel**. No stream starts without the explicit **Add a photo** action. Camera and microphone remain separate controls.

Recall places the answer immediately after the search form. The answer shows the actual object, confirmed place, recording time, source/provenance, optional user-confirmed photo and an explicit “memory, not a live location” warning. Supporting help appears only after the answer.

Library is a searchable set of rows. An object row shows a thumbnail only when the latest placement has an actual user-confirmed photo. Otherwise it uses a neutral object icon. Places use a separate place icon and the existing Objects/Places tabs.

## Reference rationale

Jakob Nielsen’s [“End of Web Design”](https://www.nngroup.com/articles/end-of-web-design/) states Jakob’s Law: users spend most of their time on other sites and expect familiar conventions. It also warns that small screens should spend little space on navigation except the most necessary, which makes standard placement and labelling more important. Memento therefore keeps the clickable logo at top left, uses plain labels, gives the four recurring jobs a persistent tab bar, and keeps the same service identity across mobile and desktop rather than inventing a different product shell for each.

Nielsen Norman Group’s [centered-logo study](https://www.nngroup.com/articles/centered-logos/) compared 14 fashion-retail sites, 8 with centered logos and 6 with left-aligned logos, with 50 participants. Users were about six times as likely to fail to reach the homepage in one click when the logo was centered; left-aligned logos were significantly better (p < .05, chi-square). The article also recommends a left logo plus a real Home link. Memento uses a top-left clickable wordmark at every width and a named Home tab on mobile.

The [Caro smart-camera concept](https://dribbble.com/shots/26559151-Caro-Smart-Camera-Mobile-App) organises captured events through a visual calendar and structured event logging. Memento adopts the chronology and capture-to-review separation, not wildlife recognition or surveillance claims: placements are ordered by confirmed time and the Library exposes the actual saved record.

The [Nikon mobile concept](https://dribbble.com/shots/25664957-Nikon-Mobile-App-Video-Management-Solution) separates remote capture controls from the gallery used to view and organise footage. Memento similarly separates the opt-in camera review inside Remember from the Memory Library, and makes no remote-control or present-day viewing claim.

Google’s [Gemini Live help](https://support.google.com/gemini/answer/15274899) documents independent microphone and camera controls; the camera turns off when the user leaves the app and does not automatically resume on return. Memento keeps camera and microphone as separate explicit actions and goes further: tracks stop on capture, cancel, navigation, errors, tab hide and unmount, and never restart automatically.

## Scope and privacy

The redesign changes presentation and hierarchy only. It retains the IndexedDB `memory` record with key `all`, transient navigation state, clean URLs and legacy-path sanitisation, offline text, opt-in camera context, loopback-only speech, deterministic command review and the same deletion behavior. There are no accounts, cloud services, background capture, AI vision or runtime remote assets. The bundled hero photo is a local illustration and carries no claim about a user’s saved data.
