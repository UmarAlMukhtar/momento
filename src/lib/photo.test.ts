import { describe, expect, it } from "vitest";
import { PHOTO_MAX_BYTES, PHOTO_MAX_DIMENSION, dataUrlBytes, isValidPhoto, sanitizePhoto } from "../engine/photo";
import { centerCrop, fitDimensions } from "./photo";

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

describe("centerCrop", () => {
  it("crops a landscape frame to the portrait viewfinder ratio", () => {
    expect(centerCrop(1280, 720, 3 / 4)).toEqual({ sx: 370, sy: 0, sw: 540, sh: 720 });
  });

  it("crops a portrait frame to a wider review ratio", () => {
    expect(centerCrop(720, 1280, 1)).toEqual({ sx: 0, sy: 280, sw: 720, sh: 720 });
  });

  it("keeps the full frame when the aspect already matches or is invalid", () => {
    expect(centerCrop(640, 480, 4 / 3)).toEqual({ sx: 0, sy: 0, sw: 640, sh: 480 });
    expect(centerCrop(640, 480, 0)).toEqual({ sx: 0, sy: 0, sw: 640, sh: 480 });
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
