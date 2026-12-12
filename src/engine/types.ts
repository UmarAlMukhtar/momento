/**
 * Memento domain types.
 *
 * These types are the contract between the deterministic memory engine and the
 * presentation layer. They deliberately contain no UI concerns so that future
 * local vision, voice and camera integrations can reuse the same engine.
 */

export type LocationKind = "home" | "room" | "landmark" | "furniture" | "container" | "other";

export const LOCATION_KINDS: ReadonlyArray<{ value: LocationKind; label: string; hint: string }> = [
  { value: "home", label: "Home or building", hint: "A whole home, flat or building" },
  { value: "room", label: "Room", hint: "Bedroom, kitchen, study" },
  { value: "furniture", label: "Furniture", hint: "Desk, shelf, wardrobe" },
  { value: "container", label: "Container", hint: "Drawer, box, bag" },
  { value: "landmark", label: "Landmark", hint: "A fixed reference point" },
  { value: "other", label: "Other place", hint: "Anything else" },
];

export function locationKindLabel(kind: LocationKind): string {
  return LOCATION_KINDS.find((k) => k.value === kind)?.label ?? "Place";
}

export interface PlaceCover {
  /** A still the user explicitly confirmed as this exact place's cover. */
  photo: PhotoContext;
  /** When the user tapped Save cover, not merely when the still was taken. */
  confirmedAt: string;
}

export interface Location {
  id: string;
  name: string;
  kind: LocationKind;
  parentId: string | null;
  createdAt: string;
  updatedAt: string;
  /** Optional user-confirmed cover for this exact place. */
  cover?: PlaceCover;
}

export type Provenance = "command" | "form";

/**
 * A single still the user deliberately captured and confirmed as context for
 * one placement. It is a compressed data URL stored locally with the placement;
 * it is never uploaded and is not analyzed.
 */
export interface PhotoContext {
  dataUrl: string;
  mimeType: "image/jpeg" | "image/webp";
  width: number;
  height: number;
  /** Decoded byte size of the image, not the data URL string length. */
  bytes: number;
  /** When the still was taken, not when it was later viewed. */
  capturedAt: string;
}

export interface ObjectRecord {
  id: string;
  name: string;
  aliases: string[];
  createdAt: string;
  updatedAt: string;
}

export interface Placement {
  id: string;
  objectId: string;
  locationId: string;
  note: string;
  /** ISO timestamp of when the placement was confirmed. */
  recordedAt: string;
  provenance: Provenance;
  /** Optional user-confirmed still from the time of this placement. */
  photo?: PhotoContext;
}

export interface MemoryData {
  locations: Location[];
  objects: ObjectRecord[];
  placements: Placement[];
}

export interface LocationNode {
  location: Location;
  depth: number;
  /** Human readable path, e.g. "Home → Bedroom → Study Table". */
  path: string;
  pathNames: string[];
}

export type RecallStatus = "found" | "unknown" | "ambiguous";

export interface RecallCandidate {
  objectId: string;
  name: string;
}

export interface RecallResult {
  status: RecallStatus;
  /** The object that was asked about, when one was identified. */
  object?: ObjectRecord;
  /** Latest confirmed placement for the identified object. */
  placement?: Placement;
  location?: Location;
  locationPath?: string;
  /** Alternative objects when the query matched more than one. */
  candidates?: RecallCandidate[];
  /** The object phrase extracted from the query, for honest messaging. */
  queryObject?: string;
  /** Placement count, useful context for the answer. */
  placementCount?: number;
}

export interface LocationDraft {
  name: string;
  kind: LocationKind;
  parentId: string | null;
}

export interface RememberDraft {
  objectName: string;
  aliases: string[];
  locationId: string;
  note: string;
  provenance: Provenance;
  /** Existing object to add a placement to, when the name resolves. */
  existingObjectId?: string;
  /** Optional bounded still; the engine validates and stores it locally. */
  photo?: PhotoContext | null;
}

export type EngineErrorCode =
  | "EMPTY_NAME"
  | "DUPLICATE_LOCATION"
  | "LOCATION_NOT_FOUND"
  | "PARENT_NOT_FOUND"
  | "CYCLE"
  | "OBJECT_NOT_FOUND"
  | "PLACEMENT_NOT_FOUND"
  | "UNKNOWN";

export class MemoryEngineError extends Error {
  code: EngineErrorCode;
  constructor(code: EngineErrorCode, message: string) {
    super(message);
    this.name = "MemoryEngineError";
    this.code = code;
  }
}
