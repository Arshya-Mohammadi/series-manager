import asyncio
import os
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import httpx
import pytest
import pytest_asyncio
from fastapi.testclient import TestClient
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.api.dependencies import get_download_engine
from app.api.routes import settings as settings_route
from app.core.config import settings
from app.core.database import Base, get_db
from app.core.events import event_bus
from app.downloader.engine import DownloadEngine
from app.main import app


class _MediaTestServer:
    def __init__(self, video_payload: bytes, poster_payload: bytes) -> None:
        self.video_payload = video_payload
        self.poster_payload = poster_payload
        ref = self

        class Handler(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, format, *args):
                return

            def do_HEAD(self):
                if self.path == "/poster.jpg":
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(ref.poster_payload)))
                    self.end_headers()
                    return
                self.send_response(200)
                self.send_header("Content-Length", str(len(ref.video_payload)))
                self.send_header("Accept-Ranges", "bytes")
                self.end_headers()

            def do_GET(self):
                if self.path == "/poster.jpg":
                    self.send_response(200)
                    self.send_header("Content-Type", "image/jpeg")
                    self.send_header("Content-Length", str(len(ref.poster_payload)))
                    self.end_headers()
                    self.wfile.write(ref.poster_payload)
                    return

                range_header = self.headers.get("Range")
                if range_header:
                    match = re.match(r"bytes=(\d+)-(\d*)", range_header)
                    if match:
                        start = int(match.group(1))
                        end = (
                            int(match.group(2))
                            if match.group(2)
                            else len(ref.video_payload) - 1
                        )
                        end = min(end, len(ref.video_payload) - 1)
                        chunk = ref.video_payload[start : end + 1]
                        self.send_response(206)
                        self.send_header("Accept-Ranges", "bytes")
                        self.send_header(
                            "Content-Range",
                            f"bytes {start}-{end}/{len(ref.video_payload)}",
                        )
                        self.send_header("Content-Length", str(len(chunk)))
                        self.end_headers()
                        self.wfile.write(chunk)
                        return

                self.send_response(200)
                self.send_header("Content-Length", str(len(ref.video_payload)))
                self.end_headers()
                self.wfile.write(ref.video_payload)

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.httpd.server_address[1]
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    @property
    def base_url(self) -> str:
        return f"http://127.0.0.1:{self.port}"

    def start(self) -> None:
        self.thread.start()

    def stop(self) -> None:
        self.httpd.shutdown()
        self.httpd.server_close()


@pytest.fixture
def media_server():
    srv = _MediaTestServer(os.urandom(32 * 1024), b"\xff\xd8\xff\xe0FAKEJPEG")
    srv.start()
    yield srv
    srv.stop()


@pytest_asyncio.fixture
async def test_app_env(tmp_path: Path, monkeypatch: pytest.MonkeyPatch):
    db_file = tmp_path / "api_test.db"
    engine = create_async_engine(f"sqlite+aiosqlite:///{db_file}", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    factory = async_sessionmaker(bind=engine, class_=AsyncSession, expire_on_commit=False)
    dl_engine = DownloadEngine(factory, event_bus, max_concurrent=2)

    monkeypatch.setattr(settings, "download_dir", tmp_path / "downloads")
    monkeypatch.setattr(settings, "poster_cache_dir", tmp_path / "posters")
    monkeypatch.setattr(settings, "max_concurrent_downloads", 3)
    monkeypatch.setattr(settings, "default_segments", 4)
    monkeypatch.setattr(settings_route, "_ENV_PATH", tmp_path / ".env")

    async def override_get_db():
        async with factory() as session:
            yield session

    def override_get_engine():
        return dl_engine

    app.dependency_overrides[get_db] = override_get_db
    app.dependency_overrides[get_download_engine] = override_get_engine
    try:
        yield factory, dl_engine, tmp_path
    finally:
        await dl_engine.shutdown()
        app.dependency_overrides.clear()
        await engine.dispose()


@pytest.mark.asyncio
async def test_library_poster_cache_and_enqueue_episodes_flow(
    media_server: _MediaTestServer,
    test_app_env,
):
    _, _, tmp_path = test_app_env

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as client:
        health = await client.get("/health")
        assert health.status_code == 200
        assert health.json()["status"] == "ok"

        # 1. Add series with poster URL -> caches poster locally
        lib_res = await client.post(
            "/api/library",
            json={
                "title": "Test Anime",
                "media_type": "series",
                "category": "anime",
                "tmdb_id": 999999,
                "season_number": 1,
                "poster_url": f"{media_server.base_url}/poster.jpg",
                "episodes": [
                    {
                        "episode_number": 1,
                        "title": "Pilot",
                        "download_url": f"{media_server.base_url}/Test.Anime.S01E01.mkv",
                    },
                    {
                        "episode_number": 2,
                        "title": "Next",
                        "download_url": f"{media_server.base_url}/Test.Anime.S01E02.mkv",
                    },
                ],
            },
        )
        assert lib_res.status_code == 201, lib_res.text
        item = lib_res.json()
        assert item["poster_local_path"] is not None

        # 2. Offline poster endpoint serves cached bytes
        poster_res = await client.get(f"/api/library/{item['id']}/poster")
        assert poster_res.status_code == 200
        assert poster_res.content == media_server.poster_payload

        # 3. Enqueue both episodes
        enq_res = await client.post(
            "/api/downloads/enqueue-episodes",
            json={"media_item_id": item["id"]},
        )
        assert enq_res.status_code == 201, enq_res.text
        tasks = enq_res.json()
        assert len(tasks) == 2

        # Duplicate enqueue skips already active/downloaded tasks
        dup_res = await client.post(
            "/api/downloads/enqueue-episodes",
            json={"media_item_id": item["id"]},
        )
        assert dup_res.status_code == 201
        assert dup_res.json() == []

        # 4. Wait for both downloads to complete
        deadline = time.monotonic() + 10.0
        while time.monotonic() < deadline:
            dl_list = (await client.get("/api/downloads")).json()
            if all(t["status"] == "completed" for t in dl_list):
                break
            await asyncio.sleep(0.05)

        dl_list = (await client.get("/api/downloads")).json()
        assert len(dl_list) == 2
        assert all(t["status"] == "completed" for t in dl_list)
        assert all(t["progress_percent"] == 100.0 for t in dl_list)

        # 5. Organized folder structure & episode DB status updated
        expected_ep1 = tmp_path / "downloads" / "Anime" / "Test Anime" / "Season 01" / "Test.Anime.S01E01.mkv"
        assert expected_ep1.exists()
        assert expected_ep1.read_bytes() == media_server.video_payload

        updated_item = (await client.get(f"/api/library/{item['id']}")).json()
        assert all(ep["is_downloaded"] is True for ep in updated_item["episodes"])

        # 6. Category update
        cat_res = await client.patch(
            f"/api/library/{item['id']}/category",
            json={"category": "animation"},
        )
        assert cat_res.status_code == 200
        assert cat_res.json()["category"] == "animation"

        # 7. Settings read & update persisted to temp .env
        patch_res = await client.patch(
            "/api/settings",
            json={"max_concurrent_downloads": 5, "default_segments": 6},
        )
        assert patch_res.status_code == 200
        assert patch_res.json()["max_concurrent_downloads"] == 5
        assert patch_res.json()["default_segments"] == 6
        assert (tmp_path / ".env").exists()


def test_websocket_streams_event_bus():
    with TestClient(app) as client:
        with client.websocket_connect("/ws/downloads") as ws:
            event_bus.publish({"type": "download.progress", "task_id": 42, "progress_percent": 50.0})
            data = ws.receive_json()
            assert data["type"] == "download.progress"
            assert data["task_id"] == 42
