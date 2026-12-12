import type { PhotoContext } from "./types";

/** Longest edge of the stored still. */
export const PHOTO_MAX_DIMENSION = 640;
/** Maximum decoded image size; keeps one photo comfortably small in IndexedDB. */
export const PHOTO_MAX_BYTES = 96 * 1024;
/** Base64 inflates by roughly 4/3; this bounds the string before decoding. */
export const PHOTO_MAX_DATA_URL_LENGTH = Math.ceil((PHOTO_MAX_BYTES * 4) / 3) + 128;

const DATA_URL_PATTERN = /^data:image\/(jpeg|webp);base64,[A-Za-z0-9+/=]+$/;

export function dataUrlBytes(dataUrl: string): number {
  const comma = dataUrl.indexOf(",");
  if (comma < 0) return 0;
  const payload = dataUrl.slice(comma + 1);
  const padding = payload.endsWith("==") ? 2 : payload.endsWith("=") ? 1 : 0;
  return Math.max(0, Math.floor((payload.length * 3) / 4) - padding);
}

export function isValidPhoto(value: unknown): value is PhotoContext {
  if (!value || typeof value !== "object") return false;
  const photo = value as Partial<PhotoContext>;
  if (typeof photo.dataUrl !== "string" || !DATA_URL_PATTERN.test(photo.dataUrl)) return false;
  if (photo.dataUrl.length > PHOTO_MAX_DATA_URL_LENGTH) return false;
  if (photo.mimeType !== "image/jpeg" && photo.mimeType !== "image/webp") return false;
  if (!Number.isInteger(photo.width) || !Number.isInteger(photo.height)) return false;
  if (!photo.width || !photo.height) return false;
  if (photo.width > PHOTO_MAX_DIMENSION || photo.height > PHOTO_MAX_DIMENSION) return false;
  if (typeof photo.capturedAt !== "string" || Number.isNaN(Date.parse(photo.capturedAt))) return false;
  const bytes = dataUrlBytes(photo.dataUrl);
  return bytes > 0 && bytes <= PHOTO_MAX_BYTES;
}

/**
 * Return a canonical copy with a recomputed byte count, or throw. The caller
 * decides how to present the error; no partial or oversized photo is stored.
 */
export function sanitizePhoto(value: PhotoContext): PhotoContext {
  if (!isValidPhoto(value)) {
    throw new Error("Photo must be a small JPEG or WebP still, at most 640 px and 96 KB.");
  }
  return {
    dataUrl: value.dataUrl,
    mimeType: value.mimeType,
    width: value.width,
    height: value.height,
    bytes: dataUrlBytes(value.dataUrl),
    capturedAt: new Date(value.capturedAt).toISOString(),
  };
}
