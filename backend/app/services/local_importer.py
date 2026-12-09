import shutil
from dataclasses import dataclass, field
from pathlib import Path

from app.services.link_parser import MediaType, ParsedLink, parse_local_media_file
from app.services.metadata import fetch_metadata
from app.services.tmdb_client import Category

VIDEO_EXTENSIONS = {".mkv", ".mp4", ".avi", ".mov", ".wmv", ".webm", ".m4v", ".ts"}


@dataclass
class ScannedFileEntry:
    file_path: str
    filename: str
    file_size: int
    season_number: int | None
    episode_number: int | None
    episode_title: str


@dataclass
class ScannedMediaGroup:
    title: str
    media_type: MediaType
    category: Category
    year: int | None
    tmdb_id: int | None
    imdb_id: str | None
    overview: str
    poster_url: str | None
    files: list[ScannedFileEntry] = field(default_factory=list)


@dataclass
class ScanFolderResult:
    folder_path: str
    total_video_files: int
    items: list[ScannedMediaGroup]
    unrecognized_files: list[str]


def _normalize_key(text: str) -> str:
    return "".join(ch.lower() for ch in text if ch.isalnum())


def _is_hidden(path: Path, root: Path) -> bool:
    try:
        rel_parts = path.relative_to(root).parts
    except ValueError:
        rel_parts = path.parts
    return any(part.startswith(".") for part in rel_parts)


async def scan_local_folder(folder_path: Path) -> ScanFolderResult:
    resolved = folder_path.expanduser().resolve()
    if not resolved.exists():
        raise FileNotFoundError(f"Folder not found: {resolved}")
    if not resolved.is_dir():
        raise NotADirectoryError(f"Path is not a directory: {resolved}")

    video_files = sorted(
        p
        for p in resolved.rglob("*")
        if p.is_file()
        and p.suffix.lower() in VIDEO_EXTENSIONS
        and not p.name.endswith(".part")
        and not _is_hidden(p, resolved)
    )

    grouped: dict[tuple[str, str, int | None], list[tuple[Path, ParsedLink]]] = {}
    unrecognized: list[str] = []

    for path in video_files:
        try:
            parsed = parse_local_media_file(path)
        except ValueError:
            unrecognized.append(str(path))
            continue

        year_key = parsed.year if parsed.media_type == "movie" else None
        key = (parsed.media_type, _normalize_key(parsed.title), year_key)
        grouped.setdefault(key, []).append((path, parsed))

    items: list[ScannedMediaGroup] = []
    for entries in grouped.values():
        _, rep_parsed = entries[0]
        meta, _ = await fetch_metadata(rep_parsed)

        season_titles: dict[int, dict[int, str]] = {}
        if rep_parsed.media_type == "series":
            if meta and meta.episode_titles and rep_parsed.season is not None:
                season_titles[rep_parsed.season] = meta.episode_titles

            distinct_seasons = {
                p.season for _, p in entries if p.season is not None and p.season not in season_titles
            }
            for s_num in sorted(distinct_seasons):
                sample = next(p for _, p in entries if p.season == s_num)
                s_meta, _ = await fetch_metadata(sample)
                if s_meta and s_meta.episode_titles:
                    season_titles[s_num] = s_meta.episode_titles

        scanned_files: list[ScannedFileEntry] = []
        for path, parsed in entries:
            file_size = path.stat().st_size
            ep_title = parsed.filename
            if parsed.media_type == "series" and parsed.episode is not None:
                titles_for_season = season_titles.get(parsed.season or 1, {})
                ep_title = titles_for_season.get(
                    parsed.episode, f"Episode {parsed.episode}"
                )
            scanned_files.append(
                ScannedFileEntry(
                    file_path=str(path),
                    filename=parsed.filename,
                    file_size=file_size,
                    season_number=parsed.season,
                    episode_number=parsed.episode,
                    episode_title=ep_title,
                )
            )

        scanned_files.sort(
            key=lambda f: (f.season_number or 0, f.episode_number or 0, f.filename)
        )

        items.append(
            ScannedMediaGroup(
                title=meta.title if meta else rep_parsed.title,
                media_type=rep_parsed.media_type,
                category=meta.category if meta else rep_parsed.media_type,
                year=rep_parsed.year,
                tmdb_id=meta.tmdb_id if meta else None,
                imdb_id=meta.imdb_id if meta else None,
                overview=meta.overview if meta else "",
                poster_url=meta.poster_url if meta else None,
                files=scanned_files,
            )
        )

    return ScanFolderResult(
        folder_path=str(resolved),
        total_video_files=len(video_files),
        items=items,
        unrecognized_files=unrecognized,
    )


def move_file_safely(src: Path, target: Path) -> Path:
    """Move an existing local file to target without overwriting an existing different file."""
    src_resolved = src.resolve()
    target.parent.mkdir(parents=True, exist_ok=True)
    target_resolved = target.resolve()

    if src_resolved == target_resolved:
        return target_resolved

    dest = target_resolved
    if dest.exists():
        stem = dest.stem
        suffix = dest.suffix
        counter = 1
        while dest.exists():
            dest = dest.with_name(f"{stem} ({counter}){suffix}")
            counter += 1

    shutil.move(str(src_resolved), str(dest))
    return dest
