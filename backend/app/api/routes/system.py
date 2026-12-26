from dataclasses import asdict

from fastapi import APIRouter, HTTPException, Request, status
from pydantic import BaseModel

from app.core.config import settings
from app.services.folder_picker import pick_folder
from app.services.updater import check_for_update, download_and_prepare_update

router = APIRouter(prefix="/api/system", tags=["System"])


class BrowseFolderRequest(BaseModel):
    initial_dir: str | None = None


class BrowseFolderResponse(BaseModel):
    path: str | None = None
    cancelled: bool


class ApplyUpdateRequest(BaseModel):
    download_url: str
    asset_name: str


@router.get("/version")
async def get_version() -> dict[str, str]:
    return {"version": settings.app_version}


@router.get("/check-update")
async def check_update() -> dict:
    info = await check_for_update(settings.app_version)
    return asdict(info)


@router.post("/apply-update")
async def apply_update(payload: ApplyUpdateRequest) -> dict:
    if not (
        payload.download_url.startswith("https://")
        or payload.download_url.startswith("http://")
    ):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Invalid download URL",
        )
    try:
        return await download_and_prepare_update(
            payload.download_url, payload.asset_name
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Update download failed: {exc}",
        ) from exc


@router.post("/browse-folder", response_model=BrowseFolderResponse)
async def browse_folder(
    request: Request,
    payload: BrowseFolderRequest | None = None,
) -> BrowseFolderResponse:
    webview_window = getattr(request.app.state, "webview_window", None)
    try:
        chosen = await pick_folder(
            initial_dir=payload.initial_dir if payload else None,
            webview_window=webview_window,
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail=f"Could not open folder picker: {exc}",
        ) from exc

    return BrowseFolderResponse(path=chosen, cancelled=chosen is None)
