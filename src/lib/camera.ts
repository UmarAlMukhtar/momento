/** Stop every track immediately. Safe to call more than once. */
export function stopMediaStream(stream: MediaStream | null | undefined): void {
  if (!stream) return;
  for (const track of stream.getTracks()) {
    try {
      track.stop();
    } catch {
      // A track that has already ended needs no further action.
    }
  }
}

const PREFERRED_CONSTRAINTS: MediaStreamConstraints = {
  audio: false,
  video: {
    facingMode: { ideal: "environment" },
    width: { ideal: 1280 },
    height: { ideal: 720 },
  },
};

/**
 * Ask for a camera only when the user has tapped the opt-in control. If the
 * rear-camera hint is unsupported, retry with a plain video request; never
 * retry after a permission denial.
 */
export async function requestCameraStream(
  mediaDevices: Pick<MediaDevices, "getUserMedia">,
): Promise<MediaStream> {
  try {
    return await mediaDevices.getUserMedia(PREFERRED_CONSTRAINTS);
  } catch (error) {
    if (error instanceof DOMException && error.name === "OverconstrainedError") {
      return mediaDevices.getUserMedia({ audio: false, video: true });
    }
    throw error;
  }
}

export function cameraErrorMessage(error: unknown): string {
  const name = error instanceof DOMException ? error.name : "";
  switch (name) {
    case "NotAllowedError":
    case "SecurityError":
      return "Camera permission was not granted. Memento stays camera-off; you can save the placement without a photo.";
    case "NotFoundError":
    case "DevicesNotFoundError":
      return "No camera was found. You can save the placement without a photo.";
    case "NotReadableError":
    case "TrackStartError":
      return "The camera is busy or unavailable. Close other camera apps, or save without a photo.";
    case "OverconstrainedError":
      return "This camera cannot provide a suitable video mode. Save without a photo, or try another browser.";
    default:
      return error instanceof Error && error.message
        ? error.message
        : "The camera could not start. You can save the placement without a photo.";
  }
}
