from pathlib import Path, PurePosixPath
from urllib.parse import urlparse

import aiofiles
import httpx


async def cache_poster(
    poster_url: str,
    media_item_id: int,
    cache_dir: Path,
    timeout: float = 10.0,
) -> Path | None:
    """Download a poster image to local disk for offline library viewing."""
    cache_dir.mkdir(parents=True, exist_ok=True)
    ext = PurePosixPath(urlparse(poster_url).path).suffix.lower()
    if ext not in {".jpg", ".jpeg", ".png", ".webp"}:
        ext = ".jpg"

    dest = cache_dir / f"{media_item_id}{ext}"
    if dest.exists() and dest.stat().st_size > 0:
        return dest

    try:
        async with httpx.AsyncClient(timeout=timeout, follow_redirects=True) as client:
            response = await client.get(poster_url)
            response.raise_for_status()
            async with aiofiles.open(dest, "wb") as f:
                await f.write(response.content)
        return dest
    except Exception:
        return None
