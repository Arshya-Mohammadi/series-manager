from datetime import datetime

from pydantic import BaseModel, ConfigDict, Field

from app.services.link_parser import MediaType
from app.services.tmdb_client import Category


class EpisodeCreate(BaseModel):
    episode_number: int = Field(ge=1)
    title: str
    download_url: str


class MediaItemCreate(BaseModel):
    title: str
    media_type: MediaType
    category: Category
    year: int | None = None
    overview: str = ""
    poster_url: str | None = None
    tmdb_id: int | None = None
    imdb_id: str | None = None
    season_number: int | None = Field(default=None, ge=1)
    episodes: list[EpisodeCreate] = []


class EpisodeRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    season_number: int
    episode_number: int
    title: str
    download_url: str
    file_path: str | None
    file_size: int | None
    is_downloaded: bool


class MediaItemRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    tmdb_id: int | None
    imdb_id: str | None
    title: str
    media_type: str
    category: str
    year: int | None
    overview: str
    poster_url: str | None
    poster_local_path: str | None
    folder_path: str | None
    file_path: str | None
    is_downloaded: bool
    created_at: datetime
    episodes: list[EpisodeRead] = []


class CategoryUpdate(BaseModel):
    category: Category

