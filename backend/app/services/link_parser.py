import re
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import Literal
from urllib.parse import parse_qs, unquote, urlparse

MediaType = Literal["series", "movie"]


@dataclass(frozen=True)
class ParsedLink:
    title: str
    media_type: MediaType
    season: int | None
    episode: int | None
    year: int | None
    filename: str
    original_url: str


EPISODE_PATTERN = re.compile(
    r"(?P<s_prefix>[Ss])(?P<season>\d{1,2})(?P<e_prefix>[Ee])(?P<episode>\d{1,3})"
)

YEAR_PATTERN = re.compile(
    r"(?:^|[\s._\-\(\[])(?P<year>19\d{2}|20\d{2})(?=$|[\s._\-\)\]])"
)

QUALITY_TAG_PATTERN = re.compile(
    r"(?:^|[\s._\-\(\[])(?:2160p|1080p|720p|480p|4k|bluray|bdrip|web-?dl|webrip|hdtv|x264|x265|hevc|10bit)(?=$|[\s._\-\)\]])",
    re.IGNORECASE,
)


def _clean_title(raw: str) -> str:
    cleaned = re.sub(r"[._\-\(\)\[\]\*]+", " ", raw)
    return re.sub(r"\s+", " ", cleaned).strip()


def _extract_title_and_year(raw: str) -> tuple[str, int | None]:
    year_matches = list(YEAR_PATTERN.finditer(raw))
    if year_matches:
        year_match = year_matches[-1]
        year = int(year_match.group("year"))
        return _clean_title(raw[: year_match.start()]), year

    quality_match = QUALITY_TAG_PATTERN.search(raw)
    if quality_match:
        return _clean_title(raw[: quality_match.start()]), None

    return _clean_title(raw), None


_MEDIA_EXTENSIONS = {".mkv", ".mp4", ".avi", ".mov", ".wmv", ".webm", ".m4v", ".ts", ".zip", ".rar"}
_FILENAME_QUERY_KEYS = ("f", "file", "filename", "name")


def extract_filename_from_url(url: str) -> str:
    """Extract filename from URL query parameters (e.g. ?f=Show.S01E01.mkv) or path."""
    parsed = urlparse(url)
    query_params = parse_qs(parsed.query)

    for key in _FILENAME_QUERY_KEYS:
        for val in query_params.get(key, []):
            candidate = PurePosixPath(unquote(val)).name
            if candidate:
                return candidate

    for values in query_params.values():
        for val in values:
            decoded = unquote(val)
            candidate = PurePosixPath(decoded).name
            if candidate and (
                PurePosixPath(candidate).suffix.lower() in _MEDIA_EXTENSIONS
                or EPISODE_PATTERN.search(candidate)
            ):
                return candidate

    return PurePosixPath(unquote(parsed.path)).name


def parse_media_url(url: str, filename_override: str | None = None) -> ParsedLink:
    if filename_override:
        filename = filename_override
    else:
        filename = extract_filename_from_url(url)

    if not filename:
        raise ValueError("Could not extract filename from URL")

    parse_candidate = filename.replace("*", "01") if "*" in filename else filename
    episode_matches = list(EPISODE_PATTERN.finditer(parse_candidate))
    if episode_matches:
        match = episode_matches[-1]
        season = int(match.group("season"))
        episode = int(match.group("episode"))
        title, year = _extract_title_and_year(parse_candidate[: match.start()])

        if not title:
            raise ValueError("Could not extract series title from URL")

        return ParsedLink(
            title=title,
            media_type="series",
            season=season,
            episode=episode,
            year=year,
            filename=filename,
            original_url=url,
        )

    stem = PurePosixPath(filename).stem
    title, year = _extract_title_and_year(stem)
    if not title:
        raise ValueError("Could not extract movie title from URL")

    return ParsedLink(
        title=title,
        media_type="movie",
        season=None,
        episode=None,
        year=year,
        filename=filename,
        original_url=url,
    )


def generate_wildcard_episode_urls(
    url_template: str,
    start_episode: int,
    end_episode: int,
    zero_pad: bool = True,
) -> list[tuple[int, str]]:
    """Expand an IDM-style URL template containing '*' into (episode_number, url) pairs."""
    if "*" not in url_template:
        raise ValueError("URL template must contain at least one '*'")
    if start_episode < 1:
        raise ValueError("start_episode must be at least 1")
    if end_episode < start_episode:
        raise ValueError("end_episode must be greater than or equal to start_episode")
    if (end_episode - start_episode + 1) > 2000:
        raise ValueError("Episode range cannot exceed 2000 items at once")

    width = max(2, len(str(end_episode))) if zero_pad else 0
    results: list[tuple[int, str]] = []
    for ep_num in range(start_episode, end_episode + 1):
        token = f"{ep_num:0{width}d}" if zero_pad else str(ep_num)
        results.append((ep_num, url_template.replace("*", token)))
    return results


def generate_episode_urls(sample_url: str, episode_count: int) -> list[tuple[int, str]]:
    if episode_count < 1:
        raise ValueError("episode_count must be at least 1")

    matches = list(EPISODE_PATTERN.finditer(sample_url))
    if not matches:
        raise ValueError("Could not detect SxxExx pattern in URL")

    match = matches[-1]
    width = max(2, len(match.group("episode")))
    prefix = f"{match.group('s_prefix')}{match.group('season')}{match.group('e_prefix')}"

    results: list[tuple[int, str]] = []
    for ep_num in range(1, episode_count + 1):
        new_tag = f"{prefix}{ep_num:0{width}d}"
        ep_url = sample_url[: match.start()] + new_tag + sample_url[match.end() :]
        results.append((ep_num, ep_url))

    return results


_SEASON_DIR_RE = re.compile(r"^(?:season|s)\s*0*(\d{1,2})$", re.IGNORECASE)
_EPISODE_ONLY_RE = re.compile(r"^(?:e|ep|episode)?\s*0*(\d{1,3})\b", re.IGNORECASE)


def parse_local_media_file(file_path: Path) -> ParsedLink:
    """Parse a local video filename, falling back to parent folder names for title/season."""
    uri = file_path.resolve().as_uri()
    filename = file_path.name

    episode_matches = list(EPISODE_PATTERN.finditer(filename))
    if episode_matches:
        match = episode_matches[-1]
        season = int(match.group("season"))
        episode = int(match.group("episode"))
        title, year = _extract_title_and_year(filename[: match.start()])
        if not title:
            title, year = _infer_title_from_parents(file_path)
        if not title:
            raise ValueError(f"Could not detect series title for {filename}")
        return ParsedLink(
            title=title,
            media_type="series",
            season=season,
            episode=episode,
            year=year,
            filename=filename,
            original_url=uri,
        )

    # Handle files like "Season 01/E01.mkv" or "Season 1/01.mkv"
    parent_season = _SEASON_DIR_RE.match(file_path.parent.name)
    ep_only = _EPISODE_ONLY_RE.match(file_path.stem)
    if parent_season and ep_only:
        season = int(parent_season.group(1))
        episode = int(ep_only.group(1))
        title, year = _extract_title_and_year(file_path.parent.parent.name)
        if title:
            return ParsedLink(
                title=title,
                media_type="series",
                season=season,
                episode=episode,
                year=year,
                filename=filename,
                original_url=uri,
            )

    return parse_media_url(uri, filename_override=filename)


def _infer_title_from_parents(file_path: Path) -> tuple[str, int | None]:
    parent = file_path.parent
    if _SEASON_DIR_RE.match(parent.name):
        return _extract_title_and_year(parent.parent.name)
    return _extract_title_and_year(parent.name)

