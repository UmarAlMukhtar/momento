import { NavLink, Outlet, useLocation } from "react-router-dom";
import { useEffect } from "react";
import {
  BoxIcon,
  HomeIcon,
  LibraryIcon,
  SearchIcon,
  ShieldIcon,
} from "./Icons";

function Mark({ className = "h-8 w-8" }: { className?: string }) {
  return (
    <svg viewBox="0 0 40 40" className={className} aria-hidden="true" focusable="false">
      <rect width="40" height="40" rx="12" fill="#294BC5" />
      <path
        d="M12 13.5h16M12 20h11M12 26.5h7"
        stroke="#FFFFFF"
        strokeWidth="2.6"
        strokeLinecap="round"
      />
      <circle cx="28.5" cy="26.5" r="3.5" fill="#FFFFFF" />
    </svg>
  );
}

const desktopNav = [
  { to: "/", label: "Home", end: true },
  { to: "/teach", label: "Teach", end: false },
  { to: "/remember", label: "Remember", end: false },
  { to: "/library", label: "Library", end: false },
  { to: "/command", label: "Command", end: false },
  { to: "/privacy", label: "Privacy", end: false },
];

const mobileNav = [
  { to: "/", label: "Home", icon: HomeIcon, end: true },
  { to: "/remember", label: "Remember", icon: BoxIcon, end: false },
  { to: "/recall", label: "Recall", icon: SearchIcon, end: false },
  { to: "/library", label: "Library", icon: LibraryIcon, end: false },
];

export function Layout() {
  const location = useLocation();

  useEffect(() => {
    window.scrollTo({ top: 0, behavior: "instant" as ScrollBehavior });
  }, [location.pathname]);

  return (
    <div className="min-h-screen bg-paper">
      <a href="#main" className="skip-link">
        Skip to main content
      </a>

      <header className="sticky top-0 z-40 border-b border-paper-line bg-paper-raised/95 [padding-top:env(safe-area-inset-top)] backdrop-blur">
        <div className="mx-auto flex h-16 max-w-app items-center justify-between gap-3 px-4 wide:h-[4.75rem] wide:px-6">
          <NavLink
            to="/"
            className="flex min-h-12 shrink-0 items-center gap-2.5 rounded-lg"
            aria-label="Memento home"
          >
            <Mark className="h-8 w-8 wide:h-9 wide:w-9" />
            <span className="font-display text-[1.3rem] font-bold tracking-[-0.035em] text-ink wide:text-[1.45rem]">
              Memento
            </span>
          </NavLink>

          <nav aria-label="Primary" className="hidden items-center gap-0 wide:flex">
            {desktopNav.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                className={({ isActive }) =>
                  `inline-flex min-h-11 items-center rounded-lg px-2.5 text-[0.8rem] font-semibold transition-colors xl:px-3 xl:text-[0.84rem] ${
                    isActive
                      ? "bg-teal-soft text-teal-deep"
                      : "text-ink-soft hover:bg-paper-sunken hover:text-ink"
                  }`
                }
              >
                {item.label}
              </NavLink>
            ))}
          </nav>

          <NavLink
            to="/recall"
            aria-label="Search memories"
            className={({ isActive }) =>
              `hidden min-h-11 shrink-0 items-center gap-2 rounded-xl border px-3.5 text-sm font-semibold transition-colors wide:inline-flex ${
                isActive
                  ? "border-teal-line bg-teal-soft text-teal-deep"
                  : "border-paper-line bg-paper text-ink hover:border-teal-line hover:bg-teal-soft hover:text-teal-deep"
              }`
            }
          >
            <SearchIcon className="h-[1.1rem] w-[1.1rem]" />
            Search
          </NavLink>

          <NavLink
            to="/recall"
            aria-label="Search memories with Recall"
            className="inline-flex min-h-11 items-center gap-2 rounded-xl border border-paper-line bg-paper px-3 text-sm font-semibold text-ink transition-colors hover:border-teal-line hover:bg-teal-soft hover:text-teal-deep wide:hidden"
          >
            <SearchIcon className="h-[1.1rem] w-[1.1rem]" />
            Search
          </NavLink>
        </div>
      </header>

      <main
        id="main"
        tabIndex={-1}
        className="mx-auto max-w-app px-4 pb-32 pt-5 focus:outline-none sm:px-6 sm:pt-8 wide:pb-20 wide:pt-12"
      >
        <Outlet />
      </main>

      <footer className="mx-auto hidden max-w-app items-center justify-between gap-6 border-t border-paper-line px-6 py-8 text-sm text-ink-muted wide:flex">
        <p className="flex items-center gap-2">
          <ShieldIcon className="h-4 w-4 text-teal" />
          Memories are stored in this browser. Voice uses this computer’s loopback runner.
        </p>
        <div className="flex items-center gap-5">
          <NavLink to="/teach" className="font-medium text-ink-soft hover:text-teal-deep">
            Teach a place
          </NavLink>
          <NavLink to="/command" className="font-medium text-ink-soft hover:text-teal-deep">
            Command box
          </NavLink>
          <span className="text-ink-faint">Remember your world. Without recording your life.</span>
        </div>
      </footer>

      <nav
        aria-label="Primary mobile"
        className="fixed inset-x-0 bottom-0 z-40 border-t border-paper-line bg-paper-raised/95 shadow-nav backdrop-blur wide:hidden"
      >
        <div className="safe-bottom mx-auto grid max-w-lg grid-cols-4 px-1">
          {mobileNav.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              className={({ isActive }) =>
                `flex min-h-[4.25rem] flex-col items-center justify-center gap-1 text-[0.7rem] font-semibold transition-colors ${
                  isActive ? "text-teal-deep" : "text-ink-muted hover:text-ink"
                }`
              }
            >
              {({ isActive }) => (
                <>
                  <span
                    className={`flex h-8 w-14 items-center justify-center rounded-full ${
                      isActive ? "bg-teal-soft" : ""
                    }`}
                  >
                    <item.icon className="h-[1.15rem] w-[1.15rem]" />
                  </span>
                  {item.label}
                </>
              )}
            </NavLink>
          ))}
        </div>
      </nav>

    </div>
  );
}
