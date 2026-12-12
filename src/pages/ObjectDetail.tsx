import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { Dialog } from "../components/Dialog";
import { EmptyState } from "../components/EmptyState";
import { Field, PageHeader } from "../components/Fields";
import { ClockIcon, MapPinIcon, PencilIcon, TrashIcon } from "../components/Icons";
import { LocationSelect } from "../components/LocationSelect";
import { PlacementPhoto } from "../components/PlacementPhoto";
import { locationPath, objectPlacements } from "../engine/locations";
import type { Placement } from "../engine/types";
import { recallLink, rememberLink, useObjectView } from "../lib/navigation";
import { formatAbsolute, formatRecorded, provenanceLabel } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

export function ObjectDetail() {
  const view = useObjectView();
  const objectId = view?.objectId ?? "";
  const navigate = useNavigate();
  const { data, correctPlacement, deletePlacement, forgetObject, updateObject, notify } = useMemory();

  const object = data.objects.find((o) => o.id === objectId);
  const placements = object ? objectPlacements(data, object.id) : [];

  const [editing, setEditing] = useState(false);
  const [editName, setEditName] = useState("");
  const [editAliases, setEditAliases] = useState("");
  const [editError, setEditError] = useState<string | null>(null);

  const [correcting, setCorrecting] = useState<Placement | null>(null);
  const [correctLocation, setCorrectLocation] = useState("");
  const [correctNote, setCorrectNote] = useState("");
  const [correctError, setCorrectError] = useState<string | null>(null);

  const [deletingPlacement, setDeletingPlacement] = useState<Placement | null>(null);
  const [forgetting, setForgetting] = useState(false);
  const [busy, setBusy] = useState(false);

  if (!view) {
    return (
      <EmptyState
        title="Open an object from the Memory Library"
        action={
          <Link to="/library" className="btn-primary">
            Back to the Memory Library
          </Link>
        }
      >
        Object details are kept in local navigation state rather than the address bar. After a
        reload or a direct visit, choose the object again from the library.
      </EmptyState>
    );
  }

  if (!object) {
    return (
      <EmptyState
        title="This object no longer exists"
        action={
          <Link to="/library" className="btn-primary">
            Back to the Memory Library
          </Link>
        }
      >
        It may have been forgotten, or the link is out of date.
      </EmptyState>
    );
  }

  function openEdit() {
    if (!object) return;
    setEditName(object.name);
    setEditAliases(object.aliases.join(", "));
    setEditError(null);
    setEditing(true);
  }

  async function handleEdit() {
    if (!object) return;
    setEditError(null);
    try {
      await updateObject(object.id, {
        name: editName,
        aliases: editAliases.split(",").map((a) => a.trim()).filter(Boolean),
      });
      notify("Object updated");
      setEditing(false);
    } catch (err) {
      setEditError(err instanceof Error ? err.message : "This object could not be updated.");
    }
  }

  function openCorrection(placement: Placement) {
    setCorrecting(placement);
    setCorrectLocation(placement.locationId);
    setCorrectNote(placement.note);
    setCorrectError(null);
  }

  async function handleCorrection() {
    if (!correcting) return;
    setCorrectError(null);
    try {
      await correctPlacement(correcting.id, { locationId: correctLocation, note: correctNote });
      notify("Memory corrected");
      setCorrecting(null);
    } catch (err) {
      setCorrectError(err instanceof Error ? err.message : "This memory could not be corrected.");
    }
  }

  async function handleDeletePlacement() {
    if (!deletingPlacement) return;
    try {
      await deletePlacement(deletingPlacement.id);
      notify("Placement deleted");
      setDeletingPlacement(null);
    } catch (err) {
      notify(err instanceof Error ? err.message : "This placement could not be deleted.");
      setDeletingPlacement(null);
    }
  }

  async function handleForget() {
    if (!object) return;
    setBusy(true);
    try {
      await forgetObject(object.id);
      notify(`${object.name} forgotten`);
      navigate("/library");
    } finally {
      setBusy(false);
      setForgetting(false);
    }
  }

  const latest = placements[0];

  return (
    <div className="max-w-3xl">
      <PageHeader
        backTo="/library"
        backLabel="Memory Library"
        eyebrow="Object"
        title={object.name}
        description={
          object.aliases.length > 0 ? `Also known as ${object.aliases.join(", ")}.` : "No aliases saved."
        }
      />

      <div className="mb-6 flex flex-wrap gap-3">
        <button type="button" className="btn-secondary" onClick={openEdit}>
          <PencilIcon className="h-4 w-4" />
          Edit name or aliases
        </button>
        <Link
          {...rememberLink({ objectName: object.name })}
          className="btn-secondary"
        >
          Record a new placement
        </Link>
        <Link {...recallLink(`Where are my ${object.name}?`)} className="btn-quiet">
          Recall this object →
        </Link>
      </div>

      {latest ? (
        <section aria-labelledby="latest-heading" className="card mb-6 overflow-hidden">
          <div className="border-b border-paper-line bg-teal-soft/50 px-5 py-3.5">
            <p className="eyebrow">Latest confirmed placement</p>
          </div>
          <div className="p-5">
            <h2 id="latest-heading" className="flex items-start gap-2.5 font-display text-2xl leading-snug">
              <MapPinIcon className="mt-1 h-5 w-5 shrink-0 text-teal" />
              {locationPath(data.locations, latest.locationId)}
            </h2>
            <p className="mt-2 flex flex-wrap items-center gap-x-2 text-sm text-ink-muted">
              <ClockIcon className="h-4 w-4" />
              {formatRecorded(latest.recordedAt)}
            </p>
            {latest.note ? (
              <p className="mt-3 rounded-xl border border-paper-line bg-paper px-4 py-3 text-[0.95rem] leading-relaxed text-ink-soft">
                “{latest.note}”
              </p>
            ) : null}
            {latest.photo ? (
              <PlacementPhoto photo={latest.photo} objectName={object.name} />
            ) : null}
            <p className="mt-3 text-sm text-ink-muted">{provenanceLabel(latest.provenance)}</p>
            <div className="mt-4 flex flex-wrap gap-2">
              <button type="button" className="btn-secondary min-h-11 text-sm" onClick={() => openCorrection(latest)}>
                Correct this memory
              </button>
              <button
                type="button"
                className="btn-danger-quiet min-h-11 text-sm"
                onClick={() => setDeletingPlacement(latest)}
              >
                Delete this placement
              </button>
            </div>
          </div>
        </section>
      ) : (
        <div className="mb-6 rounded-xl2 border border-dashed border-paper-line px-5 py-7">
          <p className="font-medium text-ink">No confirmed placement</p>
          <p className="muted mt-1">
            All placements for this object have been deleted. Record where it is now to restore an
            answer.
          </p>
          <Link {...rememberLink({ objectName: object.name })} className="btn-primary mt-4">
            Remember it now
          </Link>
        </div>
      )}

      <section aria-labelledby="history-heading">
        <div className="mb-3 flex items-baseline justify-between gap-4">
          <h2 id="history-heading" className="section-title">
            Placement history
          </h2>
          <span className="text-sm text-ink-muted">
            {placements.length} confirmed
          </span>
        </div>
        {placements.length === 0 ? (
          <p className="muted rounded-xl border border-paper-line bg-paper-raised px-4 py-5">
            No placements recorded yet.
          </p>
        ) : (
          <ol className="card divide-y divide-paper-line overflow-hidden">
            {placements.map((placement, index) => (
              <li key={placement.id} className="px-4 py-4 sm:px-5">
                <div className="flex items-start gap-3">
                  <span className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-paper-sunken text-xs font-semibold text-ink-soft">
                    {index + 1}
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <p className="font-medium text-ink">{locationPath(data.locations, placement.locationId)}</p>
                      {index === 0 ? (
                        <span className="rounded-full bg-teal-soft px-2 py-0.5 text-[0.7rem] font-semibold uppercase tracking-wide text-teal-deep">
                          Latest
                        </span>
                      ) : null}
                    </div>
                    <p className="mt-1 text-sm text-ink-muted">
                      {formatRecorded(placement.recordedAt)} · {provenanceLabel(placement.provenance)}
                    </p>
                    {placement.note ? (
                      <p className="mt-1.5 text-sm leading-relaxed text-ink-soft">“{placement.note}”</p>
                    ) : null}
                    {placement.photo ? (
                      <PlacementPhoto photo={placement.photo} objectName={object.name} compact />
                    ) : null}
                  </div>
                  <div className="flex shrink-0">
                    <button
                      type="button"
                      className="btn-quiet min-h-11 min-w-11 px-2.5"
                      onClick={() => openCorrection(placement)}
                      aria-label={`Correct placement at ${locationPath(data.locations, placement.locationId)}`}
                    >
                      <PencilIcon className="h-4 w-4" />
                    </button>
                    <button
                      type="button"
                      className="btn-quiet min-h-11 min-w-11 px-2.5 hover:text-clay"
                      onClick={() => setDeletingPlacement(placement)}
                      aria-label={`Delete placement at ${locationPath(data.locations, placement.locationId)}`}
                    >
                      <TrashIcon className="h-4 w-4" />
                    </button>
                  </div>
                </div>
              </li>
            ))}
          </ol>
        )}
      </section>

      <section className="mt-10 rounded-xl2 border border-[#e3c9bf] bg-paper-raised p-5">
        <h2 className="font-semibold text-ink">Forget this object</h2>
        <p className="muted mt-1">
          Removes {object.name} and all {placements.length} of its placement
          {placements.length === 1 ? "" : "s"}, including any attached photos, from this browser.
          This cannot be undone.
        </p>
        <button type="button" className="btn-danger-quiet mt-4" onClick={() => setForgetting(true)}>
          <TrashIcon className="h-4 w-4" />
          Forget {object.name}
        </button>
      </section>

      <p className="mt-6 text-sm">
        <Link to="/library" className="font-medium text-teal-deep hover:underline">
          ← Back to all memories
        </Link>
      </p>

      <Dialog
        open={editing}
        onClose={() => setEditing(false)}
        title="Edit this object"
        description="Changing the name also updates every recall answer and history entry."
        footer={
          <>
            <button type="button" className="btn-secondary" onClick={() => setEditing(false)}>
              Cancel
            </button>
            <button type="button" className="btn-primary" onClick={handleEdit}>
              Save changes
            </button>
          </>
        }
      >
        <div className="space-y-4">
          <Field label="Name" htmlFor="edit-object-name" error={editError}>
            <input
              id="edit-object-name"
              className={`input ${editError ? "input-error" : ""}`}
              value={editName}
              onChange={(event) => setEditName(event.target.value)}
              autoFocus
            />
          </Field>
          <Field label="Aliases" htmlFor="edit-object-aliases" optional hint="Separate with commas.">
            <input
              id="edit-object-aliases"
              className="input"
              value={editAliases}
              onChange={(event) => setEditAliases(event.target.value)}
            />
          </Field>
        </div>
      </Dialog>

      <Dialog
        open={Boolean(correcting)}
        onClose={() => setCorrecting(null)}
        title="Correct this memory"
        description="This changes where and how the placement is recorded. Its timestamp stays the same."
        footer={
          <>
            <button type="button" className="btn-secondary" onClick={() => setCorrecting(null)}>
              Cancel
            </button>
            <button type="button" className="btn-primary" onClick={handleCorrection}>
              Save correction
            </button>
          </>
        }
      >
        <div className="space-y-4">
          <Field label="Place" htmlFor="correct-location" error={correctError}>
            <LocationSelect id="correct-location" value={correctLocation} onChange={setCorrectLocation} />
          </Field>
          <Field label="Note" htmlFor="correct-note" optional>
            <textarea
              id="correct-note"
              className="input min-h-20 resize-y"
              value={correctNote}
              onChange={(event) => setCorrectNote(event.target.value)}
              rows={2}
            />
          </Field>
          {correcting ? (
            <p className="text-xs text-ink-faint">
              Recorded {formatAbsolute(correcting.recordedAt)}
            </p>
          ) : null}
        </div>
      </Dialog>

      <ConfirmDialog
        open={Boolean(deletingPlacement)}
        title="Delete this placement?"
        description="Only this entry and any photo attached to it are removed. Other placements in the object’s history stay intact, and recall will use the next most recent one."
        confirmLabel="Delete placement"
        tone="danger"
        onConfirm={handleDeletePlacement}
        onClose={() => setDeletingPlacement(null)}
      />

      <ConfirmDialog
        open={forgetting}
        title={`Forget ${object.name}?`}
        description={`This permanently deletes the object, all ${placements.length} placement${placements.length === 1 ? "" : "s"} and any attached photos from this browser. There is no undo.`}
        confirmLabel="Forget object"
        tone="danger"
        busy={busy}
        onConfirm={handleForget}
        onClose={() => setForgetting(false)}
      />
    </div>
  );
}
