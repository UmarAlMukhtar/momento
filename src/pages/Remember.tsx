import { useMemo, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { EmptyState, InlineMessage } from "../components/EmptyState";
import { Field, PageHeader } from "../components/Fields";
import { BoxIcon, CheckIcon, ClockIcon, MapPinIcon } from "../components/Icons";
import { LocationSelect } from "../components/LocationSelect";
import { PhotoContextField } from "../components/PhotoContextField";
import { flattenLocations } from "../engine/locations";
import { matchObject } from "../engine/engine";
import type { PhotoContext } from "../engine/types";
import { objectLink, recallLink, useConsumedPrefill } from "../lib/navigation";
import { formatAbsolute } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

export function Remember() {
  const { data, remember, notify } = useMemory();
  const prefill = useConsumedPrefill("remember");

  const [objectName, setObjectName] = useState(prefill?.objectName ?? "");
  const [aliases, setAliases] = useState("");
  const [locationId, setLocationId] = useState(prefill?.locationId ?? "");
  const [note, setNote] = useState("");
  const [photo, setPhoto] = useState<PhotoContext | null>(null);
  const [cameraActive, setCameraActive] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [saved, setSaved] = useState<{ objectName: string; locationPath: string; objectId: string } | null>(null);

  const nodes = useMemo(() => flattenLocations(data.locations), [data.locations]);
  const selectedPath = nodes.find((n) => n.location.id === locationId)?.path ?? "";
  const existing = useMemo(() => (objectName.trim() ? matchObject(data, objectName) : null), [data, objectName]);
  const existingObject = existing?.status === "found" ? existing.object : undefined;
  const aliasList = aliases
    .split(",")
    .map((a) => a.trim())
    .filter(Boolean);

  function handleReview(event: FormEvent) {
    event.preventDefault();
    setError(null);
    setSaved(null);
    if (cameraActive) {
      setError("Finish or cancel the photo first.");
      return;
    }
    if (!objectName.trim()) {
      setError("Name the object, such as “Keys”.");
      return;
    }
    if (!locationId) {
      setError("Choose where the object is. If it isn’t listed, teach that place first.");
      return;
    }
    if (!data.locations.some((l) => l.id === locationId)) {
      setError("That place no longer exists. Choose another.");
      return;
    }
    setConfirming(true);
  }

  async function handleConfirm() {
    setBusy(true);
    try {
      const result = await remember({
        objectName,
        aliases: aliasList,
        locationId,
        note,
        provenance: "form",
        existingObjectId: existingObject?.id,
        photo,
      });
      const path = nodes.find((n) => n.location.id === locationId)?.path ?? selectedPath;
      setConfirming(false);
      setSaved({ objectName: result.object.name, locationPath: path, objectId: result.object.id });
      notify(`${result.object.name} saved at ${path}`);
      setNote("");
      setAliases("");
      setPhoto(null);
    } catch (err) {
      setConfirming(false);
      setError(err instanceof Error ? err.message : "This placement could not be saved.");
    } finally {
      setBusy(false);
    }
  }

  if (nodes.length === 0) {
    return (
      <div>
        <PageHeader
          backTo="/"
          backLabel="Home"
          eyebrow="Step two"
          title="Remember an object"
          description="Save where something is, with a note and a confirmation step."
        />
        <EmptyState
          icon={<MapPinIcon className="h-6 w-6" />}
          title="Teach a place first"
          action={
            <>
              <Link to="/teach" className="btn-primary">
                Teach a place
              </Link>
              <Link to="/command" className="btn-secondary">
                Use the command box
              </Link>
            </>
          }
        >
          Memento needs at least one place before it can record where an object is. A bedroom or a
          desk is enough to start.
        </EmptyState>
      </div>
    );
  }

  return (
    <div className="grid gap-8 lg:grid-cols-[minmax(0,34rem)_minmax(0,1fr)] lg:gap-12">
      <div>
        <PageHeader
          backTo="/"
          backLabel="Home"
          eyebrow="Step two"
          title="Remember an object"
          description="Tell Memento where something is right now. You’ll review the placement before it is saved."
        />

        {saved ? (
          <div className="mb-5 rounded-xl2 border border-teal-line bg-teal-soft p-5" role="status">
            <div className="flex items-start gap-3">
              <span className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-teal text-white">
                <CheckIcon className="h-5 w-5" />
              </span>
              <div>
                <p className="font-semibold text-teal-deep">Saved to this browser</p>
                <p className="mt-1 text-sm leading-relaxed text-teal-deep">
                  {saved.objectName} is now recorded at {saved.locationPath}. You can ask for it on
                  the Recall page.
                </p>
                <div className="mt-3 flex flex-wrap gap-3">
                  <Link {...recallLink(saved.objectName)} className="btn-primary min-h-11 px-4 text-sm">
                    Recall it
                  </Link>
                  <Link {...objectLink(saved.objectId)} className="btn-quiet min-h-11 text-sm">
                    View its history
                  </Link>
                </div>
              </div>
            </div>
          </div>
        ) : null}

        <form onSubmit={handleReview} className="card space-y-5 p-5 sm:p-6" noValidate>
          <Field
            label="What is the object?"
            htmlFor="remember-object"
            hint="A short name you will use later, such as “Keys” or “Passport”."
            error={error}
          >
            <input
              id="remember-object"
              className={`input ${error ? "input-error" : ""}`}
              value={objectName}
              onChange={(event) => setObjectName(event.target.value)}
              placeholder="e.g. Keys"
              autoComplete="off"
              aria-invalid={Boolean(error)}
              list="known-objects"
            />
            <datalist id="known-objects">
              {data.objects.map((object) => (
                <option key={object.id} value={object.name} />
              ))}
            </datalist>
          </Field>

          {existingObject ? (
            <InlineMessage title={`Adding a new placement to “${existingObject.name}”`}>
              This object already exists, so its earlier placements will stay in its history.
            </InlineMessage>
          ) : existing?.status === "ambiguous" ? (
            <InlineMessage tone="warning" title="This name matches more than one saved object">
              Open the object in the Memory Library and add the placement from its page, so the
              right object is updated.
            </InlineMessage>
          ) : null}

          <Field
            label="Where is it?"
            htmlFor="remember-location"
            hint={
              <Link to="/teach" className="font-medium text-teal-deep underline underline-offset-2">
                Teach another place
              </Link>
            }
          >
            <LocationSelect
              id="remember-location"
              value={locationId}
              onChange={setLocationId}
              includeNone="Choose a place…"
            />
          </Field>

          <PhotoContextField
            value={photo}
            onChange={setPhoto}
            onActiveChange={setCameraActive}
          />

          <Field
            label="Any detail that helps"
            htmlFor="remember-note"
            optional
            hint="For example: “beside the blue notebook” or “in the top drawer, left side”."
          >
            <textarea
              id="remember-note"
              className="input min-h-24 resize-y"
              value={note}
              onChange={(event) => setNote(event.target.value)}
              placeholder="A few words about exactly where it is"
              rows={3}
            />
          </Field>

          <Field
            label="Other names for it"
            htmlFor="remember-aliases"
            optional
            hint="Separate with commas. Recall will understand these too."
          >
            <input
              id="remember-aliases"
              className="input"
              value={aliases}
              onChange={(event) => setAliases(event.target.value)}
              placeholder="e.g. house keys, car keys"
              autoComplete="off"
            />
          </Field>

          <button type="submit" className="btn-primary w-full" disabled={cameraActive}>
            Review placement
          </button>
          <p className="text-center text-xs leading-relaxed text-ink-faint">
            {cameraActive
              ? "Finish or cancel the camera first."
              : "Nothing is saved until you confirm on the next step."}
          </p>
        </form>
      </div>

      <aside aria-label="How remembering works" className="lg:pt-24 wide:pt-6">
        <div className="card p-6">
          <p className="eyebrow">How this works</p>
          <ol className="mt-4 space-y-4">
            {[
              ["Describe it", "Give the object a name and, if you like, other names you use."],
              ["Place it", "Choose the most specific place from your list of places."],
              ["Confirm it", "Review the placement. Only then is it saved, with a timestamp."],
            ].map(([title, body], index) => (
              <li key={title} className="flex gap-3">
                <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-teal-soft text-xs font-semibold text-teal-deep">
                  {index + 1}
                </span>
                <div>
                  <p className="font-medium text-ink">{title}</p>
                  <p className="mt-0.5 text-sm leading-relaxed text-ink-muted">{body}</p>
                </div>
              </li>
            ))}
          </ol>
          <div className="mt-6 border-t border-paper-line pt-4">
            <p className="flex items-start gap-2 text-sm leading-relaxed text-ink-muted">
              <BoxIcon className="mt-0.5 h-4 w-4 shrink-0 text-teal" />
              Moving something? Save a new placement. Memento keeps the old one in the object’s
              history and always answers with the latest.
            </p>
          </div>
        </div>
      </aside>

      <ConfirmDialog
        open={confirming}
        title="Save this placement?"
        description="Check the details. You can correct or delete it later in the Memory Library."
        confirmLabel="Confirm and save"
        busy={busy}
        onConfirm={handleConfirm}
        onClose={() => setConfirming(false)}
      >
        <dl className="space-y-3 rounded-xl border border-paper-line bg-paper px-4 py-4 text-sm">
          <div className="flex justify-between gap-4">
            <dt className="text-ink-muted">Object</dt>
            <dd className="text-right font-semibold text-ink">{existingObject?.name ?? objectName.trim()}</dd>
          </div>
          <div className="flex justify-between gap-4">
            <dt className="text-ink-muted">Place</dt>
            <dd className="flex items-center gap-1.5 text-right font-semibold text-ink">
              <MapPinIcon className="h-4 w-4 text-teal" />
              {selectedPath}
            </dd>
          </div>
          {note.trim() ? (
            <div className="flex justify-between gap-4">
              <dt className="text-ink-muted">Note</dt>
              <dd className="text-right text-ink-soft">{note.trim()}</dd>
            </div>
          ) : null}
          {photo ? (
            <div>
              <dt className="mb-1 text-ink-muted">Photo</dt>
              <dd>
                <img
                  src={photo.dataUrl}
                  alt="User-confirmed photo to attach"
                  className="max-h-32 w-full rounded-lg object-cover"
                />
                <p className="mt-1 text-xs text-ink-faint">
                  User-confirmed photo · captured {formatAbsolute(photo.capturedAt)}. Stored locally
                  only if you confirm.
                </p>
              </dd>
            </div>
          ) : null}
          <div className="flex justify-between gap-4">
            <dt className="text-ink-muted">Time</dt>
            <dd className="flex items-center gap-1.5 text-right text-ink-soft">
              <ClockIcon className="h-4 w-4" />
              {formatAbsolute(new Date().toISOString())}
            </dd>
          </div>
          <div className="flex justify-between gap-4 border-t border-paper-line pt-3">
            <dt className="text-ink-muted">Provenance</dt>
            <dd className="text-right text-ink-soft">Remember form</dd>
          </div>
        </dl>
      </ConfirmDialog>
    </div>
  );
}
