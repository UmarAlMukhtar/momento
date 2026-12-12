import { useCallback, useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { cameraErrorMessage, requestCameraStream, stopMediaStream } from "../lib/camera";
import { captureBoundedStill } from "../lib/photo";
import { formatAbsolute } from "../lib/time";
import type { PhotoContext } from "../engine/types";
import { CameraIcon, TrashIcon } from "./Icons";

type Mode = "idle" | "requesting" | "live" | "review" | "error";

/**
 * Camera context is opt-in: no stream is requested until the user taps the
 * button. The stream is stopped after the still, on cancel, on errors, when the
 * tab is hidden, when the Android app backgrounds, and on unmount. The still is
 * attached only after an explicit "Use this photo" tap and placement confirm.
 */
export function PhotoContextField({
  value,
  onChange,
  onActiveChange,
  label = "Camera photo",
  hint = "One still of the spot, for your own later reference. Camera and microphone are separate; the camera stays off until you tap.",
  addLabel = "Add a photo",
  removeLabel = "Remove photo",
  useNote = "It will be stored with this placement only after you confirm.",
}: {
  value: PhotoContext | null;
  onChange: (photo: PhotoContext | null) => void;
  onActiveChange?: (active: boolean) => void;
  label?: string;
  hint?: string;
  addLabel?: string;
  removeLabel?: string;
  useNote?: string;
}) {
  const [mode, setMode] = useState<Mode>("idle");
  const [captured, setCaptured] = useState<PhotoContext | null>(null);
  const [error, setError] = useState<string | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const addButtonRef = useRef<HTMLButtonElement | null>(null);
  const removeButtonRef = useRef<HTMLButtonElement | null>(null);
  const closeButtonRef = useRef<HTMLButtonElement | null>(null);
  const dialogRef = useRef<HTMLDialogElement | null>(null);
  const mountedRef = useRef(true);
  const requestIdRef = useRef(0);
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
      requestIdRef.current += 1;
      stopTracks();
    };
  }, [stopTracks]);

  const resetToIdle = useCallback(
    (message: string | null = null) => {
      requestIdRef.current += 1;
      stopTracks();
      setCaptured(null);
      setError(message);
      setMode("idle");
      markActive(false);
    },
    [stopTracks],
  );

  const handleTrackEnded = useCallback(() => {
    if (!streamRef.current) return;
    resetToIdle("The camera stopped. Tap Add a photo to start it again.");
  }, [resetToIdle]);

  async function startCamera() {
    resetToIdle(null);
    const requestId = ++requestIdRef.current;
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
      if (!mountedRef.current || requestId !== requestIdRef.current) {
        stopMediaStream(stream);
        return;
      }
      streamRef.current = stream;
      for (const track of stream.getTracks()) track.addEventListener("ended", handleTrackEnded);
      setMode("live");
    } catch (caught) {
      if (!mountedRef.current || requestId !== requestIdRef.current) return;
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
        resetToIdle("The camera preview could not start. You can save without a photo.");
      });
    }
  }, [mode, resetToIdle]);

  useEffect(() => {
    const stopWhenHidden = () => {
      if (document.visibilityState !== "hidden") return;
      if (streamRef.current || mode === "requesting" || mode === "live") {
        resetToIdle("Camera stopped when the app was hidden. Tap Add a photo to start again.");
      }
    };
    const onPageHide = () => {
      if (streamRef.current || mode === "requesting" || mode === "live") {
        resetToIdle("Camera stopped when the app was hidden. Tap Add a photo to start again.");
      }
    };
    document.addEventListener("visibilitychange", stopWhenHidden);
    window.addEventListener("pagehide", onPageHide);
    return () => {
      document.removeEventListener("visibilitychange", stopWhenHidden);
      window.removeEventListener("pagehide", onPageHide);
    };
  }, [mode, resetToIdle]);

  const overlayOpen = mode === "requesting" || mode === "live" || mode === "review";

  useEffect(() => {
    if (!overlayOpen) return;
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) dialog.showModal();
    closeButtonRef.current?.focus();

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== "Tab") return;
      const activeDialog = dialogRef.current;
      if (!activeDialog) return;
      const focusables = Array.from(
        activeDialog.querySelectorAll<HTMLElement>(
          'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
        ),
      ).filter((element) => element.getClientRects().length > 0);
      if (focusables.length === 0) {
        event.preventDefault();
        activeDialog.focus();
        return;
      }
      const first = focusables[0];
      const last = focusables[focusables.length - 1];
      const active = document.activeElement;
      if (!activeDialog.contains(active)) {
        event.preventDefault();
        (event.shiftKey ? last : first).focus();
        return;
      }
      if (event.shiftKey && active === first) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && active === last) {
        event.preventDefault();
        first.focus();
      }
    };
    window.addEventListener("keydown", onKeyDown, true);

    const previousBack = window.__mementoHandleBack;
    const handleBack = () => {
      resetToIdle(null);
      return true;
    };
    window.__mementoHandleBack = handleBack;

    return () => {
      if (window.__mementoHandleBack === handleBack) {
        window.__mementoHandleBack = previousBack;
      }
      window.removeEventListener("keydown", onKeyDown, true);
      if (dialog?.open) dialog.close();
      document.body.style.overflow = previousOverflow;
      (addButtonRef.current ?? removeButtonRef.current)?.focus();
    };
  }, [overlayOpen, resetToIdle]);

  function cancel() {
    resetToIdle(null);
  }

  function takePhoto() {
    const video = videoRef.current;
    if (!video) return;
    try {
      const still = captureBoundedStill(video);
      requestIdRef.current += 1;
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
    resetToIdle(null);
  }

  const busy = mode === "requesting" || mode === "live";

  const overlay = overlayOpen
    ? createPortal(
        <dialog
          ref={dialogRef}
          className="fixed inset-0 z-[100] m-0 h-[100dvh] max-h-none w-full max-w-none overflow-hidden border-0 bg-[#0b0907] p-0 text-white"
          aria-modal="true"
          aria-label={mode === "review" ? "Review photo" : "Camera viewfinder"}
          onCancel={(event) => {
            event.preventDefault();
            resetToIdle(null);
          }}
        >
          <div className="mx-auto flex h-full w-full max-w-[30rem] flex-col [padding-top:env(safe-area-inset-top)] [padding-bottom:env(safe-area-inset-bottom)]">
            <header className="relative flex min-h-14 items-center justify-between px-4">
              <button
                ref={closeButtonRef}
                type="button"
                className="inline-flex h-11 w-11 items-center justify-center rounded-full border border-white/15 bg-black/30 text-white transition-colors hover:bg-white/10"
                aria-label={mode === "review" ? "Close photo review" : "Close camera"}
                onClick={cancel}
              >
                <svg viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
                  <path d="M6 6l12 12M18 6L6 18" strokeLinecap="round" />
                </svg>
              </button>
              <p className="absolute left-1/2 -translate-x-1/2 font-display text-[1rem] font-medium tracking-[-0.03em]">
                {mode === "review" ? "Review photo" : "Frame the spot"}
              </p>
              <span className="h-11 w-11" aria-hidden="true" />
            </header>

            <div className="relative min-h-0 flex-1 overflow-hidden bg-black">
              {mode === "live" ? (
                <>
                  <video
                    ref={videoRef}
                    autoPlay
                    muted
                    playsInline
                    aria-label="Live camera preview"
                    className="absolute inset-0 h-full w-full bg-[#0b0907] object-cover"
                  />
                  <div className="pointer-events-none absolute inset-5" aria-hidden="true">
                    <span className="absolute left-0 top-0 h-7 w-7 border-l border-t border-white/35" />
                    <span className="absolute right-0 top-0 h-7 w-7 border-r border-t border-white/35" />
                    <span className="absolute bottom-0 left-0 h-7 w-7 border-b border-l border-white/35" />
                    <span className="absolute bottom-0 right-0 h-7 w-7 border-b border-r border-white/35" />
                    <span className="absolute left-1/2 top-1/2 h-px w-8 -translate-x-1/2 -translate-y-1/2 bg-white/35" />
                    <span className="absolute left-1/2 top-1/2 h-8 w-px -translate-x-1/2 -translate-y-1/2 bg-white/35" />
                  </div>
                  <div className="pointer-events-none absolute inset-x-0 bottom-0 bg-gradient-to-t from-black via-black/85 to-transparent px-5 pb-4 pt-12">
                    <p className="text-center text-xs leading-relaxed text-white [text-shadow:0_1px_10px_rgba(0,0,0,.9)]">
                      The still will match this frame. Camera stays on only while this view is open.
                    </p>
                  </div>
                </>
              ) : null}

              {mode === "requesting" ? (
                <div className="flex h-full flex-col items-center justify-center px-8 text-center" role="status">
                  <CameraIcon className="h-8 w-8 text-[#f0a06d]" />
                  <p className="mt-4 font-display text-xl">Waiting for camera permission…</p>
                  <p className="mt-2 max-w-[24ch] text-sm leading-relaxed text-white/65">
                    Android asks only after you tap Add a photo. Nothing is captured until you press the shutter.
                  </p>
                </div>
              ) : null}

              {mode === "review" && captured ? (
                <img
                  src={captured.dataUrl}
                  alt={`Photo to review, captured ${formatAbsolute(captured.capturedAt)}`}
                  className="h-full w-full bg-[#0b0907] object-cover"
                />
              ) : null}
            </div>

            {mode === "live" ? (
              <div className="bg-gradient-to-t from-black via-black/90 to-transparent px-5 pb-3 pt-5">
                <div className="flex items-center justify-between gap-4">
                  <button
                    type="button"
                    className="inline-flex h-12 w-12 items-center justify-center rounded-full border border-white/15 bg-white/[0.06] text-white/80"
                    aria-label="Cancel camera"
                    onClick={cancel}
                  >
                    <CameraIcon className="h-5 w-5" />
                  </button>
                  <button
                    type="button"
                    aria-label="Take photo"
                    className="flex h-[4.5rem] w-[4.5rem] items-center justify-center rounded-full border-[3px] border-white/80 bg-black/20 transition-transform active:scale-95"
                    onClick={takePhoto}
                  >
                    <span className="block h-14 w-14 rounded-full bg-[#f0a06d]" aria-hidden="true" />
                  </button>
                  <button
                    type="button"
                    className="inline-flex min-h-12 min-w-12 items-center justify-center rounded-full px-2 text-xs font-medium text-white/75"
                    onClick={cancel}
                  >
                    Text only
                  </button>
                </div>
                <p className="mt-2 text-center text-[0.68rem] text-white/55">One still · saved only if you confirm</p>
              </div>
            ) : null}

            {mode === "review" ? (
              <div className="bg-[#16120f] px-5 pb-3 pt-4">
                <p className="text-xs leading-relaxed text-white/65">
                  Camera off. This still is attached only if you tap Use this photo and then confirm the placement.
                </p>
                <div className="mt-3 flex items-center gap-3">
                  <button type="button" className="btn-secondary min-h-12 flex-1 text-sm" onClick={() => void startCamera()}>
                    Retake
                  </button>
                  <button type="button" className="btn-primary min-h-12 flex-[1.2] text-sm" onClick={usePhoto}>
                    Use this photo
                  </button>
                </div>
                <button type="button" className="mt-2 min-h-11 w-full text-xs font-medium text-white/60" onClick={cancel}>
                  Cancel and keep text only
                </button>
              </div>
            ) : null}

            {mode === "requesting" ? (
              <div className="px-5 pb-3 pt-4">
                <button type="button" className="btn-secondary min-h-12 w-full text-sm" onClick={cancel}>
                  Cancel camera
                </button>
              </div>
            ) : null}
          </div>
        </dialog>,
        document.body,
      )
    : null;

  return (
    <div className="rounded-xl border border-paper-line bg-paper px-4 py-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="field-label">
            {label} <span className="font-normal text-ink-faint">(optional)</span>
          </p>
          <p className="field-hint mt-1">{hint}</p>
        </div>
        {value && mode === "idle" ? (
          <button ref={removeButtonRef} type="button" className="btn-quiet min-h-11 text-sm" onClick={removePhoto}>
            <TrashIcon className="h-4 w-4" />
            {removeLabel}
          </button>
        ) : !busy && mode !== "review" ? (
          <button
            ref={addButtonRef}
            type="button"
            className="btn-secondary min-h-11 text-sm"
            onClick={() => void startCamera()}
          >
            <CameraIcon className="h-4 w-4" />
            {addLabel}
          </button>
        ) : null}
      </div>

      {value && mode === "idle" ? (
        <figure className="mt-3">
          <img
            src={value.dataUrl}
            alt={`User-confirmed photo of this spot, captured ${formatAbsolute(value.capturedAt)}`}
            className="max-h-52 w-full rounded-lg object-cover"
          />
          <figcaption className="mt-2 text-xs leading-relaxed text-ink-muted">
            User-confirmed photo · captured {formatAbsolute(value.capturedAt)}. {useNote} No
            recognition or upload.
          </figcaption>
        </figure>
      ) : null}

      {mode === "error" && error ? (
        <div className="mt-3 rounded-lg border border-clay/35 bg-clay-soft/50 px-4 py-3" role="alert">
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

      {overlay}
    </div>
  );
}
