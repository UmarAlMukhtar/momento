import { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { EmptyState } from "../components/EmptyState";
import { PageHeader } from "../components/Fields";
import { ArrowRightIcon, BoxIcon, LayersIcon, SearchIcon } from "../components/Icons";
import { latestPhotoAtPlace, locationPath, objectPlacements, parentPath } from "../engine/locations";
import { searchMemories } from "../engine/search";
import { guidedTeachLink, locationLink, objectLink } from "../lib/navigation";
import { formatRelative } from "../lib/time";
import { useMemory } from "../state/MemoryProvider";

type Tab = "objects" | "places";

export function Library() {
  const { data } = useMemory();
  const [query, setQuery] = useState("");
  const [tab, setTab] = useState<Tab>("objects");

  const results = useMemo(() => searchMemories(data, query), [data, query]);
  const searching = query.trim().length > 0;

  const objects = results.objects.map((object) => {
    const placements = objectPlacements(data, object.id);
    return { object, placement: placements[0], count: placements.length };
  });

  const places = results.locations.map((location) => {
    const children = data.locations.filter((l) => l.parentId === location.id).length;
    const placementsHere = data.placements.filter((p) => p.locationId === location.id).length;
    const latest = latestPhotoAtPlace(data, location.id);
    const object = latest
      ? data.objects.find((candidate) => candidate.id === latest.placement.objectId)
      : undefined;
    const cover = location.cover;
    return {
      location,
      children,
      placementsHere,
      parent: parentPath(data.locations, location.id),
      photo: cover?.photo ?? latest?.placement.photo ?? null,
      confirmedAt: cover?.confirmedAt ?? latest?.placement.recordedAt ?? null,
      photoObject: cover ? null : object?.name ?? null,
      isCover: Boolean(cover),
    };
  });

  return (
    <div className={tab === "places" ? "[&>header]:mb-4 sm:[&>header]:mb-7" : undefined}>
      <PageHeader
        title="Memory Library"
        description="Everything Memento knows, stored only in this browser. Search, open an object’s history, correct a mistake or delete a memory."
        descriptionClassName={
          tab === "places" ? "muted mt-3 max-w-xl hidden sm:block" : "muted mt-3 max-w-xl"
        }
      />

      <div
        className={`flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between ${
          tab === "places" ? "mb-4 sm:mb-6" : "mb-6"
        }`}
      >
        <div className="relative w-full sm:max-w-md">
          <label htmlFor="library-search" className="sr-only">
            Search memories
          </label>
          <SearchIcon className="pointer-events-none absolute left-4 top-1/2 h-5 w-5 -translate-y-1/2 text-ink-faint" />
          <input
            id="library-search"
            className="input pl-12"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="Search objects, places or notes"
            autoComplete="off"
            type="search"
          />
        </div>
        <p
          className={`text-sm text-ink-muted ${tab === "places" ? "hidden sm:block" : ""}`}
          aria-live="polite"
        >
          {searching
            ? `${results.objects.length} object${results.objects.length === 1 ? "" : "s"} · ${results.locations.length} place${results.locations.length === 1 ? "" : "s"}`
            : `${data.objects.length} object${data.objects.length === 1 ? "" : "s"} · ${data.locations.length} place${data.locations.length === 1 ? "" : "s"} · ${data.placements.length} placement${data.placements.length === 1 ? "" : "s"}`}
        </p>
      </div>

      <div
        role="tablist"
        aria-label="Library sections"
        className={`inline-flex rounded-xl border border-paper-line bg-paper-sunken p-1 ${
          tab === "places" ? "mb-4 sm:mb-5" : "mb-5"
        }`}
      >
        {(
          [
            { id: "objects", label: "Objects", count: data.objects.length },
            { id: "places", label: "Places", count: data.locations.length },
          ] as const
        ).map((item) => (
          <button
            key={item.id}
            type="button"
            role="tab"
            id={`tab-${item.id}`}
            aria-selected={tab === item.id}
            aria-controls={`panel-${item.id}`}
            onClick={() => setTab(item.id)}
            className={`min-h-11 rounded-lg px-4 text-sm font-medium transition-colors ${
              tab === item.id ? "bg-paper-raised text-ink shadow-sm" : "text-ink-muted hover:text-ink"
            }`}
          >
            {item.label} <span className="ml-1 text-ink-faint">{item.count}</span>
          </button>
        ))}
      </div>

      {tab === "objects" ? (
        <section id="panel-objects" role="tabpanel" aria-labelledby="tab-objects">
          {objects.length === 0 ? (
            <EmptyState
              icon={<BoxIcon className="h-6 w-6" />}
              title={searching ? "No objects match that search" : "No objects remembered yet"}
              action={
                !searching ? (
                  <Link to="/app/remember" className="btn-primary">
                    Remember an object
                  </Link>
                ) : (
                  <button type="button" className="btn-secondary" onClick={() => setQuery("")}>
                    Clear search
                  </button>
                )
              }
            >
              {searching
                ? "Try another name, an alias, or a note you wrote."
                : "Save where something is and it will appear here, with its full history."}
            </EmptyState>
          ) : (
            <ul className="card divide-y divide-paper-line overflow-hidden">
              {objects.map(({ object, placement, count }) => (
                <li key={object.id}>
                  <Link
                    {...objectLink(object.id)}
                    className="flex min-h-[5rem] items-center gap-4 px-4 py-4 transition-colors hover:bg-paper sm:px-5"
                  >
                    <span className="flex h-12 w-12 shrink-0 items-center justify-center overflow-hidden rounded-xl bg-paper-sunken text-ink-soft">
                      {placement?.photo ? (
                        <img
                          src={placement.photo.dataUrl}
                          alt={`User-confirmed photo for ${object.name}`}
                          className="h-full w-full object-cover"
                          loading="lazy"
                        />
                      ) : (
                        <BoxIcon className="h-5 w-5" />
                      )}
                    </span>
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-semibold text-ink">{object.name}</span>
                        {object.aliases.length > 0 ? (
                          <span className="truncate text-sm text-ink-faint">also {object.aliases.join(", ")}</span>
                        ) : null}
                      </div>
                      {placement ? (
                        <p className="mt-0.5 truncate text-sm text-ink-muted">
                          {locationPath(data.locations, placement.locationId)}
                          <span className="text-ink-faint"> · {formatRelative(placement.recordedAt)}</span>
                        </p>
                      ) : (
                        <p className="mt-0.5 text-sm text-clay">No confirmed placement</p>
                      )}
                    </div>
                    <div className="flex shrink-0 items-center gap-3">
                      {count > 0 ? (
                        <span className="hidden text-xs text-ink-faint sm:inline">
                          {count} placement{count === 1 ? "" : "s"}
                        </span>
                      ) : null}
                      <ArrowRightIcon className="h-4 w-4 text-ink-faint" />
                    </div>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </section>
      ) : (
        <section id="panel-places" role="tabpanel" aria-labelledby="tab-places">
          {places.length === 0 ? (
            <EmptyState
              icon={<LayersIcon className="h-6 w-6" />}
              title={searching ? "No places match that search" : "No places taught yet"}
              action={
                !searching ? (
                  <Link {...guidedTeachLink()} className="btn-primary">
                    Teach a place
                  </Link>
                ) : (
                  <button type="button" className="btn-secondary" onClick={() => setQuery("")}>
                    Clear search
                  </button>
                )
              }
            >
              {searching
                ? "Try a room name or part of a place’s path."
                : "Rooms, furniture and containers you register will appear here."}
            </EmptyState>
          ) : (
            <ul className="columns-2 gap-3 sm:gap-4" aria-label="Places contact sheet">
              {places.map(
                ({ location, children, placementsHere, parent, photo, confirmedAt, photoObject, isCover }, index) => (
                  <li key={location.id} className="mb-3 break-inside-avoid sm:mb-4">
                    <Link
                      {...locationLink(location.id)}
                      aria-label={`Open ${location.name}, ${
                        isCover ? "place cover photo" : photo ? `photo of ${photoObject ?? "an object"}` : "text only"
                      }, ${parent}`}
                      className={`group relative flex overflow-hidden rounded-xl2 border border-paper-line transition-colors hover:border-teal/45 focus-visible:border-teal ${
                        photo
                          ? ["aspect-[4/5]", "aspect-[3/4]", "aspect-square", "aspect-[5/6]"][index % 4]
                          : "min-h-44 bg-paper-raised"
                      }`}
                    >
                      {photo ? (
                        <>
                          <img
                            src={photo.dataUrl}
                            alt={
                              isCover
                                ? `User-confirmed cover photo for ${location.name}`
                                : `User-confirmed photo for ${photoObject ?? "an object"} at ${location.name}`
                            }
                            className="absolute inset-0 h-full w-full object-cover transition-transform duration-500 group-hover:scale-[1.025]"
                            loading="lazy"
                          />
                          <span className="absolute inset-0 bg-gradient-to-t from-black via-black/55 to-transparent" />
                        </>
                      ) : (
                        <>
                          <span className="absolute inset-0 bg-[radial-gradient(circle_at_75%_15%,rgba(140,146,114,0.16),transparent_45%)]" />
                          <LayersIcon className="absolute right-3 top-3 h-5 w-5 text-ink-faint" />
                        </>
                      )}
                      <div className="relative mt-auto w-full p-3.5 text-white [text-shadow:0_1px_12px_rgba(0,0,0,.75)]">
                        {photo && confirmedAt ? (
                          <p className="mb-1 text-[0.64rem] font-medium text-white/70">
                            {isCover ? "Place cover · " : ""}
                            {new Date(confirmedAt).toLocaleDateString(undefined, {
                              month: "short",
                              day: "numeric",
                              year: "numeric",
                            })}
                          </p>
                        ) : (
                          <p className="mb-1 text-[0.64rem] font-medium text-ink-faint">Text only</p>
                        )}
                        <p
                          className={`font-display text-[1.15rem] font-medium leading-tight tracking-[-0.035em] ${
                            photo ? "text-white" : "text-ink"
                          }`}
                        >
                          {location.name}
                        </p>
                        <p className={`mt-0.5 truncate text-xs ${photo ? "text-white/70" : "text-ink-muted"}`}>{parent}</p>
                        <p
                          className={`mt-2 hidden text-[0.68rem] sm:block ${
                            photo ? "text-white/55" : "text-ink-faint"
                          }`}
                        >
                          {children > 0 ? `${children} inside · ` : ""}
                          {placementsHere} placement{placementsHere === 1 ? "" : "s"}
                        </p>
                      </div>
                      <ArrowRightIcon
                        className={`absolute bottom-3.5 right-3.5 h-4 w-4 ${photo ? "text-white/65" : "text-ink-faint"}`}
                      />
                    </Link>
                  </li>
                ),
              )}
            </ul>
          )}
        </section>
      )}

      <div className="mt-8 flex flex-wrap gap-3">
        <Link to="/app/remember" className="btn-secondary">
          Remember something new
        </Link>
        <Link to="/app/teach" className="btn-quiet">
          Add a place
        </Link>
        <Link to="/app/privacy" className="btn-quiet ml-auto">
          Privacy Centre →
        </Link>
      </div>
    </div>
  );
}
