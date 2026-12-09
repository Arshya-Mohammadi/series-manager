from dataclasses import dataclass
from typing import Literal
from app.services.link_parser import MediaType, ParsedLink
import httpx

Category = Literal["series", "movie", "anime", "animation"]

TMDB_BASE_URL = "https://api.themoviedb.org/3"
TMDB_IMAGE_BASE_URL = "https://image.tmdb.org/t/p/w500"
ANIMATION_GENRE_ID = 16

@dataclass(frozen=True)
class TmdbMediaInfo:
    title: str
    overview: str
    category: Category
    poster_url: str | None
    tmdb_id: int | None = None
    imdb_id: str | None = None
    episode_count: int | None = None
    episode_titles: dict[int, str] | None = None


MediaMetadata = TmdbMediaInfo

def detect_category(
    media_type: MediaType,
    genre_ids: list[int],
    original_language: str,
) -> Category:
    if ANIMATION_GENRE_ID in genre_ids:
        if original_language.lower() == "ja":
            return "anime"
        return "animation"
    return media_type

class TmdbClient:
    def __init__(self, api_key: str, timeout: float = 15.0) -> None:
        self.api_key = api_key
        self.timeout = timeout

    @staticmethod
    def _build_poster_url(poster_path: str | None) -> str | None:
        if not poster_path:
            return None
        return f"{TMDB_IMAGE_BASE_URL}{poster_path}"

    async def _get(self, path: str, params: dict | None = None) -> dict:
        query_params = {"api_key": self.api_key}
        if params:
            query_params.update(params)

        async with httpx.AsyncClient(
            base_url=TMDB_BASE_URL, timeout=self.timeout
        ) as client:
            for attempt in range(2):
                try:
                    response = await client.get(path, params=query_params)
                    response.raise_for_status()
                    return response.json()
                except (httpx.TimeoutException, httpx.ConnectError):
                    if attempt == 1:
                        raise
            raise RuntimeError("Unreachable")

    async def fetch_media_info(self, parsed: ParsedLink) -> TmdbMediaInfo | None:
        if not self.api_key:
            return None

        if parsed.media_type == "movie":
            return await self._fetch_movie(parsed)
        return await self._fetch_series(parsed)

    async def _fetch_movie(self, parsed: ParsedLink) -> TmdbMediaInfo | None:
        params: dict[str, str | int] = {"query": parsed.title}
        if parsed.year is not None:
            params["year"] = parsed.year

        data = await self._get("/search/movie", params=params)
        results = data.get("results") or []
        if not results:
            return None

        item = results[0]
        return TmdbMediaInfo(
            tmdb_id=item["id"],
            title=item.get("title", parsed.title),
            overview=item.get("overview", ""),
            category=detect_category(
                "movie",
                item.get("genre_ids", []),
                item.get("original_language", ""),
            ),
            poster_url=self._build_poster_url(item.get("poster_path")),
        )

    async def _fetch_series(self, parsed: ParsedLink) -> TmdbMediaInfo | None:
        params: dict[str, str | int] = {"query": parsed.title}
        if parsed.year is not None:
            params["first_air_date_year"] = parsed.year

        data = await self._get("/search/tv", params=params)
        results = data.get("results") or []
        if not results:
            return None

        item = results[0]
        show_id = item["id"]

        episode_count: int | None = None
        episode_titles: dict[int, str] | None = None

        if parsed.season is not None:
            season_data = await self._get(f"/tv/{show_id}/season/{parsed.season}")
            episodes = season_data.get("episodes") or []
            episode_count = len(episodes)
            episode_titles = {
                ep["episode_number"]: ep.get("name", f"Episode {ep['episode_number']}")
                for ep in episodes
            }

        return TmdbMediaInfo(
            tmdb_id=show_id,
            title=item.get("name", parsed.title),
            overview=item.get("overview", ""),
            category=detect_category(
                "series",
                item.get("genre_ids", []),
                item.get("original_language", ""),
            ),
            poster_url=self._build_poster_url(item.get("poster_path")),
            episode_count=episode_count,
            episode_titles=episode_titles,
        )