/**
 * Pure helpers for the hierarchical location tree.
 */

import type { Location, LocationNode, MemoryData } from "./types";

const PATH_SEPARATOR = " → ";

export function childrenOf(locations: Location[], parentId: string | null): Location[] {
  return locations
    .filter((l) => l.parentId === parentId)
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: "base" }));
}

/**
 * Flatten locations in a stable pre-order (alphabetical within each level).
 * Locations with a missing parent are treated as roots so data can never be
 * hidden by a broken reference.
 */
export function flattenLocations(locations: Location[]): LocationNode[] {
  const byId = new Map(locations.map((l) => [l.id, l]));
  const seen = new Set<string>();
  const nodes: LocationNode[] = [];

  const walk = (parentId: string | null, ancestors: string[], depth: number) => {
    const children = locations
      .filter((l) => (l.parentId ?? null) === parentId)
      .filter((l) => !(parentId === null && l.parentId !== null && byId.has(l.parentId)))
      .sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: "base" }));
    for (const child of children) {
      if (seen.has(child.id) || ancestors.includes(child.id)) continue;
      seen.add(child.id);
      const pathNames = [...ancestors.map((id) => byId.get(id)?.name ?? "?"), child.name];
      nodes.push({
        location: child,
        depth,
        pathNames,
        path: pathNames.join(PATH_SEPARATOR),
      });
      walk(child.id, [...ancestors, child.id], depth + 1);
    }
  };

  walk(null, [], 0);

  // Safety net: any location orphaned by a cycle is still shown.
  for (const location of locations) {
    if (!seen.has(location.id)) {
      seen.add(location.id);
      nodes.push({ location, depth: 0, pathNames: [location.name], path: location.name });
    }
  }
  return nodes;
}

export function locationPath(locations: Location[], id: string): string {
  const byId = new Map(locations.map((l) => [l.id, l]));
  const names: string[] = [];
  const seen = new Set<string>();
  let current = byId.get(id);
  while (current && !seen.has(current.id)) {
    seen.add(current.id);
    names.unshift(current.name);
    current = current.parentId ? byId.get(current.parentId) : undefined;
  }
  return names.length ? names.join(PATH_SEPARATOR) : "Unknown place";
}

export function parentPath(locations: Location[], id: string): string {
  const location = locations.find((entry) => entry.id === id);
  return location?.parentId ? locationPath(locations, location.parentId) : "Top level";
}

/**
 * The newest surviving confirmed photo at this exact place. Child places and
 * other locations are deliberately excluded so a tile never borrows context.
 */
export function latestPhotoAtPlace(data: MemoryData, locationId: string) {
  const objects = new Map(data.objects.map((object) => [object.id, object]));
  return (
    data.placements
      .map((placement, index) => ({ placement, index }))
      .filter(
        ({ placement }) =>
          placement.locationId === locationId &&
          Boolean(placement.photo) &&
          objects.has(placement.objectId),
      )
      .sort((a, b) => {
        const diff =
          new Date(b.placement.recordedAt).getTime() - new Date(a.placement.recordedAt).getTime();
        return diff !== 0 ? diff : b.index - a.index;
      })[0] ?? null
  );
}

export function descendantIds(locations: Location[], id: string): string[] {
  const result: string[] = [];
  const queue = [id];
  while (queue.length) {
    const current = queue.shift()!;
    for (const location of locations) {
      if (location.parentId === current && !result.includes(location.id)) {
        result.push(location.id);
        queue.push(location.id);
      }
    }
  }
  return result;
}

export function objectPlacements(data: MemoryData, objectId: string) {
  return data.placements
    .map((placement, index) => ({ placement, index }))
    .filter(({ placement }) => placement.objectId === objectId)
    .sort((a, b) => {
      const diff = new Date(b.placement.recordedAt).getTime() - new Date(a.placement.recordedAt).getTime();
      return diff !== 0 ? diff : b.index - a.index;
    })
    .map(({ placement }) => placement);
}
