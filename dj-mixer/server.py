#!/usr/bin/env python3
"""DJ Mixer local server.

Serves the web app and fetches audio from YouTube / YouTube Music with yt-dlp,
so the browser gets the real audio: waveform, BPM detection, EQ and sync all
run on it.

Run:  python server.py            (opens http://localhost:8000)
      python server.py --lan      (also reachable from a phone on the same Wi-Fi)
      python server.py --port 9000 --no-browser
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import ipaddress
import re
import secrets
import socket
import sys
import threading
import urllib.parse
import webbrowser
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

ROOT = os.path.dirname(os.path.abspath(__file__))
STATIC_DIR = os.path.join(ROOT, "static")
CACHE_DIR = os.path.join(ROOT, "cache")

VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
TOKEN_PATH = os.path.join(ROOT, ".lan-token")
MAX_DURATION = 30 * 60  # seconds; longer audio would exhaust the browser's memory once decoded
MAX_QUERY = 200

LAN_URL: str | None = None  # set in main() when --lan is used
LAN_TOKEN: str | None = None  # devices other than this computer must present it
ALLOWED_HOSTS = {"localhost", "127.0.0.1", "::1"}  # extended with the LAN address; blocks DNS rebinding
_locks: dict[str, threading.Lock] = {}
_locks_guard = threading.Lock()


def extract_video_id(text: str) -> str | None:
    """Accept a bare id or any youtube.com / music.youtube.com / youtu.be link."""
    text = (text or "").strip()
    if VIDEO_ID_RE.match(text):
        return text
    try:
        u = urllib.parse.urlparse(text if "://" in text else "https://" + text)
    except ValueError:
        return None
    host = (u.hostname or "").lower()
    if host.endswith("youtu.be"):
        cand = u.path.strip("/").split("/")[0]
        return cand if VIDEO_ID_RE.match(cand) else None
    if "youtube.com" in host:
        qs = urllib.parse.parse_qs(u.query)
        if "v" in qs and VIDEO_ID_RE.match(qs["v"][0]):
            return qs["v"][0]
        parts = [p for p in u.path.split("/") if p]
        if len(parts) >= 2 and parts[0] in ("shorts", "embed", "live", "v"):
            return parts[1] if VIDEO_ID_RE.match(parts[1]) else None
    return None


def _lock_for(key: str) -> threading.Lock:
    with _locks_guard:
        return _locks.setdefault(key, threading.Lock())


def _ydl(opts: dict):
    from yt_dlp import YoutubeDL  # imported lazily so the UI still works without it

    base = {"quiet": True, "no_warnings": True, "noplaylist": True}
    base.update(opts)
    return YoutubeDL(base)


def load_token() -> str:
    """A stable secret for phones, so a home-screen bookmark keeps working across restarts."""
    try:
        with open(TOKEN_PATH, encoding="utf-8") as f:
            tok = f.read().strip()
        if len(tok) >= 16:
            return tok
    except OSError:
        pass
    tok = secrets.token_urlsafe(16)
    with open(TOKEN_PATH, "w", encoding="utf-8") as f:
        f.write(tok)
    return tok


def _reject_unsuitable(info: dict, *, incomplete: bool = False) -> str | None:
    """yt-dlp match_filter: skip live streams (never finish) and very long videos."""
    if info.get("is_live") or info.get("live_status") in ("is_live", "is_upcoming"):
        return "שידור חי לא נתמך. בחרו שיר רגיל"
    dur = info.get("duration")
    if dur and dur > MAX_DURATION:
        return f"השיר ארוך מדי ({int(dur // 60)} דקות). המקסימום הוא {MAX_DURATION // 60} דקות"
    return None


def search(query: str, limit: int = 12) -> list[dict]:
    with _ydl({"extract_flat": "in_playlist", "skip_download": True}) as ydl:
        info = ydl.extract_info(f"ytsearch{limit}:{query}", download=False)
    results = []
    for e in info.get("entries") or []:
        vid = e.get("id")
        if not vid or not VIDEO_ID_RE.match(vid):
            continue
        results.append(
            {
                "id": vid,
                "title": e.get("title") or vid,
                "channel": e.get("channel") or e.get("uploader") or "",
                "duration": e.get("duration"),
                "thumb": f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg",
            }
        )
    return results


def load_audio(video_id: str) -> dict:
    """Download the audio track once into cache/ and return where to fetch it."""
    os.makedirs(CACHE_DIR, exist_ok=True)
    meta_path = os.path.join(CACHE_DIR, f"{video_id}.json")
    with _lock_for(video_id):
        if os.path.exists(meta_path):
            with open(meta_path, encoding="utf-8") as f:
                meta = json.load(f)
            if os.path.exists(os.path.join(CACHE_DIR, meta["file"])):
                return _public(meta)
        opts = {
            # m4a/AAC decodes in every browser (Safari included); opus as a fallback.
            "format": "bestaudio[ext=m4a]/bestaudio[acodec^=opus]/bestaudio",
            "outtmpl": os.path.join(CACHE_DIR, "%(id)s.%(ext)s"),
            "match_filter": _reject_unsuitable,
        }
        with _ydl(opts) as ydl:
            info = ydl.extract_info(f"https://www.youtube.com/watch?v={video_id}", download=True)
        reason = _reject_unsuitable(info or {})
        if reason:
            raise ValueError(reason)
        files = [p for p in glob.glob(os.path.join(CACHE_DIR, f"{video_id}.*")) if not p.endswith((".json", ".part"))]
        if not files:
            raise RuntimeError("ההורדה לא הצליחה")
        meta = {
            "id": video_id,
            "title": info.get("title") or video_id,
            "channel": info.get("channel") or info.get("uploader") or "",
            "duration": info.get("duration"),
            "file": os.path.basename(files[0]),
        }
        with open(meta_path, "w", encoding="utf-8") as f:
            json.dump(meta, f, ensure_ascii=False)
        return _public(meta)


def lan_ip() -> str | None:
    """The address other devices on the local network can reach us at."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))  # no packet is sent for UDP connect
            return s.getsockname()[0]
    except OSError:
        return None


def qr_svg(text: str) -> bytes | None:
    try:
        import io

        import qrcode
        import qrcode.image.svg
    except ImportError:
        return None
    buf = io.BytesIO()
    qrcode.make(text, image_factory=qrcode.image.svg.SvgPathImage, border=2).save(buf)
    return buf.getvalue()


def print_qr(text: str) -> None:
    try:
        import qrcode

        q = qrcode.QRCode(border=1)
        q.add_data(text)
        q.print_ascii(invert=True)
    except Exception:  # missing package or a console that can't draw the blocks
        pass


def _public(meta: dict) -> dict:
    out = dict(meta)
    out["url"] = "/cache/" + urllib.parse.quote(meta["file"])
    return out


class Handler(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=STATIC_DIR, **kwargs)

    def log_message(self, fmt, *args):  # keep the console quiet except for errors
        if args and str(args[1] if len(args) > 1 else "").startswith(("4", "5")):
            super().log_message(fmt, *args)

    def translate_path(self, path):
        clean = urllib.parse.unquote(urllib.parse.urlparse(path).path)
        if clean.startswith("/cache/"):
            name = os.path.basename(clean)
            # only plain cached audio files; never "..", dotfiles or the folder itself
            if not name or name.startswith(".") or name.endswith(".json"):
                return os.path.join(CACHE_DIR, ".missing")
            return os.path.join(CACHE_DIR, name)
        return super().translate_path(path)

    def send_head(self):
        try:
            return super().send_head()
        except ValueError:  # e.g. an embedded null byte in the path
            self.send_error(404)
            return None

    def list_directory(self, path):  # never expose folder contents
        self.send_error(404)
        return None

    # ---- access control -------------------------------------------------
    def _host_ok(self) -> bool:
        host = (self.headers.get("Host") or "").strip().lower()
        if host.startswith("["):
            host = host[1:].split("]")[0]
        else:
            host = host.rsplit(":", 1)[0]
        return host in ALLOWED_HOSTS

    def _is_local_client(self) -> bool:
        try:
            return ipaddress.ip_address(self.client_address[0]).is_loopback
        except ValueError:
            return False

    def _cookie_token(self) -> str | None:
        for part in (self.headers.get("Cookie") or "").split(";"):
            k, _, v = part.strip().partition("=")
            if k == "djk":
                return v
        return None

    def _authorize(self) -> bool:
        """True to continue; otherwise a response was already sent."""
        if not self._host_ok():
            self.send_error(403, "Host not allowed")
            return False
        if self._is_local_client():
            return True
        if not LAN_TOKEN:
            self.send_error(403)
            return False
        parsed = urllib.parse.urlparse(self.path)
        given = (urllib.parse.parse_qs(parsed.query).get("k") or [""])[0]
        if given and secrets.compare_digest(given, LAN_TOKEN):
            # remember the phone with a cookie and drop the secret from the address bar
            self.send_response(303)
            self.send_header("Set-Cookie", f"djk={LAN_TOKEN}; Path=/; Max-Age=31536000; SameSite=Lax; HttpOnly")
            self.send_header("Location", parsed.path or "/")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return False
        cookie = self._cookie_token()
        if cookie and secrets.compare_digest(cookie, LAN_TOKEN):
            return True
        body = "<!doctype html><meta charset=utf-8><body style='font:18px system-ui;background:#111;color:#eee;padding:24px' dir=rtl>" \
               "<h2>🔒 צריך לסרוק את קוד ה-QR</h2><p>פתחו את המיקסר דרך קוד ה-QR שמופיע בחלון השרת במחשב " \
               "(או בכפתור 📱 בממשק במחשב).</p>".encode("utf-8")
        self.send_response(403)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        return False

    def end_headers(self):
        self.send_header("Cache-Control", "no-cache")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Frame-Options", "DENY")
        SimpleHTTPRequestHandler.end_headers(self)

    def do_HEAD(self):
        if self._authorize():
            super().do_HEAD()

    def _json(self, status: int, payload) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if not self._authorize():
            return None
        parsed = urllib.parse.urlparse(self.path)
        if not parsed.path.startswith("/api/"):
            return super().do_GET()
        qs = urllib.parse.parse_qs(parsed.query)
        try:
            if parsed.path == "/api/health":
                try:
                    import yt_dlp  # noqa: F401

                    ok = True
                except ImportError:
                    ok = False
                # the phone link carries the secret: only hand it to this computer
                lan = LAN_URL if self._is_local_client() else None
                return self._json(200, {"ok": True, "youtube": ok, "lan_url": lan})
            if parsed.path == "/api/qr":
                svg = qr_svg(LAN_URL) if LAN_URL and self._is_local_client() else None
                if not svg:
                    return self._json(404, {"error": "no qr"})
                self.send_response(200)
                self.send_header("Content-Type", "image/svg+xml")
                self.send_header("Content-Length", str(len(svg)))
                self.end_headers()
                self.wfile.write(svg)
                return None
            if parsed.path == "/api/search":
                q = (qs.get("q") or [""])[0].strip()
                if not q:
                    return self._json(400, {"error": "חסר טקסט לחיפוש"})
                if len(q) > MAX_QUERY:
                    return self._json(400, {"error": "טקסט החיפוש ארוך מדי"})
                vid = extract_video_id(q)
                if vid:  # a pasted link: no need to search
                    return self._json(200, {"results": [{"id": vid, "title": q, "channel": "", "duration": None,
                                                         "thumb": f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg"}]})
                return self._json(200, {"results": search(q)})
            if parsed.path == "/api/load":
                vid = extract_video_id((qs.get("url") or [""])[0][:MAX_QUERY * 3])
                if not vid:
                    return self._json(400, {"error": "זה לא נראה כמו קישור של YouTube / YouTube Music"})
                return self._json(200, load_audio(vid))
            return self._json(404, {"error": "not found"})
        except ValueError as exc:  # our own refusals (live stream, too long)
            return self._json(400, {"error": str(exc)})
        except ImportError:
            return self._json(500, {"error": "yt-dlp לא מותקן. הריצו: pip install -U yt-dlp"})
        except Exception as exc:  # yt-dlp raises many kinds of errors
            msg = re.sub(r"\x1b\[[0-9;]*m", "", str(exc))
            return self._json(502, {"error": f"שגיאה מ-YouTube: {msg[:300]}"})


def main() -> None:
    ap = argparse.ArgumentParser(description="DJ Mixer server")
    ap.add_argument("--port", type=int, default=int(os.environ.get("PORT", 8000)))
    ap.add_argument("--host", default=None)
    ap.add_argument("--lan", action="store_true", help="allow phones/tablets on the same Wi-Fi to connect")
    ap.add_argument("--no-browser", action="store_true")
    args = ap.parse_args()
    global LAN_URL, LAN_TOKEN
    for stream in (sys.stdout, sys.stderr):  # Windows consoles default to a legacy code page
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    host = args.host or ("0.0.0.0" if args.lan else "127.0.0.1")
    server = ThreadingHTTPServer((host, args.port), Handler)
    url = f"http://localhost:{args.port}"
    print(f"🎧 DJ Mixer רץ בכתובת {url}  (Ctrl+C לעצירה)")
    if host == "0.0.0.0":
        ip = lan_ip()
        if ip:
            LAN_TOKEN = load_token()
            ALLOWED_HOSTS.add(ip)
            LAN_URL = f"http://{ip}:{args.port}/?k={LAN_TOKEN}"
            print(f"📱 בטלפון (באותה רשת Wi-Fi) פתחו: {LAN_URL}  או סרקו:")
            print_qr(LAN_URL)
            print("🔒 רק מכשירים שסורקים את הקוד (או מקבלים את הקישור) יכולים להתחבר.")
    if not args.no_browser:
        threading.Timer(0.8, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
