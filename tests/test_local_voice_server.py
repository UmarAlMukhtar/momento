"""Tests for the local voice runner. No model weights are needed."""
from __future__ import annotations

import http.client
import io
import json
import tempfile
import threading
import time
import unittest
from pathlib import Path

try:
    import av
    import numpy as np

    import local_voice_server as voice

    RUNTIME = True
except ImportError:
    RUNTIME = False


def synthetic_webm(seconds: float = 1.0) -> bytes:
    """Generate a local synthetic Opus/WebM tone; no external audio is used."""
    import av as pyav
    import numpy as npy

    rate = 48_000
    samples = int(rate * seconds)
    buffer = io.BytesIO()
    with pyav.open(buffer, mode="w", format="webm") as container:
        stream = container.add_stream("libopus", rate=rate)
        stream.layout = "mono"
        frame = pyav.AudioFrame(format="s16", layout="mono", samples=samples)
        frame.sample_rate = rate
        frame.pts = 0
        data = (npy.sin(2 * npy.pi * 440 * npy.arange(samples) / rate) * 4000).astype(npy.int16)
        frame.from_ndarray(data.reshape(1, -1))
        for packet in stream.encode(frame):
            container.mux(packet)
        for packet in stream.encode(None):
            container.mux(packet)
    return buffer.getvalue()


class FakeTranscriber:
    state = "ready"
    detail = "Fake local model ready."

    def __init__(self) -> None:
        self.samples = 0

    def status(self) -> dict[str, str]:
        return {"state": self.state, "detail": self.detail}

    def transcribe(self, audio) -> str:
        if self.state != "ready":
            raise voice.ModelUnavailable
        self.samples = int(audio.size)
        return "Remember my keys are on the study table."


@unittest.skipUnless(RUNTIME, "PyAV, NumPy, and the local server module are required")
class DecodeTests(unittest.TestCase):
    def test_decodes_webm_opus_to_mono_16k_float32(self) -> None:
        audio = voice.decode_webm_opus(synthetic_webm(1.2))
        self.assertEqual(audio.dtype, np.float32)
        self.assertEqual(audio.ndim, 1)
        self.assertAlmostEqual(audio.size / 16_000, 1.2, delta=0.05)

    def test_rejects_non_webm(self) -> None:
        with self.assertRaises(voice.AudioDecodeError):
            voice.decode_webm_opus(b"not a webm recording")

    def test_rejects_audio_longer_than_the_limit(self) -> None:
        with self.assertRaises(voice.AudioTooLong):
            voice.decode_webm_opus(synthetic_webm(16.0))


@unittest.skipUnless(RUNTIME, "PyAV, NumPy, and the local server module are required")
class ServerTests(unittest.TestCase):
    def setUp(self) -> None:
        self.dist = Path(__file__).resolve().parents[1] / "dist"
        if not (self.dist / "index.html").is_file():
            self.skipTest("Run npm run build before the Python endpoint tests")
        self.transcriber = FakeTranscriber()
        self.server = voice.MementoVoiceServer(0, self.dist, self.transcriber)
        self.port = self.server.server_port
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=2)

    def request(self, method: str, path: str, body: bytes | None = None, headers: dict | None = None):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        connection.request(method, path, body=body, headers=headers or {})
        response = connection.getresponse()
        data = response.read()
        connection.close()
        return response, data

    def post(self, body: bytes, headers: dict | None = None):
        base = {
            "Origin": f"http://127.0.0.1:{self.port}",
            "X-Memento-Voice": "1",
            "Content-Type": "audio/webm;codecs=opus",
        }
        base.update(headers or {})
        return self.request("POST", "/api/voice/transcribe", body, base)

    def test_status_and_static_headers(self) -> None:
        response, data = self.request("GET", "/api/voice/status")
        self.assertEqual(response.status, 200)
        self.assertEqual(json.loads(data)["state"], "ready")
        response, data = self.request("GET", "/")
        self.assertEqual(response.status, 200)
        self.assertIn(b"Memento", data)
        self.assertIn("microphone=(self)", response.getheader("Permissions-Policy", ""))

    def test_valid_recording_is_transcribed_in_memory(self) -> None:
        response, data = self.post(synthetic_webm(1.0))
        self.assertEqual(response.status, 200)
        payload = json.loads(data)
        self.assertEqual(payload["text"], "Remember my keys are on the study table.")
        self.assertGreater(self.transcriber.samples, 15_000)
        self.assertNotIn("audio", data.decode("utf-8").lower())

    def test_rejects_foreign_host_and_origin(self) -> None:
        response, _ = self.request("GET", "/api/voice/status", headers={"Host": "evil.example"})
        self.assertEqual(response.status, 403)
        response, _ = self.post(synthetic_webm(0.5), {"Origin": "http://evil.example"})
        self.assertEqual(response.status, 403)

    def test_rejects_missing_custom_header_and_wrong_type(self) -> None:
        response, _ = self.post(synthetic_webm(0.5), {"X-Memento-Voice": ""})
        self.assertEqual(response.status, 403)
        response, _ = self.post(synthetic_webm(0.5), {"Content-Type": "application/json"})
        self.assertEqual(response.status, 415)

    def test_rejects_oversized_body_before_reading(self) -> None:
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        connection.putrequest("POST", "/api/voice/transcribe")
        connection.putheader("Host", f"127.0.0.1:{self.port}")
        connection.putheader("Origin", f"http://127.0.0.1:{self.port}")
        connection.putheader("X-Memento-Voice", "1")
        connection.putheader("Content-Type", "audio/webm")
        connection.putheader("Content-Length", str(voice.MAX_AUDIO_BYTES + 1))
        connection.endheaders()
        response = connection.getresponse()
        self.assertEqual(response.status, 413)
        response.read()
        connection.close()

    def test_invalid_audio_is_rejected_without_echo(self) -> None:
        response, data = self.post(b"not audio")
        self.assertEqual(response.status, 422)
        self.assertNotIn("not audio", data.decode("utf-8"))

    def test_unavailable_model_returns_503(self) -> None:
        self.transcriber.state = "unavailable"
        response, data = self.post(synthetic_webm(0.5))
        self.assertEqual(response.status, 503)
        self.assertNotIn("text", json.loads(data))


if __name__ == "__main__":
    unittest.main()
