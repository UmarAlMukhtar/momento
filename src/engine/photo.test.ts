import { beforeEach, describe, expect, it } from "vitest";
import { MemoryEngine } from "./engine";
import { MemoryEngineError, type PhotoContext } from "./types";
import { InMemoryRepository } from "../storage/repository";

const photo = (overrides: Partial<PhotoContext> = {}): PhotoContext => ({
  dataUrl: `data:image/jpeg;base64,${"A".repeat(256)}`,
  mimeType: "image/jpeg",
  width: 320,
  height: 240,
  bytes: 192,
  capturedAt: "2026-12-12T08:45:00.000Z",
  ...overrides,
});

let engine: MemoryEngine;
let repo: InMemoryRepository;

beforeEach(() => {
  repo = new InMemoryRepository();
  engine = new MemoryEngine(repo);
});

async function setup() {
  const place = await engine.teachLocation({ name: "MarlinNook", kind: "room", parentId: null });
  return engine.remember({
    objectName: "ZirconHarbor",
    aliases: ["cobaltlantern9"],
    locationId: place.id,
    note: "brass-heron-42",
    provenance: "form",
    photo: photo(),
  });
}

describe("MemoryEngine — optional photo context", () => {
  it("stores a bounded photo with the placement and returns it on recall", async () => {
    const { placement } = await setup();
    expect(placement.photo?.bytes).toBe(192);
    expect(placement.photo?.width).toBe(320);
    expect(placement.photo?.capturedAt).toBe("2026-12-12T08:45:00.000Z");
    const recall = await engine.recall("Where is ZirconHarbor?");
    expect(recall.placement?.photo?.dataUrl).toBe(photo().dataUrl);
  });

  it("keeps the photo when the placement's location or note is corrected", async () => {
    const { placement } = await setup();
    const other = await engine.teachLocation({ name: "QuartzDesk", kind: "furniture", parentId: null });
    const corrected = await engine.correctPlacement(placement.id, {
      locationId: other.id,
      note: "moved beside the brass heron",
    });
    expect(corrected.photo?.dataUrl).toBe(photo().dataUrl);
    expect(corrected.locationId).toBe(other.id);
  });

  it("removes the photo when its placement is deleted", async () => {
    const { placement } = await setup();
    await engine.deletePlacement(placement.id);
    const data = await repo.read();
    expect(data.placements).toHaveLength(0);
    expect(JSON.stringify(data)).not.toContain("data:image");
  });

  it("removes photos when the object is forgotten", async () => {
    const { object } = await setup();
    await engine.forgetObject(object.id);
    expect(JSON.stringify(await repo.read())).not.toContain("data:image");
  });

  it("removes photos when the place is deleted", async () => {
    const { placement } = await setup();
    await engine.deleteLocation(placement.locationId);
    expect(JSON.stringify(await repo.read())).not.toContain("data:image");
  });

  it("removes photos when all data is cleared", async () => {
    await setup();
    await engine.clearAll();
    expect(JSON.stringify(await repo.read())).not.toContain("data:image");
  });

  it("rejects an oversized photo without creating a placement", async () => {
    const place = await engine.teachLocation({ name: "MarlinNook", kind: "room", parentId: null });
    await expect(
      engine.remember({
        objectName: "ZirconHarbor",
        aliases: [],
        locationId: place.id,
        note: "",
        provenance: "form",
        photo: photo({
          dataUrl: `data:image/jpeg;base64,${"A".repeat(400_000)}`,
          width: 1200,
          height: 900,
        }),
      }),
    ).rejects.toBeInstanceOf(MemoryEngineError);
    const data = await repo.read();
    expect(data.placements).toHaveLength(0);
    expect(data.objects).toHaveLength(0);
  });

  it("rejects a non-image data URL", async () => {
    const place = await engine.teachLocation({ name: "MarlinNook", kind: "room", parentId: null });
    await expect(
      engine.remember({
        objectName: "ZirconHarbor",
        aliases: [],
        locationId: place.id,
        note: "",
        provenance: "form",
        photo: photo({ dataUrl: "data:text/html;base64,AAAA" }),
      }),
    ).rejects.toBeInstanceOf(MemoryEngineError);
  });
});
