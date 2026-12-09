from fastapi import FastAPI

from app.api.routes.library import router as library_router
from app.api.routes.parser import router as parser_router
from app.core.config import settings

app = FastAPI(title=settings.app_name)
app.include_router(parser_router)
app.include_router(library_router)


@app.get("/health")
async def health_check():
    return {"status": "ok", "app": settings.app_name}
