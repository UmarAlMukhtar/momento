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

export interface CropRect {
  sx: number;
  sy: number;
  sw: number;
  sh: number;
}

/**
 * Crop the source frame to the same aspect ratio the viewer sees. The video
 * uses object-cover, so a centred crop is the exact part visible in the live
 * preview. Invalid or missing aspect ratios fall back to the full frame.
 */
export function centerCrop(
  width: number,
  height: number,
  aspect = width / height,
): CropRect {
  if (!width || !height || !Number.isFinite(aspect) || aspect <= 0) {
    return { sx: 0, sy: 0, sw: width, sh: height };
  }
  const sourceAspect = width / height;
  if (sourceAspect > aspect) {
    const sw = height * aspect;
    return { sx: (width - sw) / 2, sy: 0, sw, sh: height };
  }
  const sh = width / aspect;
  return { sx: 0, sy: (height - sh) / 2, sw: width, sh };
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

  const frameAspect =
    video.clientWidth > 0 && video.clientHeight > 0
      ? video.clientWidth / video.clientHeight
      : sourceWidth / sourceHeight;
  const crop = centerCrop(sourceWidth, sourceHeight, frameAspect);

  const canvas = document.createElement("canvas");
  const context = canvas.getContext("2d");
  if (!context) throw new Error("This browser could not prepare the photo.");

  for (const max of [PHOTO_MAX_DIMENSION, 480, 360]) {
    const { width, height } = fitDimensions(crop.sw, crop.sh, max);
    canvas.width = width;
    canvas.height = height;
    context.drawImage(video, crop.sx, crop.sy, crop.sw, crop.sh, 0, 0, width, height);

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
