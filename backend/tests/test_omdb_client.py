from app.services.omdb_client import detect_omdb_category


def test_detect_omdb_category():
    assert detect_omdb_category("series", "Animation, Action, Adventure", "Japanese, English", "Japan") == "anime"
    assert detect_omdb_category("series", "Animation, Comedy", "English", "United States") == "animation"
    assert detect_omdb_category("series", "Crime, Drama, Thriller", "English", "United States") == "series"
    assert detect_omdb_category("movie", "Action, Sci-Fi", "English", "United States") == "movie"
