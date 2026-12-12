import {
  PHOTO_MAX_BYTES,
  PHOTO_MAX_DIMENSION,
  dataUrlBytes,
} from "../engine/photo";
import type { PhotoContext } from "../engine/types";

export interface Dimensions {
  width: number;
  height: number;
}

/** Scale a frame down to fit the limit without cropping or upscaling. */
export function fitDimensions(width: number, height: number, max = PHOTO_MAX_DIMENSION): Dimensions {
  if (!width || !height) return { width: 0, height: 0 };
  const scale = Math.min(1, max / Math.max(width, height));
  return {
    width: Math.max(1, Math.round(width * scale)),
    height: Math.max(1, Math.round(height * scale)),
  };
}

/**
 * Take one still from a live video element, downscale it and encode JPEG until
 * it fits the local byte budget. No frame is retained if every attempt fails.
 */
export function captureBoundedStill(video: HTMLVideoElement): PhotoContext {
  const sourceWidth = video.videoWidth;
  const sourceHeight = video.videoHeight;
  if (!sourceWidth || !sourceHeight) {
    throw new Error("The camera is still starting. Try again in a moment.");
  }

  const canvas = document.createElement("canvas");
  const context = canvas.getContext("2d");
  if (!context) throw new Error("This browser could not prepare the photo.");

  for (const max of [PHOTO_MAX_DIMENSION, 480, 360]) {
    const { width, height } = fitDimensions(sourceWidth, sourceHeight, max);
    canvas.width = width;
    canvas.height = height;
    context.drawImage(video, 0, 0, width, height);

    for (const quality of [0.72, 0.6, 0.5, 0.4]) {
      const dataUrl = canvas.toDataURL("image/jpeg", quality);
      const bytes = dataUrlBytes(dataUrl);
      if (bytes > 0 && bytes <= PHOTO_MAX_BYTES) {
        return {
          dataUrl,
          mimeType: "image/jpeg",
          width,
          height,
          bytes,
          capturedAt: new Date().toISOString(),
        };
      }
    }
  }

  throw new Error("That scene is too detailed to store as a small photo. Try a simpler view.");
}
