import { NavLink, Outlet, useLocation } from "react-router-dom";
import { useEffect } from "react";
import {
  HomeIcon,
  LibraryIcon,
  MapPinIcon,
  SearchIcon,
} from "./Icons";

function Mark({ className = "h-8 w-8" }: { className?: string }) {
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

const appNav = [
  { to: "/app", label: "Home", icon: HomeIcon, end: true },
  { to: "/app/teach", label: "Teach", icon: MapPinIcon, end: false },
  { to: "/app/recall", label: "Recall", icon: SearchIcon, end: false },
  { to: "/app/library", label: "Library", icon: LibraryIcon, end: false },
];

export function Layout() {
  const location = useLocation();

  useEffect(() => {
    window.scrollTo({ top: 0, behavior: "instant" as ScrollBehavior });
  }, [location.pathname]);

  return (
    <div className="app-stage min-h-screen text-ink">
      <a href="#main" className="skip-link">
        Skip to main content
      </a>

      <header className="sticky top-0 z-40 border-b border-white/[0.06] bg-[#171310]/80 [padding-top:env(safe-area-inset-top)] backdrop-blur-xl">
        <div className="mx-auto flex h-16 max-w-app items-center justify-between gap-3 px-4 sm:px-6">
          <NavLink
            to="/app"
            className="flex min-h-12 shrink-0 items-center gap-2.5 rounded-full text-ink"
            aria-label="Memento home"
          >
            <Mark className="h-8 w-8" />
            <span className="font-display text-[1.25rem] font-medium tracking-[-0.045em]">
              Memento
            </span>
          </NavLink>

          <NavLink
            to="/app/recall"
            aria-label="Search memories"
            className={({ isActive }) =>
              `inline-flex min-h-11 shrink-0 items-center gap-2 rounded-full border px-3.5 text-sm font-medium transition-colors ${
                isActive
                  ? "border-teal/40 bg-teal-soft text-teal-deep"
                  : "border-white/10 bg-white/[0.05] text-ink-soft hover:border-white/20 hover:bg-white/[0.09] hover:text-ink"
              }`
            }
          >
            <SearchIcon className="h-[1.05rem] w-[1.05rem]" />
            Search
          </NavLink>
        </div>
      </header>

      <main
        id="main"
        tabIndex={-1}
        className="mx-auto max-w-app px-4 pb-32 pt-4 focus:outline-none sm:px-6 sm:pt-6"
      >
        <Outlet />
      </main>

      <nav
        aria-label="Primary mobile"
        className="fixed inset-x-0 bottom-0 z-40 border-t border-white/[0.07] bg-[#171310]/90 shadow-nav backdrop-blur-xl"
      >
        <div className="safe-bottom mx-auto grid max-w-app grid-cols-4 px-2">
          {appNav.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              className={({ isActive }) =>
                `flex min-h-[4.25rem] flex-col items-center justify-center gap-1 text-[0.68rem] font-medium transition-colors ${
                  isActive ? "text-teal-deep" : "text-ink-muted hover:text-ink"
                }`
              }
            >
              {({ isActive }) => (
                <>
                  <span
                    className={`flex h-8 w-14 items-center justify-center rounded-full transition-colors ${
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
