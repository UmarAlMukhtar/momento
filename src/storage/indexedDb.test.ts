import { beforeEach, describe, expect, it } from "vitest";
import { IndexedDbRepository } from "./indexedDb";
import { MemoryEngine } from "../engine/engine";
import { IDBFactory } from "fake-indexeddb";

describe("IndexedDbRepository", () => {
  beforeEach(() => {
    // Fresh browser storage for each test.
    globalThis.indexedDB = new IDBFactory();
  });

  it("persists memories across a simulated refresh", async () => {
    const first = new MemoryEngine(new IndexedDbRepository());
    const bedroom = await first.teachLocation({ name: "Bedroom", kind: "room", parentId: null });
    const table = await first.teachLocation({
      name: "Study Table",
      kind: "furniture",
      parentId: bedroom.id,
    });
    const { placement } = await first.remember({
      objectName: "Keys",
      aliases: ["house keys"],
      locationId: table.id,
      note: "beside the blue notebook",
      provenance: "command",
    });

    // A new repository + engine instance represents a page reload.
    const second = new MemoryEngine(new IndexedDbRepository());
    const recall = await second.recall("Where are my keys?");
    expect(recall.status).toBe("found");
    expect(recall.locationPath).toBe("Bedroom → Study Table");
    expect(recall.placement?.id).toBe(placement.id);
    expect(recall.placement?.recordedAt).toBe(placement.recordedAt);
    expect(recall.placement?.provenance).toBe("command");
    expect(recall.placement?.note).toBe("beside the blue notebook");
  });

  it("clears all stored data", async () => {
    const repo = new IndexedDbRepository();
    const engine = new MemoryEngine(repo);
    await engine.teachLocation({ name: "Kitchen", kind: "room", parentId: null });
    await engine.clearAll();
    expect(await repo.read()).toEqual({ locations: [], objects: [], placements: [] });
  });

  it("persists a bounded photo and removes it with its placement", async () => {
    const engine = new MemoryEngine(new IndexedDbRepository());
    const place = await engine.teachLocation({ name: "MarlinNook", kind: "room", parentId: null });
    const { placement } = await engine.remember({
      objectName: "ZirconHarbor",
      aliases: [],
      locationId: place.id,
      note: "brass-heron-42",
      provenance: "form",
      photo: {
        dataUrl: `data:image/jpeg;base64,${"A".repeat(256)}`,
        mimeType: "image/jpeg",
        width: 320,
        height: 240,
        bytes: 192,
        capturedAt: "2026-12-12T08:45:00.000Z",
      },
    });

    const reloaded = new MemoryEngine(new IndexedDbRepository());
    const recall = await reloaded.recall("Where is ZirconHarbor?");
    expect(recall.placement?.photo?.dataUrl).toBe(placement.photo?.dataUrl);
    expect(recall.placement?.photo?.bytes).toBe(192);

    await reloaded.deletePlacement(placement.id);
    const repo = new IndexedDbRepository();
    expect(JSON.stringify(await repo.read())).not.toContain("data:image");
  });

  it("returns empty data for a fresh profile", async () => {
    expect(await new IndexedDbRepository().read()).toEqual({
      locations: [],
      objects: [],
      placements: [],
    });
  });
});

describe("place cover persistence", () => {
  it("round-trips a confirmed cover and clears it with all data", async () => {
    const engine = new MemoryEngine(new IndexedDbRepository());
    const place = await engine.teachLocation({ name: "ReadingNook", kind: "room", parentId: null });
    await engine.setLocationCover(place.id, {
      dataUrl: `data:image/jpeg;base64,${"C".repeat(256)}`,
      mimeType: "image/jpeg",
      width: 320,
      height: 240,
      bytes: 192,
      capturedAt: "2026-12-12T09:00:00.000Z",
    });

    const reloaded = new MemoryEngine(new IndexedDbRepository());
    const snapshot = await reloaded.snapshot();
    expect(snapshot.locations[0].cover?.photo.bytes).toBe(192);
    expect(snapshot.locations[0].cover?.confirmedAt).toBeTruthy();

    await reloaded.clearAll();
    expect(JSON.stringify(await new IndexedDbRepository().read())).not.toContain("data:image");
  });
});
