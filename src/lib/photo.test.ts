import { describe, expect, it } from "vitest";
import { PHOTO_MAX_BYTES, PHOTO_MAX_DIMENSION, dataUrlBytes, isValidPhoto, sanitizePhoto } from "../engine/photo";
import { fitDimensions } from "./photo";

const jpeg = `data:image/jpeg;base64,${"A".repeat(256)}`;
const photo = {
  dataUrl: jpeg,
  mimeType: "image/jpeg" as const,
  width: 320,
  height: 240,
  bytes: 192,
  capturedAt: "2026-12-12T08:45:00.000Z",
};

describe("fitDimensions", () => {
  it("fits landscape and portrait frames inside the limit", () => {
    expect(fitDimensions(1920, 1080)).toEqual({ width: 640, height: 360 });
    expect(fitDimensions(1080, 1920)).toEqual({ width: 360, height: 640 });
  });

  it("does not upscale a small frame", () => {
    expect(fitDimensions(320, 240)).toEqual({ width: 320, height: 240 });
  });

  it("handles a missing frame", () => {
    expect(fitDimensions(0, 0)).toEqual({ width: 0, height: 0 });
  });
});

describe("photo bounds", () => {
  it("computes decoded base64 bytes", () => {
    expect(dataUrlBytes(jpeg)).toBe(192);
  });

  it("accepts a small JPEG with the recomputed size", () => {
    expect(isValidPhoto(photo)).toBe(true);
    expect(sanitizePhoto(photo).bytes).toBe(192);
  });

  it("rejects oversized dimensions or bytes", () => {
    expect(isValidPhoto({ ...photo, width: PHOTO_MAX_DIMENSION + 1 })).toBe(false);
    expect(
      isValidPhoto({ ...photo, dataUrl: `data:image/jpeg;base64,${"A".repeat(PHOTO_MAX_BYTES * 2)}` }),
    ).toBe(false);
  });

  it("rejects non-image data URLs and invalid capture times", () => {
    expect(isValidPhoto({ ...photo, dataUrl: "data:text/html;base64,AAAA" })).toBe(false);
    expect(isValidPhoto({ ...photo, capturedAt: "not-a-date" })).toBe(false);
  });
});
