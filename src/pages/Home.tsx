import { Link } from "react-router-dom";
import { BoxIcon, ClockIcon, CommandIcon, MapPinIcon, SearchIcon } from "../components/Icons";
import { locationPath, objectPlacements } from "../engine/locations";
import { objectLink } from "../lib/navigation";
import { formatRelative } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

const actions = [
  {
    to: "/teach",
    label: "Teach",
    title: "Teach a place",
    description: "Name a room, a table or a drawer. Build a simple map of your spaces, one place at a time.",
    icon: MapPinIcon,
  },
  {
    to: "/remember",
    label: "Remember",
    title: "Remember an object",
    description: "Save where something is right now — with a note, and only after you confirm it.",
    icon: BoxIcon,
  },
  {
    to: "/recall",
    label: "Recall",
    title: "Recall a location",
    description: "Ask where something is. See the last place you confirmed, and exactly when.",
    icon: SearchIcon,
  },
];

export function Home() {
  const { data, ready } = useMemory();

  const recent = data.objects
    .map((object) => {
      const placements = objectPlacements(data, object.id);
      return { object, placement: placements[0], count: placements.length };
    })
    .filter((entry) => entry.placement)
    .sort(
      (a, b) =>
        new Date(b.placement!.recordedAt).getTime() - new Date(a.placement!.recordedAt).getTime(),
    )
    .slice(0, 3);

  return (
    <div>
      <section className="max-w-3xl">
        <p className="eyebrow mb-3">A quieter memory aid</p>
        <h1 className="font-display text-[2.6rem] leading-[1.05] tracking-[-0.015em] text-ink sm:text-6xl">
          Remember your world.
          <span className="mt-2 block text-ink-soft">Without recording your life.</span>
        </h1>
        <p className="muted mt-5 max-w-xl text-base sm:text-lg">
          Memento keeps a private, local record of where you put things — so you can find your keys,
          your glasses or your passport without searching every room.
        </p>
      </section>

      <section aria-label="Main actions" className="mt-9 grid gap-4 sm:mt-12 sm:grid-cols-3">
        {actions.map((action, index) => (
          <Link
            key={action.to}
            to={action.to}
            className="group card flex min-h-[11rem] flex-col p-6 transition-colors hover:border-teal-line focus-visible:border-teal sm:min-h-[15rem]"
          >
            <div className="flex items-center justify-between">
              <span className="flex h-12 w-12 items-center justify-center rounded-full bg-teal-soft text-teal-deep">
                <action.icon className="h-6 w-6" />
              </span>
              <span className="text-xs font-semibold uppercase tracking-[0.14em] text-ink-faint">
                {String(index + 1).padStart(2, "0")}
              </span>
            </div>
            <h2 className="mt-6 font-display text-[1.7rem] leading-tight text-ink">{action.title}</h2>
            <p className="mt-2 text-[0.95rem] leading-relaxed text-ink-muted">{action.description}</p>
            <span className="mt-auto inline-flex items-center gap-1.5 pt-5 text-sm font-semibold text-teal-deep">
              {action.label}
              <span aria-hidden="true" className="transition-transform group-hover:translate-x-0.5">
                →
              </span>
            </span>
          </Link>
        ))}
      </section>

      <section className="mt-10 grid gap-4 sm:mt-14 sm:grid-cols-[1.4fr_1fr]">
        <div className="card p-6">
          <div className="flex items-baseline justify-between gap-4">
            <h2 className="section-title">Recently remembered</h2>
            <Link to="/library" className="text-sm font-medium text-teal-deep hover:underline">
              Memory Library
            </Link>
          </div>
          {!ready ? (
            <p className="muted mt-4">Reading your local memories…</p>
          ) : recent.length === 0 ? (
            <div className="mt-4 rounded-xl border border-dashed border-paper-line bg-paper px-4 py-6">
              <p className="text-[0.95rem] font-medium text-ink">Nothing saved yet.</p>
              <p className="muted mt-1">
                Start by teaching one place, such as your bedroom. Then tell Memento where one thing
                lives.
              </p>
              <Link to="/teach" className="btn-primary mt-4 w-full sm:w-auto">
                Teach your first place
              </Link>
            </div>
          ) : (
            <ul className="mt-4 divide-y divide-paper-line">
              {recent.map(({ object, placement, count }) => (
                <li key={object.id} className="py-3 first:pt-1 last:pb-0">
                  <Link {...objectLink(object.id)} className="group flex items-start gap-3 rounded-lg">
                    <span className="mt-1 flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-paper-sunken text-ink-soft">
                      <BoxIcon className="h-4 w-4" />
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className="block font-medium text-ink group-hover:text-teal-deep">{object.name}</span>
                      <span className="block truncate text-sm text-ink-muted">
                        {locationPath(data.locations, placement!.locationId)}
                      </span>
                    </span>
                    <span className="flex shrink-0 items-center gap-1 text-xs text-ink-faint">
                      <ClockIcon className="h-3.5 w-3.5" />
                      {formatRelative(placement!.recordedAt)}
                    </span>
                  </Link>
                  {count > 1 ? (
                    <p className="ml-11 mt-1 text-xs text-ink-faint">{count} confirmed placements in history</p>
                  ) : null}
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="flex flex-col gap-4">
          <Link to="/command" className="card group flex items-start gap-4 p-6 transition-colors hover:border-teal-line">
            <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-paper-sunken text-ink-soft">
              <CommandIcon className="h-5 w-5" />
            </span>
            <span>
              <span className="block font-semibold text-ink">Use the command box</span>
              <span className="mt-1 block text-sm leading-relaxed text-ink-muted">
                Type “This is my bedroom” or “Where are my keys?” and Memento will answer from your
                local memories.
              </span>
            </span>
          </Link>
          <Link to="/privacy" className="card group flex items-start gap-4 p-6 transition-colors hover:border-teal-line">
            <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-teal-soft text-teal-deep">
              <MapPinIcon className="h-5 w-5" />
            </span>
            <span>
              <span className="block font-semibold text-ink">Private by design</span>
              <span className="mt-1 block text-sm leading-relaxed text-ink-muted">
                No account, no camera, no uploads. You can inspect or delete every memory at any
                time.
              </span>
            </span>
          </Link>
        </div>
      </section>
    </div>
  );
}
