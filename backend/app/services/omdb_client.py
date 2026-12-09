import httpx

from app.services.link_parser import MediaType, ParsedLink
from app.services.tmdb_client import Category, MediaMetadata

OMDB_BASE_URL = "https://www.omdbapi.com/"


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

    async def fetch_media_info(self, parsed: ParsedLink) -> MediaMetadata | None:
        if not self.api_key:
            return None

        omdb_type = "movie" if parsed.media_type == "movie" else "series"

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            params: dict[str, str | int] = {"t": parsed.title, "type": omdb_type}
            if parsed.year is not None:
                params["y"] = parsed.year

            data = await self._get(client, params)

            # Fallback to search endpoint if exact title lookup missed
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

            imdb_id = data.get("imdbID")
            poster = data.get("Poster")
            poster_url = poster if poster and poster != "N/A" else None
            plot = data.get("Plot")
            overview = plot if plot and plot != "N/A" else ""

            category = detect_omdb_category(
                media_type=parsed.media_type,
                genre=data.get("Genre", ""),
                language=data.get("Language", ""),
                country=data.get("Country", ""),
            )

            episode_count: int | None = None
            episode_titles: dict[int, str] | None = None

            if parsed.media_type == "series" and parsed.season is not None:
                season_params: dict[str, str | int] = {
                    "Season": parsed.season,
                }
                if imdb_id:
                    season_params["i"] = imdb_id
                else:
                    season_params["t"] = data.get("Title", parsed.title)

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
                title=data.get("Title") or parsed.title,
                overview=overview,
                category=category,
                poster_url=poster_url,
                tmdb_id=None,
                imdb_id=imdb_id,
                episode_count=episode_count,
                episode_titles=episode_titles,
            )
