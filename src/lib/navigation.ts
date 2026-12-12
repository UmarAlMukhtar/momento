import { useEffect, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";

/**
 * All hand-offs between pages travel in React Router's local navigation state,
 * never in the URL. Prefill content is consumed once and the history entry is
 * scrubbed immediately, so a reload starts with an empty form. Detail views
 * keep only an opaque entity ID in local state; direct entry has no ID and
 * falls back to the Memory Library.
 */

export type RecallPrefill = { query: string };
export type RememberPrefill = { objectName?: string; locationId?: string };
export type TeachPrefill = { name?: string; parentId?: string; guided?: boolean };
export type ObjectView = { objectId: string };
export type LocationView = { locationId: string };

export type NavigationState = {
  recall?: RecallPrefill;
  remember?: RememberPrefill;
  teach?: TeachPrefill;
  object?: ObjectView;
  location?: LocationView;
};

type LinkTarget = { to: string; state: NavigationState };

export const recallLink = (query: string): LinkTarget => ({
  to: "/app/recall",
  state: { recall: { query } },
});

export const rememberLink = (prefill: RememberPrefill = {}): LinkTarget => ({
  to: "/app/remember",
  state: { remember: prefill },
});

export const teachLink = (prefill: TeachPrefill = {}): LinkTarget => ({
  to: "/app/teach",
  state: { teach: prefill },
});

/** A deliberate primary Teach action; direct /app/teach never has this state. */
export const guidedTeachLink = (): LinkTarget => teachLink({ guided: true });

export const objectLink = (objectId: string): LinkTarget => ({
  to: "/app/library/object",
  state: { object: { objectId } },
});

export const locationLink = (locationId: string): LinkTarget => ({
  to: "/app/library/location",
  state: { location: { locationId } },
});

function readState(state: unknown): NavigationState {
  return state && typeof state === "object" ? (state as NavigationState) : {};
}

/**
 * Read a one-shot prefill and remove it from the current history entry.
 * Returns null after a reload, a direct visit, or a back/forward navigation.
 */
export function useConsumedPrefill<K extends "recall" | "remember" | "teach">(
  key: K,
): NavigationState[K] | null {
  const location = useLocation();
  const navigate = useNavigate();
  const incoming = readState(location.state)[key] ?? null;
  const [value] = useState<NavigationState[K] | null>(incoming);

  useEffect(() => {
    if (!incoming) return;
    // Replace, rather than push, so the address bar and history entry carry
    // no prefill after the page has taken what it needs.
    navigate(location.pathname, { replace: true, state: null });
  }, [incoming, location.pathname, navigate]);

  return value;
}

/** Read a detail view ID from local history state. Never part of the URL. */
export function useObjectView(): ObjectView | null {
  return readState(useLocation().state).object ?? null;
}

export function useLocationView(): LocationView | null {
  return readState(useLocation().state).location ?? null;
}
