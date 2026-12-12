from fastapi import APIRouter, HTTPException, Request, status
from pydantic import BaseModel

from app.services.folder_picker import pick_folder

router = APIRouter(prefix="/api/system", tags=["System"])


class BrowseFolderRequest(BaseModel):
    initial_dir: str | None = None


class BrowseFolderResponse(BaseModel):
    path: str | None = None
    cancelled: bool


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
