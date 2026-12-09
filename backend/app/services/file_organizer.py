import os
import re
import shutil
from pathlib import Path

CATEGORY_DIRS = {
    "series": "Series",
    "movie": "Movies",
    "anime": "Anime",
    "animation": "Animation",
}

_INVALID_CHARS_RE = re.compile(r'[<>:"/\\|?*\x00-\x1f]')


def sanitize_filename(name: str, fallback: str = "file") -> str:
    """Remove characters disallowed on Windows or Linux filesystems."""
    cleaned = _INVALID_CHARS_RE.sub("_", name).strip().rstrip(".")
    return cleaned or fallback


def build_media_target_path(
    base_dir: Path,
    category: str,
    title: str,
    filename: str,
    media_type: str = "series",
    season_number: int | None = None,
    year: int | None = None,
) -> Path:
    """Build organized destination path across Windows and Linux."""
    category_dir = CATEGORY_DIRS.get(category, "Other")
    safe_title = sanitize_filename(title, fallback="Unknown")
    safe_filename = sanitize_filename(filename, fallback="download.bin")

    if media_type == "movie":
        folder_name = f"{safe_title} ({year})" if year else safe_title
        return base_dir / category_dir / folder_name / safe_filename

    if season_number is not None:
        season_folder = f"Season {season_number:02d}"
        return base_dir / category_dir / safe_title / season_folder / safe_filename

    return base_dir / category_dir / safe_title / safe_filename


def build_temp_path(target_path: Path) -> Path:
    return Path(f"{target_path}.part")


def finalize_download(temp_path: Path, target_path: Path) -> Path:
    """Move completed .part file to its final destination cleanly."""
    target_path.parent.mkdir(parents=True, exist_ok=True)
    if temp_path.resolve() == target_path.resolve():
        return target_path
    try:
        os.replace(temp_path, target_path)
    except OSError:
        shutil.move(str(temp_path), str(target_path))
    return target_path
