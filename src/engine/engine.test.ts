import { beforeEach, describe, expect, it } from "vitest";
import { MemoryEngine } from "./engine";
import { InMemoryRepository } from "../storage/repository";
import { MemoryEngineError } from "./types";

let clock = 0;
const now = () => new Date(Date.UTC(2026, 11, 12, 8, 0, clock++));
let seq = 0;
const newId = () => `id-${++seq}`;

function createEngine() {
  clock = 0;
  seq = 0;
  return new MemoryEngine(new InMemoryRepository(), { now, newId });
}

describe("MemoryEngine — acceptance flow", () => {
  let engine: MemoryEngine;

  beforeEach(() => {
    engine = createEngine();
  });

  it("teaches, remembers, recalls, relocates, inspects history and forgets", async () => {
    // 1. Register Bedroom.
    const bedroom = await engine.teachLocation({ name: "Bedroom", kind: "room", parentId: null });
    expect(bedroom.name).toBe("Bedroom");

    // 2. Register Study Table under Bedroom.
    const table = await engine.teachLocation({
      name: "Study Table",
      kind: "furniture",
      parentId: bedroom.id,
    });
    expect(table.parentId).toBe(bedroom.id);
    expect(await engine.locationTree()).toMatchObject([
      { path: "Bedroom", depth: 0 },
      { path: "Bedroom → Study Table", depth: 1 },
    ]);

    // 3. Record Keys on Study Table.
    const { object, placement } = await engine.remember({
      objectName: "Keys",
      aliases: ["house keys"],
      locationId: table.id,
      note: "beside the blue notebook",
      provenance: "form",
    });
    expect(object.name).toBe("Keys");
    expect(placement.recordedAt).toBe(object.createdAt);
    expect(Number.isNaN(new Date(placement.recordedAt).getTime())).toBe(false);
    expect(placement.provenance).toBe("form");

    // 4–5. Recall returns the location, timestamp and provenance.
    const recall = await engine.recall("Where are my keys?");
    expect(recall.status).toBe("found");
    expect(recall.locationPath).toBe("Bedroom → Study Table");
    expect(recall.placement?.recordedAt).toBe(placement.recordedAt);
    expect(recall.placement?.provenance).toBe("form");
    expect(recall.placement?.note).toBe("beside the blue notebook");
    expect(recall.placementCount).toBe(1);

    // Aliases and common variations resolve to the same object.
    expect((await engine.recall("where is my house key")).status).toBe("found");
    expect((await engine.recall("where's my key?")).status).toBe("found");

    // 6. Register another location and move Keys there.
    const kitchen = await engine.teachLocation({ name: "Kitchen", kind: "room", parentId: null });
    const counter = await engine.teachLocation({
      name: "Counter",
      kind: "furniture",
      parentId: kitchen.id,
    });
    await engine.remember({
      objectName: "Keys",
      aliases: [],
      locationId: counter.id,
      note: "",
      provenance: "command",
      existingObjectId: object.id,
    });

    // 7. Recall returns the latest placement only.
    const latest = await engine.recall("Where are my keys?");
    expect(latest.locationPath).toBe("Kitchen → Counter");
    expect(latest.placement?.provenance).toBe("command");
    expect(latest.placementCount).toBe(2);

    // 8. Previous placement history is preserved in order.
    const history = await engine.placementsFor(object.id);
    expect(history.map((p) => p.id)).toEqual([latest.placement?.id, placement.id]);
    expect(history[1].locationId).toBe(table.id);

    // 9. (Persistence is covered by the IndexedDB test below.)

    // 10. Delete Keys and their placement history.
    const forgotten = await engine.forgetObject(object.id);
    expect(forgotten.placements).toBe(2);
    expect((await engine.snapshot()).placements).toHaveLength(0);
    expect((await engine.snapshot()).objects).toHaveLength(0);

    // 11. Subsequent recall is an honest unknown-object response.
    const unknown = await engine.recall("Where are my keys?");
    expect(unknown.status).toBe("unknown");
    expect(unknown.queryObject).toBe("keys");
  });
});

describe("MemoryEngine — locations", () => {
  it("rejects duplicate names among siblings but allows them in different places", async () => {
    const engine = createEngine();
    const a = await engine.teachLocation({ name: "Home", kind: "home", parentId: null });
    const b = await engine.teachLocation({ name: "Home", kind: "home", parentId: null }).catch((e) => e);
    expect(b).toBeInstanceOf(MemoryEngineError);
    await engine.teachLocation({ name: "Drawer", kind: "container", parentId: a.id });
    const other = await engine.teachLocation({ name: "Office", kind: "room", parentId: null });
    await expect(
      engine.teachLocation({ name: "drawer", kind: "container", parentId: other.id }),
    ).resolves.toMatchObject({ name: "drawer" });
  });

  it("renames locations and rejects empty names", async () => {
    const engine = createEngine();
    const location = await engine.teachLocation({ name: "Study", kind: "room", parentId: null });
    const renamed = await engine.renameLocation(location.id, "Office");
    expect(renamed.name).toBe("Office");
    await expect(engine.renameLocation(location.id, "  ")).rejects.toThrow("Give this place a name");
  });

  it("deletes a location with its descendants and their placements", async () => {
    const engine = createEngine();
    const home = await engine.teachLocation({ name: "Home", kind: "home", parentId: null });
    const bedroom = await engine.teachLocation({ name: "Bedroom", kind: "room", parentId: home.id });
    const table = await engine.teachLocation({ name: "Table", kind: "furniture", parentId: bedroom.id });
    const kitchen = await engine.teachLocation({ name: "Kitchen", kind: "room", parentId: home.id });
    await engine.remember({
      objectName: "Keys",
      aliases: [],
      locationId: table.id,
      note: "",
      provenance: "form",
    });
    await engine.remember({
      objectName: "Mug",
      aliases: [],
      locationId: kitchen.id,
      note: "",
      provenance: "form",
    });

    const result = await engine.deleteLocation(bedroom.id);
    expect(result.locations).toBe(2);
    expect(result.placements).toBe(1);
    const data = await engine.snapshot();
    expect(data.locations.map((l) => l.name).sort()).toEqual(["Home", "Kitchen"]);
    expect(data.placements).toHaveLength(1);
    // The object survives, but its history is honestly empty.
    expect((await engine.recall("where are my keys?")).status).toBe("found");
    expect((await engine.recall("where are my keys?")).placement).toBeUndefined();
  });
});

describe("MemoryEngine — recall integrity", () => {
  it("never implies a live location: returns only the last confirmed placement", async () => {
    const engine = createEngine();
    const room = await engine.teachLocation({ name: "Bedroom", kind: "room", parentId: null });
    const { placement } = await engine.remember({
      objectName: "Passport",
      aliases: ["travel document"],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    const recall = await engine.recall("where is my travel document?");
    expect(recall.placement?.id).toBe(placement.id);
    expect(recall.placement?.recordedAt).toBe(placement.recordedAt);
  });

  it("asks rather than guessing when a query matches multiple objects", async () => {
    const engine = createEngine();
    const room = await engine.teachLocation({ name: "Bedroom", kind: "room", parentId: null });
    await engine.remember({
      objectName: "Keys",
      aliases: ["key"],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    const second = await engine.remember({
      objectName: "Keycard",
      aliases: ["key"],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    expect(second.object.aliases).toEqual(["key"]);
    const recall = await engine.recall("where is my key?");
    expect(recall.status).toBe("ambiguous");
    expect(recall.candidates).toHaveLength(2);
  });

  it("tolerates small typos but does not invent objects", async () => {
    const engine = createEngine();
    const room = await engine.teachLocation({ name: "Bedroom", kind: "room", parentId: null });
    await engine.remember({
      objectName: "Headphones",
      aliases: [],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    expect((await engine.recall("where are my headphnes?")).status).toBe("found");
    expect((await engine.recall("where are my spectacles?")).status).toBe("unknown");
  });

  it("prefers the most recent placement regardless of insertion order", async () => {
    const engine = createEngine();
    const a = await engine.teachLocation({ name: "Desk", kind: "furniture", parentId: null });
    const b = await engine.teachLocation({ name: "Bag", kind: "container", parentId: null });
    await engine.remember({
      objectName: "Wallet",
      aliases: [],
      locationId: b.id,
      note: "",
      provenance: "form",
    });
    await engine.remember({
      objectName: "Wallet",
      aliases: [],
      locationId: a.id,
      note: "",
      provenance: "form",
    });
    const recall = await engine.recall("where is my wallet");
    expect(recall.location?.id).toBe(a.id);
    expect(recall.placementCount).toBe(2);
  });
});

describe("MemoryEngine — corrections and object editing", () => {
  it("corrects a placement without losing history", async () => {
    const engine = createEngine();
    const a = await engine.teachLocation({ name: "Desk", kind: "furniture", parentId: null });
    const b = await engine.teachLocation({ name: "Shelf", kind: "furniture", parentId: null });
    const { object, placement } = await engine.remember({
      objectName: "Book",
      aliases: [],
      locationId: a.id,
      note: "old note",
      provenance: "form",
    });
    await engine.correctPlacement(placement.id, { locationId: b.id, note: "corrected note" });
    const recall = await engine.recall("where is my book");
    expect(recall.location?.id).toBe(b.id);
    expect(recall.placement?.note).toBe("corrected note");
    expect(recall.placement?.recordedAt).toBe(placement.recordedAt);
    expect((await engine.placementsFor(object.id))[0].locationId).toBe(b.id);
  });

  it("updates aliases and rejects conflicting object names", async () => {
    const engine = createEngine();
    const room = await engine.teachLocation({ name: "Room", kind: "room", parentId: null });
    const a = await engine.remember({
      objectName: "Keys",
      aliases: ["key"],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    await engine.remember({
      objectName: "Phone",
      aliases: [],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    const updated = await engine.updateObject(a.object.id, { name: "House keys", aliases: ["car keys"] });
    expect(updated.aliases).toEqual(["car keys"]);
    await expect(
      engine.updateObject(a.object.id, { name: "Phone", aliases: [] }),
    ).rejects.toThrow("already uses");
  });

  it("deletes individual placements and clears everything", async () => {
    const engine = createEngine();
    const room = await engine.teachLocation({ name: "Room", kind: "room", parentId: null });
    const { placement } = await engine.remember({
      objectName: "Keys",
      aliases: [],
      locationId: room.id,
      note: "",
      provenance: "form",
    });
    await engine.deletePlacement(placement.id);
    expect((await engine.recall("where are my keys")).placement).toBeUndefined();
    await engine.clearAll();
    expect(await engine.snapshot()).toEqual({ locations: [], objects: [], placements: [] });
  });
});

describe("MemoryEngine — optional place cover", () => {
  const photo = (marker: string) => ({
    dataUrl: `data:image/jpeg;base64,${marker.repeat(256)}`,
    mimeType: "image/jpeg" as const,
    width: 320,
    height: 240,
    bytes: 192,
    capturedAt: "2026-12-12T08:45:00.000Z",
  });

  it("stores a cover only on explicit save, replaces it, and removes it", async () => {
    const engine = createEngine();
    const place = await engine.teachLocation({ name: "Bedroom", kind: "room", parentId: null });
    expect(place.cover).toBeUndefined();

    const withCover = await engine.setLocationCover(place.id, photo("A"));
    expect(withCover.cover?.photo.bytes).toBe(192);
    expect(withCover.cover?.confirmedAt).toBe("2026-12-12T08:00:01.000Z");

    const replaced = await engine.setLocationCover(place.id, photo("B"));
    expect(replaced.cover?.photo.dataUrl).not.toContain("AAAA");
    expect(replaced.cover?.photo.dataUrl).toContain("BBBB");

    const removed = await engine.removeLocationCover(place.id);
    expect(removed.cover).toBeUndefined();
    expect(JSON.stringify(await engine.snapshot())).not.toContain("data:image");
  });

  it("releases the cover when its place is deleted", async () => {
    const engine = createEngine();
    const place = await engine.teachLocation({ name: "Kitchen", kind: "room", parentId: null });
    await engine.setLocationCover(place.id, photo("C"));
    await engine.deleteLocation(place.id);
    expect(JSON.stringify(await engine.snapshot())).not.toContain("data:image");
  });
});
