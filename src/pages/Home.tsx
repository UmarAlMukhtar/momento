import { Link } from "react-router-dom";
import {
  ArrowRightIcon,
  BoxIcon,
  ClockIcon,
  MapPinIcon,
  ShieldIcon,
} from "../components/Icons";
import { EmptyMemoryScene } from "../components/EmptyMemoryScene";
import type { MemoryData, ObjectRecord, Placement } from "../engine/types";
import { locationPath } from "../engine/locations";
import { guidedTeachLink, objectLink } from "../lib/navigation";
import { formatRelative } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

function dateLabel(iso: string) {
  const date = new Date(iso);
  const now = new Date();
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const then = new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
  if (then === start) return "Today";
  if (then === start - 86_400_000) return "Yesterday";
  return date.toLocaleDateString(undefined, { weekday: "short", month: "short", day: "numeric" });
}

function groupRecent(data: MemoryData) {
  const objects = new Map(data.objects.map((object) => [object.id, object]));
  const counts = new Map<string, number>();
  for (const placement of data.placements) {
    counts.set(placement.objectId, (counts.get(placement.objectId) ?? 0) + 1);
  }

  const groups: Array<{
    key: string;
    label: string;
    items: Array<{ object: ObjectRecord; placement: Placement; count: number }>;
  }> = [];

  for (const placement of [...data.placements]
    .sort((a, b) => new Date(b.recordedAt).getTime() - new Date(a.recordedAt).getTime())
    .slice(0, 24)) {
    const object = objects.get(placement.objectId);
    if (!object) continue;
    const key = new Date(placement.recordedAt).toDateString();
    let group = groups.find((entry) => entry.key === key);
    if (!group) {
      group = { key, label: dateLabel(placement.recordedAt), items: [] };
      groups.push(group);
    }
    group.items.push({ object, placement, count: counts.get(object.id) ?? 1 });
  }

  return groups;
}

export function Home() {
  const { data, ready } = useMemory();
  const groups = groupRecent(data);
  const hasMemories = data.placements.length > 0;

  return (
    <div className="space-y-7">
      {!ready ? (
        <div className="flex min-h-[28rem] items-center justify-center rounded-[2rem] border border-white/10 bg-paper-raised">
          <p className="muted" role="status">
            Reading this browser’s memories…
          </p>
        </div>
      ) : !hasMemories ? (
        <EmptyMemoryScene />
      ) : (
        <>
          <header className="flex items-end justify-between gap-4 pb-1">
            <div>
              <h1 className="font-display text-[2.3rem] font-medium leading-[0.98] tracking-[-0.06em]">
                Recently remembered.
              </h1>
              <p className="mt-2 text-sm text-ink-muted">
                The last places you confirmed, grouped by day.
              </p>
            </div>
            <Link
              to="/app/library"
              className="inline-flex min-h-11 shrink-0 items-center gap-1 text-sm font-medium text-teal-deep hover:underline"
            >
              Library
              <ArrowRightIcon className="h-4 w-4" />
            </Link>
          </header>

          <div className="space-y-6">
            {groups.map((group) => (
              <section key={group.key} aria-labelledby={`day-${group.key.replace(/\W/g, "-")}`}>
                <div className="mb-2 flex items-center justify-between border-b border-white/10 pb-2">
                  <h2
                    id={`day-${group.key.replace(/\W/g, "-")}`}
                    className="text-[0.68rem] font-medium uppercase tracking-[0.16em] text-ink-muted"
                  >
                    {group.label}
                  </h2>
                  <span className="text-[0.68rem] text-ink-faint">{group.items.length}</span>
                </div>
                <ul className="divide-y divide-white/[0.07]">
                  {group.items.map(({ object, placement, count }) => (
                    <li key={placement.id}>
                      <Link
                        {...objectLink(object.id)}
                        className="group flex min-h-[4.8rem] items-center gap-3 rounded-xl py-2"
                      >
                        {placement.photo ? (
                          <img
                            src={placement.photo.dataUrl}
                            alt={`User-confirmed photo for ${object.name}`}
                            className="h-12 w-12 shrink-0 rounded-xl border border-white/10 object-cover"
                            loading="lazy"
                          />
                        ) : null}
                        <span className="min-w-0 flex-1">
                          <span className="block font-medium text-ink group-hover:text-teal-deep">
                            {object.name}
                          </span>
                          <span className="block truncate text-sm text-ink-muted">
                            {locationPath(data.locations, placement.locationId)}
                          </span>
                        </span>
                        <span className="flex shrink-0 flex-col items-end gap-1 text-[0.68rem] text-ink-faint">
                          <span className="flex items-center gap-1">
                            <ClockIcon className="h-3.5 w-3.5" />
                            {formatRelative(placement.recordedAt)}
                          </span>
                          {count > 1 ? <span>{count} placements</span> : null}
                        </span>
                      </Link>
                    </li>
                  ))}
                </ul>
              </section>
            ))}
          </div>

          <Link to="/app/remember" className="btn-primary w-full">
            <BoxIcon className="h-4 w-4" />
            Remember something
          </Link>

          <div className="flex items-center justify-between border-t border-white/10 pt-4">
            <Link
              {...guidedTeachLink()}
              className="inline-flex min-h-11 items-center gap-2 text-sm font-medium text-ink-soft hover:text-ink"
            >
              <MapPinIcon className="h-4 w-4" />
              Teach a place
            </Link>
            <Link
              to="/app/privacy"
              className="inline-flex min-h-11 items-center gap-2 text-sm text-ink-muted hover:text-ink"
            >
              <ShieldIcon className="h-4 w-4" />
              Privacy
            </Link>
          </div>
        </>
      )}
    </div>
  );
}
