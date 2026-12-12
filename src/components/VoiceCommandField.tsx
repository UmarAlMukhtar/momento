import { useCallback, useEffect, useRef, useState } from "react";
import { stopMediaStream } from "../lib/camera";
import {
  MAX_VOICE_BYTES,
  MAX_VOICE_MS,
  VOICE_UNAVAILABLE_DETAIL,
  fetchVoiceStatus,
  formatVoiceClock,
  isLoopbackHostname,
  preferredVoiceMimeType,
  voiceErrorMessage,
  voiceRequestError,
  type VoiceStatus,
} from "../lib/voice";
import { MicrophoneIcon } from "./Icons";

type Mode =
  | "checking"
  | "unavailable"
  | "loading"
  | "ready"
  | "requesting"
  | "recording"
  | "transcribing"
  | "error";

const LOCAL_RUNNER_HINT =
  "Voice needs the optional local runner on this computer. In the standalone folder run: python3 local_voice_server.py --model-dir /path/to/faster-whisper-base --port 8080, then open http://127.0.0.1:8080. Typed commands work without it.";

/**
 * Voice is opt-in and local. No stream is requested until the button is
 * tapped. Recording is capped at 15 seconds; every track is stopped on stop,
 * timeout, cancel, error, tab hide, page hide and unmount. Audio is posted to
 * the same-origin loopback runner and is never stored by this component.
 */
export function VoiceCommandField({
  onTranscript,
  disabled = false,
}: {
  onTranscript: (text: string) => void;
  disabled?: boolean;
}) {
  const [status, setStatus] = useState<VoiceStatus>({
    state: "loading",
    detail: "Checking for the local voice runner…",
  });
  const [mode, setMode] = useState<Mode>("checking");
  const [elapsed, setElapsed] = useState(0);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const mountedRef = useRef(true);
  const streamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const chunksRef = useRef<Blob[]>([]);
  const discardRef = useRef(false);
  const startedAtRef = useRef(0);
  const timerRef = useRef<number | null>(null);
  const intervalRef = useRef<number | null>(null);
  const statusAbortRef = useRef<AbortController | null>(null);
  const fetchAbortRef = useRef<AbortController | null>(null);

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

  const discardRecording = useCallback(() => {
    clearTimers();
    discardRef.current = true;
    const recorder = recorderRef.current;
    if (recorder && recorder.state !== "inactive") {
      try {
        recorder.stop();
      } catch {
        // The recorder may already have stopped after a device error.
      }
    }
    recorderRef.current = null;
    stopTracks();
    chunksRef.current = [];
  }, [clearTimers, stopTracks]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      statusAbortRef.current?.abort();
      fetchAbortRef.current?.abort();
      discardRecording();
    };
  }, [discardRecording]);

  const checkStatus = useCallback(async () => {
    if (!isLoopbackHostname(window.location.hostname)) {
      setStatus({
        state: "unavailable",
        detail:
          "Voice transcription is available only in the local demo on this computer. " +
          "A hosted preview cannot reach your microphone runner. Typed commands work normally.",
      });
      setMode("unavailable");
      return;
    }

    statusAbortRef.current?.abort();
    const controller = new AbortController();
    statusAbortRef.current = controller;
    setMode("checking");
    setError(null);
    const next = await fetchVoiceStatus(fetch, controller.signal);
    if (!mountedRef.current || controller.signal.aborted) return;
    setStatus(next);
    setMode(next.state === "ready" ? "ready" : next.state === "loading" ? "loading" : "unavailable");
  }, []);

  useEffect(() => {
    void checkStatus();
  }, [checkStatus]);

  const handleRecorderStop = useCallback(
    (recorder: MediaRecorder) => {
      const discard = discardRef.current;
      discardRef.current = false;
      const chunks = chunksRef.current;
      chunksRef.current = [];
      recorderRef.current = null;
      if (!mountedRef.current) return;

      if (discard) {
        // stopRecording() already chose the visible state: ready for cancel,
        // error for a device failure. Do not overwrite it here.
        return;
      }

      const blob = new Blob(chunks, { type: recorder.mimeType || "audio/webm" });
      if (blob.size === 0) {
        setError("No audio was captured. Nothing was sent; please try again or type your command.");
        setMode("error");
        return;
      }
      if (blob.size > MAX_VOICE_BYTES) {
        setError("The recording was too large. Nothing was sent; please use a shorter command.");
        setMode("error");
        return;
      }

      const controller = new AbortController();
      fetchAbortRef.current?.abort();
      fetchAbortRef.current = controller;
      setMode("transcribing");
      setError(null);
      setNote("Transcribing on this computer…");

      const requestTimeout = window.setTimeout(() => controller.abort(), 60_000);
      void (async () => {
        try {
          const response = await fetch("/api/voice/transcribe", {
            method: "POST",
            cache: "no-store",
            credentials: "same-origin",
            headers: {
              "Content-Type": blob.type || "audio/webm",
              "X-Memento-Voice": "1",
            },
            body: blob,
            signal: controller.signal,
          });
          if (!mountedRef.current || controller.signal.aborted) return;
          if (!response.ok) {
            setError(voiceRequestError(response.status));
            setMode("error");
            setNote(null);
            return;
          }
          const type = response.headers.get("content-type") ?? "";
          if (!type.toLowerCase().includes("application/json")) {
            setError("The local runner returned an unexpected response. Nothing was saved; please type your command.");
            setMode("error");
            setNote(null);
            return;
          }
          const payload = (await response.json()) as { text?: unknown };
          const text = typeof payload.text === "string" ? payload.text.trim() : "";
          if (!text) {
            setError("No words were recognized. Nothing was saved; please try again or type your command.");
            setMode("error");
            setNote(null);
            return;
          }
          if (!mountedRef.current || controller.signal.aborted) return;
          onTranscript(text);
          setMode("ready");
          setError(null);
          setNote("Transcript added to the command box. Review or edit it, then press Run.");
        } catch {
          if (!mountedRef.current) return;
          setError(
            controller.signal.aborted
              ? "Local transcription timed out. Nothing was saved; please type your command."
              : "The local runner could not be reached. Nothing was saved; please type your command.",
          );
          setMode("error");
          setNote(null);
        } finally {
          window.clearTimeout(requestTimeout);
          if (fetchAbortRef.current === controller) fetchAbortRef.current = null;
        }
      })();
    },
    [onTranscript, status.state],
  );

  const stopRecording = useCallback(
    (reason: "manual" | "timeout" | "cancel" | "device") => {
      clearTimers();
      if (reason === "cancel" || reason === "device") discardRef.current = true;
      const recorder = recorderRef.current;
      if (!recorder) {
        stopTracks();
        setMode(status.state === "ready" ? "ready" : "unavailable");
        return;
      }
      if (reason === "timeout") {
        setNote("The 15-second limit was reached. Transcribing the recording…");
      } else if (reason === "cancel") {
        setNote("Recording cancelled. Nothing was sent.");
      } else if (reason === "device") {
        setError("The microphone stopped unexpectedly. Nothing was sent; please try again or type your command.");
      } else {
        setNote("Transcribing on this computer…");
      }
      setMode(reason === "cancel" ? "ready" : reason === "device" ? "error" : "transcribing");
      try {
        if (recorder.state !== "inactive") recorder.stop();
      } catch {
        // The stop event may already be queued.
      }
      stopTracks();
    },
    [clearTimers, status.state, stopTracks],
  );

  async function startRecording() {
    if (disabled || status.state !== "ready") return;
    setError(null);
    setNote(null);
    setElapsed(0);
    setMode("requesting");

    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
      setError(
        "This browser cannot record audio here. It needs a secure page (HTTPS or localhost) and MediaRecorder support. Typed commands still work.",
      );
      setMode("error");
      return;
    }
    const mimeType = preferredVoiceMimeType(MediaRecorder);
    if (!mimeType) {
      setError("This browser cannot record WebM/Opus audio. Typed commands still work.");
      setMode("error");
      return;
    }

    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
      if (!mountedRef.current) {
        stopMediaStream(stream);
        return;
      }
      streamRef.current = stream;
      for (const track of stream.getTracks()) {
        track.addEventListener("ended", () => stopRecording("device"), { once: true });
      }

      const recorder = new MediaRecorder(stream, { mimeType });
      recorderRef.current = recorder;
      chunksRef.current = [];
      discardRef.current = false;
      recorder.ondataavailable = (event) => {
        if (event.data.size > 0) chunksRef.current.push(event.data);
      };
      recorder.onerror = () => {
        if (!mountedRef.current) return;
        stopRecording("device");
      };
      recorder.onstop = () => handleRecorderStop(recorder);

      startedAtRef.current = Date.now();
      recorder.start(250);
      setMode("recording");
      setElapsed(0);
      intervalRef.current = window.setInterval(() => {
        setElapsed(Date.now() - startedAtRef.current);
      }, 250);
      timerRef.current = window.setTimeout(() => stopRecording("timeout"), MAX_VOICE_MS);
    } catch (caught) {
      if (!mountedRef.current) return;
      stopTracks();
      setError(voiceErrorMessage(caught));
      setMode("error");
    }
  }

  useEffect(() => {
    const stopWhenHidden = () => {
      if (!streamRef.current) return;
      stopRecording("cancel");
      setNote("Recording stopped when this tab was hidden. Nothing was sent.");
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
  }, [stopRecording]);

  const remaining = Math.max(0, MAX_VOICE_MS - elapsed);

  return (
    <div className="mt-4 rounded-xl border border-paper-line bg-paper px-4 py-4">
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="text-sm font-semibold text-ink">Voice command</p>
          <p className="mt-0.5 text-xs leading-relaxed text-ink-faint">
            Optional and explicitly started. Up to 15 seconds. Audio goes only to this
            computer’s loopback runner, is transcribed in memory and is discarded.
          </p>
        </div>
        <span className="shrink-0 rounded-full border border-paper-line px-2 py-1 text-[11px] font-medium text-ink-faint">
          Local only
        </span>
      </div>

      {mode === "checking" ? (
        <p className="mt-3 text-sm text-ink-muted" role="status">
          Checking for the local voice runner…
        </p>
      ) : null}

      {mode === "loading" ? (
        <div className="mt-3" role="status">
          <p className="text-sm text-ink-soft">{status.detail}</p>
          <button type="button" className="btn-secondary mt-2 min-h-10 text-sm" onClick={() => void checkStatus()}>
            Check again
          </button>
        </div>
      ) : null}

      {mode === "unavailable" ? (
        <div className="mt-3" role="status">
          <p className="text-sm leading-relaxed text-ink-soft">{status.detail || VOICE_UNAVAILABLE_DETAIL}</p>
          <p className="mt-2 text-xs leading-relaxed text-ink-faint">{LOCAL_RUNNER_HINT}</p>
          <button type="button" className="btn-secondary mt-2 min-h-10 text-sm" onClick={() => void checkStatus()}>
            Check again
          </button>
        </div>
      ) : null}

      {mode === "ready" ? (
        <div className="mt-3">
          <button
            type="button"
            className="btn-secondary min-h-11 text-sm"
            onClick={() => void startRecording()}
            disabled={disabled}
          >
            <MicrophoneIcon className="h-4 w-4" />
            Speak a command
          </button>
        </div>
      ) : null}

      {mode === "requesting" ? (
        <p className="mt-3 text-sm text-ink-muted" role="status">
          Waiting for microphone permission…
        </p>
      ) : null}

      {mode === "recording" ? (
        <div className="mt-3" role="status">
          <p className="font-medium text-ink">
            Recording <span className="tabular-nums">{formatVoiceClock(remaining)}</span> remaining
          </p>
          <div className="mt-2 flex flex-wrap gap-2">
            <button type="button" className="btn-primary min-h-11 text-sm" onClick={() => stopRecording("manual")}>
              Stop and transcribe
            </button>
            <button type="button" className="btn-secondary min-h-11 text-sm" onClick={() => stopRecording("cancel")}>
              Cancel
            </button>
          </div>
        </div>
      ) : null}

      {mode === "transcribing" ? (
        <p className="mt-3 text-sm text-ink-muted" role="status">
          {note || "Transcribing on this computer…"}
        </p>
      ) : null}

      {mode === "error" ? (
        <div className="mt-3" role="alert">
          <p className="text-sm leading-relaxed text-danger">{error}</p>
          <div className="mt-2 flex flex-wrap gap-2">
            {status.state === "ready" ? (
              <button type="button" className="btn-secondary min-h-10 text-sm" onClick={() => void startRecording()} disabled={disabled}>
                Try again
              </button>
            ) : null}
            <button type="button" className="btn-quiet min-h-10 text-sm" onClick={() => void checkStatus()}>
              Check runner
            </button>
          </div>
        </div>
      ) : null}

      {note && mode !== "transcribing" ? (
        <p className="mt-2 text-xs text-teal-deep" role="status">
          {note}
        </p>
      ) : null}
    </div>
  );
}
