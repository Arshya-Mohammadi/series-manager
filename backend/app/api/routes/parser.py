import httpx
from fastapi import APIRouter, HTTPException

from app.core.config import settings
from app.schemas.parser import AnalyzeLinkRequest, AnalyzeLinkResponse, EpisodeLinkItem
from app.services.anilist_client import AniListClient
from app.services.link_parser import generate_episode_urls, parse_media_url
from app.services.omdb_client import OmdbClient
from app.services.tmdb_client import MediaMetadata, TmdbClient

router = APIRouter(prefix="/api/parser", tags=["Parser"])


def _normalize_title(text: str) -> str:
    return "".join(ch.lower() for ch in text if ch.isalnum())


async def _fetch_metadata(parsed) -> tuple[MediaMetadata | None, str | None]:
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

    # Keyless AniList fallback (only accept close title matches so non-anime isn't misidentified)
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


@router.post("/analyze", response_model=AnalyzeLinkResponse)
async def analyze_link(payload: AnalyzeLinkRequest) -> AnalyzeLinkResponse:
    url_str = str(payload.url)

    try:
        parsed = parse_media_url(url_str)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    meta, warning = await _fetch_metadata(parsed)

    episodes: list[EpisodeLinkItem] = []
    if parsed.media_type == "series":
        ep_count = payload.episode_count_override or (
            meta.episode_count if meta else None
        )
        if ep_count:
            ep_titles = (meta.episode_titles or {}) if meta else {}
            for ep_num, ep_url in generate_episode_urls(url_str, ep_count):
                episodes.append(
                    EpisodeLinkItem(
                        episode_number=ep_num,
                        title=ep_titles.get(ep_num, f"Episode {ep_num}"),
                        url=ep_url,
                    )
                )

    return AnalyzeLinkResponse(
        title=meta.title if meta else parsed.title,
        media_type=parsed.media_type,
        category=meta.category if meta else parsed.media_type,
        year=parsed.year,
        season=parsed.season,
        tmdb_id=meta.tmdb_id if meta else None,
        imdb_id=meta.imdb_id if meta else None,
        overview=meta.overview if meta else "",
        poster_url=meta.poster_url if meta else None,
        download_url=url_str,
        tmdb_warning=warning,
        episodes=episodes,
    )
