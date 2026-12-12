from dataclasses import dataclass, replace
from typing import Literal

import httpx

from app.core.config import settings
from app.services.anilist_client import AniListClient
from app.services.link_parser import MediaType, ParsedLink
from app.services.omdb_client import OmdbClient
from app.services.tmdb_client import Category, MediaMetadata, TmdbClient

MetadataProvider = Literal["auto", "omdb", "tmdb", "anilist"]
SearchProvider = Literal["omdb", "anilist"]


@dataclass(frozen=True)
class MetadataSearchResult:
    provider: SearchProvider
    external_id: str
    title: str
    year: int | None
    media_type: MediaType
    category: Category
    poster_url: str | None
    episode_count: int | None = None
    overview: str = ""


def _normalize_title(text: str) -> str:
    return "".join(ch.lower() for ch in text if ch.isalnum())


async def _enrich_anilist_titles(
    info: MediaMetadata, base_title: str | None = None
) -> MediaMetadata:
    if (
        info.episode_titles
        or not info.episode_count
        or not settings.omdb_api_key
    ):
        return info

    omdb = OmdbClient(api_key=settings.omdb_api_key)
    for candidate_title in dict.fromkeys(t for t in [info.title, base_title] if t):
        try:
            titles = await omdb.fetch_flattened_episode_titles(
                candidate_title, info.episode_count
            )
            if titles:
                return replace(info, episode_titles=titles)
        except httpx.HTTPError:
            break
    return info


async def fetch_metadata_by_id(
    provider: SearchProvider,
    external_id: str,
    media_type: MediaType | None = None,
    season: int | None = None,
    fallback_title: str | None = None,
) -> tuple[MediaMetadata | None, str | None]:
    if provider == "omdb":
        if not settings.omdb_api_key:
            return None, "OMDb API key is not configured in Settings."
        try:
            info = await OmdbClient(api_key=settings.omdb_api_key).fetch_by_id(
                external_id, media_type=media_type, season=season
            )
            if info is None:
                return None, f'Could not load OMDb entry "{external_id}".'
            return info, None
        except httpx.HTTPError as exc:
            return None, f"OMDb lookup failed ({type(exc).__name__})."

    if provider == "anilist":
        try:
            anilist_id = int(external_id)
        except ValueError:
            return None, "Invalid AniList ID."
        try:
            info = await AniListClient().fetch_by_id(anilist_id)
            if info is None:
                return None, f'Could not load AniList entry "{external_id}".'
            info = await _enrich_anilist_titles(info, base_title=fallback_title)
            return info, None
        except httpx.HTTPError as exc:
            return None, f"AniList lookup failed ({type(exc).__name__})."

    return None, "Unsupported metadata provider."


async def search_metadata(
    query: str,
    provider: SearchProvider,
    media_type: MediaType | None = None,
) -> list[MetadataSearchResult]:
    if provider == "omdb":
        if not settings.omdb_api_key:
            raise ValueError("OMDb API key is not configured in Settings.")
        items = await OmdbClient(api_key=settings.omdb_api_key).search(
            query, media_type=media_type
        )
        return [
            MetadataSearchResult(
                provider="omdb",
                external_id=item.imdb_id,
                title=item.title,
                year=item.year,
                media_type=item.media_type,
                category=item.media_type,
                poster_url=item.poster_url,
            )
            for item in items
        ]

    ani_items = await AniListClient().search(query)
    return [
        MetadataSearchResult(
            provider="anilist",
            external_id=str(item.anilist_id),
            title=item.title,
            year=item.year,
            media_type=item.media_type,
            category="anime",
            poster_url=item.poster_url,
            episode_count=item.episode_count,
            overview=item.overview,
        )
        for item in ani_items
    ]


async def fetch_metadata(
    parsed: ParsedLink,
    provider: MetadataProvider = "auto",
) -> tuple[MediaMetadata | None, str | None]:
    """Fetch metadata via explicit provider or fallback chain (OMDb -> TMDb -> AniList)."""
    errors: list[str] = []

    if provider == "anilist":
        try:
            ani_info = await AniListClient().fetch_media_info(parsed)
            if ani_info is not None:
                ani_info = await _enrich_anilist_titles(ani_info, base_title=parsed.title)
                return ani_info, None
            return None, f'No matching anime found on AniList for "{parsed.title}".'
        except httpx.HTTPError as exc:
            return None, f"AniList lookup failed ({type(exc).__name__})."

    if provider == "omdb":
        if not settings.omdb_api_key:
            return None, "OMDb API key is not configured in Settings."
        try:
            info = await OmdbClient(api_key=settings.omdb_api_key).fetch_media_info(parsed)
            if info is not None:
                return info, None
            return None, f'No matching entry found on OMDb for "{parsed.title}".'
        except httpx.HTTPError as exc:
            return None, f"OMDb lookup failed ({type(exc).__name__})."

    if provider == "tmdb":
        if not settings.tmdb_api_key:
            return None, "TMDb API key is not configured in Settings."
        try:
            info = await TmdbClient(api_key=settings.tmdb_api_key).fetch_media_info(parsed)
            if info is not None:
                return info, None
            return None, f'No matching entry found on TMDb for "{parsed.title}".'
        except httpx.HTTPError as exc:
            return None, f"TMDb lookup failed ({type(exc).__name__})."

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
            ani_info = await _enrich_anilist_titles(ani_info, base_title=parsed.title)
            return ani_info, None
    except httpx.HTTPError:
        pass

    if not settings.omdb_api_key and not settings.tmdb_api_key:
        return None, "Configure an OMDb API key in Settings for full metadata."
    if errors:
        return None, f"Metadata lookup failed: {', '.join(errors)}."
    return None, f'No matching metadata found for "{parsed.title}".'
