import { Link } from "react-router-dom";
import {
  ArrowRightIcon,
  BoxIcon,
  ClockIcon,
  CommandIcon,
  MapPinIcon,
  SearchIcon,
  ShieldIcon,
} from "../components/Icons";
import { locationPath, objectPlacements } from "../engine/locations";
import { objectLink } from "../lib/navigation";
import { formatRelative } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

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
    <div className="space-y-9 wide:space-y-14">
      <section
        aria-labelledby="home-title"
        className="grid gap-7 wide:grid-cols-[1.02fr_0.98fr] wide:items-center wide:gap-14"
      >
        <div className="wide:py-5">
          <h1
            id="home-title"
            className="max-w-[14ch] font-display text-[2.35rem] font-bold leading-[0.98] tracking-[-0.055em] text-ink sm:text-[3.3rem] wide:text-[3.15rem] xl:text-[4.35rem]"
          >
            Remember where{" "}
            <span className="block">you left it.</span>
          </h1>
          <p className="mt-5 max-w-[34rem] text-[1.02rem] leading-relaxed text-ink-muted sm:text-lg">
            Keep a quiet local record of where everyday things belong — keys, glasses, a passport.
            Recall the last spot you confirmed, not a guess.
          </p>

          <div className="mt-6 flex flex-col gap-3 sm:flex-row wide:mt-8">
            <Link to="/remember" className="btn-primary w-full sm:w-auto">
              <BoxIcon className="h-[1.15rem] w-[1.15rem]" />
              Remember something
            </Link>
            <Link to="/recall" className="btn-secondary w-full sm:w-auto">
              <SearchIcon className="h-[1.15rem] w-[1.15rem]" />
              Recall a location
            </Link>
          </div>

          <div className="mt-5 flex flex-col gap-2 text-sm sm:flex-row sm:items-center sm:gap-5">
            <Link
              to="/teach"
              className="inline-flex min-h-11 items-center gap-1.5 whitespace-nowrap font-semibold text-teal-deep hover:underline"
            >
              New here? Teach your first place
              <ArrowRightIcon className="h-4 w-4" />
            </Link>
            <span className="flex items-center gap-2 text-ink-muted">
              <ShieldIcon className="h-4 w-4 shrink-0 text-teal" />
              Stored in this browser.
            </span>
          </div>
        </div>

        {!ready ? (
          <div className="card flex min-h-[18rem] items-center justify-center p-6 text-center">
            <p className="muted" role="status">
              Reading this browser’s memories…
            </p>
          </div>
        ) : recent.length > 0 ? (
          <aside
            aria-labelledby="recent-preview-title"
            className="card overflow-hidden shadow-lift"
          >
            <div className="flex flex-wrap items-baseline justify-between gap-3 border-b border-paper-line px-5 py-4">
              <div>
                <h2 id="recent-preview-title" className="section-title">
                  Recently remembered
                </h2>
              </div>
              <Link
                to="/library"
                className="inline-flex min-h-11 items-center gap-1.5 text-sm font-semibold text-teal-deep hover:underline"
              >
                View all
                <ArrowRightIcon className="h-4 w-4" />
              </Link>
            </div>
            <ul className="divide-y divide-paper-line px-2">
              {recent.map(({ object, placement, count }) => (
                <li key={object.id}>
                  <Link
                    {...objectLink(object.id)}
                    className="group flex min-h-[4.75rem] items-center gap-3 rounded-xl px-3"
                  >
                    <span className="flex h-11 w-11 shrink-0 items-center justify-center overflow-hidden rounded-xl bg-teal-soft text-teal-deep">
                      {placement!.photo ? (
                        <img
                          src={placement!.photo.dataUrl}
                          alt={`User-confirmed photo for ${object.name}`}
                          className="h-full w-full object-cover"
                        />
                      ) : (
                        <BoxIcon className="h-5 w-5" />
                      )}
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className="block font-semibold text-ink group-hover:text-teal-deep">
                        {object.name}
                      </span>
                      <span className="block truncate text-sm text-ink-muted">
                        {locationPath(data.locations, placement!.locationId)}
                      </span>
                    </span>
                    <span className="flex shrink-0 flex-col items-end gap-1 text-xs text-ink-faint">
                      <span className="flex items-center gap-1">
                        <ClockIcon className="h-3.5 w-3.5" />
                        {formatRelative(placement!.recordedAt)}
                      </span>
                      {count > 1 ? <span>{count} placements</span> : null}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
            <p className="border-t border-paper-line px-5 py-3 text-xs leading-relaxed text-ink-muted">
              Confirmed placements from this browser. No illustration is shown while real
              memories exist.
            </p>
          </aside>
        ) : (
          <figure className="overflow-hidden rounded-xl2 border border-paper-line bg-paper-raised shadow-lift">
            <div className="relative">
              <img
                src="/images/study-table.webp"
                alt="Illustrative photo of silver house keys resting on a cobalt notebook on a pale oak table"
                className="aspect-[4/3] w-full object-cover"
                width="1200"
                height="900"
                fetchPriority="high"
              />
            </div>
            <figcaption className="border-t border-paper-line px-4 py-3 text-xs leading-relaxed text-ink-muted">
              Example placement · Keys on a study table
              <span className="sr-only">
                . Illustrative example only; not a saved memory, camera view or live location.
              </span>
            </figcaption>
          </figure>
        )}
      </section>

      <section aria-labelledby="tools-title" className="wide:hidden">
        <div className="mb-3 flex items-end justify-between gap-4">
          <h2 id="tools-title" className="section-title">
            More ways in
          </h2>
          <span className="text-xs font-medium text-ink-muted">Local tools</span>
        </div>
        <div className="grid grid-cols-2 gap-3">
          <Link to="/teach" className="card flex min-h-[5.25rem] items-center gap-3 p-4">
            <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-teal-soft text-teal-deep">
              <MapPinIcon className="h-5 w-5" />
            </span>
            <span>
              <span className="block font-semibold text-ink">Teach a place</span>
              <span className="mt-0.5 block text-xs text-ink-muted">Build your spaces</span>
            </span>
          </Link>
          <Link to="/command" className="card flex min-h-[5.25rem] items-center gap-3 p-4">
            <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-paper-sunken text-ink-soft">
              <CommandIcon className="h-5 w-5" />
            </span>
            <span>
              <span className="block font-semibold text-ink">Command box</span>
              <span className="mt-0.5 block text-xs text-ink-muted">Type or use voice</span>
            </span>
          </Link>
        </div>
      </section>

      <section className="grid gap-5 wide:grid-cols-[1.5fr_1fr]">
        <div className="card p-5 sm:p-6">
          <div className="flex flex-wrap items-baseline justify-between gap-3">
            <div>
              <h2 className="section-title">Recently remembered</h2>
            </div>
            <Link
              to="/library"
              className="inline-flex min-h-11 items-center gap-1.5 text-sm font-semibold text-teal-deep hover:underline"
            >
              Memory Library
              <ArrowRightIcon className="h-4 w-4" />
            </Link>
          </div>

          {!ready ? (
            <p className="muted mt-4">Reading your local memories…</p>
          ) : recent.length === 0 ? (
            <div className="mt-4 rounded-xl border border-dashed border-paper-line bg-paper px-4 py-6">
              <p className="text-[0.95rem] font-semibold text-ink">Nothing saved yet.</p>
              <p className="muted mt-1">
                Teach one place, such as your bedroom, then record where one thing lives. Only
                confirmed placements appear here.
              </p>
              <Link to="/teach" className="btn-primary mt-4 w-full sm:w-auto">
                Teach your first place
              </Link>
            </div>
          ) : (
            <ul className="mt-3 divide-y divide-paper-line">
              {recent.map(({ object, placement, count }) => (
                <li key={object.id} className="py-1">
                  <Link
                    {...objectLink(object.id)}
                    className="group flex min-h-[4.5rem] items-center gap-3 rounded-xl"
                  >
                    <span className="flex h-11 w-11 shrink-0 items-center justify-center overflow-hidden rounded-xl bg-teal-soft text-teal-deep">
                      {placement!.photo ? (
                        <img
                          src={placement!.photo.dataUrl}
                          alt={`User-confirmed photo for ${object.name}`}
                          className="h-full w-full object-cover"
                        />
                      ) : (
                        <BoxIcon className="h-5 w-5" />
                      )}
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className="block font-semibold text-ink group-hover:text-teal-deep">
                        {object.name}
                      </span>
                      <span className="block truncate text-sm text-ink-muted">
                        {locationPath(data.locations, placement!.locationId)}
                      </span>
                    </span>
                    <span className="flex shrink-0 flex-col items-end gap-1 text-xs text-ink-faint">
                      <span className="flex items-center gap-1">
                        <ClockIcon className="h-3.5 w-3.5" />
                        {formatRelative(placement!.recordedAt)}
                      </span>
                      {count > 1 ? <span>{count} placements</span> : null}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="card p-5 sm:p-6">
          <h2 className="section-title">Start from here</h2>
          <div className="mt-4 grid gap-2">
            <Link
              to="/teach"
              className="group flex min-h-[4.5rem] items-center gap-3 rounded-xl border border-paper-line bg-paper px-3.5 transition-colors hover:border-teal-line hover:bg-teal-soft"
            >
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-paper-raised text-teal-deep">
                <MapPinIcon className="h-5 w-5" />
              </span>
              <span className="min-w-0 flex-1">
                <span className="block font-semibold text-ink">Teach a place</span>
                <span className="mt-0.5 block text-xs leading-relaxed text-ink-muted">
                  Name a room, table or drawer.
                </span>
              </span>
              <ArrowRightIcon className="h-4 w-4 shrink-0 text-ink-faint group-hover:text-teal-deep" />
            </Link>
            <Link
              to="/command"
              className="group flex min-h-[4.5rem] items-center gap-3 rounded-xl border border-paper-line bg-paper px-3.5 transition-colors hover:border-teal-line hover:bg-teal-soft"
            >
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-paper-raised text-ink-soft">
                <CommandIcon className="h-5 w-5" />
              </span>
              <span className="min-w-0 flex-1">
                <span className="block font-semibold text-ink">Use the command box</span>
                <span className="mt-0.5 block text-xs leading-relaxed text-ink-muted">
                  Type, or use local voice.
                </span>
              </span>
              <ArrowRightIcon className="h-4 w-4 shrink-0 text-ink-faint group-hover:text-teal-deep" />
            </Link>
          </div>
          <Link
            to="/privacy"
            className="mt-4 inline-flex min-h-11 items-center gap-2 text-sm font-medium text-ink-muted hover:text-teal-deep"
          >
            <ShieldIcon className="h-4 w-4 text-teal" />
            What stays private
          </Link>
        </div>
      </section>
    </div>
  );
}
