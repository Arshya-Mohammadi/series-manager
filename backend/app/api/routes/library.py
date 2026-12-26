from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Query, status
from fastapi.responses import FileResponse
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.core.config import settings
from app.core.database import get_db
from app.models.download import DownloadStatus, DownloadTask
from app.models.media import Episode, MediaItem
from app.schemas.library import (
    ApplyMatchRequest,
    CategoryUpdate,
    LocalFileItem,
    LocalImportCommitRequest,
    LocalImportCommitResponse,
    LocalMediaCandidate,
    LocalScanRequest,
    LocalScanResponse,
    MediaItemCreate,
    MediaItemRead,
    MediaItemUpdate,
)
from app.services.file_organizer import (
    CATEGORY_DIRS,
    build_media_target_path,
    build_temp_path,
    sanitize_filename,
)
from app.services.local_importer import move_file_safely, scan_local_folder
from app.services.metadata import fetch_metadata_by_id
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


def _prune_empty_parents(dirs: list[Path], stop_at: Path) -> None:
    stop_resolved = stop_at.resolve()
    for d in dirs:
        current = d.resolve()
        while current != stop_resolved and current.is_relative_to(stop_resolved):
            try:
                current.rmdir()
            except OSError:
                break
            current = current.parent


async def _relocate_managed_media_files(
    db: AsyncSession, item: MediaItem
) -> None:
    """Move files stored inside download_dir to match updated category/title/year."""
    base_dir = settings.download_dir.resolve()
    old_dirs: list[Path] = []

    if item.media_type == "movie":
        if item.file_path:
            src = Path(item.file_path)
            if src.exists() and src.resolve().is_relative_to(base_dir):
                target = build_media_target_path(
                    base_dir=settings.download_dir,
                    category=item.category,
                    title=item.title,
                    filename=src.name,
                    media_type="movie",
                    year=item.year,
                )
                if target.resolve() != src.resolve():
                    old_dirs.append(src.resolve().parent)
                    new_path = move_file_safely(src, target)
                    item.file_path = str(new_path)
                    item.folder_path = str(new_path.parent)
        elif item.folder_path and Path(item.folder_path).resolve().is_relative_to(base_dir):
            expected_folder = build_media_target_path(
                base_dir=settings.download_dir,
                category=item.category,
                title=item.title,
                filename="placeholder",
                media_type="movie",
                year=item.year,
            ).parent
            item.folder_path = str(expected_folder)
    else:
        for ep in item.episodes:
            if ep.is_downloaded and ep.file_path:
                src = Path(ep.file_path)
                if src.exists() and src.resolve().is_relative_to(base_dir):
                    target = build_media_target_path(
                        base_dir=settings.download_dir,
                        category=item.category,
                        title=item.title,
                        filename=src.name,
                        media_type="series",
                        season_number=ep.season_number,
                        year=item.year,
                    )
                    if target.resolve() != src.resolve():
                        old_dirs.append(src.resolve().parent)
                        new_path = move_file_safely(src, target)
                        ep.file_path = str(new_path)

        if item.folder_path and Path(item.folder_path).resolve().is_relative_to(base_dir):
            item.folder_path = str(
                settings.download_dir
                / CATEGORY_DIRS.get(item.category, "Other")
                / sanitize_filename(item.title, fallback="Unknown")
            )

    ep_by_id = {ep.id: ep for ep in item.episodes}
    queued_tasks = (
        await db.execute(
            select(DownloadTask).where(
                DownloadTask.media_item_id == item.id,
                DownloadTask.status == DownloadStatus.QUEUED,
            )
        )
    ).scalars().all()
    for task in queued_tasks:
        ep = ep_by_id.get(task.episode_id) if task.episode_id else None
        new_target = build_media_target_path(
            base_dir=settings.download_dir,
            category=item.category,
            title=item.title,
            filename=task.filename,
            media_type=item.media_type,
            season_number=ep.season_number if ep else None,
            year=item.year,
        )
        task.target_path = str(new_target)
        task.temp_path = str(build_temp_path(new_target))

    _prune_empty_parents(old_dirs, base_dir)


@router.post("", response_model=MediaItemRead, status_code=status.HTTP_201_CREATED)
async def add_to_library(
    payload: MediaItemCreate,
    db: AsyncSession = Depends(get_db),
) -> MediaItem:
    target_season = payload.season_number
    if payload.episodes and target_season is None:
        target_season = 1

    item: MediaItem | None = None
    if payload.tmdb_id is not None:
        stmt = (
            select(MediaItem)
            .options(selectinload(MediaItem.episodes))
            .where(MediaItem.tmdb_id == payload.tmdb_id)
            .order_by(MediaItem.id.asc())
        )
        item = (await db.execute(stmt)).scalars().first()
    if item is None and payload.imdb_id is not None:
        stmt = (
            select(MediaItem)
            .options(selectinload(MediaItem.episodes))
            .where(MediaItem.imdb_id == payload.imdb_id)
            .order_by(MediaItem.id.asc())
        )
        item = (await db.execute(stmt)).scalars().first()
    if item is None:
        stmt = (
            select(MediaItem)
            .options(selectinload(MediaItem.episodes))
            .where(
                MediaItem.title == payload.title,
                MediaItem.media_type == payload.media_type,
            )
            .order_by(MediaItem.id.asc())
        )
        item = (await db.execute(stmt)).scalars().first()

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
        if not item.poster_url and payload.poster_url:
            item.poster_url = payload.poster_url
        if not item.overview and payload.overview:
            item.overview = payload.overview

    if payload.episodes and target_season is not None:
        for ep in payload.episodes:
            key = (target_season, ep.episode_number)
            if key in existing_keys:
                continue
            db.add(
                Episode(
                    media_item_id=item.id,
                    season_number=target_season,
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
    await _relocate_managed_media_files(db, item)
    await db.commit()
    loaded = await _get_item_with_episodes(db, item.id)
    assert loaded is not None
    return loaded


@router.patch("/{item_id}", response_model=MediaItemRead)
async def update_library_item(
    item_id: int,
    payload: MediaItemUpdate,
    db: AsyncSession = Depends(get_db),
) -> MediaItem:
    item = await _get_item_with_episodes(db, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )

    poster_changed = False
    if payload.title is not None:
        item.title = payload.title.strip()
    if payload.category is not None:
        item.category = payload.category
    if "year" in payload.model_fields_set:
        item.year = payload.year
    if payload.overview is not None:
        item.overview = payload.overview
    if "poster_url" in payload.model_fields_set:
        new_poster = payload.poster_url.strip() if payload.poster_url else None
        if new_poster != item.poster_url:
            item.poster_url = new_poster
            poster_changed = True

    if poster_changed and item.poster_local_path:
        Path(item.poster_local_path).unlink(missing_ok=True)
        item.poster_local_path = None

    await _relocate_managed_media_files(db, item)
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


@router.post("/{item_id}/apply-match", response_model=MediaItemRead)
async def apply_library_match(
    item_id: int,
    payload: ApplyMatchRequest,
    db: AsyncSession = Depends(get_db),
) -> MediaItem:
    item = await _get_item_with_episodes(db, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media item not found",
        )

    seasons = sorted({ep.season_number for ep in item.episodes})
    target_season = seasons[0] if len(seasons) == 1 else (1 if item.media_type == "series" else None)

    meta, warning = await fetch_metadata_by_id(
        provider=payload.provider,
        external_id=payload.external_id,
        media_type="movie" if item.media_type == "movie" else "series",
        season=target_season,
        fallback_title=item.title,
    )
    if meta is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=warning or "Metadata match not found",
        )

    old_poster = item.poster_url
    item.title = meta.title
    item.category = meta.category
    item.overview = meta.overview
    if meta.imdb_id:
        item.imdb_id = meta.imdb_id
    if meta.poster_url and meta.poster_url != old_poster:
        item.poster_url = meta.poster_url
        if item.poster_local_path:
            Path(item.poster_local_path).unlink(missing_ok=True)
            item.poster_local_path = None

    if item.media_type == "series" and meta.episode_titles:
        for ep in item.episodes:
            if target_season is None or ep.season_number == target_season:
                new_title = meta.episode_titles.get(ep.episode_number)
                if new_title:
                    ep.title = new_title

    await _relocate_managed_media_files(db, item)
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


@router.post("/{item_id}/open-file")
async def open_movie_file(
    item_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict[str, str]:
    item = await _get_item_with_episodes(db, item_id)
    if item is None or not item.file_path:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media file not found",
        )
    file_path = Path(item.file_path)
    if not file_path.exists():
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Media file missing on disk",
        )
    open_in_file_manager(file_path)
    return {"opened": str(file_path)}


@router.post("/import/scan", response_model=LocalScanResponse)
async def scan_local_library_folder(
    payload: LocalScanRequest,
) -> LocalScanResponse:
    try:
        result = await scan_local_folder(Path(payload.folder_path))
    except FileNotFoundError as exc:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)
        ) from exc
    except NotADirectoryError as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)
        ) from exc

    return LocalScanResponse(
        folder_path=result.folder_path,
        total_video_files=result.total_video_files,
        items=[
            LocalMediaCandidate(
                title=g.title,
                media_type=g.media_type,
                category=g.category,
                year=g.year,
                tmdb_id=g.tmdb_id,
                imdb_id=g.imdb_id,
                overview=g.overview,
                poster_url=g.poster_url,
                files=[
                    LocalFileItem(
                        file_path=f.file_path,
                        filename=f.filename,
                        file_size=f.file_size,
                        season_number=f.season_number,
                        episode_number=f.episode_number,
                        episode_title=f.episode_title,
                    )
                    for f in g.files
                ],
            )
            for g in result.items
        ],
        unrecognized_files=result.unrecognized_files,
    )


@router.post("/import/commit", response_model=LocalImportCommitResponse)
async def commit_local_import(
    payload: LocalImportCommitRequest,
    db: AsyncSession = Depends(get_db),
) -> LocalImportCommitResponse:
    saved_ids: list[int] = []

    for candidate in payload.items:
        item: MediaItem | None = None
        if candidate.tmdb_id is not None:
            stmt = (
                select(MediaItem)
                .options(selectinload(MediaItem.episodes))
                .where(MediaItem.tmdb_id == candidate.tmdb_id)
            )
            item = (await db.execute(stmt)).scalar_one_or_none()
        elif candidate.imdb_id is not None:
            stmt = (
                select(MediaItem)
                .options(selectinload(MediaItem.episodes))
                .where(MediaItem.imdb_id == candidate.imdb_id)
            )
            item = (await db.execute(stmt)).scalar_one_or_none()

        if item is None:
            stmt = (
                select(MediaItem)
                .options(selectinload(MediaItem.episodes))
                .where(
                    MediaItem.title == candidate.title,
                    MediaItem.media_type == candidate.media_type,
                )
            )
            item = (await db.execute(stmt)).scalar_one_or_none()

        if item is None:
            item = MediaItem(
                tmdb_id=candidate.tmdb_id,
                imdb_id=candidate.imdb_id,
                title=candidate.title,
                media_type=candidate.media_type,
                category=candidate.category,
                year=candidate.year,
                overview=candidate.overview,
                poster_url=candidate.poster_url,
            )
            db.add(item)
            await db.flush()
            existing_eps: dict[tuple[int, int], Episode] = {}
        else:
            existing_eps = {
                (ep.season_number, ep.episode_number): ep for ep in item.episodes
            }

        for f in candidate.files:
            src_path = Path(f.file_path)
            if not src_path.exists():
                continue

            final_path = src_path
            if payload.organize_files:
                target_path = build_media_target_path(
                    base_dir=settings.download_dir,
                    category=candidate.category,
                    title=candidate.title,
                    filename=f.filename,
                    media_type=candidate.media_type,
                    season_number=f.season_number,
                    year=candidate.year,
                )
                final_path = move_file_safely(src_path, target_path)

            if candidate.media_type == "movie":
                item.file_path = str(final_path)
                item.folder_path = str(final_path.parent)
                item.is_downloaded = True
            else:
                season_num = f.season_number or 1
                ep_num = f.episode_number or 1
                if item.folder_path is None:
                    item.folder_path = str(
                        final_path.parent.parent
                        if f.season_number is not None
                        else final_path.parent
                    )
                existing_ep = existing_eps.get((season_num, ep_num))
                if existing_ep is not None:
                    existing_ep.file_path = str(final_path)
                    existing_ep.file_size = f.file_size
                    existing_ep.is_downloaded = True
                else:
                    new_ep = Episode(
                        media_item_id=item.id,
                        season_number=season_num,
                        episode_number=ep_num,
                        title=f.episode_title,
                        download_url=final_path.resolve().as_uri(),
                        file_path=str(final_path),
                        file_size=f.file_size,
                        is_downloaded=True,
                    )
                    db.add(new_ep)
                    existing_eps[(season_num, ep_num)] = new_ep

        await db.commit()

        if item.poster_url and not item.poster_local_path:
            cached = await cache_poster(
                item.poster_url, item.id, settings.poster_cache_dir
            )
            if cached is not None:
                item.poster_local_path = str(cached)
                await db.commit()

        if item.id not in saved_ids:
            saved_ids.append(item.id)

    loaded_items: list[MediaItem] = []
    for item_id in saved_ids:
        loaded = await _get_item_with_episodes(db, item_id)
        if loaded is not None:
            loaded_items.append(loaded)

    return LocalImportCommitResponse(
        imported_count=len(loaded_items),
        items=[MediaItemRead.model_validate(item) for item in loaded_items],
    )
