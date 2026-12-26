"""Cross-platform PyInstaller build script for Windows (.exe) and Linux binaries."""

import os
import subprocess
import sys
from pathlib import Path


def main() -> None:
    root = Path(__file__).resolve().parents[1]
    frontend_dir = root / "frontend"
    backend_dir = root / "backend"
    dist_dir = frontend_dir / "dist"
    launcher = root / "desktop" / "launcher.py"
    onefile = "--onedir" not in sys.argv

    print("1. Building React frontend...")
    npm_cmd = "npm.cmd" if sys.platform == "win32" else "npm"
    subprocess.run([npm_cmd, "run", "build"], cwd=frontend_dir, check=True)

    if not (dist_dir / "index.html").is_file():
        raise RuntimeError(f"Frontend build missing: {dist_dir}")

    print("2. Packaging desktop app with PyInstaller...")
    sep = ";" if sys.platform == "win32" else ":"
    add_data = f"{dist_dir}{sep}frontend_dist"

    uv_prefix = ["uv", "run", "--with", "pyinstaller"]
    extra_pyinstaller_args: list[str] = []

    if sys.platform == "win32" and (root / "desktop" / "icon.ico").is_file():
        extra_pyinstaller_args.extend(["--icon", str(root / "desktop" / "icon.ico")])

    if sys.platform.startswith("linux"):
        uv_prefix.extend(["--with", "PySide6", "--with", "qtpy"])
        extra_pyinstaller_args.extend(
            [
                "--collect-submodules",
                "qtpy",
                "--collect-submodules",
                "webview.platforms.qt",
                "--hidden-import",
                "PySide6.QtWebEngineWidgets",
                "--hidden-import",
                "PySide6.QtWebChannel",
            ]
        )

    cmd = [
        *uv_prefix,
        "pyinstaller",
        "--noconfirm",
        "--clean",
        "--windowed",
        "--onefile" if onefile else "--onedir",
        "--name",
        "SeriesManager",
        "--paths",
        str(backend_dir),
        "--add-data",
        add_data,
        "--collect-submodules",
        "app",
        "--collect-submodules",
        "uvicorn",
        "--collect-submodules",
        "webview",
        "--hidden-import",
        "aiosqlite",
        "--hidden-import",
        "sqlite3",
        "--hidden-import",
        "greenlet",
        "--hidden-import",
        "sqlalchemy.dialects.sqlite",
        *extra_pyinstaller_args,
        str(launcher),
    ]

    subprocess.run(cmd, cwd=backend_dir, check=True, env=os.environ.copy())
    ext = ".exe" if sys.platform == "win32" else ""
    out_path = (
        backend_dir / "dist" / f"SeriesManager{ext}"
        if onefile
        else backend_dir / "dist" / "SeriesManager"
    )
    print(f"Done! Output ready at: {out_path}")


if __name__ == "__main__":
    main()
