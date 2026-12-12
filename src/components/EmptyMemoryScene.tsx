import { Link } from "react-router-dom";
import { CommandIcon, MapPinIcon } from "./Icons";
import { guidedTeachLink } from "../lib/navigation";

const COPY = "Teach a place to save your first object.";

/**
 * The single source of truth for the empty first-run scene. The real app uses
 * interactive links; the desktop hardware mockup uses inert spans and the same
 * bundled photo, so marketing cannot drift from the operational screen.
 */
export function EmptyMemoryScene({ compact = false }: { compact?: boolean }) {
  return (
    <section
      aria-labelledby={compact ? undefined : "empty-home-title"}
      className={
        compact
          ? "relative h-full overflow-hidden bg-paper"
          : "overflow-hidden rounded-[2rem] border border-white/10 bg-paper-raised shadow-lift"
      }
    >
      <figure
        className={
          compact ? "relative h-full" : "relative h-[calc(100svh-11.5rem)] min-h-[26rem]"
        }
      >
        <img
          src={`${import.meta.env.BASE_URL}images/wood-keys-detail.webp`}
          alt={
            compact
              ? ""
              : "Illustrative photo of brass keys and a small olive dish on dark walnut"
          }
          className="h-full w-full object-cover object-[center_58%]"
          width="900"
          height="1125"
        />
        <div className="photo-scrim absolute inset-0" />
        <span
          className={`absolute rounded-full border border-white/20 bg-[#171310]/50 font-medium uppercase tracking-[0.14em] text-ink-soft backdrop-blur ${
            compact
              ? "left-3 top-3 px-2.5 py-1 text-[0.56rem]"
              : "left-4 top-4 px-3 py-1.5 text-[0.62rem]"
          }`}
        >
          Example photo
        </span>
        <figcaption className={compact ? "absolute inset-x-0 bottom-0 p-4" : "absolute inset-x-0 bottom-0 p-5 sm:p-6"}>
          {compact ? (
            <p className="max-w-[14ch] font-display text-[1.32rem] font-medium leading-[1.02] tracking-[-0.045em] text-ink">
              {COPY}
            </p>
          ) : (
            <h1
              id="empty-home-title"
              className="max-w-[14ch] font-display text-[2.15rem] font-medium leading-[1] tracking-[-0.06em] text-ink"
            >
              {COPY}
            </h1>
          )}
          <div className={compact ? "mt-3 flex flex-wrap gap-2" : "mt-5 flex flex-wrap gap-3"}>
            {compact ? (
              <>
                <span className="inline-flex min-h-8 items-center gap-1.5 rounded-full bg-teal px-3 text-[0.62rem] font-semibold text-[#1b120d]">
                  <MapPinIcon className="h-3 w-3" />
                  Teach a place
                </span>
                <span className="inline-flex min-h-8 items-center gap-1.5 rounded-full border border-white/10 bg-white/[0.05] px-3 text-[0.58rem] font-medium text-ink-soft">
                  <CommandIcon className="h-3 w-3" />
                  Speak or type a command
                </span>
              </>
            ) : (
              <>
                <Link {...guidedTeachLink()} className="btn-primary">
                  <MapPinIcon className="h-4 w-4" />
                  Teach a place
                </Link>
                <Link to="/app/command" className="btn-secondary">
                  <CommandIcon className="h-4 w-4" />
                  Speak or type a command
                </Link>
              </>
            )}
          </div>
        </figcaption>
      </figure>
    </section>
  );
}
