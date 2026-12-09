import asyncio
from collections.abc import Callable
from pathlib import Path

import aiofiles
import httpx
from sqlalchemy import update
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.downloader.retry import compute_backoff, is_retryable_error
from app.models.download import DownloadSegment, SegmentStatus


def calculate_byte_ranges(
    total_bytes: int,
    num_segments: int,
    min_segment_bytes: int = 1024,
) -> list[tuple[int, int]]:
    """Split [0, total_bytes - 1] into inclusive disjoint byte ranges."""
    if total_bytes <= 0:
        return []

    effective_segments = max(1, min(num_segments, total_bytes // min_segment_bytes or 1))
    chunk_size = total_bytes // effective_segments
    ranges: list[tuple[int, int]] = []

    start = 0
    for idx in range(effective_segments):
        end = (total_bytes - 1) if idx == effective_segments - 1 else (start + chunk_size - 1)
        ranges.append((start, end))
        start = end + 1

    return ranges


async def _persist_segment_state(
    session_factory: async_sessionmaker[AsyncSession],
    db_lock: asyncio.Lock,
    segment_id: int,
    downloaded_bytes: int,
    status: str,
) -> None:
    async with db_lock:
        async with session_factory() as session:
            await session.execute(
                update(DownloadSegment)
                .where(DownloadSegment.id == segment_id)
                .values(downloaded_bytes=downloaded_bytes, status=status)
            )
            await session.commit()


async def download_range_segment(
    *,
    client: httpx.AsyncClient,
    url: str,
    temp_path: Path,
    segment_id: int,
    start_byte: int,
    end_byte: int,
    initial_downloaded: int,
    pause_event: asyncio.Event,
    cancel_event: asyncio.Event,
    on_bytes: Callable[[int], None],
    session_factory: async_sessionmaker[AsyncSession],
    db_lock: asyncio.Lock,
    max_retries: int = 3,
    db_flush_bytes: int = 262_144,
) -> None:
    """Download one byte-range segment into a pre-allocated .part file."""
    total_seg_bytes = (end_byte - start_byte) + 1
    seg_downloaded = min(initial_downloaded, total_seg_bytes)

    if seg_downloaded >= total_seg_bytes:
        await _persist_segment_state(
            session_factory, db_lock, segment_id, total_seg_bytes, SegmentStatus.COMPLETED
        )
        return

    await _persist_segment_state(
        session_factory, db_lock, segment_id, seg_downloaded, SegmentStatus.DOWNLOADING
    )

    attempt = 0
    unflushed = 0
    final_status = SegmentStatus.DOWNLOADING

    try:
        while True:
            if cancel_event.is_set() or pause_event.is_set():
                final_status = SegmentStatus.PENDING
                return

            current_offset = start_byte + seg_downloaded
            if current_offset > end_byte:
                final_status = SegmentStatus.COMPLETED
                return

            try:
                headers = {"Range": f"bytes={current_offset}-{end_byte}"}
                async with client.stream(
                    "GET", url, headers=headers, follow_redirects=True
                ) as response:
                    if response.status_code == 200 and current_offset > 0:
                        raise RuntimeError(
                            "Server ignored Range header and returned 200 OK"
                        )
                    response.raise_for_status()

                    async with aiofiles.open(temp_path, "r+b") as file:
                        await file.seek(current_offset)
                        async for chunk in response.aiter_bytes():
                            if cancel_event.is_set() or pause_event.is_set():
                                final_status = SegmentStatus.PENDING
                                return

                            remaining = total_seg_bytes - seg_downloaded
                            if remaining <= 0:
                                break
                            if len(chunk) > remaining:
                                chunk = chunk[:remaining]

                            await file.write(chunk)
                            written = len(chunk)
                            seg_downloaded += written
                            unflushed += written
                            on_bytes(written)

                            if unflushed >= db_flush_bytes:
                                await _persist_segment_state(
                                    session_factory,
                                    db_lock,
                                    segment_id,
                                    seg_downloaded,
                                    SegmentStatus.DOWNLOADING,
                                )
                                unflushed = 0

                            if seg_downloaded >= total_seg_bytes:
                                break

                final_status = (
                    SegmentStatus.COMPLETED
                    if seg_downloaded >= total_seg_bytes
                    else SegmentStatus.PENDING
                )
                return

            except Exception as exc:
                if cancel_event.is_set() or pause_event.is_set():
                    final_status = SegmentStatus.PENDING
                    return

                attempt += 1
                if attempt <= max_retries and is_retryable_error(exc):
                    await asyncio.sleep(compute_backoff(attempt))
                    continue

                final_status = SegmentStatus.FAILED
                raise
    finally:
        await _persist_segment_state(
            session_factory, db_lock, segment_id, seg_downloaded, final_status
        )


async def download_single_stream(
    *,
    client: httpx.AsyncClient,
    url: str,
    temp_path: Path,
    pause_event: asyncio.Event,
    cancel_event: asyncio.Event,
    on_bytes: Callable[[int], None],
    on_total_known: Callable[[int], None],
) -> int:
    """Fallback single-stream download when server does not support Range requests."""
    downloaded = 0
    async with client.stream("GET", url, follow_redirects=True) as response:
        response.raise_for_status()
        content_length = response.headers.get("Content-Length")
        if content_length and content_length.isdigit():
            on_total_known(int(content_length))

        async with aiofiles.open(temp_path, "wb") as file:
            async for chunk in response.aiter_bytes():
                if cancel_event.is_set() or pause_event.is_set():
                    return downloaded
                await file.write(chunk)
                written = len(chunk)
                downloaded += written
                on_bytes(written)

    return downloaded
