# Series Manager

Cross-platform (**Windows & Linux**) media downloader and offline archive built with **FastAPI**, **SQLAlchemy Async + SQLite**, **custom multi-segment HTTP download engine**, and **React + TypeScript**.

## Features
- **Smart Link Analyzer**: Extracts media title, season, episode, and year from direct URLs; fetches metadata, episode titles, and posters from TMDb; auto-categorizes `series`, `movie`, `anime`, and `animation`.
- **IDM-Style Download Engine**: Multi-segment HTTP `Range` downloads, concurrency pool, Pause/Resume across restarts, automatic retry with exponential backoff, and live speed/ETA over WebSocket.
- **Offline Media Library**: Local SQLite archive + cached posters on disk, season/episode breakdown, manual category override, and one-click folder/file opening.

## Running in Development

### 1. Backend
```bash
cd backend
uv run uvicorn app.main:app --reload
```

### 2. Frontend (dev server with HMR)
```bash
cd frontend
npm run dev
```
Open `http://localhost:5173`.

### 3. Single-Command Desktop Mode
Build the frontend once (`cd frontend && npm run build`), then launch the desktop app:
```bash
cd backend
uv run python ../desktop/launcher.py
```
*(Pass `--browser` to open in your default browser if native webview GTK/WebKit bindings are not installed.)*

## Packaging for Windows (`.exe`) or Linux
Run on the target OS:
```bash
cd backend
uv run python ../desktop/build_desktop.py
```
The packaged app is created under `backend/dist/SeriesManager/`.

## Running Tests
```bash
cd backend
uv run pytest -v
```
