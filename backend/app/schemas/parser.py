from typing import Literal

from pydantic import BaseModel, Field, field_validator

from app.services.link_parser import MediaType
from app.services.tmdb_client import Category

MetadataProvider = Literal["auto", "omdb", "tmdb", "anilist"]
SearchProvider = Literal["omdb", "anilist"]


class AnalyzeLinkRequest(BaseModel):
    url: str = Field(min_length=1, max_length=4096)
    episode_count_override: int | None = Field(default=None, ge=1, le=5000)
    provider: MetadataProvider = "auto"
    external_id: str | None = None
    title_override: str | None = None
    season_override: int | None = Field(default=None, ge=1, le=99)
    media_type_override: MediaType | None = None
    episode_start: int | None = Field(default=None, ge=1, le=5000)
    episode_end: int | None = Field(default=None, ge=1, le=5000)
    zero_pad: bool = True

    @field_validator("url")
    @classmethod
    def validate_http_url(cls, value: str) -> str:
        trimmed = value.strip()
        if not (trimmed.startswith("http://") or trimmed.startswith("https://")):
            raise ValueError("URL must start with http:// or https://")
        return trimmed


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
    uses_wildcard: bool = False
    episodes: list[EpisodeLinkItem] = []


class MetadataSearchRequest(BaseModel):
    query: str = Field(min_length=1, max_length=200)
    provider: SearchProvider = "omdb"
    media_type: MediaType | None = None


class MetadataSearchResultItem(BaseModel):
    provider: SearchProvider
    external_id: str
    title: str
    year: int | None = None
    media_type: MediaType
    category: Category
    poster_url: str | None = None
    episode_count: int | None = None
    overview: str = ""
