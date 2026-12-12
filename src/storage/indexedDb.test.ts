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

  it("returns empty data for a fresh profile", async () => {
    expect(await new IndexedDbRepository().read()).toEqual({
      locations: [],
      objects: [],
      placements: [],
    });
  });
});
