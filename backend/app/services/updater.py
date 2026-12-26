"""GitHub Releases update checker and safe installer helper for Desktop."""

from __future__ import annotations

import os
import re
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path

import httpx

GITHUB_REPO = "Arshya-Mohammadi/series-manager"
LATEST_RELEASE_API = f"https://api.github.com/repos/{GITHUB_REPO}/releases/latest"
RELEASES_PAGE_URL = f"https://github.com/{GITHUB_REPO}/releases"


@dataclass(frozen=True)
class UpdateInfo:
    current_version: str
    latest_version: str | None
    update_available: bool
    release_notes: str
    release_url: str
    download_url: str | None
    asset_name: str | None
    asset_size: int | None
    can_self_update: bool
    message: str | None = None


def parse_version(raw: str) -> tuple[int, ...]:
    cleaned = raw.strip().lstrip("vV")
    nums = [int(part) for part in re.findall(r"\d+", cleaned)]
    return tuple(nums) if nums else (0,)


def is_newer_version(latest: str, current: str) -> bool:
    a = list(parse_version(latest))
    b = list(parse_version(current))
    width = max(len(a), len(b))
    a.extend([0] * (width - len(a)))
    b.extend([0] * (width - len(b)))
    return tuple(a) > tuple(b)


def _select_platform_asset(assets: list[dict]) -> dict | None:
    if sys.platform == "win32":
        for asset in assets:
            name = str(asset.get("name", "")).lower()
            if name.endswith(".exe"):
                return asset
    elif sys.platform.startswith("linux"):
        for asset in assets:
            name = str(asset.get("name", "")).lower()
            if name == "seriesmanager" or ("linux" in name and not name.endswith(".apk") and not name.endswith(".exe")):
                return asset
    return None


async def check_for_update(current_version: str) -> UpdateInfo:
    is_frozen = bool(getattr(sys, "frozen", False))
    try:
        async with httpx.AsyncClient(timeout=12.0, follow_redirects=True) as client:
            resp = await client.get(
                LATEST_RELEASE_API,
                headers={"Accept": "application/vnd.github+json"},
            )
            if resp.status_code == 404:
                return UpdateInfo(
                    current_version=current_version,
                    latest_version=None,
                    update_available=False,
                    release_notes="",
                    release_url=RELEASES_PAGE_URL,
                    download_url=None,
                    asset_name=None,
                    asset_size=None,
                    can_self_update=is_frozen,
                    message="No published releases found on GitHub yet.",
                )
            resp.raise_for_status()
            data = resp.json()
    except httpx.HTTPError as exc:
        return UpdateInfo(
            current_version=current_version,
            latest_version=None,
            update_available=False,
            release_notes="",
            release_url=RELEASES_PAGE_URL,
            download_url=None,
            asset_name=None,
            asset_size=None,
            can_self_update=is_frozen,
            message=f"Could not check GitHub Releases ({type(exc).__name__}).",
        )

    tag = str(data.get("tag_name") or "").strip()
    latest = tag.lstrip("vV") or current_version
    notes = str(data.get("body") or "").strip()
    html_url = str(data.get("html_url") or RELEASES_PAGE_URL)
    assets = data.get("assets") if isinstance(data.get("assets"), list) else []
    asset = _select_platform_asset(assets)
    download_url = str(asset["browser_download_url"]) if asset and asset.get("browser_download_url") else None
    asset_name = str(asset["name"]) if asset and asset.get("name") else None
    asset_size = int(asset["size"]) if asset and isinstance(asset.get("size"), int) else None

    return UpdateInfo(
        current_version=current_version,
        latest_version=latest,
        update_available=is_newer_version(latest, current_version),
        release_notes=notes,
        release_url=html_url,
        download_url=download_url,
        asset_name=asset_name,
        asset_size=asset_size,
        can_self_update=is_frozen and download_url is not None,
    )


async def download_and_prepare_update(download_url: str, asset_name: str) -> dict:
    """Download the new release binary and prepare replacement for the current platform."""
    is_frozen = bool(getattr(sys, "frozen", False))
    temp_dir = Path(tempfile.gettempdir()) / "series-manager-update"
    temp_dir.mkdir(parents=True, exist_ok=True)
    target_download = temp_dir / asset_name

    async with httpx.AsyncClient(timeout=180.0, follow_redirects=True) as client:
        async with client.stream("GET", download_url) as resp:
            resp.raise_for_status()
            with target_download.open("wb") as fh:
                async for chunk in resp.aiter_bytes(chunk_size=65536):
                    fh.write(chunk)

    if not is_frozen:
        return {
            "status": "downloaded",
            "path": str(target_download),
            "restart_required": False,
            "message": f"Update downloaded to {target_download}. Running from source — pull latest git changes or run the downloaded binary.",
        }

    current_exe = Path(sys.executable).resolve()

    if sys.platform.startswith("linux"):
        os.chmod(target_download, 0o755)
        staged = current_exe.parent / f".{current_exe.name}.new"
        staged.write_bytes(target_download.read_bytes())
        os.chmod(staged, 0o755)
        os.replace(staged, current_exe)
        return {
            "status": "replaced",
            "path": str(current_exe),
            "restart_required": True,
            "message": "Update installed. Please restart Series Manager to launch the new version.",
        }

    if sys.platform == "win32":
        bat_path = temp_dir / "apply_update.bat"
        pid = os.getpid()
        bat_content = (
            "@echo off\r\n"
            f":waitloop\r\n"
            f"tasklist /FI \"PID eq {pid}\" 2>NUL | find /I \"{pid}\" >NUL\r\n"
            "if \"%ERRORLEVEL%\"==\"0\" (\r\n"
            "  timeout /t 1 /nobreak >NUL\r\n"
            "  goto waitloop\r\n"
            ")\r\n"
            f"copy /Y \"{target_download}\" \"{current_exe}\" >NUL\r\n"
            f"start \"\" \"{current_exe}\"\r\n"
            f"del \"%~f0\"\r\n"
        )
        bat_path.write_text(bat_content, encoding="utf-8")
        subprocess.Popen(
            ["cmd", "/c", str(bat_path)],
            creationflags=getattr(subprocess, "DETACHED_PROCESS", 0),
            close_fds=True,
        )
        return {
            "status": "scheduled",
            "path": str(current_exe),
            "restart_required": True,
            "message": "Update ready! Close Series Manager now — it will automatically replace the file and restart.",
        }

    return {
        "status": "downloaded",
        "path": str(target_download),
        "restart_required": False,
        "message": f"Update downloaded to {target_download}.",
    }
