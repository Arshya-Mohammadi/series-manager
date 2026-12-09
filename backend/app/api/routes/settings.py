from pathlib import Path

from fastapi import APIRouter, Depends

from app.api.dependencies import get_download_engine
from app.core.config import settings
from app.downloader.engine import DownloadEngine
from app.schemas.settings import SettingsRead, SettingsUpdate

router = APIRouter(prefix="/api/settings", tags=["Settings"])

_ENV_PATH = Path(".env")


def _persist_env_updates(updates: dict[str, str]) -> None:
    lines: list[str] = []
    if _ENV_PATH.exists():
        lines = _ENV_PATH.read_text(encoding="utf-8").splitlines()

    existing: dict[str, int] = {}
    for idx, line in enumerate(lines):
        stripped = line.strip()
        if not stripped or stripped.startswith("#") or "=" not in stripped:
            continue
        key = stripped.split("=", 1)[0].strip()
        existing[key] = idx

    for key, value in updates.items():
        new_line = f"{key}={value}"
        if key in existing:
            lines[existing[key]] = new_line
        else:
            lines.append(new_line)

    _ENV_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")


@router.get("", response_model=SettingsRead)
async def get_settings() -> SettingsRead:
    return SettingsRead(
        download_dir=str(settings.download_dir),
        max_concurrent_downloads=settings.max_concurrent_downloads,
        default_segments=settings.default_segments,
        has_omdb_api_key=bool(settings.omdb_api_key),
        has_tmdb_api_key=bool(settings.tmdb_api_key),
    )


@router.patch("", response_model=SettingsRead)
async def update_settings(
    payload: SettingsUpdate,
    engine: DownloadEngine = Depends(get_download_engine),
) -> SettingsRead:
    env_updates: dict[str, str] = {}

    if payload.download_dir is not None:
        settings.download_dir = Path(payload.download_dir).expanduser()
        env_updates["DOWNLOAD_DIR"] = str(settings.download_dir)

    if payload.max_concurrent_downloads is not None:
        settings.max_concurrent_downloads = payload.max_concurrent_downloads
        await engine.set_max_concurrent(payload.max_concurrent_downloads)
        env_updates["MAX_CONCURRENT_DOWNLOADS"] = str(payload.max_concurrent_downloads)

    if payload.default_segments is not None:
        settings.default_segments = payload.default_segments
        env_updates["DEFAULT_SEGMENTS"] = str(payload.default_segments)

    if payload.omdb_api_key is not None:
        settings.omdb_api_key = payload.omdb_api_key.strip()
        env_updates["OMDB_API_KEY"] = settings.omdb_api_key

    if payload.tmdb_api_key is not None:
        settings.tmdb_api_key = payload.tmdb_api_key.strip()
        env_updates["TMDB_API_KEY"] = settings.tmdb_api_key

    if env_updates:
        _persist_env_updates(env_updates)

    return SettingsRead(
        download_dir=str(settings.download_dir),
        max_concurrent_downloads=settings.max_concurrent_downloads,
        default_segments=settings.default_segments,
        has_omdb_api_key=bool(settings.omdb_api_key),
        has_tmdb_api_key=bool(settings.tmdb_api_key),
    )
