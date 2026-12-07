from app.services.link_parser import generate_episode_urls, parse_media_url


def test_parse_series_url():
    result = parse_media_url("https://dl.site.com/tv/Breaking.Bad.S01E01.1080p.mkv")

    assert result.title == "Breaking Bad"
    assert result.media_type == "series"
    assert result.season == 1
    assert result.episode == 1
    assert result.year is None

def test_parse_movie_url():
    result = parse_media_url("https://dl.site.com/movie/The.Matrix.1999.1080p.mkv")

    assert result.title == "The Matrix"
    assert result.media_type == "movie"
    assert result.season is None
    assert result.episode is None
    assert result.year == 1999

def test_generate_episode_urls():
    sample_url = "https://dl.site.com/tv/Breaking.Bad.S01E01.1080p.mkv"
    episode_count = 3
    expected = [
        (1, "https://dl.site.com/tv/Breaking.Bad.S01E01.1080p.mkv"),
        (2, "https://dl.site.com/tv/Breaking.Bad.S01E02.1080p.mkv"),
        (3, "https://dl.site.com/tv/Breaking.Bad.S01E03.1080p.mkv"),
    ]

    result = generate_episode_urls(sample_url, episode_count)

    assert result == expected