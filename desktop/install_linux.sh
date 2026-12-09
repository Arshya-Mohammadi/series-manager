#!/usr/bin/env bash
set -euo pipefail

BIN_SRC="$(cd "$(dirname "$0")" && pwd)/SeriesManager"
if [ ! -f "$BIN_SRC" ]; then
  BIN_SRC="$(cd "$(dirname "$0")/.." && pwd)/backend/dist/SeriesManager"
fi

if [ ! -f "$BIN_SRC" ]; then
  echo "SeriesManager binary not found. Build it first with desktop/build_desktop.py"
  exit 1
fi

INSTALL_DIR="$HOME/.local/bin"
APP_DIR="$HOME/.local/share/applications"
ICON_DIR="$HOME/.local/share/icons/hicolor/scalable/apps"

mkdir -p "$INSTALL_DIR" "$APP_DIR" "$ICON_DIR"
cp "$BIN_SRC" "$INSTALL_DIR/SeriesManager"
chmod +x "$INSTALL_DIR/SeriesManager"

ICON_SRC="$(cd "$(dirname "$0")" && pwd)/icon.svg"
if [ -f "$ICON_SRC" ]; then
  cp "$ICON_SRC" "$ICON_DIR/series-manager.svg"
fi

cat > "$APP_DIR/series-manager.desktop" << EOF
[Desktop Entry]
Type=Application
Name=Series Manager
Comment=Series, Movie, and Anime Downloader & Offline Archive
Exec=$INSTALL_DIR/SeriesManager
Icon=series-manager
Terminal=false
Categories=Network;AudioVideo;Utility;
EOF

echo "Installed Series Manager to $INSTALL_DIR/SeriesManager"
echo "You can now launch it from your Application Launcher!"
