import asyncio
import shutil
import sys
from pathlib import Path
from typing import Any


def _resolve_initial_dir(initial_dir: str | None) -> str:
    if initial_dir:
        candidate = Path(initial_dir).expanduser()
        if candidate.is_dir():
            return str(candidate.resolve())
        if candidate.parent.is_dir():
            return str(candidate.parent.resolve())
    return str(Path.home())


def _pick_via_webview(webview_window: Any, start_dir: str) -> str | None:
    import webview

    result = webview_window.create_file_dialog(
        webview.FileDialog.FOLDER,
        directory=start_dir,
    )
    if not result:
        return None
    if isinstance(result, (list, tuple)):
        return str(result[0]) if result else None
    return str(result)


def _pick_via_tkinter(start_dir: str) -> str | None:
    import tkinter as tk
    from tkinter import filedialog

    root = tk.Tk()
    try:
        root.withdraw()
        root.attributes("-topmost", True)
        chosen = filedialog.askdirectory(initialdir=start_dir, title="Select Folder")
        return chosen or None
    finally:
        root.destroy()


async def _pick_via_linux_cli(start_dir: str) -> str | None:
    if shutil.which("zenity"):
        proc = await asyncio.create_subprocess_exec(
            "zenity",
            "--file-selection",
            "--directory",
            "--title=Select Folder",
            f"--filename={start_dir.rstrip('/')}/",
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        stdout, _ = await proc.communicate()
        if proc.returncode == 0:
            return stdout.decode("utf-8", errors="ignore").strip() or None
        return None

    if shutil.which("kdialog"):
        proc = await asyncio.create_subprocess_exec(
            "kdialog",
            "--getexistingdirectory",
            start_dir,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        stdout, _ = await proc.communicate()
        if proc.returncode == 0:
            return stdout.decode("utf-8", errors="ignore").strip() or None
        return None

    return await asyncio.to_thread(_pick_via_tkinter, start_dir)


async def pick_folder(
    initial_dir: str | None = None,
    webview_window: Any = None,
) -> str | None:
    """Open native OS folder picker dialog and return selected path, or None if cancelled."""
    start_dir = _resolve_initial_dir(initial_dir)

    if webview_window is not None:
        return await asyncio.to_thread(_pick_via_webview, webview_window, start_dir)

    if sys.platform.startswith("linux"):
        return await _pick_via_linux_cli(start_dir)

    return await asyncio.to_thread(_pick_via_tkinter, start_dir)
