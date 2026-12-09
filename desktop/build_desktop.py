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

    print("1. Building React frontend...")
    npm_cmd = "npm.cmd" if sys.platform == "win32" else "npm"
    subprocess.run([npm_cmd, "run", "build"], cwd=frontend_dir, check=True)

    if not (dist_dir / "index.html").is_file():
        raise RuntimeError(f"Frontend build missing: {dist_dir}")

    print("2. Packaging desktop app with PyInstaller...")
    sep = ";" if sys.platform == "win32" else ":"
    add_data = f"{dist_dir}{sep}frontend_dist"

    cmd = [
        "uv",
        "run",
        "--with",
        "pyinstaller",
        "pyinstaller",
        "--noconfirm",
        "--clean",
        "--windowed",
        "--name",
        "SeriesManager",
        "--paths",
        str(backend_dir),
        "--add-data",
        add_data,
        "--collect-submodules",
        "app",
        "--hidden-import",
        "aiosqlite",
        str(launcher),
    ]

    subprocess.run(cmd, cwd=backend_dir, check=True, env=os.environ.copy())
    print(f"Done! Output in {backend_dir / 'dist' / 'SeriesManager'}")


if __name__ == "__main__":
    main()
