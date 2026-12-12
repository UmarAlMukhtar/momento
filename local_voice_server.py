#!/usr/bin/env python3
"""Memento local demo server: production static app + bounded voice transcription.

This process binds 127.0.0.1 only. It serves the built app from ./dist and
accepts short WebM/Opus recordings on /api/voice/transcribe, decodes them in
memory with PyAV, and transcribes them with faster-whisper from an explicit
existing local model directory. No model download, audio persistence, audio
logging, or transcript logging is performed.

Usage:
    python3 local_voice_server.py --model-dir /path/to/faster-whisper-base --port 8080

Requirements are in requirements-voice.txt. The model directory must already
contain the faster-whisper files (including model.bin).
"""
from __future__ import annotations

import argparse
import io
import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urlsplit

try:
    import numpy as np
except ImportError:  # The app can still be served; voice will report unavailable.
    np = None  # type: ignore[assignment]


MAX_AUDIO_BYTES = 2 * 1024 * 1024
MAX_AUDIO_SECONDS = 15.0
MAX_SAMPLES = int(16_000 * (MAX_AUDIO_SECONDS + 0.5))
MAX_TRANSCRIPT_CHARS = 1_000
SAMPLE_RATE = 16_000

CSP = "; ".join(
    [
        "default-src 'self'",
        "script-src 'self'",
        "style-src 'self' 'unsafe-inline'",
        "img-src 'self' data: blob:",
        "font-src 'self'",
        "connect-src 'self'",
        "media-src 'self' blob:",
        "object-src 'none'",
        "base-uri 'self'",
        "form-action 'self'",
        "frame-ancestors 'self'",
    ]
)


class AudioError(Exception):
    """A safe, user-facing audio problem; never includes audio content."""


class AudioTooLong(AudioError):
    pass


class AudioDecodeError(AudioError):
    pass


class ModelUnavailable(Exception):
    pass


class Busy(Exception):
    pass


def decode_webm_opus(data: bytes):
    """Decode a bounded WebM/Opus recording into mono 16 kHz float32 samples.

    PyAV 19 can fail when faster-whisper hands it a file path, so this function
    decodes a BytesIO container itself and passes the resulting ndarray to
    model.transcribe().
    """
    if np is None:
        raise AudioDecodeError("NumPy is not installed.")
    if not data:
        raise AudioDecodeError("The recording was empty.")

    try:
        import av
    except ImportError as exc:
        raise AudioDecodeError("PyAV is not installed.") from exc

    chunks: list[Any] = []
    total = 0
    try:
        container = av.open(io.BytesIO(data), mode="r")
    except Exception as exc:
        raise AudioDecodeError("The recording is not a readable WebM file.") from exc

    try:
        with container:
            if not container.streams.audio:
                raise AudioDecodeError("The recording has no audio stream.")
            stream = container.streams.audio[0]
            codec_name = getattr(stream.codec_context, "name", "")
            if codec_name != "opus":
                raise AudioDecodeError("The recording is not WebM/Opus audio.")
            resampler = av.AudioResampler(format="flt", layout="mono", rate=SAMPLE_RATE)
            try:
                for frame in container.decode(stream):
                    for output in resampler.resample(frame):
                        samples = output.to_ndarray().astype(np.float32, copy=False).reshape(-1)
                        total += int(samples.size)
                        if total > MAX_SAMPLES:
                            raise AudioTooLong("The recording is longer than 15 seconds.")
                        chunks.append(samples)
                for output in resampler.resample(None):
                    samples = output.to_ndarray().astype(np.float32, copy=False).reshape(-1)
                    total += int(samples.size)
                    if total > MAX_SAMPLES:
                        raise AudioTooLong("The recording is longer than 15 seconds.")
                    chunks.append(samples)
            except AudioError:
                raise
            except Exception as exc:
                raise AudioDecodeError("The recording could not be decoded as WebM/Opus.") from exc
    finally:
        try:
            container.close()
        except Exception:
            pass

    if total == 0:
        raise AudioDecodeError("The recording contained no audio samples.")
    if total / SAMPLE_RATE > MAX_AUDIO_SECONDS + 0.25:
        raise AudioTooLong("The recording is longer than 15 seconds.")
    return np.ascontiguousarray(np.concatenate(chunks), dtype=np.float32)


class LocalTranscriber:
    """Load faster-whisper from a local directory and transcribe in memory."""

    def __init__(self, model_dir: Path):
        self.model_dir = model_dir
        self.state = "loading"
        self.detail = "Loading the local faster-whisper model on CPU…"
        self._model: Any = None
        self._transcribe_lock = threading.Lock()
        self._loader: threading.Thread | None = None

    def start(self) -> None:
        self._loader = threading.Thread(target=self._load, name="memento-model-loader", daemon=True)
        self._loader.start()

    def _load(self) -> None:
        try:
            if not self.model_dir.is_dir() or not (self.model_dir / "model.bin").is_file():
                self.state = "unavailable"
                self.detail = (
                    "The local model directory is missing or incomplete. Pass a directory "
                    "containing model.bin with --model-dir."
                )
                return
            from faster_whisper import WhisperModel

            self._model = WhisperModel(
                str(self.model_dir),
                device="cpu",
                compute_type="int8",
                local_files_only=True,
            )
            self.state = "ready"
            self.detail = "Local faster-whisper base is ready on CPU. Audio is processed in memory only."
        except ImportError:
            self.state = "unavailable"
            self.detail = "Local transcription dependencies are missing. Install requirements-voice.txt."
        except Exception:
            self.state = "unavailable"
            self.detail = "The local model could not be loaded. Check --model-dir and the faster-whisper installation."

    def status(self) -> dict[str, str]:
        return {"state": self.state, "detail": self.detail}

    def transcribe(self, audio: Any) -> str:
        if self.state != "ready" or self._model is None:
            raise ModelUnavailable
        if not self._transcribe_lock.acquire(blocking=False):
            raise Busy
        try:
            segments, _info = self._model.transcribe(
                audio,
                language="en",
                task="transcribe",
                beam_size=1,
                temperature=0.0,
                condition_on_previous_text=False,
                without_timestamps=True,
                vad_filter=False,
            )
            text = " ".join(segment.text.strip() for segment in segments if segment.text.strip()).strip()
            return text[:MAX_TRANSCRIPT_CHARS]
        finally:
            self._transcribe_lock.release()


class MementoVoiceServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, port: int, dist_dir: Path, transcriber: LocalTranscriber):
        super().__init__(("127.0.0.1", port), VoiceHandler)
        self.dist_dir = dist_dir
        self.transcriber = transcriber


class VoiceHandler(BaseHTTPRequestHandler):
    server: MementoVoiceServer
    server_version = "MementoLocalVoice/1.0"
    sys_version = ""

    def log_message(self, format: str, *args: Any) -> None:
        # Deliberately no request/body/transcript logging.
        return

    @property
    def allowed_hosts(self) -> set[str]:
        return {
            f"127.0.0.1:{self.server.server_port}",
            f"localhost:{self.server.server_port}",
        }

    @property
    def allowed_origins(self) -> set[str]:
        return {f"http://{host}" for host in self.allowed_hosts}

    def _host_is_local(self) -> bool:
        return self.headers.get("Host", "").lower() in self.allowed_hosts

    def _origin_is_local(self) -> bool:
        return self.headers.get("Origin", "").lower() in self.allowed_origins

    def _send_json(self, status: int, payload: dict[str, Any], *, head: bool = False) -> None:
        body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.end_headers()
        if not head:
            self.wfile.write(body)

    def _send_text(self, status: int, text: str, *, head: bool = False) -> None:
        body = text.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        if not head:
            self.wfile.write(body)

    def do_HEAD(self) -> None:  # noqa: N802
        if not self._host_is_local():
            self._send_text(403, "Forbidden", head=True)
            return
        self._serve_static(head=True)

    def do_GET(self) -> None:  # noqa: N802
        if not self._host_is_local():
            self._send_text(403, "Forbidden")
            return
        path = urlsplit(self.path).path
        if path == "/api/voice/status":
            self._send_json(200, self.server.transcriber.status())
            return
        if path.startswith("/api/"):
            self._send_json(404, {"error": "Not found."})
            return
        self._serve_static()

    def do_POST(self) -> None:  # noqa: N802
        if not self._host_is_local():
            self._send_text(403, "Forbidden")
            return
        path = urlsplit(self.path).path
        if path != "/api/voice/transcribe":
            self._send_json(404, {"error": "Not found."})
            return
        if not self._origin_is_local():
            self._send_json(403, {"error": "Only the local Memento origin may use this endpoint."})
            return
        if self.headers.get("X-Memento-Voice", "") != "1":
            self._send_json(403, {"error": "The local voice request header is missing."})
            return

        content_type = self.headers.get("Content-Type", "").split(";", 1)[0].strip().lower()
        if content_type != "audio/webm":
            self._send_json(415, {"error": "Only WebM/Opus audio is accepted."})
            return
        length_header = self.headers.get("Content-Length")
        if length_header is None:
            self._send_json(411, {"error": "A bounded Content-Length is required."})
            return
        try:
            length = int(length_header)
        except ValueError:
            self._send_json(400, {"error": "Invalid Content-Length."})
            return
        if length <= 0:
            self._send_json(400, {"error": "The recording was empty."})
            return
        if length > MAX_AUDIO_BYTES:
            self._send_json(413, {"error": "The recording is too large."})
            return

        body: bytes | None = None
        try:
            self.connection.settimeout(20.0)
            body = self.rfile.read(length)
            if len(body) != length:
                self._send_json(400, {"error": "The request body was incomplete."})
                return
            audio = decode_webm_opus(body)
            text = self.server.transcriber.transcribe(audio)
            if not text:
                self._send_json(422, {"error": "No speech was recognized."})
                return
            self._send_json(
                200,
                {
                    "text": text,
                    "durationSeconds": round(len(audio) / SAMPLE_RATE, 2),
                    "model": "faster-whisper-base",
                },
            )
        except AudioTooLong:
            self._send_json(422, {"error": "The recording is longer than 15 seconds."})
        except AudioDecodeError:
            self._send_json(422, {"error": "The recording could not be decoded as WebM/Opus."})
        except Busy:
            self._send_json(429, {"error": "The local transcriber is busy."})
        except ModelUnavailable:
            self._send_json(503, {"error": "The local transcription model is not ready."})
        except Exception:
            # Never include exception text: it could contain a local path or input detail.
            self._send_json(500, {"error": "Local transcription failed."})
        finally:
            body = None
            del body

    def _serve_static(self, *, head: bool = False) -> None:
        raw_path = urlsplit(self.path).path
        try:
            pathname = unquote(raw_path)
        except Exception:
            self._send_text(400, "Bad request", head=head)
            return

        requested = (self.server.dist_dir / pathname.lstrip("/")).resolve()
        try:
            requested.relative_to(self.server.dist_dir.resolve())
        except ValueError:
            self._send_text(403, "Forbidden", head=head)
            return

        file_path = requested
        if file_path.is_dir():
            file_path = file_path / "index.html"
        if not file_path.is_file():
            # SPA fallback only for extensionless routes; never return HTML for assets.
            if file_path.suffix:
                self._send_text(404, "Not found", head=head)
                return
            file_path = self.server.dist_dir / "index.html"

        try:
            body = file_path.read_bytes()
        except OSError:
            self._send_text(404, "Not found", head=head)
            return

        content_type = {
            ".html": "text/html; charset=utf-8",
            ".js": "text/javascript; charset=utf-8",
            ".css": "text/css; charset=utf-8",
            ".svg": "image/svg+xml",
            ".png": "image/png",
            ".webp": "image/webp",
            ".json": "application/json; charset=utf-8",
            ".ico": "image/x-icon",
        }.get(file_path.suffix.lower(), "application/octet-stream")
        cache = "no-store" if file_path.name == "index.html" else "public, max-age=31536000, immutable"

        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.send_header("Content-Security-Policy", CSP)
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Cross-Origin-Opener-Policy", "same-origin")
        # Camera and microphone are allowed for this same origin only. The app
        # requests neither until the user taps the corresponding opt-in control.
        self.send_header("Permissions-Policy", "camera=(self), microphone=(self), geolocation=()")
        self.end_headers()
        if not head:
            self.wfile.write(body)


def main() -> int:
    parser = argparse.ArgumentParser(description="Memento local app and voice runner")
    parser.add_argument("--model-dir", required=True, help="Existing faster-whisper-base model directory")
    parser.add_argument("--port", type=int, default=8080, help="Loopback port (default: 8080)")
    args = parser.parse_args()
    if not 1 <= args.port <= 65535:
        parser.error("--port must be between 1 and 65535")

    dist_dir = Path(__file__).resolve().parent / "dist"
    if not (dist_dir / "index.html").is_file():
        print("Missing dist/index.html. Build the app or extract the standalone archive first.")
        return 1

    transcriber = LocalTranscriber(Path(args.model_dir).expanduser().resolve())
    server = MementoVoiceServer(args.port, dist_dir, transcriber)
    transcriber.start()
    print(f"Memento local demo: http://127.0.0.1:{args.port}")
    print("Voice audio goes only to this loopback process; memories stay in the browser.")
    print("No audio or transcript is logged or saved. Press Ctrl+C to stop.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping.")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
