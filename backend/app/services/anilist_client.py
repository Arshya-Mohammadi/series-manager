import re
from dataclasses import dataclass

import httpx

from app.services.link_parser import MediaType, ParsedLink
from app.services.tmdb_client import MediaMetadata

ANILIST_URL = "https://graphql.anilist.co"

_SEARCH_QUERY = """
query ($search: String, $perPage: Int) {
  Page(perPage: $perPage) {
    media(search: $search, type: ANIME) {
      id
      title {
        english
        romaji
      }
      format
      seasonYear
      description(asHtml: false)
      episodes
      coverImage {
        large
      }
    }
  }
}
"""

_BY_ID_QUERY = """
query ($id: Int) {
  Media(id: $id, type: ANIME) {
    id
    title {
      english
      romaji
    }
    format
    description(asHtml: false)
    episodes
    coverImage {
      large
    }
    streamingEpisodes {
      title
    }
  }
}
"""

_BY_SEARCH_QUERY = """
query ($search: String, $formatIn: [MediaFormat]) {
  Media(search: $search, type: ANIME, format_in: $formatIn) {
    id
    title {
      english
      romaji
    }
    format
    description(asHtml: false)
    episodes
    coverImage {
      large
    }
    streamingEpisodes {
      title
    }
  }
}
"""

_EP_PREFIX_RE = re.compile(r"^Episode\s+(\d+)\s*[-:]\s*(.+)$", re.IGNORECASE)


@dataclass(frozen=True)
class AniListSearchItem:
    anilist_id: int
    title: str
    year: int | None
    media_type: MediaType
    episode_count: int | None
    overview: str
    poster_url: str | None


def _clean_description(raw: str | None) -> str:
    return re.sub(r"<[^>]+>", "", raw or "").strip()


def _extract_streaming_titles(
    streaming_eps: list[dict] | None, expected_count: int | None
) -> dict[int, str] | None:
    if not streaming_eps or not expected_count or len(streaming_eps) != expected_count:
        return None

    titles: dict[int, str] = {}
    for idx, entry in enumerate(streaming_eps, start=1):
        raw_title = str(entry.get("title") or "").strip()
        m = _EP_PREFIX_RE.match(raw_title)
        if m:
            ep_num = int(m.group(1))
            ep_title = m.group(2).strip()
        else:
            ep_num = idx
            ep_title = raw_title

        if not ep_title or ep_title.lower() == "untitled":
            return None
        titles[ep_num] = ep_title

    return titles or None


class AniListClient:
    """Keyless GraphQL client for anime search and metadata via AniList."""

    def __init__(self, timeout: float = 10.0) -> None:
        self.timeout = timeout

    async def search(self, query: str, per_page: int = 10) -> list[AniListSearchItem]:
        if not query.strip():
            return []

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            resp = await client.post(
                ANILIST_URL,
                json={
                    "query": _SEARCH_QUERY,
                    "variables": {"search": query.strip(), "perPage": per_page},
                },
            )
            resp.raise_for_status()
            items = ((resp.json().get("data") or {}).get("Page") or {}).get("media") or []

        results: list[AniListSearchItem] = []
        for m in items:
            titles = m.get("title") or {}
            title = titles.get("english") or titles.get("romaji") or query
            fmt = str(m.get("format") or "").upper()
            media_type: MediaType = "movie" if fmt == "MOVIE" else "series"
            results.append(
                AniListSearchItem(
                    anilist_id=m["id"],
                    title=title,
                    year=m.get("seasonYear"),
                    media_type=media_type,
                    episode_count=m.get("episodes"),
                    overview=_clean_description(m.get("description")),
                    poster_url=(m.get("coverImage") or {}).get("large"),
                )
            )
        return results

    async def fetch_by_id(self, anilist_id: int) -> MediaMetadata | None:
        async with httpx.AsyncClient(timeout=self.timeout) as client:
            resp = await client.post(
                ANILIST_URL,
                json={"query": _BY_ID_QUERY, "variables": {"id": anilist_id}},
            )
            resp.raise_for_status()
            media = (resp.json().get("data") or {}).get("Media")
            if not media:
                return None
            return self._to_metadata(media, fallback_title="Unknown")

    async def fetch_media_info(self, parsed: ParsedLink) -> MediaMetadata | None:
        search = parsed.title
        if parsed.media_type == "series" and parsed.season and parsed.season > 1:
            search = f"{parsed.title} Season {parsed.season}"

        format_in = ["MOVIE"] if parsed.media_type == "movie" else ["TV", "ONA", "OVA"]

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            resp = await client.post(
                ANILIST_URL,
                json={
                    "query": _BY_SEARCH_QUERY,
                    "variables": {"search": search, "formatIn": format_in},
                },
            )
            resp.raise_for_status()
            media = (resp.json().get("data") or {}).get("Media")
            if not media:
                return None

            is_movie = parsed.media_type == "movie"
            return self._to_metadata(media, fallback_title=parsed.title, is_movie=is_movie)

    @staticmethod
    def _to_metadata(
        media: dict, fallback_title: str, is_movie: bool | None = None
    ) -> MediaMetadata:
        titles = media.get("title") or {}
        title = titles.get("english") or titles.get("romaji") or fallback_title
        fmt = str(media.get("format") or "").upper()
        movie_flag = (fmt == "MOVIE") if is_movie is None else is_movie
        ep_count = None if movie_flag else media.get("episodes")
        ep_titles = (
            None
            if movie_flag
            else _extract_streaming_titles(media.get("streamingEpisodes"), ep_count)
        )

        return MediaMetadata(
            title=title,
            overview=_clean_description(media.get("description")),
            category="anime",
            poster_url=(media.get("coverImage") or {}).get("large"),
            episode_count=ep_count,
            episode_titles=ep_titles,
        )
