import httpx
from fastapi import APIRouter, HTTPException

from app.core.config import settings
from app.schemas.parser import AnalyzeLinkRequest, AnalyzeLinkResponse, EpisodeLinkItem
from app.services.link_parser import generate_episode_urls, parse_media_url
from app.services.tmdb_client import TmdbClient

router = APIRouter(prefix="/api/parser", tags=["Parser"])


@router.post("/analyze", response_model=AnalyzeLinkResponse)
async def analyze_link(payload: AnalyzeLinkRequest) -> AnalyzeLinkResponse:
    url_str = str(payload.url)

    try:
        parsed = parse_media_url(url_str)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    tmdb_info = None
    if settings.tmdb_api_key:
        client = TmdbClient(api_key=settings.tmdb_api_key)
        try:
            tmdb_info = await client.fetch_media_info(parsed)
        except httpx.HTTPError:
            tmdb_info = None

    episodes: list[EpisodeLinkItem] = []
    if parsed.media_type == "series":
        ep_count = payload.episode_count_override or (
            tmdb_info.episode_count if tmdb_info else None
        )
        if ep_count:
            ep_titles = (tmdb_info.episode_titles or {}) if tmdb_info else {}
            for ep_num, ep_url in generate_episode_urls(url_str, ep_count):
                episodes.append(
                    EpisodeLinkItem(
                        episode_number=ep_num,
                        title=ep_titles.get(ep_num, f"Episode {ep_num}"),
                        url=ep_url,
                    )
                )

    return AnalyzeLinkResponse(
        title=tmdb_info.title if tmdb_info else parsed.title,
        media_type=parsed.media_type,
        category=tmdb_info.category if tmdb_info else parsed.media_type,
        year=parsed.year,
        season=parsed.season,
        tmdb_id=tmdb_info.tmdb_id if tmdb_info else None,
        overview=tmdb_info.overview if tmdb_info else "",
        poster_url=tmdb_info.poster_url if tmdb_info else None,
        download_url=url_str,
        episodes=episodes,
    )
