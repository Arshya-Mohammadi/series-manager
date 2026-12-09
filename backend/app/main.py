from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.api.routes.downloads import router as downloads_router
from app.api.routes.library import router as library_router
from app.api.routes.parser import router as parser_router
from app.api.routes.settings import router as settings_router
from app.api.ws import router as ws_router
from app.core.config import settings
from app.core.database import AsyncSessionLocal
from app.core.events import event_bus
from app.downloader.engine import DownloadEngine


@asynccontextmanager
async def lifespan(app: FastAPI):
    engine = DownloadEngine(
        session_factory=AsyncSessionLocal,
        event_bus=event_bus,
        max_concurrent=settings.max_concurrent_downloads,
    )
    app.state.download_engine = engine
    await engine.startup()
    try:
        yield
    finally:
        await engine.shutdown()


app = FastAPI(title=settings.app_name, lifespan=lifespan)

app.add_middleware(
    CORSMiddleware,
    allow_origins=[
        "http://localhost:5173",
        "http://127.0.0.1:5173",
    ],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(parser_router)
app.include_router(library_router)
app.include_router(downloads_router)
app.include_router(settings_router)
app.include_router(ws_router)


@app.get("/health")
async def health_check():
    return {"status": "ok", "app": settings.app_name}
