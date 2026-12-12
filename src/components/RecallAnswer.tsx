import { Link } from "react-router-dom";
import type { RecallResult } from "../engine/types";
import { objectLink, rememberLink } from "../lib/navigation";
import { formatRecorded, provenanceLabel } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";
import { ClockIcon, MapPinIcon } from "./Icons";
import { PlacementPhoto } from "./PlacementPhoto";

export function RecallAnswer({
  result,
  onPickCandidate,
}: {
  result: RecallResult;
  onPickCandidate?: (name: string) => void;
}) {
  const { data } = useMemory();

  if (result.status === "unknown") {
    const phrase = result.queryObject;
    return (
      <div className="card border-dashed p-6">
        <p className="eyebrow">No memory found</p>
        <h2 className="mt-2 font-display text-2xl leading-tight">
          {phrase ? (
            <>
              I don’t have a memory for “{phrase}” yet.
            </>
          ) : (
            <>I couldn’t tell which object you meant.</>
          )}
        </h2>
        <p className="muted mt-3">
          {phrase
            ? "I won’t guess. You can remember it now, or check the spelling and try the name or an alias you saved."
            : "Try asking a full question, such as “Where are my keys?”"}
        </p>
        {data.objects.length > 0 ? (
          <div className="mt-5">
            <p className="text-sm font-medium text-ink">Objects Memento does know</p>
            <div className="mt-2 flex flex-wrap gap-2">
              {data.objects
                .slice()
                .sort((a, b) => a.name.localeCompare(b.name))
                .map((object) => (
                  <Link key={object.id} {...objectLink(object.id)} className="chip">
                    {object.name}
                  </Link>
                ))}
            </div>
          </div>
        ) : null}
        {phrase ? (
          <div className="mt-6 flex flex-wrap gap-3">
            <Link {...rememberLink({ objectName: phrase })} className="btn-primary">
              Remember it now
            </Link>
            <Link to="/app/teach" className="btn-secondary">
              Teach a place first
            </Link>
          </div>
        ) : null}
      </div>
    );
  }

  if (result.status === "ambiguous") {
    return (
      <div className="card p-6">
        <p className="eyebrow">More than one match</p>
        <h2 className="mt-2 font-display text-2xl leading-tight">
          Which “{result.queryObject}” do you mean?
        </h2>
        <p className="muted mt-3">
          These saved objects share a similar name or alias. Memento won’t choose for you.
        </p>
        <div className="mt-5 grid gap-2">
          {result.candidates?.map((candidate) => (
            <button
              key={candidate.objectId}
              type="button"
              className="flex min-h-12 items-center justify-between rounded-xl border border-paper-line bg-paper px-4 text-left font-medium hover:border-teal-line hover:bg-teal-soft/40"
              onClick={() => onPickCandidate?.(candidate.name)}
              disabled={!onPickCandidate}
            >
              <span>{candidate.name}</span>
              <span aria-hidden="true" className="text-ink-faint">
                →
              </span>
            </button>
          ))}
        </div>
        {!onPickCandidate ? (
          <p className="mt-4 text-sm text-ink-muted">
            Open the Memory Library to choose the exact object.
          </p>
        ) : null}
      </div>
    );
  }

  const { object, placement, locationPath, placementCount } = result;
  if (!object) return null;

  if (!placement) {
    return (
      <div className="card p-6">
        <p className="eyebrow">Known object</p>
        <h2 className="mt-2 font-display text-2xl leading-tight">{object.name}</h2>
        <p className="muted mt-3">
          Memento knows this object, but it has no confirmed placement saved. Record where it is now
          so it can answer next time.
        </p>
        <div className="mt-5 flex flex-wrap gap-3">
          <Link {...rememberLink({ objectName: object.name })} className="btn-primary">
            Remember it now
          </Link>
          <Link {...objectLink(object.id)} className="btn-secondary">
            View object
          </Link>
        </div>
      </div>
    );
  }

  return (
    <article className="card overflow-hidden" aria-live="polite">
      <div className="border-b border-paper-line bg-teal-soft/50 px-5 py-4 sm:px-6">
        <p className="eyebrow">Last confirmed location</p>
        <h2 className="mt-1 font-display text-[1.9rem] leading-tight text-ink">{object.name}</h2>
      </div>
      <div className="p-5 sm:p-6">
        <div className="flex items-start gap-3">
          <span className="mt-0.5 flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-teal text-[#1b120d]">
            <MapPinIcon className="h-5 w-5" />
          </span>
          <div className="min-w-0">
            <p className="font-display text-[1.65rem] leading-snug text-ink">{locationPath}</p>
            <p className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-ink-muted">
              <ClockIcon className="h-4 w-4" />
              <span>Recorded {formatRecorded(placement.recordedAt)}</span>
            </p>
          </div>
        </div>

        {placement.note ? (
          <div className="mt-5 rounded-xl border border-paper-line bg-paper px-4 py-3">
            <p className="text-xs font-semibold uppercase tracking-[0.12em] text-ink-faint">Your note</p>
            <p className="mt-1 text-[0.95rem] leading-relaxed text-ink-soft">{placement.note}</p>
          </div>
        ) : null}

        {placement.photo ? <PlacementPhoto photo={placement.photo} objectName={object.name} /> : null}

        <dl className="mt-5 grid gap-2 text-sm">
          <div className="flex flex-wrap gap-x-2">
            <dt className="text-ink-muted">How it was recorded:</dt>
            <dd className="font-medium text-ink-soft">{provenanceLabel(placement.provenance)}</dd>
          </div>
          {object.aliases.length > 0 ? (
            <div className="flex flex-wrap gap-x-2">
              <dt className="text-ink-muted">Also known as:</dt>
              <dd className="font-medium text-ink-soft">{object.aliases.join(", ")}</dd>
            </div>
          ) : null}
        </dl>

        <div className="mt-6 rounded-xl border border-[#5C4A2E] bg-[#2E271C] px-4 py-3.5">
          <p className="text-sm leading-relaxed text-[#D8BE8A]">
            <strong className="font-semibold">This is a memory, not a live location.</strong> It is
            the last place you confirmed — the object may have moved since. Check there first.
          </p>
        </div>

        <div className="mt-5 flex flex-wrap items-center gap-3">
          <Link {...objectLink(object.id)} className="btn-secondary">
            {placementCount && placementCount > 1
              ? `View history (${placementCount} placements)`
              : "View object history"}
          </Link>
          <Link
            {...rememberLink({ objectName: object.name, locationId: placement.locationId })}
            className="btn-quiet"
          >
            Record a new location
          </Link>
        </div>
      </div>
    </article>
  );
}
