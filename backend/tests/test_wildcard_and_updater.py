import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.services.link_parser import generate_wildcard_episode_urls, parse_media_url
from app.services.updater import is_newer_version


def test_wildcard_generation_zero_padded():
    template = "https://cdn.example.com/anime/Show.Ep.*.720p.mkv"
    result = generate_wildcard_episode_urls(template, 1, 12, zero_pad=True)
    assert len(result) == 12
    assert result[0] == (1, "https://cdn.example.com/anime/Show.Ep.01.720p.mkv")
    assert result[11] == (12, "https://cdn.example.com/anime/Show.Ep.12.720p.mkv")


def test_wildcard_generation_unpadded():
    template = "https://cdn.example.com/anime/ep-*.mkv"
    result = generate_wildcard_episode_urls(template, 8, 11, zero_pad=False)
    assert result == [
        (8, "https://cdn.example.com/anime/ep-8.mkv"),
        (9, "https://cdn.example.com/anime/ep-9.mkv"),
        (10, "https://cdn.example.com/anime/ep-10.mkv"),
        (11, "https://cdn.example.com/anime/ep-11.mkv"),
    ]


def test_wildcard_invalid_range():
    with pytest.raises(ValueError):
        generate_wildcard_episode_urls("https://example.com/ep*.mkv", 5, 2)


def test_parse_wildcard_url_does_not_crash():
    parsed = parse_media_url("https://example.com/Bleach.S01E*.720p.mkv")
    assert parsed.media_type == "series"
    assert parsed.season == 1
    assert "bleach" in parsed.title.lower()


def test_updater_semver_comparison():
    assert is_newer_version("v1.2.0", "1.1.0") is True
    assert is_newer_version("1.1.1", "1.1.0") is True
    assert is_newer_version("1.1.0", "1.1.0") is False
    assert is_newer_version("1.0.9", "1.1.0") is False


def test_analyze_wildcard_and_merge_season_1_into_existing_season_2():
    with TestClient(app) as client:
        # 1. Analyze a wildcard URL manually with Season 1 and episodes 1..3
        analyze = client.post(
            "/api/parser/analyze",
            json={
                "url": "https://cdn.example.com/dl/video_*.mkv",
                "title_override": "Test Merge Anime",
                "media_type_override": "series",
                "season_override": 1,
                "episode_start": 1,
                "episode_end": 3,
                "zero_pad": True,
            },
        )
        assert analyze.status_code == 200, analyze.text
        data = analyze.json()
        assert data["uses_wildcard"] is True
        assert data["season"] == 1
        assert len(data["episodes"]) == 3
        assert data["episodes"][0]["url"].endswith("video_01.mkv")

        # 2. Seed Season 2 in library first
        s2_resp = client.post(
            "/api/library",
            json={
                "title": "Test Merge Anime",
                "media_type": "series",
                "category": "anime",
                "imdb_id": "tt9999991",
                "season_number": 2,
                "episodes": [
                    {"episode_number": 1, "title": "S2 Ep 1", "download_url": "https://cdn.example.com/s2e1.mkv"}
                ],
            },
        )
        assert s2_resp.status_code == 201, s2_resp.text
        item_id = s2_resp.json()["id"]

        try:
            # 3. Now add Season 1 with same imdb_id -> merges instead of crashing
            s1_resp = client.post(
                "/api/library",
                json={
                    "title": "Test Merge Anime",
                    "media_type": "series",
                    "category": "anime",
                    "imdb_id": "tt9999991",
                    "season_number": 1,
                    "episodes": [
                        {"episode_number": ep["episode_number"], "title": ep["title"], "download_url": ep["url"]}
                        for ep in data["episodes"]
                    ],
                },
            )
            assert s1_resp.status_code == 201, s1_resp.text
            merged = s1_resp.json()
            assert merged["id"] == item_id
            seasons = sorted({ep["season_number"] for ep in merged["episodes"]})
            assert seasons == [1, 2]
            assert len(merged["episodes"]) == 4
        finally:
            client.delete(f"/api/library/{item_id}")
