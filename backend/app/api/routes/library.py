from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Query, status
from fastapi.responses import FileResponse
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.core.config import settings
from app.core.database import get_db
from app.models.media import Episode, MediaItem
from app.schemas.library import CategoryUpdate, MediaItemCreate, MediaItemRead
from app.services.file_organizer import CATEGORY_DIRS, sanitize_filename
from app.services.os_open import open_in_file_manager
from app.services.poster_cache import cache_poster
from app.services.tmdb_client import Category

router = APIRouter(prefix="/api/library", tags=["Library"])


async def _get_item_with_episodes(
    db: AsyncSession, item_id: int
) -> MediaItem | None:
    stmt = (
        select(MediaItem)
        .options(selectinload(MediaItem.episodes))
        .execution_options(populate_existing=True)
        .where(MediaItem.id == item_id)
    )
    result = await db.execute(stmt)
    return result.scalar_one_or_none()


@router.post("", response_model=MediaItemRead, status_code=status.HTTP_201_CREATED)
async def add_to_library(
    payload: MediaItemCreate,
    db: AsyncSession = Depends(get_db),
) -> MediaItem:
    if payload.episodes and payload.season_number is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="season_number is required when adding episodes",
        )

    item: MediaItem | None = None
    if payload.tmdb_id is not None:
        stmt = (
            select(MediaItem)
            .options(selectinload(MediaItem.episodes))
            .where(MediaItem.tmdb_id == payload.tmdb_id)
        )
        item = (await db.execute(stmt)).scalar_one_or_none()
    elif payload.imdb_id is not None:
        stmt = (
            select(MediaItem)
            .options(selectinload(MediaItem.episodes))
            .where(MediaItem.imdb_id == payload.imdb_id)
        )
        item = (await db.execute(stmt)).scalar_one_or_none()

    if item is None:
        item = MediaItem(
            tmdb_id=payload.tmdb_id,
            imdb_id=payload.imdb_id,
            title=payload.title,
            media_type=payload.media_type,
            category=payload.category,
            year=payload.year,
            overview=payload.overview,
            poster_url=payload.poster_url,
        )
        db.add(item)
        await db.flush()  # generates item.id before inserting episodes
        existing_keys: set[tuple[int, int]] = set()
    else:
        existing_keys = {
            (ep.season_number, ep.episode_number) for ep in item.episodes
        }

    if payload.episodes and payload.season_number is not None:
        for ep in payload.episodes:
            key = (payload.season_number, ep.episode_number)
            if key in existing_keys:
                continue
            db.add(
                Episode(
                    media_item_id=item.id,
                    season_number=payload.season_number,
                    episode_number=ep.episode_number,
                    title=ep.title,
                    download_url=ep.download_url,
                )
            )
            existing_keys.add(key)

    await db.commit()

    if item.poster_url and not item.poster_local_path:
        cached = await cache_poster(
            item.poster_url, item.id, settings.poster_cache_dir
        )
        if cached is not None:
            item.poster_local_path = str(cached)
            await db.commit()

    loaded = await _get_item_with_episodes(db, item.id)
    assert loaded is not None
    return loaded


@router.get("", response_model=list[MediaItemRead])
async def list_library(
    category: Category | None = Query(default=None),
    db: AsyncSession = Depends(get_db),
) -> list[MediaItem]:
    stmt = (
        select(MediaItem)
        .options(selectinload(MediaItem.episodes))
        .order_by(MediaItem.created_at.desc())
    )
    if category is not None:
        stmt = stmt.where(MediaItem.category == category)

    result = await db.execute(stmt)
    return list(result.scalars().all())


@router.get("/{item_id}", response_model=MediaItemRead)
async def get_library_item(
    item_id: int,
    db: AsyncSession = Depends(get_db),
) -> MediaItem:
    item = await _get_item_with_episodes(db, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )
    return item


@router.get("/{item_id}/poster")
async def get_library_poster(
    item_id: int,
    db: AsyncSession = Depends(get_db),
) -> FileResponse:
    item = await _get_item_with_episodes(db, item_id)
    if item is None or not item.poster_local_path:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Poster not available offline",
        )
    poster_path = Path(item.poster_local_path)
    if not poster_path.exists():
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Poster file missing on disk",
        )
    return FileResponse(poster_path)


@router.patch("/{item_id}/category", response_model=MediaItemRead)
async def update_library_category(
    item_id: int,
    payload: CategoryUpdate,
    db: AsyncSession = Depends(get_db),
) -> MediaItem:
    item = await _get_item_with_episodes(db, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )
    item.category = payload.category
    await db.commit()
    loaded = await _get_item_with_episodes(db, item.id)
    assert loaded is not None
    return loaded


@router.delete("/{item_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_library_item(
    item_id: int,
    db: AsyncSession = Depends(get_db),
) -> None:
    item = await _get_item_with_episodes(db, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )
    if item.poster_local_path:
        Path(item.poster_local_path).unlink(missing_ok=True)
    await db.delete(item)
    await db.commit()


@router.post("/{item_id}/open-folder")
async def open_media_folder(
    item_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict[str, str]:
    item = await _get_item_with_episodes(db, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )
    folder = Path(item.folder_path) if item.folder_path else (
        settings.download_dir
        / CATEGORY_DIRS.get(item.category, "Other")
        / sanitize_filename(item.title, fallback="Unknown")
    )
    if not folder.exists():
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media folder does not exist on disk yet",
        )
    open_in_file_manager(folder)
    return {"opened": str(folder)}


@router.post("/episodes/{episode_id}/open-file")
async def open_episode_file(
    episode_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict[str, str]:
    ep = (
        await db.execute(select(Episode).where(Episode.id == episode_id))
    ).scalar_one_or_none()
    if ep is None or not ep.file_path:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Episode file not found",
        )
    file_path = Path(ep.file_path)
    if not file_path.exists():
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Episode file missing on disk",
        )
    open_in_file_manager(file_path)
    return {"opened": str(file_path)}
