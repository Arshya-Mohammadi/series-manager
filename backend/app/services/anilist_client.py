import re

import httpx

from app.services.link_parser import ParsedLink
from app.services.tmdb_client import MediaMetadata

ANILIST_URL = "https://graphql.anilist.co"

_QUERY = """
query ($search: String, $formatIn: [MediaFormat]) {
  Media(search: $search, type: ANIME, format_in: $formatIn) {
    id
    title {
      english
      romaji
    }
    description(asHtml: false)
    episodes
    coverImage {
      large
    }
  }
}
"""


class AniListClient:
    """Keyless fallback client for anime metadata via AniList GraphQL."""

    def __init__(self, timeout: float = 10.0) -> None:
        self.timeout = timeout

    async def fetch_media_info(self, parsed: ParsedLink) -> MediaMetadata | None:
        search = parsed.title
        if parsed.media_type == "series" and parsed.season and parsed.season > 1:
            search = f"{parsed.title} Season {parsed.season}"

        format_in = ["MOVIE"] if parsed.media_type == "movie" else ["TV", "ONA", "OVA"]

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            resp = await client.post(
                ANILIST_URL,
                json={
                    "query": _QUERY,
                    "variables": {"search": search, "formatIn": format_in},
                },
            )
            resp.raise_for_status()
            media = (resp.json().get("data") or {}).get("Media")
            if not media:
                return None

            titles = media.get("title") or {}
            title = titles.get("english") or titles.get("romaji") or parsed.title
            raw_desc = media.get("description") or ""
            overview = re.sub(r"<[^>]+>", "", raw_desc).strip()
            cover = (media.get("coverImage") or {}).get("large")

            return MediaMetadata(
                title=title,
                overview=overview,
                category="anime",
                poster_url=cover,
                episode_count=media.get("episodes") if parsed.media_type == "series" else None,
            )
