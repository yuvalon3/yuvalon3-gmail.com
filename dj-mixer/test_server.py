"""Tests for the DJ Mixer server (no network: yt-dlp is replaced by a fake)."""
import json
import os

import pytest

import server


@pytest.mark.parametrize(
    "text,vid",
    [
        ("dQw4w9WgXcQ", "dQw4w9WgXcQ"),
        ("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RD", "dQw4w9WgXcQ"),
        ("https://music.youtube.com/watch?v=dQw4w9WgXcQ&feature=share", "dQw4w9WgXcQ"),
        ("youtu.be/dQw4w9WgXcQ?si=abc", "dQw4w9WgXcQ"),
        ("https://m.youtube.com/shorts/dQw4w9WgXcQ", "dQw4w9WgXcQ"),
        ("https://example.com/watch?v=dQw4w9WgXcQ", None),
        ("hello world", None),
        ("", None),
    ],
)
def test_extract_video_id(text, vid):
    assert server.extract_video_id(text) == vid


class FakeYDL:
    calls = 0

    def __init__(self, opts):
        self.opts = opts

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def extract_info(self, url, download=False):
        FakeYDL.calls += 1
        if url.startswith("ytsearch"):
            return {"entries": [{"id": "dQw4w9WgXcQ", "title": "Song", "channel": "Artist", "duration": 213},
                                {"id": "bad", "title": "skip me"}]}
        vid = url.rsplit("=", 1)[1]
        path = self.opts["outtmpl"].replace("%(id)s", vid).replace("%(ext)s", "m4a")
        with open(path, "wb") as f:
            f.write(b"audio")
        return {"id": vid, "title": "שיר בדיקה", "uploader": "Artist", "duration": 200}


@pytest.fixture
def fake(monkeypatch, tmp_path):
    monkeypatch.setattr(server, "CACHE_DIR", str(tmp_path))
    monkeypatch.setattr(server, "_ydl", lambda opts: FakeYDL({**opts}))
    FakeYDL.calls = 0
    return tmp_path


def test_load_downloads_once_and_caches(fake):
    first = server.load_audio("dQw4w9WgXcQ")
    assert first["title"] == "שיר בדיקה"
    assert first["url"] == "/cache/dQw4w9WgXcQ.m4a"
    assert os.path.exists(fake / "dQw4w9WgXcQ.m4a")
    assert json.loads((fake / "dQw4w9WgXcQ.json").read_text(encoding="utf-8"))["file"] == "dQw4w9WgXcQ.m4a"
    again = server.load_audio("dQw4w9WgXcQ")
    assert again == first
    assert FakeYDL.calls == 1


def test_search_filters_bad_ids(fake):
    res = server.search("anything")
    assert [r["id"] for r in res] == ["dQw4w9WgXcQ"]
    assert res[0]["thumb"].endswith("/dQw4w9WgXcQ/mqdefault.jpg")


# ---------------------------------------------------------------- security
import http.client
import threading
from http.server import ThreadingHTTPServer


def test_rejects_live_streams_and_very_long_videos():
    assert server._reject_unsuitable({"is_live": True})
    assert server._reject_unsuitable({"live_status": "is_upcoming"})
    assert server._reject_unsuitable({"duration": server.MAX_DURATION + 1})
    assert server._reject_unsuitable({"duration": 240}) is None


@pytest.fixture
def web(monkeypatch, tmp_path):
    monkeypatch.setattr(server, "CACHE_DIR", str(tmp_path))
    (tmp_path / "AAAAAAAAAAA.m4a").write_bytes(b"audio")
    (tmp_path / "AAAAAAAAAAA.json").write_text("{}")
    srv = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()

    def get(path, headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", srv.server_address[1], timeout=5)
        conn.request("GET", path, headers={"Host": "localhost", **(headers or {})})
        r = conn.getresponse()
        return r.status, r.getheader("Set-Cookie"), r.getheader("Location"), r.read()

    yield get
    srv.shutdown()


@pytest.mark.parametrize("path", ["/cache/", "/cache/..", "/cache/../server.py", "/cache/%2e%2e",
                                  "/cache/AAAAAAAAAAA.json", "/cache/a%00b", "/a%00b", "/js/", "/../server.py"])
def test_no_listing_traversal_or_crash(web, path):
    assert web(path)[0] == 404


def test_serves_app_and_cached_audio(web):
    assert web("/")[0] == 200
    assert web("/cache/AAAAAAAAAAA.m4a")[3] == b"audio"


def test_foreign_host_header_is_refused(web):
    assert web("/api/health", {"Host": "evil.example:8000"})[0] == 403


def test_overlong_search_is_refused(web):
    assert web("/api/search?q=" + "a" * 5000)[0] == 400


def test_lan_clients_need_the_token(web, monkeypatch):
    monkeypatch.setattr(server, "LAN_TOKEN", "s3cret-token-value")
    monkeypatch.setattr(server, "LAN_URL", "http://192.168.1.5:8000/?k=s3cret-token-value")
    monkeypatch.setattr(server.Handler, "_is_local_client", lambda self: False)
    assert web("/")[0] == 403
    assert web("/api/load?url=dQw4w9WgXcQ")[0] == 403
    assert web("/?k=wrong")[0] == 403
    assert web("/", {"Cookie": "djk=wrong"})[0] == 403
    status, cookie, location, _ = web("/?k=s3cret-token-value")
    assert status == 303 and location == "/" and "djk=s3cret-token-value" in cookie and "HttpOnly" in cookie
    assert web("/", {"Cookie": "djk=s3cret-token-value"})[0] == 200
    # a phone must not be able to read the secret link back
    body = web("/api/health", {"Cookie": "djk=s3cret-token-value"})[3]
    assert json.loads(body)["lan_url"] is None
    assert web("/api/qr", {"Cookie": "djk=s3cret-token-value"})[0] == 404
