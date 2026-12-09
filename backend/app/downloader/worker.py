import asyncio
import contextlib
import re
import time
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import unquote

import httpx
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.orm import selectinload

from app.core.events import EventBus
from app.downloader.retry import compute_backoff, is_retryable_error
from app.downloader.segment import (
    calculate_byte_ranges,
    download_range_segment,
    download_single_stream,
)
from app.models.download import DownloadSegment, DownloadStatus, DownloadTask, SegmentStatus
from app.models.media import Episode, MediaItem
from app.services.file_organizer import finalize_download

_CONTENT_RANGE_RE = re.compile(r"bytes\s+\d+-\d+/(\d+)", re.IGNORECASE)
_CD_FILENAME_STAR_RE = re.compile(r"filename\*\s*=\s*UTF-8''([^;]+)", re.IGNORECASE)
_CD_FILENAME_RE = re.compile(r'filename\s*=\s*"?([^";]+)"?', re.IGNORECASE)


@dataclass(frozen=True)
class ProbeResult:
    total_bytes: int
    supports_range: bool
    filename: str | None


def _parse_cd_filename(header_value: str | None) -> str | None:
    if not header_value:
        return None
    star_match = _CD_FILENAME_STAR_RE.search(header_value)
    if star_match:
        return unquote(star_match.group(1)).strip()
    match = _CD_FILENAME_RE.search(header_value)
    if match:
        return unquote(match.group(1)).strip()
    return None


async def probe_url(client: httpx.AsyncClient, url: str) -> ProbeResult:
    """Inspect total size, range support, and server-suggested filename."""
    filename: str | None = None
    total_bytes = 0
    supports_range = False

    try:
        head_resp = await client.head(url, follow_redirects=True)
        if head_resp.status_code < 400:
            filename = _parse_cd_filename(head_resp.headers.get("Content-Disposition"))
            content_length = head_resp.headers.get("Content-Length")
            if content_length and content_length.isdigit():
                total_bytes = int(content_length)
            accept_ranges = head_resp.headers.get("Accept-Ranges", "")
            supports_range = "bytes" in accept_ranges.lower()
            if total_bytes > 0 and supports_range:
                return ProbeResult(total_bytes, True, filename)
    except httpx.HTTPError:
        pass

    async with client.stream(
        "GET", url, headers={"Range": "bytes=0-0"}, follow_redirects=True
    ) as resp:
        resp.raise_for_status()
        if not filename:
            filename = _parse_cd_filename(resp.headers.get("Content-Disposition"))

        if resp.status_code == 206:
            supports_range = True
            cr = resp.headers.get("Content-Range", "")
            cr_match = _CONTENT_RANGE_RE.search(cr)
            if cr_match:
                total_bytes = int(cr_match.group(1))
        else:
            supports_range = False
            content_length = resp.headers.get("Content-Length")
            if content_length and content_length.isdigit():
                total_bytes = int(content_length)

    return ProbeResult(total_bytes=total_bytes, supports_range=supports_range, filename=filename)


class DownloadWorker:
    """Executes a single DownloadTask with range segmentation, pause/resume, and retries."""

    def __init__(
        self,
        task_id: int,
        session_factory: async_sessionmaker[AsyncSession],
        event_bus: EventBus,
        pause_event: asyncio.Event,
        cancel_event: asyncio.Event,
        max_retries: int = 3,
        http_timeout: float = 30.0,
    ) -> None:
        self.task_id = task_id
        self.session_factory = session_factory
        self.event_bus = event_bus
        self.pause_event = pause_event
        self.cancel_event = cancel_event
        self.max_retries = max_retries
        self.http_timeout = http_timeout
        self._db_lock = asyncio.Lock()

    async def _load_task(self) -> DownloadTask | None:
        async with self.session_factory() as session:
            stmt = (
                select(DownloadTask)
                .options(selectinload(DownloadTask.segments))
                .where(DownloadTask.id == self.task_id)
            )
            return (await session.execute(stmt)).scalar_one_or_none()

    async def _update_task(self, **values) -> None:
        async with self._db_lock:
            async with self.session_factory() as session:
                await session.execute(
                    update(DownloadTask)
                    .where(DownloadTask.id == self.task_id)
                    .values(**values)
                )
                await session.commit()

    def _emit_progress(
        self, downloaded: int, total: int, speed_bps: float
    ) -> None:
        progress = round((downloaded / total) * 100, 2) if total > 0 else 0.0
        eta: float | None = None
        if total > 0 and speed_bps > 0 and downloaded < total:
            eta = round((total - downloaded) / speed_bps, 1)

        self.event_bus.publish(
            {
                "type": "download.progress",
                "task_id": self.task_id,
                "downloaded_bytes": downloaded,
                "total_bytes": total,
                "progress_percent": min(100.0, progress),
                "speed_bps": round(speed_bps, 1),
                "eta_seconds": eta,
            }
        )

    async def run(self) -> None:
        task = await self._load_task()
        if task is None:
            return

        if self.cancel_event.is_set():
            self._remove_temp_file(Path(task.temp_path))
            await self._update_task(status=DownloadStatus.CANCELLED)
            self.event_bus.publish({"type": "download.cancelled", "task_id": self.task_id})
            return

        if self.pause_event.is_set():
            await self._update_task(status=DownloadStatus.PAUSED)
            self.event_bus.publish({"type": "download.paused", "task_id": self.task_id})
            return

        await self._update_task(status=DownloadStatus.DOWNLOADING, error_message=None)
        self.event_bus.publish({"type": "download.started", "task_id": self.task_id})

        temp_path = Path(task.temp_path)
        target_path = Path(task.target_path)
        temp_path.parent.mkdir(parents=True, exist_ok=True)

        timeout = httpx.Timeout(connect=15.0, read=self.http_timeout, write=30.0, pool=15.0)

        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                total_bytes = task.total_bytes
                supports_range = task.supports_range

                if total_bytes == 0 and not task.segments:
                    probe = await probe_url(client, task.url)
                    total_bytes = probe.total_bytes
                    supports_range = probe.supports_range
                    await self._update_task(
                        total_bytes=total_bytes,
                        supports_range=supports_range,
                    )

                if supports_range and total_bytes > 0:
                    downloaded = await self._run_segmented(
                        client, task, temp_path, total_bytes
                    )
                else:
                    downloaded = await self._run_single_stream(
                        client, task.url, temp_path, total_bytes
                    )

            if self.cancel_event.is_set():
                self._remove_temp_file(temp_path)
                await self._update_task(
                    status=DownloadStatus.CANCELLED,
                    downloaded_bytes=0,
                )
                self.event_bus.publish(
                    {"type": "download.cancelled", "task_id": self.task_id}
                )
                return

            if self.pause_event.is_set():
                await self._update_task(
                    status=DownloadStatus.PAUSED,
                    downloaded_bytes=downloaded,
                )
                self.event_bus.publish(
                    {
                        "type": "download.paused",
                        "task_id": self.task_id,
                        "downloaded_bytes": downloaded,
                    }
                )
                return

            finalize_download(temp_path, target_path)
            final_size = target_path.stat().st_size if target_path.exists() else downloaded

            await self._mark_completed(task, target_path, final_size)
            self._emit_progress(final_size, final_size, 0.0)
            self.event_bus.publish(
                {
                    "type": "download.completed",
                    "task_id": self.task_id,
                    "target_path": str(target_path),
                    "total_bytes": final_size,
                }
            )

        except Exception as exc:
            if self.cancel_event.is_set():
                self._remove_temp_file(temp_path)
                await self._update_task(status=DownloadStatus.CANCELLED)
                self.event_bus.publish(
                    {"type": "download.cancelled", "task_id": self.task_id}
                )
                return
            if self.pause_event.is_set():
                await self._update_task(status=DownloadStatus.PAUSED)
                self.event_bus.publish(
                    {"type": "download.paused", "task_id": self.task_id}
                )
                return

            await self._update_task(
                status=DownloadStatus.FAILED,
                error_message=str(exc),
                retry_count=task.retry_count + 1,
            )
            self.event_bus.publish(
                {
                    "type": "download.failed",
                    "task_id": self.task_id,
                    "error": str(exc),
                }
            )

    async def _ensure_segments(
        self, task: DownloadTask, total_bytes: int
    ) -> list[DownloadSegment]:
        if task.segments:
            return list(task.segments)

        ranges = calculate_byte_ranges(total_bytes, task.num_segments)
        new_segments = [
            DownloadSegment(
                task_id=task.id,
                segment_index=idx,
                start_byte=start,
                end_byte=end,
                downloaded_bytes=0,
                status=SegmentStatus.PENDING,
            )
            for idx, (start, end) in enumerate(ranges)
        ]
        async with self._db_lock:
            async with self.session_factory() as session:
                session.add_all(new_segments)
                await session.commit()
                for seg in new_segments:
                    await session.refresh(seg)
        return new_segments

    @staticmethod
    def _ensure_preallocated_file(temp_path: Path, total_bytes: int) -> None:
        if temp_path.exists() and temp_path.stat().st_size == total_bytes:
            return
        with open(temp_path, "wb") as f:
            f.truncate(total_bytes)

    async def _run_segmented(
        self,
        client: httpx.AsyncClient,
        task: DownloadTask,
        temp_path: Path,
        total_bytes: int,
    ) -> int:
        segments = await self._ensure_segments(task, total_bytes)
        self._ensure_preallocated_file(temp_path, total_bytes)

        downloaded_counter = sum(seg.downloaded_bytes for seg in segments)
        lock_free_bytes = [downloaded_counter]

        def on_bytes(n: int) -> None:
            lock_free_bytes[0] += n

        reporter = asyncio.create_task(
            self._progress_loop(lock_free_bytes, lambda: total_bytes)
        )
        try:
            coros = [
                download_range_segment(
                    client=client,
                    url=task.url,
                    temp_path=temp_path,
                    segment_id=seg.id,
                    start_byte=seg.start_byte,
                    end_byte=seg.end_byte,
                    initial_downloaded=seg.downloaded_bytes,
                    pause_event=self.pause_event,
                    cancel_event=self.cancel_event,
                    on_bytes=on_bytes,
                    session_factory=self.session_factory,
                    db_lock=self._db_lock,
                    max_retries=self.max_retries,
                )
                for seg in segments
            ]
            await asyncio.gather(*coros)
        finally:
            reporter.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await reporter

        return lock_free_bytes[0]

    async def _run_single_stream(
        self,
        client: httpx.AsyncClient,
        url: str,
        temp_path: Path,
        initial_total: int,
    ) -> int:
        state = {"downloaded": 0, "total": initial_total}
        downloaded_box = [0]

        def on_bytes(n: int) -> None:
            downloaded_box[0] += n
            state["downloaded"] = downloaded_box[0]

        def on_total_known(total: int) -> None:
            state["total"] = total

        reporter = asyncio.create_task(
            self._progress_loop(downloaded_box, lambda: state["total"])
        )
        try:
            attempt = 0
            while True:
                downloaded_box[0] = 0
                state["downloaded"] = 0
                try:
                    return await download_single_stream(
                        client=client,
                        url=url,
                        temp_path=temp_path,
                        pause_event=self.pause_event,
                        cancel_event=self.cancel_event,
                        on_bytes=on_bytes,
                        on_total_known=on_total_known,
                    )
                except Exception as exc:
                    if self.cancel_event.is_set() or self.pause_event.is_set():
                        return downloaded_box[0]
                    attempt += 1
                    if attempt <= self.max_retries and is_retryable_error(exc):
                        await asyncio.sleep(compute_backoff(attempt))
                        continue
                    raise
        finally:
            reporter.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await reporter

    async def _progress_loop(
        self, downloaded_box: list[int], get_total
    ) -> None:
        last_bytes = downloaded_box[0]
        last_time = time.monotonic()
        last_db_bytes = last_bytes

        while True:
            await asyncio.sleep(0.25)
            now = time.monotonic()
            current_bytes = downloaded_box[0]
            dt = max(0.001, now - last_time)
            speed = max(0.0, (current_bytes - last_bytes) / dt)
            last_bytes = current_bytes
            last_time = now

            total = get_total()
            self._emit_progress(current_bytes, total, speed)

            if current_bytes - last_db_bytes >= 262_144:
                await self._update_task(downloaded_bytes=current_bytes, total_bytes=total)
                last_db_bytes = current_bytes

    async def _mark_completed(
        self, task: DownloadTask, target_path: Path, final_size: int
    ) -> None:
        async with self._db_lock:
            async with self.session_factory() as session:
                await session.execute(
                    update(DownloadTask)
                    .where(DownloadTask.id == self.task_id)
                    .values(
                        status=DownloadStatus.COMPLETED,
                        downloaded_bytes=final_size,
                        total_bytes=final_size,
                        error_message=None,
                    )
                )
                if task.episode_id is not None:
                    await session.execute(
                        update(Episode)
                        .where(Episode.id == task.episode_id)
                        .values(
                            is_downloaded=True,
                            file_path=str(target_path),
                            file_size=final_size,
                        )
                    )
                elif task.media_item_id is not None:
                    await session.execute(
                        update(MediaItem)
                        .where(MediaItem.id == task.media_item_id)
                        .values(
                            is_downloaded=True,
                            file_path=str(target_path),
                        )
                    )
                await session.commit()

    @staticmethod
    def _remove_temp_file(temp_path: Path) -> None:
        with contextlib.suppress(FileNotFoundError):
            temp_path.unlink()
