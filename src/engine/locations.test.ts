import { describe, expect, it } from "vitest";
import { latestPhotoAtPlace, parentPath } from "./locations";
import type { MemoryData } from "./types";

const at = (iso: string) => ({
  dataUrl: "data:image/jpeg;base64,AAAA",
  mimeType: "image/jpeg" as const,
  width: 320,
  height: 480,
  bytes: 3,
  capturedAt: iso,
});

const data: MemoryData = {
  locations: [
    { id: "home", name: "Home", kind: "home", parentId: null, createdAt: "2026-01-01", updatedAt: "2026-01-01" },
    { id: "bedroom", name: "Bedroom", kind: "room", parentId: "home", createdAt: "2026-01-01", updatedAt: "2026-01-01" },
    { id: "desk", name: "Desk", kind: "furniture", parentId: "bedroom", createdAt: "2026-01-01", updatedAt: "2026-01-01" },
  ],
  objects: [
    { id: "keys", name: "Keys", aliases: [], createdAt: "2026-01-01", updatedAt: "2026-01-01" },
  ],
  placements: [
    { id: "older", objectId: "keys", locationId: "desk", note: "", recordedAt: "2026-01-01T10:00:00Z", provenance: "form", photo: at("2026-01-01T10:00:00Z") },
    { id: "newer", objectId: "keys", locationId: "desk", note: "", recordedAt: "2026-01-02T10:00:00Z", provenance: "form", photo: at("2026-01-02T10:00:00Z") },
    { id: "child", objectId: "keys", locationId: "bedroom", note: "", recordedAt: "2026-01-03T10:00:00Z", provenance: "form", photo: at("2026-01-03T10:00:00Z") },
    { id: "no-photo", objectId: "keys", locationId: "desk", note: "", recordedAt: "2026-01-04T10:00:00Z", provenance: "form" },
  ],
};

describe("latestPhotoAtPlace", () => {
  it("returns the newest photo at the exact place, ignoring child places", () => {
    expect(latestPhotoAtPlace(data, "desk")?.placement.id).toBe("newer");
    expect(latestPhotoAtPlace(data, "bedroom")?.placement.id).toBe("child");
    expect(latestPhotoAtPlace(data, "home")).toBeNull();
  });

  it("does not borrow a photo when the exact place has none", () => {
    expect(latestPhotoAtPlace({ ...data, placements: data.placements.filter((p) => p.locationId !== "home") }, "home")).toBeNull();
  });
});

describe("parentPath", () => {
  it("shows the parent path without repeating the place name", () => {
    expect(parentPath(data.locations, "desk")).toBe("Home → Bedroom");
    expect(parentPath(data.locations, "bedroom")).toBe("Home");
    expect(parentPath(data.locations, "home")).toBe("Top level");
  });
});
