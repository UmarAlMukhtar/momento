import { Link } from "react-router-dom";
import {
  ArrowRightIcon,
} from "../components/Icons";
import { DesktopHeldPhoneHero } from "../components/DesktopHeldPhoneHero";

function BrandMark({ className = "h-8 w-8" }: { className?: string }) {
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

export function Landing() {
  return (
    <div className="relative min-h-screen overflow-hidden bg-paper text-ink">
      <div
        className="absolute inset-0 bg-[url('/images/wood-keys-hero.webp')] bg-cover bg-[center_42%] opacity-80"
        aria-hidden="true"
      />
      <div className="photo-scrim absolute inset-0" aria-hidden="true" />
      <div className="grain absolute inset-0" aria-hidden="true" />

      <header className="relative z-20 mx-auto flex max-w-[1440px] items-center justify-between gap-6 px-6 py-6 lg:px-10">
        <Link to="/" className="flex min-h-11 items-center gap-3 rounded-full" aria-label="Memento home">
          <BrandMark className="h-9 w-9" />
          <span className="font-display text-[1.45rem] font-medium tracking-[-0.055em]">Memento</span>
        </Link>
        <nav aria-label="Product" className="flex items-center gap-5 text-sm text-ink-soft">
          <a href="#how" className="hidden min-h-11 items-center hover:text-ink sm:inline-flex">
            How it works
          </a>
          <Link to="/app/privacy" className="inline-flex min-h-11 items-center hover:text-ink">
            Privacy
          </Link>
        </nav>
      </header>

      <main className="relative z-10 mx-auto max-w-[1440px] px-6 lg:px-10">
        <section className="grid min-h-[calc(100vh-104px)] items-center gap-10 pb-12 pt-6 md:grid-cols-[1fr_0.95fr] md:gap-6 md:pb-14 lg:gap-8">
          <div className="max-w-[38rem]">
            <h1 className="font-display text-[clamp(3rem,6.8vw,6.4rem)] font-medium leading-[0.9] tracking-[-0.075em] text-ink">
              Put it down.
              <span className="block text-ink-muted">Find it later.</span>
            </h1>
            <p className="mt-8 max-w-[28rem] text-[1.05rem] leading-relaxed text-ink-soft">
              A private, local memory for the everyday things that move. Keep the last place you
              confirmed, not a guess.
            </p>
            <div className="mt-8">
              <Link
                to="/app"
                className="inline-flex min-h-12 items-center gap-3 rounded-full bg-teal px-6 text-[0.95rem] font-semibold text-[#1b120d] transition-colors hover:bg-[#e08a5d]"
              >
                Open Memento
                <ArrowRightIcon className="h-4 w-4" />
              </Link>
            </div>
            <p className="mt-5 text-xs text-ink-muted">Stored in this browser · no account</p>
          </div>

          <DesktopHeldPhoneHero />
        </section>

        <section id="how" className="grid gap-10 border-t border-white/10 py-16 lg:grid-cols-[0.7fr_1.3fr] lg:gap-20 lg:py-20">
          <h2 className="max-w-[20rem] font-display text-[clamp(2rem,3.2vw,3.4rem)] font-medium leading-[1.02] tracking-[-0.055em]">
            A memory, not a monitor.
          </h2>
          <div className="grid gap-8 text-[0.98rem] leading-relaxed text-ink-soft sm:grid-cols-2">
            <p>
              Memento records only what you confirm: an object, a place, and the time you put it
              there. There is no continuous camera, no background listening, and no guessed answer.
            </p>
            <p>
              The library keeps a real, dated history. A photo appears only when you chose to take
              one, and everything stays in this browser. Voice, when available, uses a loopback
              process on this computer.
            </p>
          </div>
        </section>
      </main>

      <footer className="relative z-10 mx-auto flex max-w-[1440px] flex-col gap-3 border-t border-white/10 px-6 py-6 text-xs text-ink-muted sm:flex-row sm:items-center sm:justify-between lg:px-10">
        <span>Memento · local Phase 1 prototype</span>
        <Link to="/app/privacy" className="hover:text-ink">
          Read the privacy boundary
        </Link>
      </footer>
    </div>
  );
}
