#!/usr/bin/env python3
"""A tiny stand-in for a Subsonic server, for testing on an emulator. Test data only.

Usage: fake_subsonic.py <audio.flac> <port>
"""
import hashlib
import json
import struct
import sys
import threading
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

AUDIO = open(sys.argv[1], "rb").read()
PORT = int(sys.argv[2])
BROKEN_ID = "broken"  # its stream is a 404, to exercise skip-on-error


def song(song_id, title, artist):
    return {"id": song_id, "title": title, "artist": artist, "duration": 60, "suffix": "flac", "coverArt": song_id}


SONGS = [song(f"s{i:02d}", f"Zzqx Song {i:02d}", f"Zzqx Band {i % 7}") for i in range(1, 40)]
SONGS.insert(2, song(BROKEN_ID, "Zzqx Broken", "Zzqx Band 8"))

_covers = {}
_lock = threading.Lock()


def cover(seed, size=544):
    """A distinct striped gradient per seed, as PNG."""
    with _lock:
        if seed in _covers:
            return _covers[seed]
    h = hashlib.sha1(seed.encode()).digest()

    def row(phase):
        out = bytearray()
        for x in range(size):
            t = x / size
            shade = 40 if ((x // 34) + phase) % 2 else 0
            out += bytes(min(255, int(h[i] * (1 - t) + h[i + 3] * t) + shade) for i in range(3))
        return bytes(out)

    rows = [row(0), row(1)]
    raw = b"".join(b"\x00" + rows[(y // 34) % 2] for y in range(size))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b""))
    with _lock:
        _covers[seed] = png
    return png


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send_body(self, data, content_type):
        start, end, status = 0, len(data) - 1, 200
        requested = self.headers.get("Range", "")
        if requested.startswith("bytes="):
            first, _, last = requested[6:].partition("-")
            if first:
                start, status = int(first), 206
                if last:
                    end = min(int(last), end)
        if start > end:
            self.send_response(416)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        body = data[start:end + 1]
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(len(body)))
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass  # the player closes connections when it seeks or skips

    def send_json(self, payload):
        body = {"status": "ok", "version": "1.16.1", **payload}
        self.send_body(json.dumps({"subsonic-response": body}).encode(), "application/json")

    def do_GET(self):
        url = urlparse(self.path)
        query = {k: v[0] for k, v in parse_qs(url.query).items()}
        name = url.path.rsplit("/", 1)[-1]
        if name == "ping.view":
            self.send_json({})
        elif name == "search3.view":
            needle = query.get("query", "").lower()
            found = [s for s in SONGS if needle in s["title"].lower() or needle in s["artist"].lower()]
            self.send_json({"searchResult3": {"song": found[: int(query.get("songCount", "20"))]}})
        elif name == "getCoverArt.view":
            self.send_body(cover(query.get("id", "x")), "image/png")
        elif name == "stream.view" and query.get("id") != BROKEN_ID:
            self.send_body(AUDIO, "audio/flac")
        else:
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()


if __name__ == "__main__":
    for i in range(1, 61):
        cover(f"h{i:02d}")
    print("fake Subsonic ready", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
