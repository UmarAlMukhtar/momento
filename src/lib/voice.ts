/** Hard limits shared by the recorder UI and the local loopback server. */
export const MAX_VOICE_MS = 15_000;
export const MAX_VOICE_BYTES = 2 * 1024 * 1024;

export type VoiceState = "ready" | "loading" | "unavailable";

export interface VoiceStatus {
  state: VoiceState;
  detail: string;
}

export const VOICE_UNAVAILABLE_DETAIL =
  "The local voice runner is not available here. Typed commands work normally.";

export interface AndroidVoiceBridge {
  checkSupport: () => void;
  startListening: () => void;
  stopListening: () => void;
  cancelListening: () => void;
}

export interface AndroidVoiceEvent {
  type?: unknown;
  state?: unknown;
  detail?: unknown;
  text?: unknown;
}

export function getAndroidVoiceBridge(
  target: Pick<Window, "MementoVoice"> | undefined = typeof window === "undefined" ? undefined : window,
): AndroidVoiceBridge | null {
  const bridge = target?.MementoVoice;
  if (
    !bridge ||
    typeof bridge.checkSupport !== "function" ||
    typeof bridge.startListening !== "function" ||
    typeof bridge.stopListening !== "function" ||
    typeof bridge.cancelListening !== "function"
  ) {
    return null;
  }
  return bridge;
}

/**
 * The Android shell reports whether an English on-device model is installed,
 * pending, downloadable or missing. Only an installed model enables Speak;
 * Memento never downloads one or uses a cloud recognizer.
 */
export function androidVoiceStatus(event: AndroidVoiceEvent): VoiceStatus {
  const detail = typeof event.detail === "string" && event.detail.trim()
    ? event.detail
    : VOICE_UNAVAILABLE_DETAIL;
  return event.state === "ready"
    ? { state: "ready", detail }
    : { state: "unavailable", detail };
}

export function isLoopbackHostname(hostname: string): boolean {
  const host = hostname.toLowerCase();
  return host === "127.0.0.1" || host === "localhost" || host === "[::1]" || host === "::1";
}

/**
 * MediaRecorder support varies by browser. The local runner accepts WebM/Opus
 * only, which is the format Chromium and other common desktop browsers use.
 */
export function preferredVoiceMimeType(
  recorder: Pick<typeof MediaRecorder, "isTypeSupported"> | undefined,
): string | null {
  if (!recorder || typeof recorder.isTypeSupported !== "function") return null;
  for (const type of ["audio/webm;codecs=opus", "audio/webm"]) {
    try {
      if (recorder.isTypeSupported(type)) return type;
    } catch {
      // A recorder that cannot answer is treated as unsupported.
    }
  }
  return null;
}

export function formatVoiceClock(milliseconds: number): string {
  const totalSeconds = Math.max(0, Math.ceil(milliseconds / 1000));
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${minutes}:${String(seconds).padStart(2, "0")}`;
}

export function voiceErrorMessage(error: unknown): string {
  const name =
    typeof DOMException !== "undefined" && error instanceof DOMException ? error.name : "";
  switch (name) {
    case "NotAllowedError":
    case "SecurityError":
      return "Microphone permission was not granted. Nothing was recorded or sent. Typed commands still work.";
    case "NotFoundError":
    case "DevicesNotFoundError":
      return "No microphone was found. Typed commands still work.";
    case "NotReadableError":
    case "TrackStartError":
      return "The microphone is busy or unavailable. Close other recording apps, or type your command.";
    case "NotSupportedError":
      return "This browser cannot record the WebM/Opus format the local runner expects. Please type your command.";
    default:
      return error instanceof Error && error.message
        ? error.message
        : "The microphone could not start. Nothing was recorded; please type your command.";
  }
}

function isVoiceState(value: unknown): value is VoiceState {
  return value === "ready" || value === "loading" || value === "unavailable";
}

/**
 * Check the same-origin local runner. Hosted previews never call this: the
 * caller only invokes it when the page itself is on a loopback hostname.
 */
export async function fetchVoiceStatus(
  fetcher: typeof fetch,
  signal?: AbortSignal,
): Promise<VoiceStatus> {
  try {
    const response = await fetcher("/api/voice/status", {
      method: "GET",
      cache: "no-store",
      credentials: "same-origin",
      headers: { Accept: "application/json" },
      signal,
    });
    const type = response.headers.get("content-type") ?? "";
    if (!response.ok || !type.toLowerCase().includes("application/json")) {
      return { state: "unavailable", detail: VOICE_UNAVAILABLE_DETAIL };
    }
    const payload = (await response.json()) as { state?: unknown; detail?: unknown };
    if (!isVoiceState(payload.state)) {
      return { state: "unavailable", detail: VOICE_UNAVAILABLE_DETAIL };
    }
    return {
      state: payload.state,
      detail:
        typeof payload.detail === "string" && payload.detail.trim()
          ? payload.detail
          : payload.state === "ready"
            ? "The local transcription model is ready."
            : VOICE_UNAVAILABLE_DETAIL,
    };
  } catch {
    return { state: "unavailable", detail: VOICE_UNAVAILABLE_DETAIL };
  }
}

export function voiceRequestError(status: number): string {
  if (status === 413) return "The recording was too large. Nothing was transcribed; try a shorter command.";
  if (status === 422) return "The recording could not be decoded or was too long. Nothing was transcribed; try again.";
  if (status === 429) return "The local transcriber is busy. Wait a moment and try again, or type your command.";
  if (status === 503) return "The local transcription model is not ready. Typed commands still work.";
  return "Local transcription failed. Audio was discarded; try again or type your command.";
}
