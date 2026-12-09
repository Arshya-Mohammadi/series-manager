import asyncio
import hashlib
import os
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest
import pytest_asyncio
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine
from sqlalchemy.orm import selectinload

from app.core.database import Base
from app.core.events import EventBus
from app.downloader.engine import DownloadEngine
from app.downloader.retry import compute_backoff
from app.downloader.segment import calculate_byte_ranges
from app.models.download import DownloadStatus, DownloadTask, SegmentStatus
from app.models.media import Episode, MediaItem
from app.services.file_organizer import (
    build_media_target_path,
    build_temp_path,
    sanitize_filename,
)


def test_calculate_byte_ranges_even_and_odd():
    assert calculate_byte_ranges(10_000, 4) == [
        (0, 2499),
        (2500, 4999),
        (5000, 7499),
        (7500, 9999),
    ]
    assert calculate_byte_ranges(10_003, 4) == [
        (0, 2499),
        (2500, 4999),
        (5000, 7499),
        (7500, 10_002),
    ]
    assert calculate_byte_ranges(500, 4, min_segment_bytes=1024) == [(0, 499)]
    assert calculate_byte_ranges(0, 4) == []


def test_file_organizer_paths():
    assert sanitize_filename('Attack: on/Titan? "Final"') == "Attack_ on_Titan_ _Final_"
    base = Path("/media")
    series_path = build_media_target_path(
        base, "anime", "Attack: on Titan", "S01E01.mkv", "series", season_number=1
    )
    assert series_path == Path("/media/Anime/Attack_ on Titan/Season 01/S01E01.mkv")

    movie_path = build_media_target_path(
        base, "movie", "Inception", "Inception.mkv", "movie", year=2010
    )
    assert movie_path == Path("/media/Movies/Inception (2010)/Inception.mkv")
    assert build_temp_path(movie_path) == Path("/media/Movies/Inception (2010)/Inception.mkv.part")


def test_compute_backoff():
    assert compute_backoff(1, base_delay=1.0, max_delay=10.0) == 1.0
    assert compute_backoff(2, base_delay=1.0, max_delay=10.0) == 2.0
    assert compute_backoff(5, base_delay=1.0, max_delay=10.0) == 10.0


class _RangeTestServer:
    def __init__(self, payload: bytes) -> None:
        self.payload = payload
        self.slow_first_chunk = False
        self.chunk_sent_event = threading.Event()

        server_ref = self

        class Handler(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, format, *args):
                return

            def do_HEAD(self):
                if self.path == "/no-range":
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(server_ref.payload)))
                    self.end_headers()
                    return

                self.send_response(200)
                self.send_header("Content-Length", str(len(server_ref.payload)))
                self.send_header("Accept-Ranges", "bytes")
                self.end_headers()

            def do_GET(self):
                if self.path == "/no-range":
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(server_ref.payload)))
                    self.end_headers()
                    self.wfile.write(server_ref.payload)
                    return

                range_header = self.headers.get("Range")
                if range_header:
                    match = re.match(r"bytes=(\d+)-(\d*)", range_header)
                    if match:
                        start = int(match.group(1))
                        end = (
                            int(match.group(2))
                            if match.group(2)
                            else len(server_ref.payload) - 1
                        )
                        end = min(end, len(server_ref.payload) - 1)
                        chunk = server_ref.payload[start : end + 1]
                        self.send_response(206)
                        self.send_header("Accept-Ranges", "bytes")
                        self.send_header(
                            "Content-Range",
                            f"bytes {start}-{end}/{len(server_ref.payload)}",
                        )
                        self.send_header("Content-Length", str(len(chunk)))
                        self.end_headers()

                        if server_ref.slow_first_chunk:
                            step = max(1, len(chunk) // 16)
                            for idx in range(0, len(chunk), step):
                                try:
                                    self.wfile.write(chunk[idx : idx + step])
                                    self.wfile.flush()
                                except OSError:
                                    return
                                server_ref.chunk_sent_event.set()
                                time.sleep(0.08)
                        else:
                            self.wfile.write(chunk)
                        return

                self.send_response(200)
                self.send_header("Accept-Ranges", "bytes")
                self.send_header("Content-Length", str(len(server_ref.payload)))
                self.end_headers()
                self.wfile.write(server_ref.payload)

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
def range_server():
    payload = os.urandom(256 * 1024)  # 256 KB random binary payload
    srv = _RangeTestServer(payload)
    srv.start()
    yield srv
    srv.stop()


@pytest_asyncio.fixture
async def db_session_factory(tmp_path: Path):
    db_file = tmp_path / "test_downloads.db"
    engine = create_async_engine(f"sqlite+aiosqlite:///{db_file}", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    factory = async_sessionmaker(bind=engine, class_=AsyncSession, expire_on_commit=False)
    yield factory
    await engine.dispose()


async def _wait_for_status(
    factory: async_sessionmaker[AsyncSession],
    task_id: int,
    target_statuses: set[str],
    timeout: float = 10.0,
) -> DownloadTask:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        async with factory() as session:
            stmt = (
                select(DownloadTask)
                .options(selectinload(DownloadTask.segments))
                .where(DownloadTask.id == task_id)
            )
            task = (await session.execute(stmt)).scalar_one()
            if task.status in target_statuses:
                return task
        await asyncio.sleep(0.05)
    raise TimeoutError(f"Task {task_id} did not reach {target_statuses}")


@pytest.mark.asyncio
async def test_multi_segment_range_download_and_episode_update(
    range_server: _RangeTestServer,
    db_session_factory: async_sessionmaker[AsyncSession],
    tmp_path: Path,
):
    bus = EventBus()
    engine = DownloadEngine(db_session_factory, bus, max_concurrent=2)

    target = tmp_path / "Series" / "Show" / "Season 01" / "ep01.bin"
    temp = build_temp_path(target)

    async with db_session_factory() as session:
        media = MediaItem(title="Show", media_type="series", category="series")
        session.add(media)
        await session.flush()
        ep = Episode(
            media_item_id=media.id,
            season_number=1,
            episode_number=1,
            title="Pilot",
            download_url=f"{range_server.base_url}/file.bin",
        )
        session.add(ep)
        await session.flush()
        task = DownloadTask(
            media_item_id=media.id,
            episode_id=ep.id,
            url=f"{range_server.base_url}/file.bin",
            filename="ep01.bin",
            target_path=str(target),
            temp_path=str(temp),
            num_segments=4,
        )
        session.add(task)
        await session.commit()
        task_id = task.id
        ep_id = ep.id

    await engine.enqueue(task_id)
    finished = await _wait_for_status(db_session_factory, task_id, {DownloadStatus.COMPLETED})

    assert finished.supports_range is True
    assert finished.total_bytes == len(range_server.payload)
    assert finished.downloaded_bytes == len(range_server.payload)
    assert len(finished.segments) == 4
    assert all(s.status == SegmentStatus.COMPLETED for s in finished.segments)
    assert target.exists()
    assert not temp.exists()
    assert hashlib.sha256(target.read_bytes()).hexdigest() == hashlib.sha256(range_server.payload).hexdigest()

    async with db_session_factory() as session:
        ep_row = (await session.execute(select(Episode).where(Episode.id == ep_id))).scalar_one()
        assert ep_row.is_downloaded is True
        assert ep_row.file_path == str(target)
        assert ep_row.file_size == len(range_server.payload)


@pytest.mark.asyncio
async def test_pause_and_resume_preserves_integrity(
    range_server: _RangeTestServer,
    db_session_factory: async_sessionmaker[AsyncSession],
    tmp_path: Path,
):
    range_server.slow_first_chunk = True
    bus = EventBus()
    engine = DownloadEngine(db_session_factory, bus, max_concurrent=2)

    target = tmp_path / "paused_test.bin"
    temp = build_temp_path(target)

    async with db_session_factory() as session:
        task = DownloadTask(
            url=f"{range_server.base_url}/file.bin",
            filename="paused_test.bin",
            target_path=str(target),
            temp_path=str(temp),
            num_segments=4,
        )
        session.add(task)
        await session.commit()
        task_id = task.id

    async with bus.subscribe() as queue:
        await engine.enqueue(task_id)
        deadline = time.monotonic() + 5.0
        while time.monotonic() < deadline:
            ev = await asyncio.wait_for(queue.get(), timeout=2.0)
            if (
                ev.get("type") == "download.progress"
                and 0 < ev.get("downloaded_bytes", 0) < len(range_server.payload)
            ):
                break

    paused_ok = await engine.pause(task_id)
    assert paused_ok is True

    paused_task = await _wait_for_status(db_session_factory, task_id, {DownloadStatus.PAUSED})
    assert 0 < paused_task.downloaded_bytes < len(range_server.payload)
    assert temp.exists()
    assert not target.exists()

    # Resume at full speed
    range_server.slow_first_chunk = False
    resumed_ok = await engine.resume(task_id)
    assert resumed_ok is True

    completed = await _wait_for_status(db_session_factory, task_id, {DownloadStatus.COMPLETED})
    assert completed.downloaded_bytes == len(range_server.payload)
    assert target.read_bytes() == range_server.payload


@pytest.mark.asyncio
async def test_single_stream_fallback_without_range(
    range_server: _RangeTestServer,
    db_session_factory: async_sessionmaker[AsyncSession],
    tmp_path: Path,
):
    bus = EventBus()
    engine = DownloadEngine(db_session_factory, bus, max_concurrent=2)

    target = tmp_path / "no_range.bin"
    temp = build_temp_path(target)

    async with db_session_factory() as session:
        task = DownloadTask(
            url=f"{range_server.base_url}/no-range",
            filename="no_range.bin",
            target_path=str(target),
            temp_path=str(temp),
            num_segments=4,
        )
        session.add(task)
        await session.commit()
        task_id = task.id

    await engine.enqueue(task_id)
    completed = await _wait_for_status(db_session_factory, task_id, {DownloadStatus.COMPLETED})
    assert completed.supports_range is False
    assert len(completed.segments) == 0
    assert target.read_bytes() == range_server.payload


@pytest.mark.asyncio
async def test_cancel_removes_temp_file(
    range_server: _RangeTestServer,
    db_session_factory: async_sessionmaker[AsyncSession],
    tmp_path: Path,
):
    range_server.slow_first_chunk = True
    bus = EventBus()
    engine = DownloadEngine(db_session_factory, bus, max_concurrent=2)

    target = tmp_path / "cancelled.bin"
    temp = build_temp_path(target)

    async with db_session_factory() as session:
        task = DownloadTask(
            url=f"{range_server.base_url}/file.bin",
            filename="cancelled.bin",
            target_path=str(target),
            temp_path=str(temp),
            num_segments=4,
        )
        session.add(task)
        await session.commit()
        task_id = task.id

    await engine.enqueue(task_id)
    while not range_server.chunk_sent_event.is_set():
        await asyncio.sleep(0.02)

    assert await engine.cancel(task_id) is True
    cancelled = await _wait_for_status(db_session_factory, task_id, {DownloadStatus.CANCELLED})
    assert cancelled.downloaded_bytes == 0
    assert not temp.exists()
    assert not target.exists()
