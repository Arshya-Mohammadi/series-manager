from pathlib import Path
from pydantic_settings import BaseSettings, SettingsConfigDict

class Settings(BaseSettings):
    app_name: str = "Series Manager"
    app_version: str = "1.1.0"
    database_url: str = "sqlite+aiosqlite:///./series_manager.db"
    omdb_api_key: str = ""
    tmdb_api_key: str = ""
    download_dir: Path = Path.home() / "Downloads" / "Series Manager"
    poster_cache_dir: Path = Path("./posters_cache")
    max_concurrent_downloads: int = 3
    default_segments: int = 4
    
    model_config = SettingsConfigDict(
        env_file="./.env",
        env_file_encoding="utf-8",
        extra="ignore",
    )
settings = Settings()
