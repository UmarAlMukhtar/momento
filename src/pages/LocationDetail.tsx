import { useMemo, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { Dialog } from "../components/Dialog";
import { EmptyState } from "../components/EmptyState";
import { Field, PageHeader } from "../components/Fields";
import { BoxIcon, LayersIcon, PencilIcon, TrashIcon } from "../components/Icons";
import { PhotoContextField } from "../components/PhotoContextField";
import { descendantIds, flattenLocations, locationPath, objectPlacements } from "../engine/locations";
import { locationKindLabel, type PhotoContext } from "../engine/types";
import { locationLink, objectLink, rememberLink, teachLink, useLocationView } from "../lib/navigation";
import { formatRecorded } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

export function LocationDetail() {
  const view = useLocationView();
  const locationId = view?.locationId ?? "";
  const navigate = useNavigate();
  const { data, renameLocation, setLocationCover, removeLocationCover, deleteLocation, notify } = useMemory();
  const location = data.locations.find((l) => l.id === locationId);
  const nodes = useMemo(() => flattenLocations(data.locations), [data.locations]);

  const [renaming, setRenaming] = useState(false);
  const [name, setName] = useState("");
  const [renameError, setRenameError] = useState<string | null>(null);
  const [deleting, setDeleting] = useState(false);
  const [busy, setBusy] = useState(false);
  const [coverDraft, setCoverDraft] = useState<PhotoContext | null>(null);
  const [savingCover, setSavingCover] = useState(false);
  const [removingCover, setRemovingCover] = useState(false);

  if (!view) {
    return (
      <EmptyState
        title="Open a place from the Memory Library"
        action={
          <Link to="/app/library" className="btn-primary">
            Back to the Memory Library
          </Link>
        }
      >
        Place details are kept in local navigation state rather than the address bar. After a
        reload or a direct visit, choose the place again from the library.
      </EmptyState>
    );
  }

  if (!location) {
    return (
      <EmptyState
        title="This place no longer exists"
        action={
          <Link to="/app/library" className="btn-primary">
            Back to the Memory Library
          </Link>
        }
      >
        It may have been deleted, or the link is out of date.
      </EmptyState>
    );
  }

  const path = locationPath(data.locations, location.id);
  const children = nodes.filter((node) => node.location.parentId === location.id);

  // Latest placement per object recorded directly at this place.
  const objectsHere = data.objects
    .map((object) => ({ object, placement: objectPlacements(data, object.id)[0] }))
    .filter((entry) => entry.placement?.locationId === location.id)
    .sort(
      (a, b) =>
        new Date(b.placement!.recordedAt).getTime() - new Date(a.placement!.recordedAt).getTime(),
    );

  const descendantCount = descendantIds(data.locations, location.id).length;
  const ids = new Set([location.id, ...descendantIds(data.locations, location.id)]);
  const placementCount = data.placements.filter((p) => ids.has(p.locationId)).length;

  function openRename() {
    setName(location!.name);
    setRenameError(null);
    setRenaming(true);
  }

  async function handleRename() {
    setRenameError(null);
    try {
      await renameLocation(location!.id, name);
      notify("Place renamed");
      setRenaming(false);
    } catch (err) {
      setRenameError(err instanceof Error ? err.message : "This place could not be renamed.");
    }
  }

  async function handleSaveCover() {
    if (!coverDraft) return;
    setSavingCover(true);
    try {
      await setLocationCover(location!.id, coverDraft);
      setCoverDraft(null);
      notify(`Cover photo saved for ${location!.name}`);
    } finally {
      setSavingCover(false);
    }
  }

  async function handleRemoveCover() {
    setSavingCover(true);
    try {
      await removeLocationCover(location!.id);
      setCoverDraft(null);
      notify(`Cover photo removed from ${location!.name}`);
      setRemovingCover(false);
    } finally {
      setSavingCover(false);
    }
  }

  async function handleDelete() {
    setBusy(true);
    try {
      const result = await deleteLocation(location!.id);
      notify(`${location!.name} deleted · ${result.placements} placement${result.placements === 1 ? "" : "s"} removed`);
      navigate("/app/library");
    } finally {
      setBusy(false);
      setDeleting(false);
    }
  }

  return (
    <div className="max-w-3xl">
      <PageHeader
        backTo="/app/library"
        backLabel="Memory Library"
        title={location.name}
        description={`${path} · ${objectsHere.length} object${objectsHere.length === 1 ? "" : "s"} last recorded here`}
      />

      <div className="mb-7 flex flex-wrap gap-3">
        <button type="button" className="btn-secondary" onClick={openRename}>
          <PencilIcon className="h-4 w-4" />
          Rename place
        </button>
        <Link {...rememberLink({ locationId: location.id })} className="btn-secondary">
          Remember something here
        </Link>
        <Link {...teachLink({ parentId: location.id })} className="btn-quiet">
          Add a place inside →
        </Link>
      </div>

      <section aria-labelledby="place-cover-heading" className="mb-8 rounded-xl2 border border-paper-line bg-paper-raised p-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="min-w-0">
            <h2 id="place-cover-heading" className="section-title">
              Place cover
            </h2>
            <p className="muted mt-1 max-w-[55ch]">
              An optional photo of this exact place. It appears first in the Places gallery; otherwise
              the latest confirmed photo from this place is used.
            </p>
          </div>
          {location.cover ? (
            <button type="button" className="btn-quiet min-h-11 text-sm" onClick={() => setRemovingCover(true)}>
              <TrashIcon className="h-4 w-4" />
              Remove cover
            </button>
          ) : null}
        </div>

        {location.cover ? (
          <figure className="mt-4 overflow-hidden rounded-xl border border-paper-line bg-paper">
            <img
              src={location.cover.photo.dataUrl}
              alt={`User-confirmed cover photo for ${location.name}`}
              className="max-h-64 w-full object-cover"
            />
            <figcaption className="px-4 py-3 text-xs leading-relaxed text-ink-muted">
              Place cover · confirmed {formatRecorded(location.cover.confirmedAt)}. This is your
              confirmed still of {location.name}, not recognition or a live view.
            </figcaption>
          </figure>
        ) : (
          <p className="mt-4 rounded-lg border border-dashed border-paper-line px-4 py-3 text-sm text-ink-muted">
            No cover yet. This place uses its latest confirmed placement photo, or a text-first tile.
          </p>
        )}

        <div className="mt-4">
          <PhotoContextField
            value={coverDraft}
            onChange={setCoverDraft}
            label="Place cover photo"
            hint="A still of this exact place, not an object placement. The camera stays off until you tap."
            addLabel={location.cover ? "Replace cover photo" : "Add a cover photo"}
            removeLabel="Discard selected cover"
            useNote="Tap Save cover below to store it on this place."
          />
        </div>

        {coverDraft ? (
          <div className="mt-3 flex flex-wrap items-center gap-3">
            <button type="button" className="btn-primary min-h-11" onClick={handleSaveCover} disabled={savingCover}>
              {savingCover ? "Saving cover…" : "Save cover"}
            </button>
            <p className="text-xs text-ink-faint">Nothing is stored until you tap Save cover.</p>
          </div>
        ) : null}
      </section>

      {children.length > 0 ? (
        <section className="mb-8" aria-labelledby="inside-heading">
          <h2 id="inside-heading" className="section-title mb-3">
            Inside this place
          </h2>
          <ul className="card divide-y divide-paper-line overflow-hidden">
            {children.map((child) => (
              <li key={child.location.id}>
                <Link
                  {...locationLink(child.location.id)}
                  className="flex min-h-12 items-center gap-3 px-4 py-3.5 hover:bg-paper"
                >
                  <LayersIcon className="h-4 w-4 shrink-0 text-ink-faint" />
                  <span className="flex-1 font-medium text-ink">{child.location.name}</span>
                  <span className="text-xs text-ink-faint">{locationKindLabel(child.location.kind)}</span>
                </Link>
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      <section aria-labelledby="objects-here-heading">
        <div className="mb-3 flex items-baseline justify-between gap-4">
          <h2 id="objects-here-heading" className="section-title">
            Last recorded here
          </h2>
          <span className="text-sm text-ink-muted">Directly at this place</span>
        </div>
        {objectsHere.length === 0 ? (
          <div className="rounded-xl2 border border-dashed border-paper-line px-5 py-7 text-center">
            <p className="font-medium text-ink">Nothing has been recorded here yet</p>
            <p className="muted mt-1">
              When you remember an object at {location.name}, it will appear here.
            </p>
            <Link {...rememberLink({ locationId: location.id })} className="btn-primary mt-4">
              Remember an object here
            </Link>
          </div>
        ) : (
          <ul className="card divide-y divide-paper-line overflow-hidden">
            {objectsHere.map(({ object, placement }) => (
              <li key={object.id}>
                <Link
                  {...objectLink(object.id)}
                  className="flex min-h-[4.5rem] items-center gap-3 px-4 py-4 hover:bg-paper sm:px-5"
                >
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-paper-sunken text-ink-soft">
                    <BoxIcon className="h-4 w-4" />
                  </span>
                  <div className="min-w-0 flex-1">
                    <p className="font-medium text-ink">{object.name}</p>
                    <p className="mt-0.5 text-sm text-ink-muted">{formatRecorded(placement!.recordedAt)}</p>
                    {placement!.note ? (
                      <p className="mt-1 truncate text-sm text-ink-faint">“{placement!.note}”</p>
                    ) : null}
                  </div>
                  <span className="text-xs text-ink-faint">History →</span>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="mt-10 rounded-xl2 border border-clay/30 bg-paper-raised p-5">
        <h2 className="font-semibold text-ink">Delete this place</h2>
        <p className="muted mt-1">
          Removes {location.name}
          {descendantCount > 0 ? `, ${descendantCount} place${descendantCount === 1 ? "" : "s"} inside it` : ""} and{" "}
          {placementCount} placement{placementCount === 1 ? "" : "s"} from this browser.
        </p>
        <button type="button" className="btn-danger-quiet mt-4" onClick={() => setDeleting(true)}>
          <TrashIcon className="h-4 w-4" />
          Delete {location.name}
        </button>
      </section>

      <p className="mt-6 text-sm">
        <Link to="/app/library" className="font-medium text-teal-deep hover:underline">
          ← Back to all memories
        </Link>
      </p>

      <Dialog
        open={renaming}
        onClose={() => setRenaming(false)}
        title="Rename this place"
        description="Recall answers and object histories will use the new name."
        footer={
          <>
            <button type="button" className="btn-secondary" onClick={() => setRenaming(false)}>
              Cancel
            </button>
            <button type="button" className="btn-primary" onClick={handleRename}>
              Save name
            </button>
          </>
        }
      >
        <Field label="New name" htmlFor="rename-location-detail" error={renameError}>
          <input
            id="rename-location-detail"
            className={`input ${renameError ? "input-error" : ""}`}
            value={name}
            onChange={(event) => setName(event.target.value)}
            autoFocus
          />
        </Field>
      </Dialog>

      <ConfirmDialog
        open={removingCover}
        title={`Remove the cover photo for ${location.name}?`}
        description="This releases the cover image from local storage. The place and its placements stay. A placement photo at this exact place may then appear in the gallery."
        confirmLabel="Remove cover"
        tone="danger"
        busy={savingCover}
        onConfirm={handleRemoveCover}
        onClose={() => setRemovingCover(false)}
      />

      <ConfirmDialog
        open={deleting}
        title={`Delete ${location.name}?`}
        description={`This permanently removes ${descendantCount + 1} place${descendantCount === 0 ? "" : "s"} and ${placementCount} confirmed placement${placementCount === 1 ? "" : "s"}. Objects stay in your library, but these memories cannot be recovered.`}
        confirmLabel="Delete permanently"
        tone="danger"
        busy={busy}
        onConfirm={handleDelete}
        onClose={() => setDeleting(false)}
      />
    </div>
  );
}
