import os
import sys
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

import app.models.download  # noqa: F401
import app.models.media  # noqa: F401
from app.api.routes.downloads import router as downloads_router
from app.api.routes.library import router as library_router
from app.api.routes.parser import router as parser_router
from app.api.routes.settings import router as settings_router
from app.api.routes.system import router as system_router
from app.api.ws import router as ws_router
from app.core.config import settings
from app.core.database import AsyncSessionLocal, Base, engine as db_engine
from app.core.events import event_bus
from app.downloader.engine import DownloadEngine


def _resolve_frontend_dir() -> Path | None:
    env_dir = os.environ.get("SERIES_MANAGER_FRONTEND_DIR")
    if env_dir:
        p = Path(env_dir)
        if (p / "index.html").is_file():
            return p

    meipass = getattr(sys, "_MEIPASS", None)
    if meipass:
        p = Path(meipass) / "frontend_dist"
        if (p / "index.html").is_file():
            return p

    repo_dist = Path(__file__).resolve().parents[2] / "frontend" / "dist"
    if (repo_dist / "index.html").is_file():
        return repo_dist

    return None


@asynccontextmanager
async def lifespan(app: FastAPI):
    async with db_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    dl_engine = DownloadEngine(
        session_factory=AsyncSessionLocal,
        event_bus=event_bus,
        max_concurrent=settings.max_concurrent_downloads,
    )
    app.state.download_engine = dl_engine
    await dl_engine.startup()
    try:
        yield
    finally:
        await dl_engine.shutdown()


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
app.include_router(system_router)
app.include_router(ws_router)


@app.get("/health")
async def health_check():
    return {"status": "ok", "app": settings.app_name}


def _mount_frontend(app: FastAPI, frontend_dir: Path) -> None:
    assets_dir = frontend_dir / "assets"
    if assets_dir.is_dir():
        app.mount("/assets", StaticFiles(directory=str(assets_dir)), name="assets")

    resolved_root = frontend_dir.resolve()

    @app.get("/{full_path:path}", include_in_schema=False)
    async def serve_spa(full_path: str) -> FileResponse:
        if full_path.startswith(("api/", "ws/")):
            raise HTTPException(status_code=404, detail="Not found")
        candidate = (frontend_dir / full_path).resolve()
        if (
            full_path
            and candidate.is_file()
            and str(candidate).startswith(str(resolved_root))
        ):
            return FileResponse(candidate)
        return FileResponse(frontend_dir / "index.html")


_frontend_dir = _resolve_frontend_dir()
if _frontend_dir is not None:
    _mount_frontend(app, _frontend_dir)

