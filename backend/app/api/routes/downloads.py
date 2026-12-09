from pathlib import PurePosixPath
from urllib.parse import unquote, urlparse

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.api.dependencies import get_download_engine
from app.core.config import settings
from app.core.database import get_db
from app.downloader.engine import DownloadEngine
from app.models.download import DownloadStatus, DownloadTask
from app.models.media import MediaItem
from app.schemas.download import (
    DownloadCreate,
    DownloadTaskDetailRead,
    DownloadTaskRead,
    EnqueueEpisodesRequest,
)
from app.services.file_organizer import (
    build_media_target_path,
    build_temp_path,
    sanitize_filename,
)

router = APIRouter(prefix="/api/downloads", tags=["Downloads"])


def _filename_from_url(url: str, fallback: str = "download.bin") -> str:
    name = PurePosixPath(unquote(urlparse(url).path)).name
    return sanitize_filename(name, fallback=fallback) if name else fallback


async def _get_task_or_404(
    db: AsyncSession, task_id: int, with_segments: bool = False
) -> DownloadTask:
    stmt = select(DownloadTask).where(DownloadTask.id == task_id)
    if with_segments:
        stmt = stmt.options(selectinload(DownloadTask.segments))
    task = (await db.execute(stmt)).scalar_one_or_none()
    if task is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Download task not found",
        )
    return task


@router.post("", response_model=DownloadTaskRead, status_code=status.HTTP_201_CREATED)
async def enqueue_download(
    payload: DownloadCreate,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> DownloadTask:
    url_str = str(payload.url)
    filename = (
        sanitize_filename(payload.filename)
        if payload.filename
        else _filename_from_url(url_str)
    )

    if payload.title:
        target_path = build_media_target_path(
            base_dir=settings.download_dir,
            category=payload.category,
            title=payload.title,
            filename=filename,
            media_type=payload.media_type,
            season_number=payload.season_number,
            year=payload.year,
        )
    else:
        target_path = settings.download_dir / "General" / filename

    temp_path = build_temp_path(target_path)

    task = DownloadTask(
        media_item_id=payload.media_item_id,
        episode_id=payload.episode_id,
        url=url_str,
        filename=filename,
        target_path=str(target_path),
        temp_path=str(temp_path),
        num_segments=payload.num_segments or settings.default_segments,
        priority=payload.priority,
        status=DownloadStatus.QUEUED,
    )
    db.add(task)
    await db.commit()
    await db.refresh(task)

    await engine.enqueue(task.id)
    return task


@router.post(
    "/enqueue-episodes",
    response_model=list[DownloadTaskRead],
    status_code=status.HTTP_201_CREATED,
)
async def enqueue_episodes(
    payload: EnqueueEpisodesRequest,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> list[DownloadTask]:
    stmt = (
        select(MediaItem)
        .options(selectinload(MediaItem.episodes))
        .where(MediaItem.id == payload.media_item_id)
    )
    media = (await db.execute(stmt)).scalar_one_or_none()
    if media is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )

    selected_ids = set(payload.episode_ids) if payload.episode_ids is not None else None
    candidates = [
        ep
        for ep in sorted(media.episodes, key=lambda e: (e.season_number, e.episode_number))
        if not ep.is_downloaded
        and (selected_ids is None or ep.id in selected_ids)
        and (payload.season_number is None or ep.season_number == payload.season_number)
    ]

    if not candidates:
        return []

    candidate_ep_ids = [ep.id for ep in candidates]
    active_stmt = select(DownloadTask.episode_id).where(
        DownloadTask.episode_id.in_(candidate_ep_ids),
        DownloadTask.status.in_(
            [DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED]
        ),
    )
    already_active_ids = set((await db.execute(active_stmt)).scalars().all())

    created_tasks: list[DownloadTask] = []
    for ep in candidates:
        if ep.id in already_active_ids:
            continue
        fallback_name = f"{media.title}.S{ep.season_number:02d}E{ep.episode_number:02d}.mkv"
        filename = _filename_from_url(ep.download_url, fallback=fallback_name)
        target_path = build_media_target_path(
            base_dir=settings.download_dir,
            category=media.category,
            title=media.title,
            filename=filename,
            media_type=media.media_type,
            season_number=ep.season_number,
            year=media.year,
        )
        temp_path = build_temp_path(target_path)

        if media.folder_path is None:
            media.folder_path = str(target_path.parent.parent if ep.season_number else target_path.parent)

        task = DownloadTask(
            media_item_id=media.id,
            episode_id=ep.id,
            url=ep.download_url,
            filename=filename,
            target_path=str(target_path),
            temp_path=str(temp_path),
            num_segments=payload.num_segments or settings.default_segments,
            priority=payload.priority,
            status=DownloadStatus.QUEUED,
        )
        db.add(task)
        created_tasks.append(task)

    await db.commit()
    for task in created_tasks:
        await db.refresh(task)
        await engine.enqueue(task.id)

    return created_tasks


@router.get("", response_model=list[DownloadTaskRead])
async def list_downloads(
    status_filter: str | None = Query(default=None, alias="status"),
    db: AsyncSession = Depends(get_db),
) -> list[DownloadTask]:
    stmt = select(DownloadTask).order_by(
        DownloadTask.priority.desc(), DownloadTask.created_at.desc()
    )
    if status_filter is not None:
        stmt = stmt.where(DownloadTask.status == status_filter)
    result = await db.execute(stmt)
    return list(result.scalars().all())


@router.get("/{task_id}", response_model=DownloadTaskDetailRead)
async def get_download(
    task_id: int,
    db: AsyncSession = Depends(get_db),
) -> DownloadTask:
    return await _get_task_or_404(db, task_id, with_segments=True)


@router.post("/{task_id}/pause", response_model=DownloadTaskRead)
async def pause_download(
    task_id: int,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> DownloadTask:
    await _get_task_or_404(db, task_id)
    ok = await engine.pause(task_id)
    if not ok:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Task cannot be paused in its current state",
        )
    return await _get_task_or_404(db, task_id)


@router.post("/{task_id}/resume", response_model=DownloadTaskRead)
async def resume_download(
    task_id: int,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> DownloadTask:
    await _get_task_or_404(db, task_id)
    ok = await engine.resume(task_id)
    if not ok:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Task cannot be resumed in its current state",
        )
    return await _get_task_or_404(db, task_id)


@router.post("/{task_id}/retry", response_model=DownloadTaskRead)
async def retry_download(
    task_id: int,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> DownloadTask:
    await _get_task_or_404(db, task_id)
    ok = await engine.retry(task_id)
    if not ok:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Task cannot be retried in its current state",
        )
    return await _get_task_or_404(db, task_id)


@router.post("/{task_id}/cancel", response_model=DownloadTaskRead)
async def cancel_download(
    task_id: int,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> DownloadTask:
    await _get_task_or_404(db, task_id)
    await engine.cancel(task_id)
    return await _get_task_or_404(db, task_id)


@router.delete("/{task_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_download(
    task_id: int,
    db: AsyncSession = Depends(get_db),
    engine: DownloadEngine = Depends(get_download_engine),
) -> None:
    task = await _get_task_or_404(db, task_id)
    if task.status in {DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED}:
        await engine.cancel(task_id)
    await db.delete(task)
    await db.commit()
