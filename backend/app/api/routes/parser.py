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
from app.services.link_parser import (
    ParsedLink,
    extract_filename_from_url,
    generate_episode_urls,
    generate_wildcard_episode_urls,
    parse_media_url,
)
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
    url_str = payload.url.strip()
    uses_wildcard = "*" in url_str
    warning: str | None = None

    try:
        parsed = parse_media_url(url_str)
    except ValueError as exc:
        if not (payload.title_override or uses_wildcard or payload.media_type_override or payload.season_override is not None):
            warning = f"{exc}. Use Edit Metadata to set title, season, and episodes manually."
        fallback_filename = extract_filename_from_url(url_str) or "media.mkv"
        fallback_type = payload.media_type_override or (
            "series" if (uses_wildcard or payload.season_override is not None) else "movie"
        )
        parsed = ParsedLink(
            title=payload.title_override.strip() if payload.title_override else "Unknown Media",
            media_type=fallback_type,
            season=payload.season_override if payload.season_override is not None else (1 if fallback_type == "series" else None),
            episode=payload.episode_start if payload.episode_start is not None else (1 if fallback_type == "series" else None),
            year=None,
            filename=fallback_filename,
            original_url=url_str,
        )

    effective_media_type = payload.media_type_override or (
        "series" if (uses_wildcard and parsed.media_type == "movie") else parsed.media_type
    )
    effective_season = (
        payload.season_override
        if payload.season_override is not None
        else (parsed.season if parsed.season is not None else (1 if effective_media_type == "series" else None))
    )

    lookup_parsed = replace(
        parsed,
        title=payload.title_override.strip() if payload.title_override else parsed.title,
        media_type=effective_media_type,
        season=effective_season,
    )

    meta = None
    if lookup_parsed.title != "Unknown Media" or (payload.external_id and payload.provider in {"omdb", "anilist"}):
        if payload.external_id and payload.provider in {"omdb", "anilist"}:
            meta, meta_warning = await fetch_metadata_by_id(
                provider=payload.provider,
                external_id=payload.external_id,
                media_type=lookup_parsed.media_type,
                season=lookup_parsed.season,
                fallback_title=lookup_parsed.title,
            )
        else:
            meta, meta_warning = await fetch_metadata(lookup_parsed, provider=payload.provider)
        if meta_warning:
            warning = meta_warning

    episodes: list[EpisodeLinkItem] = []
    if lookup_parsed.media_type == "series" or uses_wildcard:
        ep_titles = (meta.episode_titles or {}) if meta else {}
        if uses_wildcard:
            start_ep = payload.episode_start or 1
            if payload.episode_end is not None:
                end_ep = payload.episode_end
            elif payload.episode_count_override is not None:
                end_ep = start_ep + payload.episode_count_override - 1
            elif meta and meta.episode_count:
                end_ep = start_ep + meta.episode_count - 1
            else:
                end_ep = start_ep
            try:
                for ep_num, ep_url in generate_wildcard_episode_urls(
                    url_str, start_ep, end_ep, zero_pad=payload.zero_pad
                ):
                    episodes.append(
                        EpisodeLinkItem(
                            episode_number=ep_num,
                            title=ep_titles.get(ep_num, f"Episode {ep_num}"),
                            url=ep_url,
                        )
                    )
            except ValueError as exc:
                raise HTTPException(status_code=400, detail=str(exc)) from exc
        else:
            ep_count = payload.episode_count_override or (
                (payload.episode_end - (payload.episode_start or 1) + 1)
                if payload.episode_end is not None
                else (meta.episode_count if meta else None)
            )
            if ep_count:
                try:
                    generated = generate_episode_urls(url_str, ep_count)
                    start_filter = payload.episode_start
                    end_filter = payload.episode_end
                    for ep_num, ep_url in generated:
                        if start_filter is not None and ep_num < start_filter:
                            continue
                        if end_filter is not None and ep_num > end_filter:
                            continue
                        episodes.append(
                            EpisodeLinkItem(
                                episode_number=ep_num,
                                title=ep_titles.get(ep_num, f"Episode {ep_num}"),
                                url=ep_url,
                            )
                        )
                except ValueError:
                    target_ep = payload.episode_start or lookup_parsed.episode or 1
                    episodes.append(
                        EpisodeLinkItem(
                            episode_number=target_ep,
                            title=ep_titles.get(target_ep, f"Episode {target_ep}"),
                            url=url_str,
                        )
                    )
                    hint = "No SxxExx pattern found in URL — replace the episode number with '*' to batch-generate links."
                    warning = f"{warning} {hint}".strip() if warning else hint
            elif payload.episode_start is not None or lookup_parsed.episode is not None:
                target_ep = payload.episode_start or lookup_parsed.episode or 1
                episodes.append(
                    EpisodeLinkItem(
                        episode_number=target_ep,
                        title=ep_titles.get(target_ep, f"Episode {target_ep}"),
                        url=url_str,
                    )
                )

    final_media_type = "series" if (lookup_parsed.media_type == "series" or uses_wildcard) else "movie"
    final_season = lookup_parsed.season if final_media_type == "series" else None
    if final_media_type == "series" and final_season is None:
        final_season = 1

    return AnalyzeLinkResponse(
        title=meta.title if meta else lookup_parsed.title,
        media_type=final_media_type,
        category=meta.category if meta else final_media_type,
        year=lookup_parsed.year,
        season=final_season,
        tmdb_id=meta.tmdb_id if meta else None,
        imdb_id=meta.imdb_id if meta else None,
        overview=meta.overview if meta else "",
        poster_url=meta.poster_url if meta else None,
        download_url=url_str,
        tmdb_warning=warning,
        uses_wildcard=uses_wildcard,
        episodes=episodes,
    )
