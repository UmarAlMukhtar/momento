import { useCallback, useMemo, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { Dialog } from "../components/Dialog";
import { EmptyState, InlineMessage } from "../components/EmptyState";
import { Field, PageHeader } from "../components/Fields";
import { CameraIcon, LayersIcon, MapPinIcon, PencilIcon, TrashIcon } from "../components/Icons";
import { LocationSelect } from "../components/LocationSelect";
import { TeachSession } from "../components/TeachSession";
import { descendantIds, flattenLocations } from "../engine/locations";
import { inferLocationKind } from "../engine/parser";
import { LOCATION_KINDS, locationKindLabel, type Location, type LocationKind } from "../engine/types";
import { locationLink, useConsumedPrefill } from "../lib/navigation";
import { useMemory } from "../state/MemoryProvider";

export function Teach() {
  const { data, teachLocation, renameLocation, deleteLocation, notify } = useMemory();
  const prefill = useConsumedPrefill("teach");

  const [name, setName] = useState(prefill?.name ?? "");
  const [kind, setKind] = useState<LocationKind>(
    inferLocationKind(prefill?.name ?? ""),
  );
  const [kindTouched, setKindTouched] = useState(false);
  const [parentId, setParentId] = useState(prefill?.parentId ?? "");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [sessionOpen, setSessionOpen] = useState(Boolean(prefill?.guided));
  const launcherRef = useRef<HTMLButtonElement | null>(null);
  const closeSession = useCallback(() => {
    setSessionOpen(false);
    window.requestAnimationFrame(() => launcherRef.current?.focus());
  }, []);

  const [renaming, setRenaming] = useState<Location | null>(null);
  const [renameValue, setRenameValue] = useState("");
  const [renameError, setRenameError] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<Location | null>(null);

  const nodes = useMemo(() => flattenLocations(data.locations), [data.locations]);
  const parentPath = parentId ? nodes.find((n) => n.location.id === parentId)?.path : null;
  const newId = "new-place-name";

  const placementCountFor = (locationId: string) => {
    const ids = new Set([locationId, ...descendantIds(data.locations, locationId)]);
    return data.placements.filter((p) => ids.has(p.locationId)).length;
  };

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (!name.trim()) {
      setError("Give this place a name, such as “Study Table”.");
      return;
    }
    setBusy(true);
    try {
      const created = await teachLocation({
        name,
        kind,
        parentId: parentId || null,
      });
      notify(`${created.name} added to your places`);
      setName("");
      setKind("other");
      setKindTouched(false);
      setParentId(created.id);
    } catch (err) {
      setError(err instanceof Error ? err.message : "This place could not be saved.");
    } finally {
      setBusy(false);
    }
  }

  function openRename(location: Location) {
    setRenaming(location);
    setRenameValue(location.name);
    setRenameError(null);
  }

  async function handleRename() {
    if (!renaming) return;
    setRenameError(null);
    try {
      await renameLocation(renaming.id, renameValue);
      notify("Place renamed");
      setRenaming(null);
    } catch (err) {
      setRenameError(err instanceof Error ? err.message : "This place could not be renamed.");
    }
  }

  async function handleDelete() {
    if (!deleting) return;
    try {
      const result = await deleteLocation(deleting.id);
      notify(
        `${deleting.name} deleted · ${result.placements} placement${result.placements === 1 ? "" : "s"} removed`,
      );
      setDeleting(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : "This place could not be deleted.");
      setDeleting(null);
    }
  }

  return (
    <div className="grid gap-8 lg:grid-cols-[minmax(0,25rem)_minmax(0,1fr)] lg:gap-12">
      <div>
        <PageHeader
          backTo="/app"
          backLabel="Home"
          title="Teach a place"
          description="Start with a room. Then add the furniture and containers inside it. Nesting places makes recall more precise."
        />

        <section className="card mb-5 p-5 sm:p-6" aria-labelledby="guided-teach-heading">
          <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
            <div>
              <h2 id="guided-teach-heading" className="font-display text-xl font-medium tracking-[-0.04em]">
                Camera + voice
              </h2>
              <p className="mt-1 max-w-[36ch] text-sm text-ink-muted">
                One guided session for this place’s name. The camera and microphone stay off until you start.
              </p>
            </div>
            <button
              ref={launcherRef}
              type="button"
              className="btn-primary min-h-12 shrink-0"
              onClick={() => setSessionOpen(true)}
            >
              <CameraIcon className="h-4 w-4" />
              Teach with camera and voice
            </button>
          </div>
        </section>

        <h2 className="section-title mb-3">Or add the details manually</h2>
        <form onSubmit={handleSubmit} className="card space-y-5 p-5 sm:p-6" noValidate>
          <Field
            label="What is this place called?"
            htmlFor={newId}
            hint="Use the name you would say out loud."
            error={error}
          >
            <input
              id={newId}
              className={`input ${error ? "input-error" : ""}`}
              value={name}
              onChange={(event) => {
                setName(event.target.value);
                if (!kindTouched) setKind(inferLocationKind(event.target.value));
              }}
              placeholder="e.g. Bedroom"
              autoComplete="off"
              aria-invalid={Boolean(error)}
              aria-describedby={error ? `${newId}-error` : undefined}
            />
          </Field>

          <Field label="What kind of place is it?" htmlFor="new-place-kind">
            <select
              id="new-place-kind"
              className="input"
              value={kind}
              onChange={(event) => {
                setKind(event.target.value as LocationKind);
                setKindTouched(true);
              }}
            >
              {LOCATION_KINDS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label} — {option.hint}
                </option>
              ))}
            </select>
          </Field>

          <Field
            label="Where is it inside?"
            htmlFor="new-place-parent"
            hint="Optional. Leave as “Top level” for a whole home or a standalone place."
          >
            <LocationSelect
              id="new-place-parent"
              value={parentId}
              onChange={setParentId}
              includeNone="Top level (no parent place)"
            />
          </Field>

          {parentPath ? (
            <InlineMessage title={`Adding inside ${parentPath}`}>
              <div className="flex items-center justify-between gap-3">
                <span>The next places you add will nest here.</span>
                <button type="button" className="font-semibold underline underline-offset-2" onClick={() => setParentId("")}>
                  Make top level
                </button>
              </div>
            </InlineMessage>
          ) : null}

          <button type="submit" className="btn-primary w-full" disabled={busy}>
            {busy ? "Adding place…" : "Add this place"}
          </button>
        </form>

        <p className="muted mt-4 text-sm">
          You can rename or delete a place at any time. Deleting a place also removes the placements
          recorded there.
        </p>
      </div>

      <section aria-labelledby="places-heading" className="min-w-0">
        <div className="mb-4 flex items-baseline justify-between gap-4">
          <h2 id="places-heading" className="section-title">
            Your places
          </h2>
          <span className="text-sm text-ink-muted">
            {nodes.length} place{nodes.length === 1 ? "" : "s"}
          </span>
        </div>

        {nodes.length === 0 ? (
          <EmptyState icon={<MapPinIcon className="h-6 w-6" />} title="No places yet">
            Add your first place with the form. A bedroom, a desk or a drawer is a good start.
          </EmptyState>
        ) : (
          <ul className="card divide-y divide-paper-line overflow-hidden">
            {nodes.map((node) => {
              const childCount = data.locations.filter((l) => l.parentId === node.location.id).length;
              const placements = placementCountFor(node.location.id);
              return (
                <li key={node.location.id} className="flex items-start gap-3 px-4 py-4 sm:px-5">
                  <span className="mt-1 flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-paper-sunken text-ink-soft">
                    <LayersIcon className="h-4 w-4" />
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <Link
                        {...locationLink(node.location.id)}
                        className="font-medium text-ink hover:text-teal-deep hover:underline"
                      >
                        {node.location.name}
                      </Link>
                      <span className="rounded-full bg-paper-sunken px-2 py-0.5 text-[0.7rem] font-medium text-ink-muted">
                        {locationKindLabel(node.location.kind)}
                      </span>
                    </div>
                    <p className="mt-0.5 truncate text-sm text-ink-muted">{node.path}</p>
                    <p className="mt-1 text-xs text-ink-faint">
                      {childCount > 0 ? `${childCount} place${childCount === 1 ? "" : "s"} inside · ` : ""}
                      {placements} placement{placements === 1 ? "" : "s"}
                    </p>
                  </div>
                  <div className="flex shrink-0 items-center">
                    <button
                      type="button"
                      className="btn-quiet min-h-11 min-w-11 px-2.5"
                      onClick={() => openRename(node.location)}
                      aria-label={`Rename ${node.location.name}`}
                    >
                      <PencilIcon className="h-4 w-4" />
                    </button>
                    <button
                      type="button"
                      className="btn-quiet min-h-11 min-w-11 px-2.5 hover:text-clay"
                      onClick={() => setDeleting(node.location)}
                      aria-label={`Delete ${node.location.name}`}
                    >
                      <TrashIcon className="h-4 w-4" />
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}

        <div className="mt-5 flex flex-wrap gap-3">
          <Link to="/app/remember" className="btn-secondary">
            Next: remember an object
          </Link>
          <Link to="/app/command" className="btn-quiet">
            Use the command box instead
          </Link>
        </div>
      </section>

      <Dialog
        open={Boolean(renaming)}
        onClose={() => setRenaming(null)}
        title="Rename this place"
        description="Recall answers and history will use the new name."
        footer={
          <>
            <button type="button" className="btn-secondary" onClick={() => setRenaming(null)}>
              Cancel
            </button>
            <button type="button" className="btn-primary" onClick={handleRename}>
              Save name
            </button>
          </>
        }
      >
        <Field label="New name" htmlFor="rename-place" error={renameError}>
          <input
            id="rename-place"
            className={`input ${renameError ? "input-error" : ""}`}
            value={renameValue}
            onChange={(event) => setRenameValue(event.target.value)}
            autoFocus
          />
        </Field>
      </Dialog>

      <ConfirmDialog
        open={Boolean(deleting)}
        title={`Delete ${deleting?.name ?? "this place"}?`}
        description={
          deleting
            ? (() => {
                const ids = new Set([deleting.id, ...descendantIds(data.locations, deleting.id)]);
                const placeCount = ids.size;
                const placements = data.placements.filter((p) => ids.has(p.locationId)).length;
                return `This permanently removes ${placeCount} place${placeCount === 1 ? "" : "s"} and ${placements} confirmed placement${placements === 1 ? "" : "s"} from this browser. Objects stay in your library, but these memories cannot be recovered.`;
              })()
            : undefined
        }
        confirmLabel="Delete permanently"
        tone="danger"
        onConfirm={handleDelete}
        onClose={() => setDeleting(null)}
      />

      {sessionOpen ? <TeachSession onClose={closeSession} /> : null}
    </div>
  );
}
