import { useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { InlineMessage } from "../components/EmptyState";
import { Field, PageHeader } from "../components/Fields";
import { CommandIcon } from "../components/Icons";
import { LocationSelect } from "../components/LocationSelect";
import { PhotoContextField } from "../components/PhotoContextField";
import { RecallAnswer } from "../components/RecallAnswer";
import { VoiceCommandField } from "../components/VoiceCommandField";
import { locationPath } from "../engine/locations";
import { parseCommand, COMMAND_EXAMPLES } from "../engine/parser";
import type {
  Location,
  ObjectRecord,
  RecallCandidate,
  RecallResult,
  RememberDraft,
} from "../engine/types";
import { guidedTeachLink, locationLink, objectLink, rememberLink, teachLink } from "../lib/navigation";
import { formatAbsolute, formatRecorded } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

type Entry =
  | { id: number; input: string; kind: "teach"; path: string; locationId: string }
  | {
      id: number;
      input: string;
      kind: "remember-review";
      draft: RememberDraft;
      objectLabel: string;
      locationPath: string;
    }
  | {
      id: number;
      input: string;
      kind: "remember-done";
      objectName: string;
      objectId: string;
      locationPath: string;
      recordedAt: string;
    }
  | { id: number; input: string; kind: "missing-location"; objectName: string; phrase: string }
  | { id: number; input: string; kind: "location-ambiguous"; objectName: string; candidates: Location[]; existingObjectId?: string }
  | { id: number; input: string; kind: "object-ambiguous"; phrase: string; candidates: RecallCandidate[]; action: "recall" | "remember" | "forget"; locationId?: string }
  | { id: number; input: string; kind: "recall"; result: RecallResult }
  | { id: number; input: string; kind: "forget-review"; object: ObjectRecord; count: number }
  | { id: number; input: string; kind: "forget-done"; name: string; count: number }
  | { id: number; input: string; kind: "message"; tone: "info" | "warning" | "danger"; title: string; body?: string };

function capitalise(text: string): string {
  return text ? text.charAt(0).toUpperCase() + text.slice(1) : text;
}

export function Command() {
  const {
    data,
    teachLocation,
    remember,
    recall,
    forgetObject,
    notify,
  } = useMemory();
  const { engine } = useMemory();

  const [input, setInput] = useState("");
  const [placeContext, setPlaceContext] = useState("");
  const [entries, setEntries] = useState<Entry[]>([]);
  const [busy, setBusy] = useState(false);
  const counter = useRef(0);
  const inputRef = useRef<HTMLInputElement>(null);

  const contextPath = placeContext ? locationPath(data.locations, placeContext) : "";

  function push(entry: Entry) {
    setEntries((prev) => [entry, ...prev].slice(0, 30));
  }

  function updateEntry(id: number, next: Entry) {
    setEntries((prev) => prev.map((entry) => (entry.id === id ? next : entry)));
  }

  /** Replace this command's entry if it exists, otherwise add it. */
  function settleEntry(next: Entry) {
    setEntries((prev) =>
      prev.some((entry) => entry.id === next.id)
        ? prev.map((entry) => (entry.id === next.id ? next : entry))
        : [next, ...prev],
    );
  }

  function pathOf(locationId: string): string {
    return locationPath(data.locations, locationId);
  }

  async function startRememberReview(
    entryId: number,
    rawInput: string,
    objectName: string,
    location: Location,
    existingObjectId?: string,
  ) {
    const objectMatch = existingObjectId
      ? { status: "found" as const, object: data.objects.find((o) => o.id === existingObjectId) }
      : await engine.resolveObject(objectName);

    if (objectMatch.status === "ambiguous") {
      updateEntry(entryId, {
        id: entryId,
        input: rawInput,
        kind: "object-ambiguous",
        phrase: objectName,
        candidates: objectMatch.candidates ?? [],
        action: "remember",
        locationId: location.id,
      });
      return;
    }

    const existing = objectMatch.status === "found" ? objectMatch.object : undefined;
    updateEntry(entryId, {
      id: entryId,
      input: rawInput,
      kind: "remember-review",
      draft: {
        objectName: existing ? existing.name : capitalise(objectName),
        aliases: [],
        locationId: location.id,
        note: "",
        provenance: "command",
        existingObjectId: existing?.id,
      },
      objectLabel: existing?.name ?? capitalise(objectName),
      locationPath: pathOf(location.id),
    });
  }

  async function runCommand(text: string) {
    const command = text.trim();
    if (!command) return;
    const id = ++counter.current;
    setBusy(true);
    setInput("");
    const parsed = parseCommand(command);

    try {
      if (parsed.intent === "empty") {
        push({ id, input: command, kind: "message", tone: "info", title: "Type a command first." });
        return;
      }

      if (parsed.intent === "help") {
        push({
          id,
          input: command,
          kind: "message",
          tone: "info",
          title: "Memento understands four kinds of command",
          body:
            "Teach a place: “This is my bedroom.” Remember an object: “Remember my keys are on the study table.” Ask: “Where are my keys?” Forget: “Forget my keys.”",
        });
        return;
      }

      if (parsed.intent === "teach") {
        const parent = placeContext ? data.locations.find((l) => l.id === placeContext) : undefined;
        const created = await teachLocation({
          name: capitalise(parsed.name),
          kind: parsed.kind,
          parentId: parent?.id ?? null,
        });
        const parentPath = parent ? pathOf(parent.id) : "";
        const fullPath = parentPath ? `${parentPath} → ${created.name}` : created.name;
        notify(`${created.name} added`);
        push({ id, input: command, kind: "teach", path: fullPath, locationId: created.id });
        return;
      }

      if (parsed.intent === "recall") {
        push({ id, input: command, kind: "recall", result: await recall(command) });
        return;
      }

      if (parsed.intent === "forget") {
        const match = await engine.resolveObject(parsed.objectName);
        if (match.status === "unknown") {
          push({
            id,
            input: command,
            kind: "message",
            tone: "info",
            title: `There is no saved object called “${parsed.objectName}”.`,
            body: "Nothing was deleted. Check the name, or open the Memory Library to see what is saved.",
          });
          return;
        }
        if (match.status === "ambiguous" || !match.object) {
          push({
            id,
            input: command,
            kind: "object-ambiguous",
            phrase: parsed.objectName,
            candidates: match.candidates ?? [],
            action: "forget",
          });
          return;
        }
        push({
          id,
          input: command,
          kind: "forget-review",
          object: match.object,
          count: data.placements.filter((p) => p.objectId === match.object!.id).length,
        });
        return;
      }

      if (parsed.intent === "remember") {
        if (parsed.location.type === "missing") {
          push({ id, input: command, kind: "missing-location", objectName: parsed.objectName, phrase: "" });
          return;
        }

        if (parsed.location.type === "here") {
          if (!placeContext) {
            push({
              id,
              input: command,
              kind: "message",
              tone: "warning",
              title: "Which place is “here”?",
              body:
                "Choose a place in the Place context box, then run the command again — or name the place directly, for example “Remember my keys are on the study table.”",
            });
            return;
          }
          const location = data.locations.find((l) => l.id === placeContext);
          if (!location) {
            push({ id, input: command, kind: "message", tone: "danger", title: "That place no longer exists." });
            return;
          }
          push({
            id,
            input: command,
            kind: "remember-review",
            draft: {
              objectName: parsed.objectName,
              aliases: [],
              locationId: location.id,
              note: "",
              provenance: "command",
            },
            objectLabel: capitalise(parsed.objectName),
            locationPath: pathOf(location.id),
          });
          return;
        }

        const match = await engine.findLocation(parsed.location.phrase);
        if (match.status === "unknown") {
          push({
            id,
            input: command,
            kind: "missing-location",
            objectName: parsed.objectName,
            phrase: parsed.location.phrase,
          });
          return;
        }
        if (match.status === "ambiguous" || !match.location) {
          push({
            id,
            input: command,
            kind: "location-ambiguous",
            objectName: parsed.objectName,
            candidates: match.candidates ?? [],
          });
          return;
        }
        push({
          id,
          input: command,
          kind: "message",
          tone: "info",
          title: "Checking this placement…",
        });
        await startRememberReview(id, command, parsed.objectName, match.location);
        return;
      }

      push({
        id,
        input: command,
        kind: "message",
        tone: "info",
        title: "I couldn’t tell what you wanted to do.",
        body: `${parsed.intent === "unknown" ? parsed.reason : ""} Try “This is my bedroom.”, “Remember my keys are on the study table.”, “Where are my keys?” or “Forget my keys.”`,
      });
    } catch (error) {
      settleEntry({
        id,
        input: command,
        kind: "message",
        tone: "danger",
        title: "That command could not be completed.",
        body: error instanceof Error ? error.message : "Please try again.",
      });
    } finally {
      setBusy(false);
      inputRef.current?.focus();
    }
  }

  async function confirmRemember(entry: Extract<Entry, { kind: "remember-review" }>) {
    setBusy(true);
    try {
      const result = await remember(entry.draft);
      const fullPath = pathOf(entry.draft.locationId);
      notify(`${result.object.name} saved at ${fullPath}`);
      updateEntry(entry.id, {
        id: entry.id,
        input: entry.input,
        kind: "remember-done",
        objectName: result.object.name,
        objectId: result.object.id,
        locationPath: fullPath,
        recordedAt: result.placement.recordedAt,
      });
    } catch (error) {
      updateEntry(entry.id, {
        id: entry.id,
        input: entry.input,
        kind: "message",
        tone: "danger",
        title: "This placement was not saved.",
        body: error instanceof Error ? error.message : "Please try again.",
      });
    } finally {
      setBusy(false);
    }
  }

  async function confirmForget(entry: Extract<Entry, { kind: "forget-review" }>) {
    setBusy(true);
    try {
      const result = await forgetObject(entry.object.id);
      notify(`${entry.object.name} forgotten`);
      updateEntry(entry.id, {
        id: entry.id,
        input: entry.input,
        kind: "forget-done",
        name: entry.object.name,
        count: result.placements,
      });
    } catch (error) {
      updateEntry(entry.id, {
        id: entry.id,
        input: entry.input,
        kind: "message",
        tone: "danger",
        title: "Nothing was deleted.",
        body: error instanceof Error ? error.message : "Please try again.",
      });
    } finally {
      setBusy(false);
    }
  }

  async function pickCandidate(
    entry: Extract<Entry, { kind: "object-ambiguous" }>,
    candidate: RecallCandidate,
  ) {
    if (entry.action === "recall") {
      const result = await recall(candidate.name);
      updateEntry(entry.id, { id: entry.id, input: entry.input, kind: "recall", result });
      return;
    }
    const object = data.objects.find((o) => o.id === candidate.objectId);
    if (!object) return;
    if (entry.action === "forget") {
      updateEntry(entry.id, {
        id: entry.id,
        input: entry.input,
        kind: "forget-review",
        object,
        count: data.placements.filter((p) => p.objectId === object.id).length,
      });
      return;
    }
    const location = entry.locationId ? data.locations.find((l) => l.id === entry.locationId) : undefined;
    if (!location) return;
    await startRememberReview(entry.id, entry.input, object.name, location, object.id);
  }

  function acceptTranscript(text: string) {
    // The transcript is editable input, never an autonomous command.
    setInput(text);
    window.requestAnimationFrame(() => inputRef.current?.focus());
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    void runCommand(input);
  }

  return (
    <div>
      <PageHeader
        backTo="/app"
        backLabel="Home"
        title="Say it in a sentence"
        description="The parser is deterministic and offline. Voice is optional and local: it only turns your speech into editable text. Every action can also be completed with the forms, and saving or deleting always asks for confirmation."
      />

      <div className="grid gap-8 lg:grid-cols-[minmax(0,40rem)_minmax(0,1fr)] lg:gap-10">
        <div>
          <form onSubmit={handleSubmit} className="card p-5 sm:p-6">
            <label htmlFor="command-input" className="field-label">
              Your command
            </label>
            <div className="mt-2 flex flex-col gap-3 sm:flex-row">
              <input
                ref={inputRef}
                id="command-input"
                className="input flex-1"
                value={input}
                onChange={(event) => setInput(event.target.value)}
                placeholder="Where are my keys?"
                autoComplete="off"
                enterKeyHint="go"
              />
              <button type="submit" className="btn-primary sm:min-w-28" disabled={busy || !input.trim()}>
                {busy ? "Working…" : "Run"}
              </button>
            </div>
            <VoiceCommandField onTranscript={acceptTranscript} disabled={busy} />
            <div className="mt-3 flex flex-wrap gap-2">
              {COMMAND_EXAMPLES.map((example) => (
                <button
                  key={example}
                  type="button"
                  className="chip"
                  onClick={() => {
                    setInput(example);
                    inputRef.current?.focus();
                  }}
                >
                  {example}
                </button>
              ))}
            </div>
            <div className="mt-5 border-t border-paper-line pt-4">
              <Field
                label="Place context"
                htmlFor="place-context"
                hint="Used by “This is my study table” and “Keys, here.” Choose the place that contains them."
              >
                <LocationSelect
                  id="place-context"
                  value={placeContext}
                  onChange={setPlaceContext}
                  includeNone="No context (top level)"
                />
              </Field>
              {contextPath ? (
                <p className="mt-2 text-sm text-teal-deep">Current context: {contextPath}</p>
              ) : null}
            </div>
          </form>

          <p className="mt-3 text-xs leading-relaxed text-ink-faint">
            The transcript below stays in this tab and is not saved. Only confirmed placements,
            places and deletions change your Memory Library.
          </p>

          <div className="mt-6 space-y-4" aria-live="polite">
            {entries.length === 0 ? (
              <div className="rounded-xl2 border border-dashed border-paper-line px-5 py-8 text-center">
                <CommandIcon className="mx-auto h-6 w-6 text-teal" />
                <p className="mt-3 font-display text-xl text-ink-soft">Nothing run yet.</p>
                <p className="muted mt-1">Try one of the examples above, or type your own sentence.</p>
              </div>
            ) : (
              entries.map((entry) => (
                <CommandEntry
                  key={entry.id}
                  entry={entry}
                  busy={busy}
                  contextId={placeContext}
                  onConfirmRemember={() => confirmRemember(entry as Extract<Entry, { kind: "remember-review" }>)}
                  onConfirmForget={() => confirmForget(entry as Extract<Entry, { kind: "forget-review" }>)}
                  onCancel={(message) =>
                    updateEntry(entry.id, {
                      id: entry.id,
                      input: entry.input,
                      kind: "message",
                      tone: "info",
                      title: message,
                    })
                  }
                  onPhotoChange={(photo) =>
                    updateEntry(entry.id, {
                      ...(entry as Extract<Entry, { kind: "remember-review" }>),
                      draft: {
                        ...(entry as Extract<Entry, { kind: "remember-review" }>).draft,
                        photo: photo ?? undefined,
                      },
                    })
                  }
                  onPickLocation={(location) =>
                    startRememberReview(
                      entry.id,
                      entry.input,
                      (entry as Extract<Entry, { kind: "location-ambiguous" }>).objectName,
                      location,
                    )
                  }
                  onPickCandidate={(candidate) =>
                    pickCandidate(entry as Extract<Entry, { kind: "object-ambiguous" }>, candidate)
                  }
                  onAsk={(text) => void runCommand(text)}
                />
              ))
            )}
          </div>
        </div>

        <aside className="space-y-4">
          <div className="card p-6">
            <p className="eyebrow">What it understands</p>
            <ul className="mt-4 space-y-4 text-sm">
              <li>
                <p className="font-semibold text-ink">Teach a place</p>
                <p className="mt-0.5 text-ink-muted">“This is my bedroom.” · “Add location Study Table”</p>
              </li>
              <li>
                <p className="font-semibold text-ink">Remember an object</p>
                <p className="mt-0.5 text-ink-muted">
                  “Remember my keys are on the study table.” · “Keys, here.”
                </p>
              </li>
              <li>
                <p className="font-semibold text-ink">Ask a question</p>
                <p className="mt-0.5 text-ink-muted">“Where are my keys?” · “Where’s my passport?”</p>
              </li>
              <li>
                <p className="font-semibold text-ink">Forget an object</p>
                <p className="mt-0.5 text-ink-muted">“Forget my keys.”</p>
              </li>
            </ul>
          </div>
          <div className="card p-6">
            <p className="eyebrow">No guessing</p>
            <p className="mt-3 text-sm leading-relaxed text-ink-soft">
              If a place or object is unknown or matches more than one memory, Memento asks instead
              of choosing. Missing information is never invented.
            </p>
          </div>
          <div className="card p-6">
            <p className="eyebrow">Prefer forms?</p>
            <div className="mt-3 flex flex-col gap-2">
              <Link to="/app/teach" className="btn-secondary w-full justify-start">
                Teach with a form
              </Link>
              <Link to="/app/remember" className="btn-secondary w-full justify-start">
                Remember with a form
              </Link>
              <Link to="/app/recall" className="btn-secondary w-full justify-start">
                Ask on the Recall page
              </Link>
            </div>
          </div>
        </aside>
      </div>
    </div>
  );
}

function CommandEntry({
  entry,
  busy,
  contextId,
  onConfirmRemember,
  onConfirmForget,
  onCancel,
  onPhotoChange,
  onPickLocation,
  onPickCandidate,
  onAsk,
}: {
  entry: Entry;
  busy: boolean;
  contextId: string;
  onConfirmRemember: () => void;
  onConfirmForget: () => void;
  onCancel: (message: string) => void;
  onPhotoChange: (photo: import("../engine/types").PhotoContext | null) => void;
  onPickLocation: (location: Location) => void;
  onPickCandidate: (candidate: RecallCandidate) => void;
  onAsk: (text: string) => void;
}) {
  return (
    <section className="card p-5">
      <p className="text-sm text-ink-muted">
        <span className="font-medium text-ink-faint">You said:</span> “{entry.input}”
      </p>
      <div className="mt-3">
        {entry.kind === "teach" ? (
          <div>
            <p className="font-semibold text-ink">Place added</p>
            <p className="mt-1 font-display text-xl text-ink">{entry.path}</p>
            <Link {...locationLink(entry.locationId)} className="btn-quiet mt-2 -ml-3">
              View this place →
            </Link>
          </div>
        ) : null}

        {entry.kind === "remember-review" ? (
          <div>
            <p className="font-semibold text-ink">Confirm this placement</p>
            <dl className="mt-3 space-y-2 rounded-xl border border-paper-line bg-paper px-4 py-3 text-sm">
              <div className="flex justify-between gap-4">
                <dt className="text-ink-muted">Object</dt>
                <dd className="text-right font-semibold text-ink">{entry.objectLabel}</dd>
              </div>
              <div className="flex justify-between gap-4">
                <dt className="text-ink-muted">Place</dt>
                <dd className="text-right font-semibold text-ink">{entry.locationPath}</dd>
              </div>
              <div className="flex justify-between gap-4">
                <dt className="text-ink-muted">Time</dt>
                <dd className="text-right text-ink-soft">{formatAbsolute(new Date().toISOString())}</dd>
              </div>
            </dl>
            <PhotoContextField value={entry.draft.photo ?? null} onChange={onPhotoChange} />
            <p className="mt-2 text-xs text-ink-faint">Nothing has been saved yet.</p>
            <div className="mt-3 flex flex-wrap gap-2">
              <button type="button" className="btn-primary min-h-11 text-sm" onClick={onConfirmRemember} disabled={busy}>
                Confirm and save
              </button>
              <button
                type="button"
                className="btn-secondary min-h-11 text-sm"
                onClick={() => onCancel("Not saved. Nothing was recorded.")}
                disabled={busy}
              >
                Cancel
              </button>
            </div>
          </div>
        ) : null}

        {entry.kind === "remember-done" ? (
          <div>
            <p className="font-semibold text-teal-deep">Placement saved</p>
            <p className="mt-1 text-ink">
              {entry.objectName} at <strong>{entry.locationPath}</strong>
            </p>
            <p className="mt-1 text-sm text-ink-muted">{formatRecorded(entry.recordedAt)}</p>
            <div className="mt-3 flex flex-wrap gap-2">
              <Link {...objectLink(entry.objectId)} className="btn-secondary min-h-11 text-sm">
                View history
              </Link>
              <Link to="/app/recall" className="btn-quiet min-h-11 text-sm">
                Ask where it is →
              </Link>
            </div>
          </div>
        ) : null}

        {entry.kind === "missing-location" ? (
          <div>
            <p className="font-semibold text-ink">
              I need to know where “{entry.objectName}” is.
            </p>
            <p className="muted mt-1">
              {entry.phrase
                ? `I don’t have a place called “${entry.phrase}” yet, so I won’t guess.`
                : "No place was included in that sentence."}{" "}
              Teach it first, then run the command again.
            </p>
            <div className="mt-3 flex flex-wrap gap-2">
              {entry.phrase ? (
                <Link
                  {...teachLink({ name: entry.phrase, parentId: contextId })}
                  className="btn-primary min-h-11 text-sm"
                >
                  Teach “{entry.phrase}”
                </Link>
              ) : (
                <Link {...guidedTeachLink()} className="btn-primary min-h-11 text-sm">
                  Teach a place
                </Link>
              )}
              <Link
                {...rememberLink({ objectName: entry.objectName })}
                className="btn-secondary min-h-11 text-sm"
              >
                Use the form instead
              </Link>
            </div>
          </div>
        ) : null}

        {entry.kind === "location-ambiguous" ? (
          <div>
            <p className="font-semibold text-ink">Which place did you mean?</p>
            <p className="muted mt-1">More than one place matched. Memento won’t choose for you.</p>
            <div className="mt-3 grid gap-2">
              {entry.candidates.map((location) => (
                <button
                  key={location.id}
                  type="button"
                  className="min-h-11 rounded-xl border border-paper-line bg-paper px-4 text-left text-sm font-medium hover:border-teal-line"
                  onClick={() => onPickLocation(location)}
                >
                  {location.name}
                </button>
              ))}
            </div>
          </div>
        ) : null}

        {entry.kind === "object-ambiguous" ? (
          <div>
            <p className="font-semibold text-ink">Which “{entry.phrase}” do you mean?</p>
            <p className="muted mt-1">More than one object matched that name or alias.</p>
            <div className="mt-3 grid gap-2">
              {entry.candidates.map((candidate) => (
                <button
                  key={candidate.objectId}
                  type="button"
                  className="min-h-11 rounded-xl border border-paper-line bg-paper px-4 text-left text-sm font-medium hover:border-teal-line"
                  onClick={() => onPickCandidate(candidate)}
                >
                  {candidate.name}
                </button>
              ))}
            </div>
          </div>
        ) : null}

        {entry.kind === "recall" ? (
          <RecallAnswer result={entry.result} onPickCandidate={(name) => onAsk(`Where are my ${name.toLowerCase()}?`)} />
        ) : null}

        {entry.kind === "forget-review" ? (
          <div>
            <p className="font-semibold text-ink">Forget {entry.object.name}?</p>
            <p className="muted mt-1">
              This permanently deletes the object and {entry.count} placement
              {entry.count === 1 ? "" : "s"} from this browser. There is no undo.
            </p>
            <div className="mt-3 flex flex-wrap gap-2">
              <button type="button" className="btn-danger min-h-11 text-sm" onClick={onConfirmForget} disabled={busy}>
                Forget object
              </button>
              <button
                type="button"
                className="btn-secondary min-h-11 text-sm"
                onClick={() => onCancel("Nothing was deleted.")}
                disabled={busy}
              >
                Keep it
              </button>
            </div>
          </div>
        ) : null}

        {entry.kind === "forget-done" ? (
          <p className="text-ink">
            <strong>{entry.name}</strong> and {entry.count} placement{entry.count === 1 ? "" : "s"} were
            deleted. Asking for it now will return an unknown-object answer.
          </p>
        ) : null}

        {entry.kind === "message" ? (
          <InlineMessage tone={entry.tone === "danger" ? "danger" : entry.tone === "warning" ? "warning" : "info"} title={entry.title}>
            {entry.body ? <p>{entry.body}</p> : null}
          </InlineMessage>
        ) : null}
      </div>
    </section>
  );
}
