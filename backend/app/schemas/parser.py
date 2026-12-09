from pydantic import BaseModel, Field, HttpUrl

from app.services.link_parser import MediaType
from app.services.tmdb_client import Category


class AnalyzeLinkRequest(BaseModel):
    url: HttpUrl
    episode_count_override: int | None = Field(default=None, ge=1, le=500)


class EpisodeLinkItem(BaseModel):
    episode_number: int
    title: str
    url: str


class AnalyzeLinkResponse(BaseModel):
    title: str
    media_type: MediaType
    category: Category
    year: int | None = None
    season: int | None = None
    tmdb_id: int | None = None
    imdb_id: str | None = None
    overview: str = ""
    poster_url: str | None = None
    download_url: str
    tmdb_warning: str | None = None
    episodes: list[EpisodeLinkItem] = []