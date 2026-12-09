from datetime import datetime

from pydantic import BaseModel, ConfigDict, Field, HttpUrl, computed_field

from app.services.link_parser import MediaType
from app.services.tmdb_client import Category


class DownloadCreate(BaseModel):
    url: HttpUrl
    filename: str | None = None
    title: str | None = None
    media_type: MediaType = "series"
    category: Category = "series"
    season_number: int | None = Field(default=None, ge=1)
    year: int | None = None
    media_item_id: int | None = None
    episode_id: int | None = None
    num_segments: int | None = Field(default=None, ge=1, le=16)
    priority: int = 0


class EnqueueEpisodesRequest(BaseModel):
    media_item_id: int
    episode_ids: list[int] | None = None
    season_number: int | None = Field(default=None, ge=1)
    num_segments: int | None = Field(default=None, ge=1, le=16)
    priority: int = 0


class DownloadSegmentRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    segment_index: int
    start_byte: int
    end_byte: int
    downloaded_bytes: int
    status: str


class DownloadTaskRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    media_item_id: int | None
    episode_id: int | None
    url: str
    filename: str
    target_path: str
    total_bytes: int
    downloaded_bytes: int
    supports_range: bool
    num_segments: int
    status: str
    priority: int
    retry_count: int
    error_message: str | None
    created_at: datetime
    updated_at: datetime

    @computed_field
    @property
    def progress_percent(self) -> float:
        if self.total_bytes <= 0:
            return 0.0
        return min(100.0, round((self.downloaded_bytes / self.total_bytes) * 100, 2))


class DownloadTaskDetailRead(DownloadTaskRead):
    segments: list[DownloadSegmentRead] = []
