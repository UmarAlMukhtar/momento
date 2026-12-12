import { describe, expect, it, vi } from "vitest";
import { cameraErrorMessage, requestCameraStream, stopMediaStream } from "./camera";

describe("stopMediaStream", () => {
  it("stops every track and tolerates already-ended tracks", () => {
    const stopA = vi.fn();
    const stopB = vi.fn(() => {
      throw new Error("already ended");
    });
    const stream = {
      getTracks: () => [{ stop: stopA }, { stop: stopB }],
    } as unknown as MediaStream;
    expect(() => stopMediaStream(stream)).not.toThrow();
    expect(stopA).toHaveBeenCalledOnce();
    expect(stopB).toHaveBeenCalledOnce();
  });

  it("does nothing for a missing stream", () => {
    expect(() => stopMediaStream(null)).not.toThrow();
  });
});

describe("requestCameraStream", () => {
  it("requests video only, with an environment hint and no audio", async () => {
    const stream = {} as MediaStream;
    const getUserMedia = vi.fn().mockResolvedValue(stream);
    await expect(requestCameraStream({ getUserMedia })).resolves.toBe(stream);
    expect(getUserMedia).toHaveBeenCalledWith({
      audio: false,
      video: {
        facingMode: { ideal: "environment" },
        width: { ideal: 1280 },
        height: { ideal: 720 },
      },
    });
  });

  it("retries a plain video request only when the camera mode is overconstrained", async () => {
    const stream = {} as MediaStream;
    const getUserMedia = vi
      .fn()
      .mockRejectedValueOnce(new DOMException("no mode", "OverconstrainedError"))
      .mockResolvedValueOnce(stream);
    await expect(requestCameraStream({ getUserMedia })).resolves.toBe(stream);
    expect(getUserMedia).toHaveBeenLastCalledWith({ audio: false, video: true });
  });

  it("does not retry after a permission denial", async () => {
    const denied = new DOMException("denied", "NotAllowedError");
    const getUserMedia = vi.fn().mockRejectedValue(denied);
    await expect(requestCameraStream({ getUserMedia })).rejects.toBe(denied);
    expect(getUserMedia).toHaveBeenCalledOnce();
  });
});

describe("cameraErrorMessage", () => {
  it("explains permission, missing camera and busy camera without implying a photo was kept", () => {
    expect(cameraErrorMessage(new DOMException("denied", "NotAllowedError"))).toMatch(/without a photo/i);
    expect(cameraErrorMessage(new DOMException("missing", "NotFoundError"))).toMatch(/without a photo/i);
    expect(cameraErrorMessage(new DOMException("busy", "NotReadableError"))).toMatch(/without a photo/i);
  });
});
