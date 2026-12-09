import httpx

from app.core.config import settings
from app.services.anilist_client import AniListClient
from app.services.link_parser import ParsedLink
from app.services.omdb_client import OmdbClient
from app.services.tmdb_client import MediaMetadata, TmdbClient


def _normalize_title(text: str) -> str:
    return "".join(ch.lower() for ch in text if ch.isalnum())


async def fetch_metadata(parsed: ParsedLink) -> tuple[MediaMetadata | None, str | None]:
    """Fetch metadata across configured providers (OMDb -> TMDb -> keyless AniList)."""
    errors: list[str] = []

    if settings.omdb_api_key:
        try:
            info = await OmdbClient(api_key=settings.omdb_api_key).fetch_media_info(parsed)
            if info is not None:
                return info, None
        except httpx.HTTPError as exc:
            errors.append(f"OMDb ({type(exc).__name__})")

    if settings.tmdb_api_key:
        try:
            info = await TmdbClient(api_key=settings.tmdb_api_key).fetch_media_info(parsed)
            if info is not None:
                return info, None
        except httpx.HTTPError as exc:
            errors.append(f"TMDb ({type(exc).__name__})")

    try:
        ani_info = await AniListClient().fetch_media_info(parsed)
        if ani_info is not None and _normalize_title(parsed.title) in _normalize_title(ani_info.title):
            return ani_info, None
    except httpx.HTTPError:
        pass

    if not settings.omdb_api_key and not settings.tmdb_api_key:
        return None, "Configure an OMDb API key in Settings for full metadata."
    if errors:
        return None, f"Metadata lookup failed: {', '.join(errors)}."
    return None, f'No matching metadata found for "{parsed.title}".'
