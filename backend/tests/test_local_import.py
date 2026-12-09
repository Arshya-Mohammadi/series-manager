from pathlib import Path

import httpx
import pytest
import pytest_asyncio
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.core.config import settings
from app.core.database import Base, get_db
from app.main import app
from app.services import local_importer
from app.services.link_parser import parse_local_media_file
from app.services.tmdb_client import MediaMetadata


def test_parse_local_media_file_infers_title_from_parents(tmp_path: Path):
    ep_file = tmp_path / "Breaking Bad" / "Season 02" / "E05.mkv"
    ep_file.parent.mkdir(parents=True)
    ep_file.write_bytes(b"data")

    parsed = parse_local_media_file(ep_file)
    assert parsed.title == "Breaking Bad"
    assert parsed.media_type == "series"
    assert parsed.season == 2
    assert parsed.episode == 5


@pytest_asyncio.fixture
async def import_test_env(tmp_path: Path, monkeypatch: pytest.MonkeyPatch):
    db_file = tmp_path / "import_test.db"
    engine = create_async_engine(f"sqlite+aiosqlite:///{db_file}", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    factory = async_sessionmaker(bind=engine, class_=AsyncSession, expire_on_commit=False)
    monkeypatch.setattr(settings, "download_dir", tmp_path / "library")
    monkeypatch.setattr(settings, "poster_cache_dir", tmp_path / "posters")

    async def fake_fetch_metadata(parsed):
        if parsed.media_type == "movie":
            return (
                MediaMetadata(
                    title="Inception",
                    overview="Dreams",
                    category="movie",
                    poster_url=None,
                    imdb_id="tt1375666",
                ),
                None,
            )
        return (
            MediaMetadata(
                title="Breaking Bad",
                overview="Chemistry",
                category="series",
                poster_url=None,
                imdb_id="tt0903747",
                episode_count=2,
                episode_titles={1: "Pilot", 2: "Cat's in the Bag..."},
            ),
            None,
        )

    monkeypatch.setattr(local_importer, "fetch_metadata", fake_fetch_metadata)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db
    try:
        yield tmp_path
    finally:
        app.dependency_overrides.clear()
        await engine.dispose()


@pytest.mark.asyncio
async def test_scan_and_commit_local_folder_with_organization(import_test_env: Path):
    old_dir = import_test_env / "old_media"
    old_dir.mkdir()
    ep1 = old_dir / "Breaking.Bad.S01E01.1080p.mkv"
    ep2 = old_dir / "Breaking.Bad.S01E02.1080p.mkv"
    movie = old_dir / "Inception.2010.1080p.mkv"
    (old_dir / "readme.txt").write_text("ignore")
    (old_dir / "unfinished.mkv.part").write_bytes(b"partial")
    ep1.write_bytes(b"video-ep1")
    ep2.write_bytes(b"video-ep2")
    movie.write_bytes(b"video-movie")

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as client:
        scan_res = await client.post(
            "/api/library/import/scan",
            json={"folder_path": str(old_dir)},
        )
        assert scan_res.status_code == 200, scan_res.text
        scan_data = scan_res.json()
        assert scan_data["total_video_files"] == 3
        assert len(scan_data["items"]) == 2

        commit_res = await client.post(
            "/api/library/import/commit",
            json={"items": scan_data["items"], "organize_files": True},
        )
        assert commit_res.status_code == 200, commit_res.text
        commit_data = commit_res.json()
        assert commit_data["imported_count"] == 2

        moved_ep1 = import_test_env / "library" / "Series" / "Breaking Bad" / "Season 01" / "Breaking.Bad.S01E01.1080p.mkv"
        moved_movie = import_test_env / "library" / "Movies" / "Inception (2010)" / "Inception.2010.1080p.mkv"
        assert moved_ep1.exists() and moved_ep1.read_bytes() == b"video-ep1"
        assert moved_movie.exists() and moved_movie.read_bytes() == b"video-movie"
        assert not ep1.exists()
        assert not movie.exists()

        lib_items = (await client.get("/api/library")).json()
        assert len(lib_items) == 2
        series_item = next(i for i in lib_items if i["media_type"] == "series")
        assert len(series_item["episodes"]) == 2
        assert all(ep["is_downloaded"] is True for ep in series_item["episodes"])
        assert series_item["episodes"][0]["title"] == "Pilot"
