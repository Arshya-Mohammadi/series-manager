from fastapi import Request

from app.core.config import settings
from app.core.database import AsyncSessionLocal
from app.core.events import event_bus
from app.downloader.engine import DownloadEngine


def get_download_engine(request: Request) -> DownloadEngine:
    engine = getattr(request.app.state, "download_engine", None)
    if engine is None:
        engine = DownloadEngine(
            session_factory=AsyncSessionLocal,
            event_bus=event_bus,
            max_concurrent=settings.max_concurrent_downloads,
        )
        request.app.state.download_engine = engine
    return engine
