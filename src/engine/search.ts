import { locationPath } from "./locations";
import { normalize, phraseSimilarity } from "./text";
import type { Location, MemoryData, ObjectRecord } from "./types";

export interface SearchResults {
  objects: ObjectRecord[];
  locations: Location[];
}

/**
 * Local search over objects (names, aliases, placement notes) and locations
 * (names and full paths). Empty query returns everything.
 */
export function searchMemories(data: MemoryData, query: string): SearchResults {
  const q = normalize(query);
  if (!q) {
    return {
      objects: [...data.objects].sort((a, b) => a.name.localeCompare(b.name)),
      locations: [...data.locations].sort((a, b) => a.name.localeCompare(b.name)),
    };
  }

  const objects = data.objects.filter((object) => {
    const nameMatch = [object.name, ...object.aliases].some(
      (candidate) => phraseSimilarity(q, candidate) >= 0.8,
    );
    if (nameMatch) return true;
    return data.placements.some(
      (p) =>
        p.objectId === object.id &&
        (phraseSimilarity(q, p.note) >= 0.8 || locationPath(data.locations, p.locationId).toLowerCase().includes(q)),
    );
  });

  const locations = data.locations.filter((location) => {
    const path = locationPath(data.locations, location.id);
    return phraseSimilarity(q, location.name) >= 0.8 || normalize(path).includes(q);
  });

  return {
    objects: objects.sort((a, b) => a.name.localeCompare(b.name)),
    locations: locations.sort((a, b) => a.name.localeCompare(b.name)),
  };
}
