import { EmptyMemoryScene } from "./EmptyMemoryScene";
import { BoxIcon, HomeIcon, LibraryIcon, SearchIcon } from "./Icons";

function PhoneMark({ className = "h-6 w-6" }: { className?: string }) {
  return (
    <svg viewBox="0 0 40 40" className={className} aria-hidden="true" focusable="false">
      <circle cx="20" cy="20" r="14.5" fill="none" stroke="currentColor" strokeWidth="1.8" />
      <path
        d="M13.5 20h13M16.5 15.5h7M16.5 24.5h7"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
        opacity="0.72"
      />
      <circle cx="27.2" cy="27.2" r="3.1" fill="#D47443" stroke="#171310" strokeWidth="1.4" />
    </svg>
  );
}

/** The operational first-run scene, shown only as an illustrative phone screen. */
function PhoneScreen() {
  return (
    <div className="relative flex h-full flex-col overflow-hidden bg-paper text-ink">
      <div className="device-island" aria-hidden="true" />
      <div className="flex items-center justify-between px-4 pt-12">
        <div className="flex items-center gap-2">
          <PhoneMark className="h-6 w-6" />
          <span className="font-display text-[0.98rem] font-medium tracking-[-0.04em]">Memento</span>
        </div>
        <span className="inline-flex items-center gap-1.5 rounded-full border border-white/10 bg-white/[0.05] px-2.5 py-1.5 text-[0.62rem] text-ink-soft">
          <SearchIcon className="h-3 w-3" />
          Search
        </span>
      </div>

      <div className="min-h-0 flex-1 px-3.5 pb-3 pt-4">
        <EmptyMemoryScene compact />
      </div>

      <div className="grid grid-cols-4 border-t border-white/10 px-2 pb-3 pt-2">
        {[
          ["Home", HomeIcon],
          ["Teach", BoxIcon],
          ["Recall", SearchIcon],
          ["Library", LibraryIcon],
        ].map(([label, Icon]) => (
          <span
            key={label as string}
            className={`flex flex-col items-center gap-1 text-[0.56rem] ${
              label === "Home" ? "text-teal-deep" : "text-ink-muted"
            }`}
          >
            <span
              className={`flex h-6 w-9 items-center justify-center rounded-full ${
                label === "Home" ? "bg-teal-soft" : ""
              }`}
            >
              <Icon className="h-3.5 w-3.5" />
            </span>
            {label as string}
          </span>
        ))}
      </div>
    </div>
  );
}

/**
 * Desktop-only hero. The photographic plate, hand and smoky grid are an
 * original generated composition; the Memento screen is real HTML placed
 * inside its measured screen rectangle, so it cannot drift from the app.
 */
export function DesktopHeldPhoneHero() {
  return (
    <div className="desktop-hero-stage">
      <div className="desktop-hero-grid" aria-hidden="true" />
      <div className="desktop-hero-smoke" aria-hidden="true" />
      <div className="desktop-hero-glass" aria-hidden="true" />
      <div className="desktop-phone">
        <img
          src="/images/aerium-held-phone.webp"
          alt=""
          width="700"
          height="1540"
          fetchPriority="high"
          decoding="async"
        />
        <div className="desktop-phone-screen">
          <div className="desktop-phone-ui">
            <PhoneScreen />
          </div>
        </div>
      </div>
      <p className="desktop-hero-note">Illustrative interface · no personal data</p>
    </div>
  );
}
