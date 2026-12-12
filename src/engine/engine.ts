/**
 * Memento deterministic memory engine.
 *
 * The engine owns every memory rule: hierarchical places, object aliases,
 * append-only placement history, latest-placement recall and deletion. It
 * talks only to a MemoryRepository and never to a network. Future local AI
 * integrations should call these same methods after a human confirms a draft.
 */

import { descendantIds, locationPath, objectPlacements } from "./locations";
import { parseCommand } from "./parser";
import { sanitizePhoto } from "./photo";
import { normalize, phraseSimilarity, stripPossessive, cleanName } from "./text";
import {
  MemoryEngineError,
  type Location,
  type LocationDraft,
  type PhotoContext,
  type LocationNode,
  type MemoryData,
  type ObjectRecord,
  type Placement,
  type RecallCandidate,
  type RecallResult,
  type RememberDraft,
} from "./types";
import type { MemoryRepository } from "../storage/repository";
import { flattenLocations } from "./locations";

export interface ObjectMatch {
  status: "found" | "unknown" | "ambiguous";
  object?: ObjectRecord;
  candidates?: RecallCandidate[];
}

export interface LocationMatch {
  status: "found" | "unknown" | "ambiguous";
  location?: Location;
  candidates?: Location[];
}

export interface EngineOptions {
  now?: () => Date;
  newId?: () => string;
}

function defaultId(): string {
  if (typeof crypto !== "undefined" && "randomUUID" in crypto) return crypto.randomUUID();
  return `id-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

function uniqueAliases(name: string, aliases: string[]): string[] {
  const seen = new Set([normalize(name)]);
  const result: string[] = [];
  for (const alias of aliases) {
    const cleaned = cleanName(alias);
    const key = normalize(cleaned);
    if (!key || seen.has(key)) continue;
    seen.add(key);
    result.push(cleaned);
  }
  return result;
}

export class MemoryEngine {
  private readonly repo: MemoryRepository;
  private readonly now: () => Date;
  private readonly newId: () => string;
  private queue: Promise<unknown> = Promise.resolve();

  constructor(repo: MemoryRepository, options: EngineOptions = {}) {
    this.repo = repo;
    this.now = options.now ?? (() => new Date());
    this.newId = options.newId ?? defaultId;
  }

  /** Serialize mutations so two quick taps cannot interleave writes. */
  private mutate<T>(fn: (data: MemoryData) => T): Promise<T> {
    const run = this.queue.then(async () => {
      const data = await this.repo.read();
      const result = fn(data);
      await this.repo.write(data);
      return result;
    });
    this.queue = run.catch(() => undefined);
    return run;
  }

  async snapshot(): Promise<MemoryData> {
    return this.repo.read();
  }

  async locationTree(): Promise<LocationNode[]> {
    return flattenLocations((await this.repo.read()).locations);
  }

  // ---------------------------------------------------------------- locations

  async teachLocation(draft: LocationDraft): Promise<Location> {
    const name = cleanName(draft.name);
    if (!name) throw new MemoryEngineError("EMPTY_NAME", "Give this place a name first.");
    return this.mutate((data) => {
      if (draft.parentId && !data.locations.some((l) => l.id === draft.parentId)) {
        throw new MemoryEngineError("PARENT_NOT_FOUND", "That parent place no longer exists.");
      }
      const siblingExists = data.locations.some(
        (l) => (l.parentId ?? null) === (draft.parentId ?? null) && normalize(l.name) === normalize(name),
      );
      if (siblingExists) {
        throw new MemoryEngineError("DUPLICATE_LOCATION", `“${name}” already exists in this place.`);
      }
      const timestamp = this.now().toISOString();
      const location: Location = {
        id: this.newId(),
        name,
        kind: draft.kind,
        parentId: draft.parentId ?? null,
        createdAt: timestamp,
        updatedAt: timestamp,
      };
      data.locations.push(location);
      return location;
    });
  }

  async renameLocation(id: string, name: string): Promise<Location> {
    const cleaned = cleanName(name);
    if (!cleaned) throw new MemoryEngineError("EMPTY_NAME", "Give this place a name first.");
    return this.mutate((data) => {
      const location = data.locations.find((l) => l.id === id);
      if (!location) throw new MemoryEngineError("LOCATION_NOT_FOUND", "That place no longer exists.");
      const duplicate = data.locations.some(
        (l) =>
          l.id !== id &&
          (l.parentId ?? null) === (location.parentId ?? null) &&
          normalize(l.name) === normalize(cleaned),
      );
      if (duplicate) {
        throw new MemoryEngineError("DUPLICATE_LOCATION", `“${cleaned}” already exists in this place.`);
      }
      location.name = cleaned;
      location.updatedAt = this.now().toISOString();
      return location;
    });
  }

  async setLocationCover(id: string, photo: PhotoContext): Promise<Location> {
    return this.mutate((data) => {
      const location = data.locations.find((l) => l.id === id);
      if (!location) throw new MemoryEngineError("LOCATION_NOT_FOUND", "That place no longer exists.");
      let sanitized: PhotoContext;
      try {
        sanitized = sanitizePhoto(photo);
      } catch {
        throw new MemoryEngineError("UNKNOWN", "That cover photo could not be saved. Take a smaller still and try again.");
      }
      const timestamp = this.now().toISOString();
      location.cover = { photo: sanitized, confirmedAt: timestamp };
      location.updatedAt = timestamp;
      return location;
    });
  }

  async removeLocationCover(id: string): Promise<Location> {
    return this.mutate((data) => {
      const location = data.locations.find((l) => l.id === id);
      if (!location) throw new MemoryEngineError("LOCATION_NOT_FOUND", "That place no longer exists.");
      location.cover = undefined;
      location.updatedAt = this.now().toISOString();
      return location;
    });
  }

  async deleteLocation(id: string): Promise<{ locations: number; placements: number }> {
    return this.mutate((data) => {
      if (!data.locations.some((l) => l.id === id)) {
        throw new MemoryEngineError("LOCATION_NOT_FOUND", "That place no longer exists.");
      }
      const ids = new Set([id, ...descendantIds(data.locations, id)]);
      const locationsBefore = data.locations.length;
      const placementsBefore = data.placements.length;
      data.locations = data.locations.filter((l) => !ids.has(l.id));
      data.placements = data.placements.filter((p) => !ids.has(p.locationId));
      return {
        locations: locationsBefore - data.locations.length,
        placements: placementsBefore - data.placements.length,
      };
    });
  }

  async findLocation(phrase: string): Promise<LocationMatch> {
    const data = await this.repo.read();
    return matchLocation(data, phrase);
  }

  // ------------------------------------------------------------------ objects

  async resolveObject(phrase: string): Promise<ObjectMatch> {
    return matchObject(await this.repo.read(), phrase);
  }

  async updateObject(id: string, changes: { name: string; aliases: string[] }): Promise<ObjectRecord> {
    const name = cleanName(changes.name);
    if (!name) throw new MemoryEngineError("EMPTY_NAME", "Give this object a name first.");
    const aliases = uniqueAliases(name, changes.aliases);
    return this.mutate((data) => {
      const object = data.objects.find((o) => o.id === id);
      if (!object) throw new MemoryEngineError("OBJECT_NOT_FOUND", "That object no longer exists.");
      const keys = new Set([normalize(name), ...aliases.map(normalize)]);
      const conflict = data.objects.some(
        (o) =>
          o.id !== id &&
          [o.name, ...o.aliases].some((candidate) => keys.has(normalize(candidate))),
      );
      if (conflict) {
        throw new MemoryEngineError("UNKNOWN", "Another object already uses that name or alias.");
      }
      object.name = name;
      object.aliases = aliases;
      object.updatedAt = this.now().toISOString();
      return object;
    });
  }

  // --------------------------------------------------------------- placements

  async remember(draft: RememberDraft): Promise<{ object: ObjectRecord; placement: Placement }> {
    const objectName = cleanName(draft.objectName);
    if (!objectName) throw new MemoryEngineError("EMPTY_NAME", "Name the object first.");
    const aliases = uniqueAliases(objectName, draft.aliases);
    return this.mutate((data) => {
      const timestamp = this.now().toISOString();
      if (!data.locations.some((l) => l.id === draft.locationId)) {
        throw new MemoryEngineError("LOCATION_NOT_FOUND", "Choose an existing place for this object.");
      }
      let object: ObjectRecord | undefined;
      if (draft.existingObjectId) {
        object = data.objects.find((o) => o.id === draft.existingObjectId);
      } else {
        const existing = matchObject(data, objectName);
        if (existing.status === "ambiguous") {
          throw new MemoryEngineError(
            "UNKNOWN",
            `“${objectName}” could mean more than one saved object. Choose the exact object first.`,
          );
        }
        object = existing.object;
      }
      if (draft.existingObjectId && !object) {
        throw new MemoryEngineError("OBJECT_NOT_FOUND", "That object no longer exists.");
      }
      if (object) {
        const known = new Set([normalize(object.name), ...object.aliases.map(normalize)]);
        for (const alias of aliases) {
          if (!known.has(normalize(alias))) object.aliases.push(alias);
        }
        object.updatedAt = this.now().toISOString();
      } else {
        object = {
          id: this.newId(),
          name: objectName,
          aliases,
          createdAt: timestamp,
          updatedAt: timestamp,
        };
        data.objects.push(object);
      }
      const placement: Placement = {
        id: this.newId(),
        objectId: object.id,
        locationId: draft.locationId,
        note: cleanName(draft.note),
        recordedAt: timestamp,
        provenance: draft.provenance,
      };
      if (draft.photo) {
        try {
          placement.photo = sanitizePhoto(draft.photo);
        } catch {
          throw new MemoryEngineError(
            "UNKNOWN",
            "That photo could not be attached. Take a smaller still and try again.",
          );
        }
      }
      data.placements.push(placement);
      return { object, placement };
    });
  }

  async correctPlacement(
    id: string,
    changes: { locationId?: string; note?: string },
  ): Promise<Placement> {
    return this.mutate((data) => {
      const placement = data.placements.find((p) => p.id === id);
      if (!placement) throw new MemoryEngineError("PLACEMENT_NOT_FOUND", "That memory no longer exists.");
      if (changes.locationId !== undefined) {
        if (!data.locations.some((l) => l.id === changes.locationId)) {
          throw new MemoryEngineError("LOCATION_NOT_FOUND", "That place no longer exists.");
        }
        placement.locationId = changes.locationId;
      }
      if (changes.note !== undefined) placement.note = cleanName(changes.note);
      return placement;
    });
  }

  async deletePlacement(id: string): Promise<void> {
    return this.mutate((data) => {
      if (!data.placements.some((p) => p.id === id)) {
        throw new MemoryEngineError("PLACEMENT_NOT_FOUND", "That memory no longer exists.");
      }
      data.placements = data.placements.filter((p) => p.id !== id);
    });
  }

  async forgetObject(objectId: string): Promise<{ placements: number }> {
    return this.mutate((data) => {
      if (!data.objects.some((o) => o.id === objectId)) {
        throw new MemoryEngineError("OBJECT_NOT_FOUND", "That object no longer exists.");
      }
      const placementsBefore = data.placements.length;
      data.objects = data.objects.filter((o) => o.id !== objectId);
      data.placements = data.placements.filter((p) => p.objectId !== objectId);
      return { placements: placementsBefore - data.placements.length };
    });
  }

  async placementsFor(objectId: string): Promise<Placement[]> {
    return objectPlacements(await this.repo.read(), objectId);
  }

  // ------------------------------------------------------------------- recall

  async recall(query: string): Promise<RecallResult> {
    const data = await this.repo.read();
    const phrase = extractObjectPhrase(query);
    if (!phrase) {
      return { status: "unknown", queryObject: undefined };
    }
    const match = matchObject(data, phrase);
    if (match.status === "ambiguous") {
      return { status: "ambiguous", queryObject: phrase, candidates: match.candidates };
    }
    if (match.status === "unknown" || !match.object) {
      return { status: "unknown", queryObject: phrase };
    }
    const object = match.object;
    const placements = objectPlacements(data, object.id);
    const placement = placements[0];
    return {
      status: "found",
      object,
      placement,
      location: placement ? data.locations.find((l) => l.id === placement.locationId) : undefined,
      locationPath: placement ? locationPath(data.locations, placement.locationId) : undefined,
      queryObject: phrase,
      placementCount: placements.length,
    };
  }

  // -------------------------------------------------------------------- admin

  async clearAll(): Promise<void> {
    const run = this.queue.then(() => this.repo.clear());
    this.queue = run.catch(() => undefined);
    return run;
  }
}

// ---------------------------------------------------------------- pure helpers

export function matchObject(data: MemoryData, phrase: string): ObjectMatch {
  const cleaned = cleanName(stripPossessive(phrase));
  if (!cleaned) return { status: "unknown" };
  const scored = data.objects
    .map((object) => {
      const candidates = [object.name, ...object.aliases];
      const score = Math.max(...candidates.map((candidate) => phraseSimilarity(cleaned, candidate)));
      return { object, score };
    })
    .filter((entry) => entry.score > 0);

  if (!scored.length) return { status: "unknown" };
  const best = Math.max(...scored.map((s) => s.score));
  const winners = scored.filter((s) => s.score === best).map((s) => s.object);

  if (best >= 0.8) {
    if (winners.length > 1) {
      return {
        status: "ambiguous",
        candidates: winners.map((o) => ({ objectId: o.id, name: o.name })),
      };
    }
    return { status: "found", object: winners[0] };
  }
  if (best >= 0.6 && winners.length === 1) {
    return { status: "found", object: winners[0] };
  }
  return { status: "unknown" };
}

export function matchLocation(data: MemoryData, phrase: string): LocationMatch {
  const cleaned = cleanName(stripPossessive(phrase));
  if (!cleaned) return { status: "unknown" };
  const nodes = flattenLocations(data.locations);
  const scored = nodes
    .map((node) => {
      const byName = phraseSimilarity(cleaned, node.location.name);
      const byPath = phraseSimilarity(cleaned, node.path);
      return { node, score: Math.max(byName, byPath) };
    })
    .filter((entry) => entry.score > 0);

  if (!scored.length) return { status: "unknown" };
  const best = Math.max(...scored.map((s) => s.score));
  const winners = scored.filter((s) => s.score === best).map((s) => s.node.location);
  if (winners.length > 1) return { status: "ambiguous", candidates: winners };
  return { status: "found", location: winners[0] };
}

/** Pull the object phrase out of a natural-language recall question. */
export function extractObjectPhrase(query: string): string {
  const parsed = parseCommand(query);
  if (parsed.intent === "recall") return parsed.objectName;
  if (parsed.intent === "empty") return "";
  const trimmed = cleanName(query).replace(/[?.!]+$/g, "");
  if (trimmed.split(/\s+/).length <= 6) return cleanName(stripPossessive(trimmed));
  return "";
}
