from datetime import datetime

from typing import Literal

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


class MediaItemUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=255)
    category: Category | None = None
    year: int | None = None
    overview: str | None = None
    poster_url: str | None = None


class ApplyMatchRequest(BaseModel):
    provider: Literal["omdb", "anilist"]
    external_id: str = Field(min_length=1, max_length=100)


class LocalScanRequest(BaseModel):
    folder_path: str


class LocalFileItem(BaseModel):
    file_path: str
    filename: str
    file_size: int
    season_number: int | None = None
    episode_number: int | None = None
    episode_title: str


class LocalMediaCandidate(BaseModel):
    title: str
    media_type: MediaType
    category: Category
    year: int | None = None
    tmdb_id: int | None = None
    imdb_id: str | None = None
    overview: str = ""
    poster_url: str | None = None
    files: list[LocalFileItem]


class LocalScanResponse(BaseModel):
    folder_path: str
    total_video_files: int
    items: list[LocalMediaCandidate]
    unrecognized_files: list[str]


class LocalImportCommitRequest(BaseModel):
    items: list[LocalMediaCandidate]
    organize_files: bool = False


class LocalImportCommitResponse(BaseModel):
    imported_count: int
    items: list[MediaItemRead]


