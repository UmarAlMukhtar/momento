import { NavLink, Outlet, useLocation } from "react-router-dom";
import { useEffect } from "react";
import { HomeIcon, LibraryIcon, ShieldIcon } from "./Icons";

function Mark({ className = "h-8 w-8" }: { className?: string }) {
  return (
    <svg viewBox="0 0 40 40" className={className} aria-hidden="true" focusable="false">
      <circle cx="20" cy="20" r="18.5" fill="#2F6159" />
      <circle cx="20" cy="18" r="7" fill="none" stroke="#F7F4EE" strokeWidth="2.2" />
      <circle cx="20" cy="18" r="2.2" fill="#F7F4EE" />
      <path d="M20 26v7M15.5 33h9" stroke="#F7F4EE" strokeWidth="2.2" strokeLinecap="round" />
    </svg>
  );
}

const navItems = [
  { to: "/", label: "Home", icon: HomeIcon, end: true },
  { to: "/library", label: "Library", icon: LibraryIcon, end: false },
  { to: "/privacy", label: "Privacy", icon: ShieldIcon, end: false },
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

      <header className="sticky top-0 z-30 border-b border-paper-line bg-paper">
        <div className="mx-auto flex h-16 max-w-app items-center justify-between gap-4 px-4 sm:h-[4.5rem] sm:px-6">
          <NavLink to="/" className="flex min-h-12 items-center gap-3 rounded-lg" aria-label="Memento home">
            <Mark className="h-9 w-9" />
            <span className="flex flex-col leading-none">
              <span className="font-display text-[1.45rem] tracking-[-0.01em] text-ink">Memento</span>
              <span className="mt-1 hidden text-[0.68rem] uppercase tracking-[0.16em] text-ink-faint sm:block">
                Spatial memory
              </span>
            </span>
          </NavLink>

          <nav aria-label="Primary" className="hidden items-center gap-1 sm:flex">
            {navItems.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                className={({ isActive }) =>
                  `inline-flex min-h-11 items-center gap-2 rounded-lg px-3.5 text-sm font-medium transition-colors ${
                    isActive ? "bg-teal-soft text-teal-deep" : "text-ink-soft hover:bg-paper-sunken hover:text-ink"
                  }`
                }
              >
                <item.icon className="h-[1.15rem] w-[1.15rem]" />
                {item.label}
              </NavLink>
            ))}
          </nav>

          <div className="flex items-center gap-2 text-xs text-ink-muted sm:hidden">
            <span className="flex h-2 w-2 rounded-full bg-teal" aria-hidden="true" />
            On this device
          </div>
        </div>
      </header>

      <main id="main" className="mx-auto max-w-app px-4 pb-28 pt-7 sm:px-6 sm:pb-16 sm:pt-12">
        <Outlet />
      </main>

      <footer className="mx-auto hidden max-w-app items-center justify-between gap-6 border-t border-paper-line px-6 py-8 text-sm text-ink-muted sm:flex">
        <p className="flex items-center gap-2">
          <ShieldIcon className="h-4 w-4 text-teal" />
          Your memories stay in this browser. Nothing is uploaded.
        </p>
        <p className="text-ink-faint">Remember your world. Without recording your life.</p>
      </footer>

      <nav
        aria-label="Primary mobile"
        className="fixed inset-x-0 bottom-0 z-40 border-t border-paper-line bg-paper-raised pb-[env(safe-area-inset-bottom)] sm:hidden"
      >
        <div className="mx-auto grid max-w-md grid-cols-3">
          {navItems.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              className={({ isActive }) =>
                `flex min-h-[4.25rem] flex-col items-center justify-center gap-1.5 text-xs font-medium transition-colors ${
                  isActive ? "text-teal-deep" : "text-ink-muted"
                }`
              }
            >
              {({ isActive }) => (
                <>
                  <span className={`flex h-9 w-14 items-center justify-center rounded-full ${isActive ? "bg-teal-soft" : ""}`}>
                    <item.icon className="h-5 w-5" />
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
