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
