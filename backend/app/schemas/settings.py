from pydantic import BaseModel, Field


class SettingsRead(BaseModel):
    download_dir: str
    max_concurrent_downloads: int
    default_segments: int
    has_omdb_api_key: bool
    has_tmdb_api_key: bool


class SettingsUpdate(BaseModel):
    download_dir: str | None = None
    max_concurrent_downloads: int | None = Field(default=None, ge=1, le=10)
    default_segments: int | None = Field(default=None, ge=1, le=16)
    omdb_api_key: str | None = None
    tmdb_api_key: str | None = None
