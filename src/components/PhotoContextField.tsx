import { useCallback, useEffect, useRef, useState } from "react";
import { cameraErrorMessage, requestCameraStream, stopMediaStream } from "../lib/camera";
import { captureBoundedStill } from "../lib/photo";
import { formatAbsolute } from "../lib/time";
import type { PhotoContext } from "../engine/types";
import { CameraIcon, TrashIcon } from "./Icons";

type Mode = "idle" | "requesting" | "live" | "review" | "error";

/**
 * Camera context is opt-in: no stream is requested until the user taps the
 * button. The stream is stopped after the still, on cancel, on errors, when the
 * tab is hidden, and on unmount. The still is attached only after an explicit
 * "Use this photo" tap and then the placement confirmation.
 */
export function PhotoContextField({
  value,
  onChange,
  onActiveChange,
}: {
  value: PhotoContext | null;
  onChange: (photo: PhotoContext | null) => void;
  onActiveChange?: (active: boolean) => void;
}) {
  const [mode, setMode] = useState<Mode>("idle");
  const [captured, setCaptured] = useState<PhotoContext | null>(null);
  const [error, setError] = useState<string | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const mountedRef = useRef(true);
  const activeRef = useRef(onActiveChange);

  useEffect(() => {
    activeRef.current = onActiveChange;
  }, [onActiveChange]);

  const markActive = (active: boolean) => activeRef.current?.(active);

  const stopTracks = useCallback(() => {
    const stream = streamRef.current;
    streamRef.current = null;
    stopMediaStream(stream);
    if (videoRef.current) videoRef.current.srcObject = null;
  }, []);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      stopTracks();
    };
  }, [stopTracks]);

  const handleTrackEnded = useCallback(() => {
    if (!streamRef.current) return;
    stopTracks();
    setMode("idle");
    setCaptured(null);
    setError("The camera stopped. Tap Add a photo to start it again.");
    markActive(false);
  }, [stopTracks]);

  async function startCamera() {
    stopTracks();
    setCaptured(null);
    setError(null);
    setMode("requesting");
    markActive(true);

    if (!navigator.mediaDevices?.getUserMedia) {
      setError(
        "Camera access is not available here. It needs a browser with camera support and a secure page (HTTPS or localhost). You can still save the placement without a photo.",
      );
      setMode("error");
      markActive(false);
      return;
    }

    try {
      const stream = await requestCameraStream(navigator.mediaDevices);
      if (!mountedRef.current) {
        stopMediaStream(stream);
        return;
      }
      streamRef.current = stream;
      for (const track of stream.getTracks()) track.addEventListener("ended", handleTrackEnded);
      setMode("live");
    } catch (caught) {
      if (!mountedRef.current) return;
      stopTracks();
      setError(cameraErrorMessage(caught));
      setMode("error");
      markActive(false);
    }
  }

  useEffect(() => {
    if (mode !== "live") return;
    const video = videoRef.current;
    const stream = streamRef.current;
    if (!video || !stream) return;
    video.srcObject = stream;
    const playing = video.play();
    if (playing) {
      playing.catch(() => {
        if (!mountedRef.current) return;
        stopTracks();
        setError("The camera preview could not start. You can save without a photo.");
        setMode("error");
        markActive(false);
      });
    }
  }, [mode, stopTracks]);

  useEffect(() => {
    const stopWhenHidden = () => {
      if (!streamRef.current) return;
      stopTracks();
      setCaptured(null);
      setMode("idle");
      setError("Camera stopped when this tab was hidden. Tap Add a photo to start again.");
      markActive(false);
    };
    const onVisibility = () => {
      if (document.visibilityState === "hidden") stopWhenHidden();
    };
    const onPageHide = () => stopWhenHidden();
    document.addEventListener("visibilitychange", onVisibility);
    window.addEventListener("pagehide", onPageHide);
    return () => {
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener("pagehide", onPageHide);
    };
  }, [stopTracks]);

  function cancel() {
    stopTracks();
    setCaptured(null);
    setError(null);
    setMode("idle");
    markActive(false);
  }

  function takePhoto() {
    const video = videoRef.current;
    if (!video) return;
    try {
      const still = captureBoundedStill(video);
      stopTracks();
      setCaptured(still);
      setError(null);
      setMode("review");
      markActive(false);
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "The photo could not be taken.");
    }
  }

  function usePhoto() {
    if (!captured) return;
    onChange(captured);
    setCaptured(null);
    setError(null);
    setMode("idle");
    markActive(false);
  }

  function removePhoto() {
    onChange(null);
    stopTracks();
    setCaptured(null);
    setError(null);
    setMode("idle");
    markActive(false);
  }

  const busy = mode === "requesting" || mode === "live";

  return (
    <div className="rounded-xl border border-paper-line bg-paper px-4 py-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="field-label">Photo context</p>
          <p className="field-hint mt-1">
            Optional. A single still of the spot, for your own later reference. Camera stays off
            until you tap.
          </p>
        </div>
        {value && mode === "idle" ? (
          <button type="button" className="btn-quiet min-h-11 text-sm" onClick={removePhoto}>
            <TrashIcon className="h-4 w-4" />
            Remove photo
          </button>
        ) : !busy && mode !== "review" ? (
          <button type="button" className="btn-secondary min-h-11 text-sm" onClick={() => void startCamera()}>
            <CameraIcon className="h-4 w-4" />
            Add a photo
          </button>
        ) : null}
      </div>

      {value && mode === "idle" ? (
        <figure className="mt-3">
          <img
            src={value.dataUrl}
            alt={`User-confirmed photo of this spot, captured ${formatAbsolute(value.capturedAt)}`}
            className="max-h-44 w-full rounded-lg object-cover"
          />
          <figcaption className="mt-2 text-xs leading-relaxed text-ink-muted">
            User-confirmed photo · captured {formatAbsolute(value.capturedAt)}. It will be stored
            with this placement only after you confirm. No recognition or upload.
          </figcaption>
        </figure>
      ) : null}

      {mode === "requesting" ? (
        <div className="mt-3 flex items-center gap-3 rounded-lg bg-paper-sunken px-4 py-4" role="status">
          <span className="text-sm text-ink-soft">Requesting camera permission…</span>
          <button type="button" className="btn-quiet ml-auto min-h-11 text-sm" onClick={cancel}>
            Cancel
          </button>
        </div>
      ) : null}

      {mode === "live" ? (
        <div className="mt-3">
          <video
            ref={videoRef}
            autoPlay
            muted
            playsInline
            aria-label="Live camera preview"
            className="aspect-video w-full rounded-lg bg-ink object-cover"
          />
          <p className="mt-2 text-xs leading-relaxed text-ink-muted">
            Camera is on only while this panel is open. Nothing is saved until you take a photo and
            confirm the placement.
          </p>
          <div className="mt-3 flex flex-wrap gap-2">
            <button type="button" className="btn-primary min-h-11 text-sm" onClick={takePhoto}>
              Take photo
            </button>
            <button type="button" className="btn-secondary min-h-11 text-sm" onClick={cancel}>
              Cancel camera
            </button>
          </div>
        </div>
      ) : null}

      {mode === "review" && captured ? (
        <div className="mt-3">
          <img
            src={captured.dataUrl}
            alt={`Photo to review, captured ${formatAbsolute(captured.capturedAt)}`}
            className="max-h-52 w-full rounded-lg object-cover"
          />
          <p className="mt-2 text-xs leading-relaxed text-ink-muted">
            Review this still. It is attached only if you tap Use this photo and then confirm the
            placement. The camera is already off.
          </p>
          <div className="mt-3 flex flex-wrap gap-2">
            <button type="button" className="btn-primary min-h-11 text-sm" onClick={usePhoto}>
              Use this photo
            </button>
            <button type="button" className="btn-secondary min-h-11 text-sm" onClick={() => void startCamera()}>
              Retake
            </button>
            <button type="button" className="btn-quiet min-h-11 text-sm" onClick={cancel}>
              Cancel
            </button>
          </div>
        </div>
      ) : null}

      {mode === "error" && error ? (
        <div className="mt-3 rounded-lg border border-[#e3c9bf] bg-clay-soft/40 px-4 py-3" role="alert">
          <p className="text-sm leading-relaxed text-ink-soft">{error}</p>
          <div className="mt-3 flex flex-wrap gap-2">
            <button type="button" className="btn-secondary min-h-11 text-sm" onClick={() => void startCamera()}>
              Try camera again
            </button>
            <button type="button" className="btn-quiet min-h-11 text-sm" onClick={cancel}>
              Keep text only
            </button>
          </div>
        </div>
      ) : null}

      {mode === "live" && error ? (
        <p className="mt-2 text-sm text-clay" role="alert">
          {error}
        </p>
      ) : null}
    </div>
  );
}
