from dataclasses import replace

import httpx
from fastapi import APIRouter, HTTPException

from app.schemas.parser import (
    AnalyzeLinkRequest,
    AnalyzeLinkResponse,
    EpisodeLinkItem,
    MetadataSearchRequest,
    MetadataSearchResultItem,
)
from app.services.link_parser import generate_episode_urls, parse_media_url
from app.services.metadata import (
    fetch_metadata,
    fetch_metadata_by_id,
    search_metadata,
)

router = APIRouter(prefix="/api/parser", tags=["Parser"])


@router.post("/search", response_model=list[MetadataSearchResultItem])
async def search_media_metadata(
    payload: MetadataSearchRequest,
) -> list[MetadataSearchResultItem]:
    try:
        items = await search_metadata(
            query=payload.query,
            provider=payload.provider,
            media_type=payload.media_type,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except httpx.HTTPError as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Metadata provider error ({type(exc).__name__})",
        ) from exc

    return [
        MetadataSearchResultItem(
            provider=item.provider,
            external_id=item.external_id,
            title=item.title,
            year=item.year,
            media_type=item.media_type,
            category=item.category,
            poster_url=item.poster_url,
            episode_count=item.episode_count,
            overview=item.overview,
        )
        for item in items
    ]


@router.post("/analyze", response_model=AnalyzeLinkResponse)
async def analyze_link(payload: AnalyzeLinkRequest) -> AnalyzeLinkResponse:
    url_str = str(payload.url)

    try:
        parsed = parse_media_url(url_str)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    lookup_parsed = replace(
        parsed,
        title=payload.title_override.strip() if payload.title_override else parsed.title,
        season=payload.season_override if payload.season_override is not None else parsed.season,
    )

    if payload.external_id and payload.provider in {"omdb", "anilist"}:
        meta, warning = await fetch_metadata_by_id(
            provider=payload.provider,
            external_id=payload.external_id,
            media_type=lookup_parsed.media_type,
            season=lookup_parsed.season,
            fallback_title=lookup_parsed.title,
        )
    else:
        meta, warning = await fetch_metadata(lookup_parsed, provider=payload.provider)

    episodes: list[EpisodeLinkItem] = []
    if lookup_parsed.media_type == "series":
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
        title=meta.title if meta else lookup_parsed.title,
        media_type=lookup_parsed.media_type,
        category=meta.category if meta else lookup_parsed.media_type,
        year=lookup_parsed.year,
        season=lookup_parsed.season,
        tmdb_id=meta.tmdb_id if meta else None,
        imdb_id=meta.imdb_id if meta else None,
        overview=meta.overview if meta else "",
        poster_url=meta.poster_url if meta else None,
        download_url=url_str,
        tmdb_warning=warning,
        episodes=episodes,
    )
