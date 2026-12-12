import { useState } from "react";
import { Link } from "react-router-dom";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { Field, PageHeader } from "../components/Fields";
import { ShieldIcon, TrashIcon } from "../components/Icons";
import { useMemory } from "../state/MemoryProvider";

export function Privacy() {
  const { data, clearAll, notify } = useMemory();
  const [clearing, setClearing] = useState(false);
  const [confirmation, setConfirmation] = useState("");
  const [busy, setBusy] = useState(false);
  const [exported, setExported] = useState(false);

  async function handleClear() {
    setBusy(true);
    try {
      await clearAll();
      notify("All local memories deleted");
      setClearing(false);
      setConfirmation("");
    } finally {
      setBusy(false);
    }
  }

  function handleExport() {
    const payload = {
      app: "Memento",
      formatVersion: 1,
      exportedAt: new Date().toISOString(),
      locations: data.locations,
      objects: data.objects,
      placements: data.placements,
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = `memento-backup-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    URL.revokeObjectURL(url);
    setExported(true);
  }

  return (
    <div className="max-w-3xl">
      <PageHeader
        title="Your memories, under your control"
        description="Memento is built so that remembering where you put something does not require recording your life. Here is exactly what that means — including the limits."
      />

      <section className="card mb-5 p-6">
        <div className="flex items-start gap-4">
          <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-teal-soft text-teal-deep">
            <ShieldIcon className="h-5 w-5" />
          </span>
          <div>
            <h2 className="font-display text-xl text-ink">Stored only in this browser</h2>
            <p className="muted mt-2">
              Every place, object and placement is saved in this browser’s IndexedDB database. It is
              not sent to Manus, to Memento’s creators, or to any other service. There is no account
              and no cloud sync.
            </p>
          </div>
        </div>

        <dl className="mt-6 grid grid-cols-3 gap-3">
          {[
            ["Places", data.locations.length],
            ["Objects", data.objects.length],
            ["Placements", data.placements.length],
          ].map(([label, count]) => (
            <div key={label} className="rounded-xl border border-paper-line bg-paper px-4 py-3">
              <dt className="text-xs font-medium uppercase tracking-[0.1em] text-ink-faint">{label}</dt>
              <dd className="mt-1 font-display text-2xl text-ink">{count}</dd>
            </div>
          ))}
        </dl>
      </section>

      <section className="card mb-5 p-6">
        <h2 className="font-display text-xl text-ink">The honest limits</h2>
        <ul className="mt-4 space-y-3.5 text-[0.95rem] leading-relaxed text-ink-soft">
          <li className="flex gap-3">
            <span aria-hidden="true" className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-teal" />
            <span>
              <strong className="font-semibold text-ink">Browser-local storage is not encrypted by Memento.</strong>{" "}
              Anyone with access to your unlocked device and browser profile may be able to read these
              memories. We do not claim that they are encrypted or completely secure.
            </span>
          </li>
          <li className="flex gap-3">
            <span aria-hidden="true" className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-teal" />
            <span>
              <strong className="font-semibold text-ink">Clearing browser data can erase your memories.</strong>{" "}
              Clearing site data, using “clear browsing data”, resetting the browser, uninstalling it,
              or using private/incognito windows may remove everything saved here. There is no remote
              backup.
            </span>
          </li>
          <li className="flex gap-3">
            <span aria-hidden="true" className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-teal" />
            <span>
              <strong className="font-semibold text-ink">This browser only.</strong> Memories do not
              appear in another browser, on another device, or in a different browser profile.
            </span>
          </li>
          <li className="flex gap-3">
            <span aria-hidden="true" className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-teal" />
            <span>
              <strong className="font-semibold text-ink">A backup is a file you keep.</strong> The
              download below is an ordinary JSON file. Once you save it, it is your responsibility;
              Memento cannot recover it for you.
            </span>
          </li>
        </ul>
      </section>

      <section className="card mb-5 p-6">
        <h2 className="font-display text-xl text-ink">What Memento does not do</h2>
        <ul className="mt-4 grid gap-3 text-[0.95rem] text-ink-soft sm:grid-cols-2">
          {[
            "No telemetry or analytics",
            "No external AI requests",
            "No continuous camera access",
            "No remote image analysis",
            "No continuous microphone access",
            "No raw video or audio storage",
            "No personal memory content in logs",
            "No memory content or IDs in URLs",
            "No advertising identifiers",
            "No third-party tracking scripts",
          ].map((item) => (
            <li key={item} className="flex items-start gap-2.5">
              <span aria-hidden="true" className="mt-0.5 text-teal">
                ✓
              </span>
              {item}
            </li>
          ))}
        </ul>
        <p className="mt-4 text-sm leading-relaxed text-ink-muted">
          You can confirm this yourself: open your browser’s developer tools, switch to the Network
          tab, and use Memento. Saving a place or asking a question does not create any request. The
          page only loads its own application files.
        </p>
      </section>

      <section className="card mb-5 p-6">
        <h2 className="font-display text-xl text-ink">Your address bar is not a memory store</h2>
        <p className="muted mt-2">
          Object names, aliases, notes, questions, and the IDs of places or objects are never written
          into the page URL, its search string, its hash, a referrer, or a log. Shortcuts such as
          “Recall it” and “Record a new location” pass their details through local navigation state
          only. Prefilled forms are cleared after use, and detail pages read an opaque ID from that
          local state rather than from the address.
        </p>
        <p className="muted mt-3">
          Reloading a prefilled form gives you an empty form; reloading or directly opening a detail
          page asks you to choose the item again from the Memory Library. Older links that used
          <code className="mx-1 rounded bg-paper-sunken px-1.5 py-0.5 text-[0.85em]">?q=…</code>
          or identifier paths are replaced at the app boundary without displaying their contents.
        </p>
        <div className="mt-4 rounded-xl border border-[#5C4A2E] bg-[#2E271C] px-4 py-3.5">
          <p className="text-sm leading-relaxed text-[#D8BE8A]">
            <strong className="font-semibold">An old bookmark can still reach a host first.</strong>{" "}
            A browser must request a bookmarked URL before any JavaScript can clean it. If that URL
            contains an old query or ID, the host or proxy serving the app may see it in its access
            log. This cannot be undone from inside the page. Remove old bookmarks, or use the
            standalone build locally, where the only host is your own machine. New Memento URLs never
            contain memory content or IDs.
          </p>
        </div>
      </section>

      <section className="card mb-5 p-6">
        <div className="flex items-start gap-4">
          <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-teal-soft text-teal-deep">
            <ShieldIcon className="h-5 w-5" />
          </span>
          <div>
            <h2 className="font-display text-xl text-ink">Optional photo context, on your terms</h2>
            <p className="muted mt-2">
              The camera is off by default and is never opened in the background. It starts only
              after you tap “Add a photo” on the Remember form, “Add a cover photo” on an existing
              place, or a primary “Teach a place” action that opens the guided session. You see the
              live preview, take one still, and can retake or cancel before choosing “Use this
              photo.” Every camera track is stopped as soon as the still is taken, and also on
              cancel, error, tab hiding, navigation, or leaving the page.
            </p>
            <p className="muted mt-3">
              A placement photo is stored only if you tap “Use this photo” and then confirm the
              placement. A place cover is stored only if you tap “Use this photo” and then tap “Save
              cover” on the place itself. Both are small compressed JPEGs (at most 640 px on the long
              edge and about 96 KB) kept in local IndexedDB with that placement or place. They are
              not uploaded and are never analyzed by Memento or any remote service. There is no
              object recognition.
            </p>
            <p className="muted mt-3">
              Recall and history show the saved still with the label “User-confirmed photo” and the
              time it was taken. It records what you chose to capture at that moment. It is not a
              live view, not proof of where an object is now, and not a present-day verification.
              A place cover appears first in the Places gallery; otherwise the latest confirmed
              photo at that exact place is used. Removing the cover, deleting the place, deleting its
              placement, forgetting the object, or clearing all data releases the relevant image.
              Cancelling or retaking leaves no new image behind.
            </p>
            <p className="muted mt-3">
              Camera access needs a browser with camera support and a secure page (HTTPS or
              localhost). If it is unavailable or permission is refused, the text form still works,
              the guided session continues with voice or typing, and no photo is stored. The JSON export includes any placement photos and place covers
              you confirmed.
            </p>
          </div>
        </div>
      </section>

      <section className="card mb-5 p-6">
        <div className="flex items-start gap-3">
          <span className="grid h-10 w-10 shrink-0 place-items-center rounded-full bg-teal-soft text-teal-deep">
            <ShieldIcon className="h-5 w-5" />
          </span>
          <div>
            <h2 className="font-display text-xl text-ink">Optional voice, processed on this device</h2>
            <p className="muted mt-2">
              Voice commands are off by default and start only after you tap “Speak a command” in
              the command box, or start the guided “Teach with camera and voice” session. Recording is capped at 15 seconds; there is no always-listening mode
              and no microphone access before that tap. In the guided Teach session, the camera is
              requested first and the microphone only after the camera settles and the offline
              engine reports ready. Every microphone track is stopped on stop, timeout, cancel,
              error, tab hiding, navigation, or leaving the page.
            </p>
            <p className="muted mt-3">
              Audio is sent only to the optional loopback runner on this same computer at
              127.0.0.1, decoded and transcribed in memory, and discarded after the request. It is
              not sent to a cloud speech service, not used by the browser’s Web Speech service, and
              not logged or saved by Memento. The runner binds to loopback only, checks the local
              Host and Origin, caps request size and audio duration, and loads a faster-whisper-base
              model from a local directory you provide. It does not download model weights.
            </p>
            <p className="muted mt-3">
              In the Android app, voice never leaves the phone. Speak first uses an installed
              Android on-device English model when one is available. If that model is missing,
              pending or not installed, Memento uses its bundled Vosk small English (US acoustic)
              model instead; it does not download a model or use a cloud recognizer. The APK has no
              INTERNET permission. Audio is processed in memory and is not recorded or saved by
              Memento; the editable transcript still needs your separate Run and confirmation.
            </p>
            <p className="muted mt-3">
              In the guided Teach session, speech is treated only as a place-name suggestion. “This
              is my bedroom” becomes the editable suggestion “Bedroom”; it is never executed as a
              command, never takes a photo by itself and never saves a place. “Bedroom” and “Study
              Table” work as names. The session offers Stop, Retry, Camera off, Type instead and
              Cancel/Back, and releases both sensors when it closes or the app is hidden. Outside
              that session, a voice transcript is placed in the ordinary command box as editable
              text. It is never run or saved automatically: you review or edit it, press Run, and
              use the existing confirmation dialog. A spoken Remember command can also include the optional photo
              context; one confirmation saves the placement, text and photo together. If the local
              runner or model is unavailable, or microphone permission is refused, typed commands
              keep working. The voice runner does not store your memories; places, objects,
              placements and photos stay in this browser’s IndexedDB.
            </p>
          </div>
        </div>
      </section>

      <section className="card mb-5 p-6">
        <h2 className="font-display text-xl text-ink">Your controls</h2>
        <div className="mt-4 space-y-4">
          <div className="flex flex-col gap-3 rounded-xl border border-paper-line bg-paper px-4 py-4 sm:flex-row sm:items-center sm:justify-between">
            <div>
              <p className="font-medium text-ink">Inspect or correct memories</p>
              <p className="text-sm text-ink-muted">Every place and object can be opened, edited or deleted.</p>
            </div>
            <Link to="/app/library" className="btn-secondary shrink-0">
              Open Memory Library
            </Link>
          </div>

          <div className="flex flex-col gap-3 rounded-xl border border-paper-line bg-paper px-4 py-4 sm:flex-row sm:items-center sm:justify-between">
            <div>
              <p className="font-medium text-ink">Download a copy</p>
              <p className="text-sm text-ink-muted">
                A JSON file created and downloaded in this tab.
              </p>
            </div>
            <button type="button" className="btn-secondary shrink-0" onClick={handleExport}>
              {exported ? "Download again" : "Download my data"}
            </button>
          </div>

          <div className="flex flex-col gap-3 rounded-xl border border-clay/35 bg-clay-soft/50 px-4 py-4 sm:flex-row sm:items-center sm:justify-between">
            <div>
              <p className="font-medium text-ink">Delete everything</p>
              <p className="text-sm text-ink-muted">
                Permanently removes all places, objects and placements from this browser.
              </p>
            </div>
            <button
              type="button"
              className="btn-danger shrink-0"
              onClick={() => {
                setConfirmation("");
                setClearing(true);
              }}
            >
              <TrashIcon className="h-4 w-4" />
              Clear all data
            </button>
          </div>
        </div>
      </section>

      <section className="rounded-xl2 border border-paper-line bg-paper-sunken/60 p-6">
        <p className="eyebrow">Looking ahead</p>
        <h2 className="mt-2 font-display text-xl text-ink">Local voice is available; AI vision is not</h2>
        <p className="muted mt-2">
          Voice uses the optional loopback runner described above; it is not cloud speech and not a
          browser speech service. Camera access is limited to the optional, tap-to-start photo
          context; there is no video recording, continuous capture, object recognition or image
          understanding. Local AI vision and cloud AI remain out of scope, and no simulated AI
          behaviour is included.
        </p>
        <Link to="/app" className="btn-quiet mt-4 -ml-3">
          ← Back to Memento
        </Link>
      </section>

      <ConfirmDialog
        open={clearing}
        title="Delete all memories?"
        description="This permanently removes every place, object, placement and attached photo stored in this browser. It cannot be undone, and Memento keeps no backup."
        confirmLabel="Delete everything"
        tone="danger"
        busy={busy}
        confirmDisabled={confirmation !== "DELETE"}
        onConfirm={handleClear}
        onClose={() => setClearing(false)}
      >
        <Field
          label="Type DELETE to confirm"
          htmlFor="confirm-clear"
          hint="This is deliberately awkward: there is no undo."
        >
          <input
            id="confirm-clear"
            className="input"
            value={confirmation}
            onChange={(event) => setConfirmation(event.target.value)}
            autoComplete="off"
            placeholder="DELETE"
            autoFocus
          />
        </Field>
      </ConfirmDialog>
    </div>
  );
}
