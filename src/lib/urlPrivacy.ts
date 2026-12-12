/**
 * Address-bar hygiene.
 *
 * Memento never writes memory content or entity IDs into a URL. These helpers
 * defend the boundary: they strip every query string, discard content hashes,
 * and collapse legacy identifier paths before the app renders. They deliberately
 * do not read, decode, log or reflect what was in the removed part.
 */

/** The skip link is the only fragment the app creates. Everything else is legacy. */
const SAFE_HASH = "#main";

/** Older builds exposed `/library/objects/:id` and `/library/locations/:id`. */
const LEGACY_IDENTIFIER_PATH = /^(?:\/app)?\/library\/(?:objects|locations)\/[^/]+(?:\/.*)?$/;

export function cleanPathname(pathname: string): string {
  return LEGACY_IDENTIFIER_PATH.test(pathname) ? "/app/library" : pathname;
}

/**
 * Return the only address Memento is willing to show for a location.
 * Search is always dropped; hashes are dropped unless they are the skip link.
 */
export function safeAddress(pathname: string, _search: string, hash: string): string {
  const path = cleanPathname(pathname);
  const fragment = hash === SAFE_HASH ? SAFE_HASH : "";
  return `${path}${fragment}`;
}

/**
 * Replace a legacy address before React Router mounts, so no route or page
 * ever sees its query string or identifier. This runs after the browser has
 * already requested the document: a host can still see an old bookmarked URL
 * in its access log. That limitation is documented in the Privacy Centre.
 */
export function scrubLegacyAddressBar(target: Window = window): boolean {
  const current = `${target.location.pathname}${target.location.search}${target.location.hash}`;
  const safe = safeAddress(target.location.pathname, target.location.search, target.location.hash);
  if (current === safe) return false;
  target.history.replaceState(target.history.state, "", safe);
  return true;
}
