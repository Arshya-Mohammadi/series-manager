import asyncio
import re
from dataclasses import dataclass

import httpx

from app.services.link_parser import MediaType, ParsedLink
from app.services.tmdb_client import Category, MediaMetadata

OMDB_BASE_URL = "https://www.omdbapi.com/"
_YEAR_PREFIX_RE = re.compile(r"^(\d{4})")


@dataclass(frozen=True)
class OmdbSearchItem:
    imdb_id: str
    title: str
    year: int | None
    media_type: MediaType
    poster_url: str | None


def detect_omdb_category(
    media_type: MediaType,
    genre: str,
    language: str,
    country: str,
) -> Category:
    genres = {g.strip().lower() for g in genre.split(",") if g.strip()}
    if "animation" in genres:
        if "japanese" in language.lower() or "japan" in country.lower():
            return "anime"
        return "animation"
    return media_type


class OmdbClient:
    """Async OMDb API client (works without VPN/filtering for movies, series, and anime)."""

    def __init__(self, api_key: str, timeout: float = 15.0) -> None:
        self.api_key = api_key
        self.timeout = timeout

    async def _get(self, client: httpx.AsyncClient, params: dict[str, str | int]) -> dict:
        query_params = {"apikey": self.api_key, **params}
        for attempt in range(2):
            try:
                response = await client.get(OMDB_BASE_URL, params=query_params)
                response.raise_for_status()
                return response.json()
            except (httpx.TimeoutException, httpx.ConnectError):
                if attempt == 1:
                    raise
        raise RuntimeError("Unreachable")

    async def search(
        self, query: str, media_type: MediaType | None = None
    ) -> list[OmdbSearchItem]:
        if not self.api_key or not query.strip():
            return []

        params: dict[str, str | int] = {"s": query.strip()}
        if media_type is not None:
            params["type"] = "movie" if media_type == "movie" else "series"

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            data = await self._get(client, params)

        if data.get("Response") != "True":
            return []

        results: list[OmdbSearchItem] = []
        for raw in data.get("Search") or []:
            raw_type = str(raw.get("Type", "")).lower()
            if raw_type not in {"movie", "series"}:
                continue
            imdb_id = raw.get("imdbID")
            if not imdb_id:
                continue
            year_match = _YEAR_PREFIX_RE.match(str(raw.get("Year", "")))
            poster = raw.get("Poster")
            results.append(
                OmdbSearchItem(
                    imdb_id=imdb_id,
                    title=raw.get("Title", query),
                    year=int(year_match.group(1)) if year_match else None,
                    media_type="movie" if raw_type == "movie" else "series",
                    poster_url=poster if poster and poster != "N/A" else None,
                )
            )
        return results

    async def fetch_by_id(
        self,
        imdb_id: str,
        media_type: MediaType | None = None,
        season: int | None = None,
    ) -> MediaMetadata | None:
        if not self.api_key:
            return None

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            data = await self._get(client, {"i": imdb_id})
            if data.get("Response") != "True":
                return None
            resolved_type: MediaType = (
                "movie"
                if (media_type == "movie" or str(data.get("Type", "")).lower() == "movie")
                else "series"
            )
            return await self._build_metadata(client, data, resolved_type, season)

    async def fetch_media_info(self, parsed: ParsedLink) -> MediaMetadata | None:
        if not self.api_key:
            return None

        omdb_type = "movie" if parsed.media_type == "movie" else "series"

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            params: dict[str, str | int] = {"t": parsed.title, "type": omdb_type}
            if parsed.year is not None:
                params["y"] = parsed.year

            data = await self._get(client, params)

            if data.get("Response") != "True":
                search_params: dict[str, str | int] = {"s": parsed.title, "type": omdb_type}
                if parsed.year is not None:
                    search_params["y"] = parsed.year
                search_data = await self._get(client, search_params)
                results = search_data.get("Search") or []
                if not results:
                    return None
                imdb_id = results[0].get("imdbID")
                if not imdb_id:
                    return None
                data = await self._get(client, {"i": imdb_id})
                if data.get("Response") != "True":
                    return None

            return await self._build_metadata(client, data, parsed.media_type, parsed.season)

    async def fetch_flattened_episode_titles(
        self, title: str, expected_count: int
    ) -> dict[int, str]:
        """Fetch sequential episode titles across IMDb seasons (e.g. for 366-ep anime)."""
        if not self.api_key or expected_count < 1:
            return {}

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            show = await self._get(client, {"t": title, "type": "series"})
            if show.get("Response") != "True":
                return {}

            imdb_id = show.get("imdbID")
            raw_seasons = str(show.get("totalSeasons", ""))
            if not imdb_id or not raw_seasons.isdigit():
                return {}

            total_seasons = min(25, int(raw_seasons))
            season_responses = await asyncio.gather(
                *[
                    self._get(client, {"i": imdb_id, "Season": s})
                    for s in range(1, total_seasons + 1)
                ],
                return_exceptions=True,
            )

            titles: dict[int, str] = {}
            counter = 1
            for resp in season_responses:
                if isinstance(resp, BaseException) or resp.get("Response") != "True":
                    continue
                episodes = sorted(
                    resp.get("Episodes") or [],
                    key=lambda ep: int(ep["Episode"]) if str(ep.get("Episode", "")).isdigit() else 0,
                )
                for ep in episodes:
                    if counter > expected_count:
                        return titles
                    ep_title = ep.get("Title")
                    if ep_title and ep_title != "N/A":
                        titles[counter] = ep_title
                    counter += 1
            return titles

    async def _build_metadata(
        self,
        client: httpx.AsyncClient,
        data: dict,
        media_type: MediaType,
        season: int | None,
    ) -> MediaMetadata:
        imdb_id = data.get("imdbID")
        poster = data.get("Poster")
        poster_url = poster if poster and poster != "N/A" else None
        plot = data.get("Plot")
        overview = plot if plot and plot != "N/A" else ""

        category = detect_omdb_category(
            media_type=media_type,
            genre=data.get("Genre", ""),
            language=data.get("Language", ""),
            country=data.get("Country", ""),
        )

        episode_count: int | None = None
        episode_titles: dict[int, str] | None = None

        if media_type == "series" and season is not None:
            season_params: dict[str, str | int] = {"Season": season}
            if imdb_id:
                season_params["i"] = imdb_id
            else:
                season_params["t"] = data.get("Title", "")

            season_data = await self._get(client, season_params)
            if season_data.get("Response") == "True":
                raw_episodes = season_data.get("Episodes") or []
                titles_map: dict[int, str] = {}
                for ep in raw_episodes:
                    ep_str = str(ep.get("Episode", ""))
                    if ep_str.isdigit():
                        ep_num = int(ep_str)
                        ep_title = ep.get("Title")
                        titles_map[ep_num] = (
                            ep_title
                            if ep_title and ep_title != "N/A"
                            else f"Episode {ep_num}"
                        )
                if titles_map:
                    episode_count = max(titles_map.keys())
                    episode_titles = titles_map

        return MediaMetadata(
            title=data.get("Title") or "Unknown",
            overview=overview,
            category=category,
            poster_url=poster_url,
            tmdb_id=None,
            imdb_id=imdb_id,
            episode_count=episode_count,
            episode_titles=episode_titles,
        )
