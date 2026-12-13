"""Single-worker, memory-only transcription for the private Compose network."""

from http.server import BaseHTTPRequestHandler, HTTPServer
from io import BytesIO
from pathlib import Path

import av
import numpy as np
from faster_whisper import WhisperModel

MAX_BYTES = 2 * 1024 * 1024
RATE = 16000


def decode(data):
    # Bound the decoded duration even when the compressed upload is small.
    samples = np.empty(60 * RATE, dtype=np.float32)
    offset = 0
    resampler = av.AudioResampler(format="fltp", layout="mono", rate=RATE)
    with av.open(BytesIO(data), options={"protocol_whitelist": "pipe"}) as container:
        if container.format.name not in ("matroska,webm", "mov,mp4,m4a,3gp,3g2,mj2", "ogg", "wav", "mp3"):
            raise ValueError("Unsupported audio")
        for frame in container.decode(audio=0):
            frame.pts = None
            for converted in resampler.resample(frame):
                end = offset + converted.samples
                if end > len(samples):
                    raise ValueError("Audio too long")
                samples[offset:end] = converted.to_ndarray()[0]
                offset = end
    if not offset:
        raise ValueError("Empty audio")
    return samples[:offset]


class Transcribe(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        if self.path != "/transcribe":
            return self.send_error(404)
        try:
            length = int(self.headers.get("Content-Length", 0))
            if not 0 < length <= MAX_BYTES:
                return self.send_error(413)
            samples = decode(self.rfile.read(length))
        except Exception:
            return self.send_error(400)
        try:
            segments, _ = self.server.model.transcribe(
                samples, language="zh", vad_filter=True, beam_size=5,
                initial_prompt="以下是简体中文的日常消费记录，金额用阿拉伯数字。",
                condition_on_previous_text=False)
            text = "".join(s.text for s in segments).strip().encode("utf-8")
        except Exception:
            return self.send_error(503)
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text)


if __name__ == "__main__":
    if not Path("/model/tokenizer.json").is_file():
        raise SystemExit("Mount a complete faster-whisper model at /model")
    with HTTPServer(("0.0.0.0", 8080), Transcribe) as server:
        server.model = WhisperModel("/model", device="cpu", compute_type="int8",
                                    local_files_only=True)
        server.serve_forever()
