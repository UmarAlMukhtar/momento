import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type FormEvent,
} from "react";
import { createPortal } from "react-dom";
import { requestCameraStream, cameraErrorMessage, stopMediaStream } from "../lib/camera";
import { captureBoundedStill } from "../lib/photo";
import { formatAbsolute } from "../lib/time";
import {
  MAX_VOICE_BYTES,
  MAX_VOICE_MS,
  androidVoiceStatus,
  fetchVoiceStatus,
  formatVoiceClock,
  getAndroidVoiceBridge,
  isLoopbackHostname,
  preferredVoiceMimeType,
  voiceErrorMessage,
  voiceRequestError,
  type AndroidVoiceEvent,
} from "../lib/voice";
import { parsePlaceName } from "../lib/placeName";
import { LOCATION_KINDS, type LocationKind, type PhotoContext } from "../engine/types";
import { inferLocationKind } from "../engine/parser";
import { LocationSelect } from "./LocationSelect";
import { Field } from "./Fields";
import { CameraIcon, MicrophoneIcon } from "./Icons";
import { useMemory } from "../state/MemoryProvider";

type CameraMode = "starting" | "live" | "off" | "unavailable";
type Stage = "session" | "photoReview" | "review";
type VoicePhase =
  | "checking"
  | "ready"
  | "requesting"
  | "listening"
  | "processing"
  | "stopped"
  | "unavailable"
  | "error";

type VoiceControl = {
  phase: VoicePhase;
  detail: string;
  arm: () => void;
  start: () => void;
  stop: () => void;
  retry: () => void;
  cancel: () => void;
};

function usePlaceNameVoice(onSuggestion: (text: string) => void): VoiceControl {
  const [phase, setPhaseState] = useState<VoicePhase>("checking");
  const [detail, setDetail] = useState("Preparing offline voice…");
  const phaseRef = useRef<VoicePhase>("checking");
  const onSuggestionRef = useRef(onSuggestion);
  const mountedRef = useRef(true);
  const bridge = getAndroidVoiceBridge();
  const bridgeRef = useRef(bridge);
  const armedRef = useRef(false);
  const autoStartedRef = useRef(false);
  const startingRef = useRef(false);
  const activeRef = useRef(false);
  const generationRef = useRef(0);
  const discardRef = useRef(false);
  const streamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const chunksRef = useRef<Blob[]>([]);
  const startedAtRef = useRef(0);
  const timerRef = useRef<number | null>(null);
  const intervalRef = useRef<number | null>(null);
  const statusAbortRef = useRef<AbortController | null>(null);
  const fetchAbortRef = useRef<AbortController | null>(null);

  useEffect(() => {
    onSuggestionRef.current = onSuggestion;
  }, [onSuggestion]);
  bridgeRef.current = bridge;

  const setPhase = useCallback((next: VoicePhase, nextDetail: string) => {
    phaseRef.current = next;
    setPhaseState(next);
    setDetail(nextDetail);
  }, []);

  const clearTimers = useCallback(() => {
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    if (intervalRef.current !== null) window.clearInterval(intervalRef.current);
    timerRef.current = null;
    intervalRef.current = null;
  }, []);

  const stopTracks = useCallback(() => {
    const stream = streamRef.current;
    streamRef.current = null;
    stopMediaStream(stream);
  }, []);

  const finishSuggestion = useCallback(
    (text: string) => {
      clearTimers();
      activeRef.current = false;
      startingRef.current = false;
      const suggestion = parsePlaceName(text);
      if (!suggestion) {
        setPhase("error", "No place name was recognized. Nothing was saved; try again or type the name.");
        return;
      }
      onSuggestionRef.current(suggestion);
      setPhase("stopped", `Heard “${suggestion}”. Edit it or review the place.`);
    },
    [clearTimers, setPhase],
  );

  const transcribeBlob = useCallback(
    async (blob: Blob, generation: number) => {
      const controller = new AbortController();
      fetchAbortRef.current?.abort();
      fetchAbortRef.current = controller;
      setPhase("processing", "Recognizing this place name on this computer…");
      const timeout = window.setTimeout(() => controller.abort(), 60_000);
      try {
        const response = await fetch("/api/voice/transcribe", {
          method: "POST",
          cache: "no-store",
          credentials: "same-origin",
          headers: { "Content-Type": blob.type || "audio/webm", "X-Memento-Voice": "1" },
          body: blob,
          signal: controller.signal,
        });
        window.clearTimeout(timeout);
        if (!mountedRef.current || generation !== generationRef.current || controller.signal.aborted) return;
        if (!response.ok) {
          setPhase("error", voiceRequestError(response.status));
          return;
        }
        const type = response.headers.get("content-type") ?? "";
        if (!type.toLowerCase().includes("application/json")) {
          setPhase("error", "The local runner returned an unexpected response. Nothing was saved; type instead.");
          return;
        }
        const payload = (await response.json()) as { text?: unknown };
        const text = typeof payload.text === "string" ? payload.text.trim() : "";
        if (!text) {
          setPhase("error", "No words were recognized. Nothing was saved; try again or type the name.");
          return;
        }
        finishSuggestion(text);
      } catch {
        window.clearTimeout(timeout);
        if (!mountedRef.current || generation !== generationRef.current) return;
        setPhase(
          "error",
          controller.signal.aborted
            ? "Voice stopped before a name was ready. Nothing was saved; try again or type the name."
            : "Local voice could not finish. Nothing was saved; type the name instead.",
        );
      }
    },
    [finishSuggestion, setPhase],
  );

  const handleBrowserStop = useCallback(
    (recorder: MediaRecorder, generation: number) => {
      if (!mountedRef.current || generation !== generationRef.current) return;
      const discard = discardRef.current;
      discardRef.current = false;
      const chunks = chunksRef.current;
      chunksRef.current = [];
      recorderRef.current = null;
      activeRef.current = false;
      startingRef.current = false;
      if (discard) return;
      const blob = new Blob(chunks, { type: recorder.mimeType || "audio/webm" });
      if (blob.size === 0) {
        setPhase("error", "No audio was captured. Nothing was saved; try again or type the name.");
        return;
      }
      if (blob.size > MAX_VOICE_BYTES) {
        setPhase("error", "The recording was too large. Nothing was saved; try a shorter name.");
        return;
      }
      void transcribeBlob(blob, generation);
    },
    [setPhase, transcribeBlob],
  );

  const startBrowser = useCallback(async () => {
    if (startingRef.current || activeRef.current) return;
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
      setPhase("unavailable", "Microphone recording is not available here. Type the place name instead.");
      return;
    }
    const mimeType = preferredVoiceMimeType(MediaRecorder);
    if (!mimeType) {
      setPhase("unavailable", "This browser cannot record the local WebM/Opus format. Type the place name instead.");
      return;
    }

    const generation = ++generationRef.current;
    startingRef.current = true;
    discardRef.current = false;
    setPhase("requesting", "Waiting for microphone permission…");
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      if (!mountedRef.current || generation !== generationRef.current) {
        stopMediaStream(stream);
        return;
      }
      streamRef.current = stream;
      const recorder = new MediaRecorder(stream, { mimeType });
      recorderRef.current = recorder;
      chunksRef.current = [];
      recorder.ondataavailable = (event) => {
        if (event.data.size > 0) chunksRef.current.push(event.data);
      };
      recorder.onerror = () => {
        if (!mountedRef.current || generation !== generationRef.current) return;
        clearTimers();
        activeRef.current = false;
        startingRef.current = false;
        discardRef.current = true;
        stopTracks();
        setPhase("error", "The microphone stopped unexpectedly. Nothing was saved; type the place name.");
      };
      recorder.onstop = () => handleBrowserStop(recorder, generation);
      recorder.start(250);
      startingRef.current = false;
      activeRef.current = true;
      startedAtRef.current = Date.now();
      setPhase("listening", "Listening for this place’s name… 0:15");
      timerRef.current = window.setTimeout(() => {
        if (activeRef.current) {
          clearTimers();
          activeRef.current = false;
          setPhase("processing", "Recognizing this place name on this computer…");
          try {
            recorderRef.current?.stop();
          } catch {
            // The recorder may already have stopped.
          }
          stopTracks();
        }
      }, MAX_VOICE_MS);
      intervalRef.current = window.setInterval(() => {
        const elapsed = Date.now() - startedAtRef.current;
        setDetail(`Listening for this place’s name… ${formatVoiceClock(MAX_VOICE_MS - elapsed)}`);
      }, 250);
    } catch (error) {
      if (!mountedRef.current || generation !== generationRef.current) return;
      startingRef.current = false;
      activeRef.current = false;
      stopTracks();
      setPhase("error", voiceErrorMessage(error));
    }
  }, [clearTimers, handleBrowserStop, setPhase, stopTracks]);

  const startAndroid = useCallback(() => {
    if (startingRef.current || activeRef.current) return;
    const androidBridge = bridgeRef.current;
    if (!androidBridge) return;
    startingRef.current = true;
    setPhase("requesting", "Waiting for microphone permission…");
    androidBridge.startListening();
  }, [setPhase]);

  const handleAndroidEvent = useCallback(
    (event: AndroidVoiceEvent) => {
      if (!mountedRef.current) return;
      if (event.type === "status") {
        const status = androidVoiceStatus(event);
        if (status.state === "ready") {
          setPhase("ready", status.detail);
          if (armedRef.current && !autoStartedRef.current) {
            autoStartedRef.current = true;
            startAndroid();
          }
        } else {
          setPhase("unavailable", status.detail);
        }
        return;
      }
      if (event.type === "requesting") {
        startingRef.current = true;
        setPhase("requesting", "Waiting for microphone permission…");
        return;
      }
      if (event.type === "listening") {
        clearTimers();
        startingRef.current = false;
        activeRef.current = true;
        startedAtRef.current = Date.now();
        setPhase("listening", "Listening for this place’s name… 0:15");
        intervalRef.current = window.setInterval(() => {
          const elapsed = Date.now() - startedAtRef.current;
          setDetail(`Listening for this place’s name… ${formatVoiceClock(MAX_VOICE_MS - elapsed)}`);
        }, 250);
        timerRef.current = window.setTimeout(() => {
          if (!activeRef.current) return;
          clearTimers();
          activeRef.current = false;
          setPhase("processing", "Recognizing on this phone…");
          bridgeRef.current?.stopListening();
        }, MAX_VOICE_MS);
        return;
      }
      if (event.type === "speech") {
        if (phaseRef.current === "listening") setDetail("Hearing this place’s name…");
        return;
      }
      if (event.type === "processing") {
        clearTimers();
        activeRef.current = false;
        setPhase("processing", "Recognizing on this phone…");
        return;
      }
      if (event.type === "result") {
        finishSuggestion(typeof event.text === "string" ? event.text : "");
        return;
      }
      if (event.type === "cancelled") {
        clearTimers();
        activeRef.current = false;
        startingRef.current = false;
        setPhase("stopped", "Voice stopped. Nothing was saved; type the name or try again.");
        return;
      }
      if (event.type === "error") {
        clearTimers();
        activeRef.current = false;
        startingRef.current = false;
        const unavailable =
          event.state === "missing" ||
          event.state === "unsupported" ||
          event.state === "pending" ||
          event.state === "downloadable" ||
          event.state === "unverified";
        setPhase(
          unavailable ? "unavailable" : "error",
          typeof event.detail === "string" && event.detail.trim()
            ? event.detail
            : "On-device voice failed. Nothing was saved; type the place name instead.",
        );
      }
    },
    [clearTimers, finishSuggestion, setDetail, setPhase, startAndroid],
  );

  useEffect(() => {
    window.__mementoAndroidVoice = handleAndroidEvent;
    return () => {
      if (window.__mementoAndroidVoice === handleAndroidEvent) delete window.__mementoAndroidVoice;
    };
  }, [handleAndroidEvent]);

  const checkStatus = useCallback(async () => {
    const androidBridge = bridgeRef.current;
    if (androidBridge) {
      setPhase("checking", "Checking offline voice on this phone…");
      androidBridge.checkSupport();
      return;
    }
    if (!isLoopbackHostname(window.location.hostname)) {
      setPhase("unavailable", "Voice transcription is available only in the local demo on this computer. Type the place name instead.");
      return;
    }
    statusAbortRef.current?.abort();
    const controller = new AbortController();
    statusAbortRef.current = controller;
    setPhase("checking", "Checking the local offline voice runner…");
    const status = await fetchVoiceStatus(fetch, controller.signal);
    if (!mountedRef.current || controller.signal.aborted) return;
    if (status.state === "ready") {
      setPhase("ready", status.detail);
      if (armedRef.current && !autoStartedRef.current) {
        autoStartedRef.current = true;
        void startBrowser();
      }
    } else {
      setPhase("unavailable", status.state === "loading" ? "The local voice model is still loading. Type instead, or retry in a moment." : status.detail);
    }
  }, [setPhase, startBrowser]);

  const arm = useCallback(() => {
    if (armedRef.current) return;
    armedRef.current = true;
    void checkStatus();
  }, [checkStatus]);

  const start = useCallback(() => {
    if (bridgeRef.current) {
      startAndroid();
    } else {
      void startBrowser();
    }
  }, [startAndroid, startBrowser]);

  const stop = useCallback(() => {
    clearTimers();
    const current = phaseRef.current;
    if (bridgeRef.current) {
      if (current === "requesting") {
        bridgeRef.current.cancelListening();
      } else if (current === "listening") {
        bridgeRef.current.stopListening();
        setPhase("processing", "Recognizing on this phone…");
      }
      activeRef.current = false;
      return;
    }
    if (current === "requesting") {
      generationRef.current += 1;
      startingRef.current = false;
      activeRef.current = false;
      discardRef.current = true;
      stopTracks();
      setPhase("stopped", "Voice stopped. Nothing was saved; type the name or try again.");
      return;
    }
    if (current !== "listening" || !activeRef.current) return;
    activeRef.current = false;
    setPhase("processing", "Recognizing this place name on this computer…");
    try {
      recorderRef.current?.stop();
    } catch {
      // The recorder may already have stopped.
    }
    stopTracks();
  }, [clearTimers, setPhase, stopTracks]);

  const cancel = useCallback(() => {
    generationRef.current += 1;
    statusAbortRef.current?.abort();
    fetchAbortRef.current?.abort();
    clearTimers();
    if (activeRef.current || phaseRef.current === "requesting") {
      bridgeRef.current?.cancelListening();
    }
    discardRef.current = true;
    try {
      if (recorderRef.current && recorderRef.current.state !== "inactive") recorderRef.current.stop();
    } catch {
      // The recorder may already be tearing down.
    }
    recorderRef.current = null;
    chunksRef.current = [];
    stopTracks();
    activeRef.current = false;
    startingRef.current = false;
    setPhase("stopped", "Voice off. Nothing was saved.");
  }, [clearTimers, setPhase, stopTracks]);

  const retry = useCallback(() => {
    autoStartedRef.current = true;
    setPhase("ready", "Starting voice again…");
    start();
  }, [setPhase, start]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      generationRef.current += 1;
      statusAbortRef.current?.abort();
      fetchAbortRef.current?.abort();
      clearTimers();
      if (activeRef.current || phaseRef.current === "requesting") bridgeRef.current?.cancelListening();
      discardRef.current = true;
      try {
        if (recorderRef.current && recorderRef.current.state !== "inactive") recorderRef.current.stop();
      } catch {
        // Already stopped.
      }
      recorderRef.current = null;
      chunksRef.current = [];
      stopTracks();
      if (window.__mementoAndroidVoice === handleAndroidEvent) delete window.__mementoAndroidVoice;
    };
  }, [clearTimers, handleAndroidEvent, stopTracks]);

  return { phase, detail, arm, start, stop, retry, cancel };
}

export function TeachSession({ onClose }: { onClose: () => void }) {
  const { teachLocation, setLocationCover, notify } = useMemory();
  const [stage, setStage] = useState<Stage>("session");
  const [cameraMode, setCameraMode] = useState<CameraMode>("starting");
  const [cameraError, setCameraError] = useState<string | null>(null);
  const [cameraInitialized, setCameraInitialized] = useState(false);
  const [name, setName] = useState("");
  const [kind, setKind] = useState<LocationKind>("other");
  const [kindTouched, setKindTouched] = useState(false);
  const [parentId, setParentId] = useState("");
  const [photo, setPhoto] = useState<PhotoContext | null>(null);
  const [captured, setCaptured] = useState<PhotoContext | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [typing, setTyping] = useState(false);

  const dialogRef = useRef<HTMLDialogElement | null>(null);
  const closeButtonRef = useRef<HTMLButtonElement | null>(null);
  const nameInputRef = useRef<HTMLInputElement | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const cameraRequestRef = useRef(0);
  const mountedRef = useRef(true);
  const closingRef = useRef(false);
  const pendingPermissionRef = useRef(false);
  const closeWhenSettledRef = useRef(false);
  const kindTouchedRef = useRef(kindTouched);

  useEffect(() => {
    kindTouchedRef.current = kindTouched;
  }, [kindTouched]);

  const handleSuggestion = useCallback((suggestion: string) => {
    setName(suggestion);
    if (!kindTouchedRef.current) setKind(inferLocationKind(suggestion));
    setTyping(false);
    setError(null);
  }, []);

  const voice = usePlaceNameVoice(handleSuggestion);
  const armVoice = voice.arm;
  const cancelVoice = voice.cancel;

  const stopCamera = useCallback(() => {
    cameraRequestRef.current += 1;
    const stream = streamRef.current;
    streamRef.current = null;
    stopMediaStream(stream);
    if (videoRef.current) videoRef.current.srcObject = null;
  }, []);

  const close = useCallback(() => {
    if (closingRef.current) return;
    closingRef.current = true;
    pendingPermissionRef.current = false;
    stopCamera();
    cancelVoice();
    onClose();
  }, [cancelVoice, onClose, stopCamera]);

  const startCamera = useCallback(async () => {
    const requestId = ++cameraRequestRef.current;
    setCameraError(null);
    setCameraMode("starting");
    pendingPermissionRef.current = true;
    if (!navigator.mediaDevices?.getUserMedia) {
      pendingPermissionRef.current = false;
      setCameraError("Camera access is not available here. Voice or typing still works.");
      setCameraMode("unavailable");
      setCameraInitialized(true);
      return;
    }
    try {
      const stream = await requestCameraStream(navigator.mediaDevices);
      if (!mountedRef.current || requestId !== cameraRequestRef.current) {
        stopMediaStream(stream);
        return;
      }
      streamRef.current = stream;
      for (const track of stream.getTracks()) {
        track.addEventListener("ended", () => {
          if (streamRef.current !== stream) return;
          stopCamera();
          setCameraError("The camera stopped. You can continue with voice or typing.");
          setCameraMode("unavailable");
        });
      }
      setCameraMode("live");
      setCameraInitialized(true);
    } catch (caught) {
      if (!mountedRef.current || requestId !== cameraRequestRef.current) return;
      stopCamera();
      setCameraError(`${cameraErrorMessage(caught)} Voice or typing still works.`);
      setCameraMode("unavailable");
      setCameraInitialized(true);
    } finally {
      pendingPermissionRef.current = false;
      if (mountedRef.current && closeWhenSettledRef.current) close();
    }
  }, [close, stopCamera]);

  useEffect(() => {
    if (cameraMode === "live") {
      const video = videoRef.current;
      const stream = streamRef.current;
      if (!video || !stream) return;
      video.srcObject = stream;
      void video.play().catch(() => {
        if (!mountedRef.current) return;
        stopCamera();
        setCameraError("The camera preview could not start. You can continue with voice or typing.");
        setCameraMode("unavailable");
      });
    }
  }, [cameraMode, stopCamera]);

  useEffect(() => {
    if (cameraInitialized) armVoice();
  }, [armVoice, cameraInitialized]);

  useEffect(() => {
    mountedRef.current = true;
    closingRef.current = false;
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) dialog.showModal();
    closeButtonRef.current?.focus();
    void startCamera();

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
      close();
      return true;
    };
    window.__mementoHandleBack = handleBack;

    const closeWhenHidden = () => {
      if (document.visibilityState !== "hidden") return;
      if (pendingPermissionRef.current) {
        closeWhenSettledRef.current = true;
        return;
      }
      close();
    };
    const closeOnPageHide = () => close();
    document.addEventListener("visibilitychange", closeWhenHidden);
    window.addEventListener("pagehide", closeOnPageHide);

    return () => {
      mountedRef.current = false;
      if (window.__mementoHandleBack === handleBack) window.__mementoHandleBack = previousBack;
      window.removeEventListener("keydown", onKeyDown, true);
      document.removeEventListener("visibilitychange", closeWhenHidden);
      window.removeEventListener("pagehide", closeOnPageHide);
      if (dialog?.open) dialog.close();
      document.body.style.overflow = previousOverflow;
      stopCamera();
    };
  }, [close, startCamera, stopCamera]);

  useEffect(() => {
    pendingPermissionRef.current = voice.phase === "requesting" || cameraMode === "starting";
    if (closeWhenSettledRef.current && !pendingPermissionRef.current) close();
  }, [cameraMode, close, voice.phase]);

  function toggleCamera() {
    if (cameraMode === "live" || cameraMode === "starting") {
      stopCamera();
      setCameraMode("off");
      setCameraError(null);
    } else {
      void startCamera();
    }
  }

  function takePhoto() {
    const video = videoRef.current;
    if (!video || cameraMode !== "live") return;
    try {
      const still = captureBoundedStill(video);
      cancelVoice();
      stopCamera();
      setCaptured(still);
      setStage("photoReview");
      setCameraMode("off");
      setError(null);
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "The photo could not be taken.");
    }
  }

  function useCapturedPhoto() {
    if (!captured) return;
    setPhoto(captured);
    setCaptured(null);
    setStage("session");
    setCameraMode("off");
  }

  function skipCapturedPhoto() {
    setCaptured(null);
    setStage("session");
    setCameraMode("off");
  }

  function retakePhoto() {
    setCaptured(null);
    setStage("session");
    void startCamera();
  }

  function reviewPlace() {
    if (!name.trim()) {
      setError("Say or type a place name first.");
      nameInputRef.current?.focus();
      return;
    }
    cancelVoice();
    stopCamera();
    setStage("review");
    setError(null);
  }

  function backToSession() {
    setStage("session");
    setError(null);
    void startCamera();
  }

  async function savePlace(event: FormEvent) {
    event.preventDefault();
    const cleanName = name.trim();
    if (!cleanName) {
      setError("Give this place a name, such as “Study Table”.");
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const created = await teachLocation({
        name: cleanName,
        kind,
        parentId: parentId || null,
      });
      if (photo) await setLocationCover(created.id, photo);
      notify(`${created.name} added to your places`);
      close();
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "This place could not be saved.");
    } finally {
      setSaving(false);
    }
  }

  const listening = voice.phase === "listening";
  const microphoneDisabled = voice.phase === "checking" || voice.phase === "processing" || voice.phase === "unavailable";
  const microphoneLabel = listening
    ? "Stop listening for the place name"
    : voice.phase === "requesting"
      ? "Cancel microphone permission request"
      : "Speak this place’s name";

  function handleMicrophone() {
    if (listening || voice.phase === "requesting") {
      voice.stop();
      return;
    }
    voice.start();
  }

  const overlay = createPortal(
    <dialog
      ref={dialogRef}
      className="fixed inset-0 z-[110] m-0 h-[100dvh] max-h-none w-full max-w-none overflow-hidden border-0 bg-[#0b0907] p-0 text-white"
      aria-modal="true"
      aria-label="Guided place teaching session"
      onCancel={(event) => {
        event.preventDefault();
        close();
      }}
    >
      <div className="mx-auto flex h-full w-full max-w-[30rem] flex-col [padding-top:env(safe-area-inset-top)] [padding-bottom:env(safe-area-inset-bottom)]">
        <header className="relative flex min-h-14 shrink-0 items-center justify-between px-4">
          <button
            ref={closeButtonRef}
            type="button"
            className="inline-flex h-11 w-11 items-center justify-center rounded-full border border-white/15 bg-black/30 text-white transition-colors hover:bg-white/10"
            aria-label="Cancel guided teaching"
            onClick={close}
          >
            <svg viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
              <path d="M6 6l12 12M18 6L6 18" strokeLinecap="round" />
            </svg>
          </button>
          <p className="absolute left-1/2 -translate-x-1/2 font-display text-[1rem] font-medium tracking-[-0.03em]">
            {stage === "review" ? "Review place" : stage === "photoReview" ? "Review photo" : "Teach a place"}
          </p>
          <span className="h-11 w-11" aria-hidden="true" />
        </header>

        {stage === "session" ? (
          <>
            <div className="relative min-h-0 flex-1 overflow-hidden bg-black">
              {cameraMode === "live" ? (
                <>
                  <video
                    ref={videoRef}
                    autoPlay
                    muted
                    playsInline
                    aria-label="Live camera preview for teaching a place"
                    className="absolute inset-0 h-full w-full bg-[#0b0907] object-cover"
                  />
                  <div className="pointer-events-none absolute inset-5" aria-hidden="true">
                    <span className="absolute left-0 top-0 h-7 w-7 border-l border-t border-white/35" />
                    <span className="absolute right-0 top-0 h-7 w-7 border-r border-t border-white/35" />
                    <span className="absolute bottom-0 left-0 h-7 w-7 border-b border-l border-white/35" />
                    <span className="absolute bottom-0 right-0 h-7 w-7 border-b border-r border-white/35" />
                  </div>
                  <div className="pointer-events-none absolute inset-x-0 top-0 flex justify-center bg-gradient-to-b from-black/70 to-transparent px-4 pb-8 pt-3">
                    <span className="rounded-full border border-white/15 bg-black/35 px-3 py-1 text-[0.62rem] font-medium uppercase tracking-[0.12em] text-white/75">
                      Camera on
                    </span>
                  </div>
                  <button
                    type="button"
                    aria-label="Take a cover photo"
                    className="absolute bottom-4 right-4 flex h-14 w-14 items-center justify-center rounded-full border-2 border-white/80 bg-black/25 text-white transition-transform active:scale-95"
                    onClick={takePhoto}
                  >
                    <CameraIcon className="h-5 w-5" />
                  </button>
                </>
              ) : (
                <div className="flex h-full flex-col items-center justify-center px-8 text-center" role="status">
                  <CameraIcon className="h-8 w-8 text-[#f0a06d]" />
                  <p className="mt-4 font-display text-xl">
                    {cameraMode === "starting"
                      ? "Waiting for camera permission…"
                      : cameraMode === "off"
                        ? "Camera off"
                        : "Camera unavailable"}
                  </p>
                  <p className="mt-2 max-w-[28ch] text-sm leading-relaxed text-white/65">
                    {cameraMode === "starting"
                      ? "The browser or Android asks only after you pressed Teach a place. The session stays open while you answer."
                      : cameraMode === "off"
                        ? "Voice or typing can continue. Turn the camera back on whenever you want a cover."
                        : cameraError ?? "You can continue with voice or type the place name."}
                  </p>
                  {cameraMode !== "starting" ? (
                    <button type="button" className="btn-secondary mt-4 min-h-11 text-sm" onClick={toggleCamera}>
                      Camera on
                    </button>
                  ) : null}
                </div>
              )}
            </div>

            <div className="shrink-0 border-t border-white/10 bg-[#171310] px-4 pb-3 pt-3">
              <div className="flex items-end gap-3">
                <div className="min-w-0 flex-1">
                  <label htmlFor="teach-session-name" className="block text-[0.68rem] font-medium uppercase tracking-[0.12em] text-white/55">
                    This place’s name
                  </label>
                  <input
                    ref={nameInputRef}
                    id="teach-session-name"
                    className="mt-1 min-h-11 w-full rounded-xl border border-white/15 bg-black/25 px-3 text-base text-white outline-none placeholder:text-white/35 focus:border-[#f0a06d]"
                    value={name}
                    onChange={(event) => {
                      setName(event.target.value);
                      if (!kindTouched) setKind(inferLocationKind(event.target.value));
                      setTyping(true);
                      setError(null);
                    }}
                    placeholder="e.g. Bedroom"
                    autoComplete="off"
                    enterKeyHint="done"
                  />
                </div>
                <button
                  type="button"
                  className={`teach-mic inline-flex h-[4.5rem] w-[4.5rem] shrink-0 items-center justify-center rounded-full border-2 text-white transition-transform ${
                    listening
                      ? "teach-mic-listening border-[#f0a06d] bg-[#f0a06d] text-[#1b120d]"
                      : "border-white/25 bg-white/[0.08] hover:bg-white/[0.14]"
                  } ${microphoneDisabled ? "opacity-45" : ""}`}
                  aria-label={microphoneLabel}
                  aria-describedby="teach-voice-status"
                  aria-pressed={listening}
                  disabled={microphoneDisabled}
                  onClick={handleMicrophone}
                >
                  <MicrophoneIcon className="h-7 w-7" />
                </button>
              </div>

              <p id="teach-voice-status" className="mt-2 min-h-[2.5rem] text-center text-xs leading-relaxed text-white/70" role="status">
                {voice.detail}
              </p>

              <div className="mt-1 flex items-center justify-between gap-2">
                <button type="button" className="min-h-11 rounded-full px-2 text-xs font-medium text-white/65" onClick={toggleCamera}>
                  {cameraMode === "live" || cameraMode === "starting" ? "Camera off" : "Camera on"}
                </button>
                <div className="flex items-center gap-1">
                  {(listening || voice.phase === "requesting") ? (
                    <button type="button" className="min-h-11 rounded-full px-3 text-xs font-semibold text-white/80" onClick={voice.stop}>
                      Stop
                    </button>
                  ) : voice.phase === "stopped" || voice.phase === "error" ? (
                    <button type="button" className="min-h-11 rounded-full px-3 text-xs font-semibold text-white/80" onClick={voice.retry}>
                      Retry
                    </button>
                  ) : null}
                  <button
                    type="button"
                    className="min-h-11 rounded-full px-3 text-xs font-semibold text-white/80"
                    onClick={() => {
                      cancelVoice();
                      setTyping(true);
                      nameInputRef.current?.focus();
                    }}
                  >
                    Type instead
                  </button>
                </div>
              </div>

              <button
                type="button"
                className="btn-primary mt-2 min-h-12 w-full text-sm"
                disabled={!name.trim()}
                onClick={reviewPlace}
              >
                Review place
              </button>
              {error ? <p className="mt-2 text-center text-xs font-medium text-[#f0a06d]" role="alert">{error}</p> : null}
              {typing ? <p className="mt-1 text-center text-[0.66rem] text-white/45">Typing instead. Voice is off.</p> : null}
            </div>
          </>
        ) : null}

        {stage === "photoReview" && captured ? (
          <div className="flex min-h-0 flex-1 flex-col">
            <div className="relative min-h-0 flex-1 bg-black">
              <img
                src={captured.dataUrl}
                alt={`Cover photo to review, captured ${formatAbsolute(captured.capturedAt)}`}
                className="h-full w-full object-cover"
              />
            </div>
            <div className="bg-[#16120f] px-5 pb-3 pt-4">
              <p className="text-xs leading-relaxed text-white/65">
                Camera off. This cover is attached only if you tap Use this photo and then Save place.
              </p>
              <div className="mt-3 flex items-center gap-3">
                <button type="button" className="btn-secondary min-h-12 flex-1 text-sm" onClick={retakePhoto}>
                  Retake
                </button>
                <button type="button" className="btn-primary min-h-12 flex-[1.2] text-sm" onClick={useCapturedPhoto}>
                  Use this photo
                </button>
              </div>
              <button type="button" className="mt-2 min-h-11 w-full text-xs font-medium text-white/60" onClick={skipCapturedPhoto}>
                Skip photo
              </button>
            </div>
          </div>
        ) : null}

        {stage === "review" ? (
          <form onSubmit={savePlace} className="min-h-0 flex-1 overflow-y-auto bg-paper px-4 pb-6 pt-4 text-ink" noValidate>
            <p className="text-sm text-ink-muted">Review the name and place details. Nothing is saved until you press Save place.</p>
            <div className="mt-4 space-y-4">
              <Field label="Place name" htmlFor="teach-review-name" error={error}>
                <input
                  id="teach-review-name"
                  className={`input ${error ? "input-error" : ""}`}
                  value={name}
                  onChange={(event) => {
                    setName(event.target.value);
                    if (!kindTouched) setKind(inferLocationKind(event.target.value));
                    setError(null);
                  }}
                  autoComplete="off"
                  aria-invalid={Boolean(error)}
                />
              </Field>
              <Field label="Kind of place" htmlFor="teach-review-kind">
                <select
                  id="teach-review-kind"
                  className="input"
                  value={kind}
                  onChange={(event) => {
                    setKind(event.target.value as LocationKind);
                    setKindTouched(true);
                  }}
                >
                  {LOCATION_KINDS.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label} — {option.hint}
                    </option>
                  ))}
                </select>
              </Field>
              <Field label="Inside another place" htmlFor="teach-review-parent" hint="Optional.">
                <LocationSelect
                  id="teach-review-parent"
                  value={parentId}
                  onChange={setParentId}
                  includeNone="Top level (no parent place)"
                />
              </Field>
              {photo ? (
                <div className="rounded-2xl border border-paper-line bg-paper-raised p-3">
                  <p className="text-xs font-medium uppercase tracking-[0.1em] text-ink-muted">Optional cover</p>
                  <img src={photo.dataUrl} alt="Selected place cover" className="mt-2 aspect-[4/3] w-full rounded-xl object-cover" />
                  <button type="button" className="mt-2 min-h-11 text-sm font-medium text-clay" onClick={() => setPhoto(null)}>
                    Remove cover
                  </button>
                </div>
              ) : (
                <p className="text-sm text-ink-muted">No cover photo. You can save without one.</p>
              )}
            </div>
            <div className="mt-5 flex gap-3">
              <button type="button" className="btn-secondary min-h-12 flex-1 text-sm" onClick={backToSession}>
                Back to camera
              </button>
              <button type="submit" className="btn-primary min-h-12 flex-[1.2] text-sm" disabled={saving}>
                {saving ? "Saving place…" : "Save place"}
              </button>
            </div>
          </form>
        ) : null}
      </div>
    </dialog>,
    document.body,
  );

  return overlay;
}
