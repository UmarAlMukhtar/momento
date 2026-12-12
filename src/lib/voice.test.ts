import { describe, expect, it, vi } from "vitest";
import {
  androidVoiceStatus,
  fetchVoiceStatus,
  formatVoiceClock,
  getAndroidVoiceBridge,
  isLoopbackHostname,
  preferredVoiceMimeType,
  voiceRequestError,
} from "./voice";

function response(body: unknown, options: { ok?: boolean; status?: number; type?: string } = {}) {
  return {
    ok: options.ok ?? true,
    status: options.status ?? 200,
    headers: { get: () => options.type ?? "application/json; charset=utf-8" },
    json: async () => body,
  } as unknown as Response;
}

describe("voice helpers", () => {
  it("enables Android voice only when an on-device English model is installed", () => {
    expect(
      androidVoiceStatus({ state: "ready", detail: "On-device English (en-GB) is installed." }),
    ).toEqual({ state: "ready", detail: "On-device English (en-GB) is installed." });
    expect(androidVoiceStatus({ state: "pending", detail: "Pending installation." })).toEqual({
      state: "unavailable",
      detail: "Pending installation.",
    });
    expect(androidVoiceStatus({ state: "downloadable", detail: "Not installed." }).state).toBe(
      "unavailable",
    );
    expect(androidVoiceStatus({ state: "missing" }).detail).toContain("Typed commands");
  });

  it("recognizes a complete native voice bridge", () => {
    const bridge = {
      checkSupport: () => {},
      startListening: () => {},
      stopListening: () => {},
      cancelListening: () => {},
    };
    expect(getAndroidVoiceBridge({ MementoVoice: bridge })).toBe(bridge);
    expect(
      getAndroidVoiceBridge({ MementoVoice: { ...bridge, stopListening: undefined } } as never),
    ).toBeNull();
    expect(getAndroidVoiceBridge(undefined)).toBeNull();
  });

  it("recognizes only loopback hostnames", () => {
    expect(isLoopbackHostname("127.0.0.1")).toBe(true);
    expect(isLoopbackHostname("localhost")).toBe(true);
    expect(isLoopbackHostname("[::1]")).toBe(true);
    expect(isLoopbackHostname("memento.example.com")).toBe(false);
    expect(isLoopbackHostname("127.0.0.1.example.com")).toBe(false);
  });

  it("prefers Opus WebM and refuses unsupported recorders", () => {
    expect(preferredVoiceMimeType({ isTypeSupported: (type: string) => type.includes("opus") })).toBe(
      "audio/webm;codecs=opus",
    );
    expect(preferredVoiceMimeType({ isTypeSupported: () => false })).toBeNull();
    expect(preferredVoiceMimeType(undefined)).toBeNull();
  });

  it("formats the remaining recording time", () => {
    expect(formatVoiceClock(15_000)).toBe("0:15");
    expect(formatVoiceClock(1)).toBe("0:01");
    expect(formatVoiceClock(0)).toBe("0:00");
  });

  it("accepts a ready local status", async () => {
    const fetcher = vi.fn(async () =>
      response({ state: "ready", detail: "Local model ready." }),
    ) as unknown as typeof fetch;
    await expect(fetchVoiceStatus(fetcher)).resolves.toEqual({
      state: "ready",
      detail: "Local model ready.",
    });
  });

  it("treats HTML from a hosted preview as unavailable", async () => {
    const fetcher = vi.fn(async () => response("<html>", { type: "text/html" })) as unknown as typeof fetch;
    const status = await fetchVoiceStatus(fetcher);
    expect(status.state).toBe("unavailable");
    expect(status.detail).toContain("Typed commands");
  });

  it("treats a network failure as unavailable", async () => {
    const fetcher = vi.fn(async () => {
      throw new Error("offline");
    }) as unknown as typeof fetch;
    await expect(fetchVoiceStatus(fetcher)).resolves.toMatchObject({ state: "unavailable" });
  });

  it("keeps bounded endpoint errors actionable", () => {
    expect(voiceRequestError(413)).toContain("too large");
    expect(voiceRequestError(422)).toContain("could not be decoded");
    expect(voiceRequestError(429)).toContain("busy");
    expect(voiceRequestError(503)).toContain("not ready");
    expect(voiceRequestError(500)).toContain("Audio was discarded");
  });
});
