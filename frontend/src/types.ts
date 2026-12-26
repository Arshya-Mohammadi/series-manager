export type MediaType = "series" | "movie";
export type Category = "series" | "movie" | "anime" | "animation";
export type MetadataProvider = "auto" | "omdb" | "tmdb" | "anilist";
export type SearchProvider = "omdb" | "anilist";
export type DownloadStatus =
  | "queued"
  | "downloading"
  | "paused"
  | "completed"
  | "failed"
  | "cancelled";

export interface EpisodeLinkItem {
  episode_number: number;
  title: string;
  url: string;
}

export interface AnalyzeLinkResponse {
  title: string;
  media_type: MediaType;
  category: Category;
  year: number | null;
  season: number | null;
  tmdb_id: number | null;
  imdb_id: string | null;
  overview: string;
  poster_url: string | null;
  download_url: string;
  tmdb_warning?: string | null;
  uses_wildcard?: boolean;
  episodes: EpisodeLinkItem[];
}

export interface EpisodeRead {
  id: number;
  season_number: number;
  episode_number: number;
  title: string;
  download_url: string;
  file_path: string | null;
  file_size: number | null;
  is_downloaded: boolean;
}

export interface MediaItemRead {
  id: number;
  tmdb_id: number | null;
  imdb_id: string | null;
  title: string;
  media_type: MediaType;
  category: Category;
  year: number | null;
  overview: string;
  poster_url: string | null;
  poster_local_path: string | null;
  folder_path: string | null;
  file_path: string | null;
  is_downloaded: boolean;
  created_at: string;
  episodes: EpisodeRead[];
}

export interface DownloadSegmentRead {
  id: number;
  segment_index: number;
  start_byte: number;
  end_byte: number;
  downloaded_bytes: number;
  status: string;
}

export interface DownloadTaskRead {
  id: number;
  media_item_id: number | null;
  episode_id: number | null;
  url: string;
  filename: string;
  target_path: string;
  total_bytes: number;
  downloaded_bytes: number;
  supports_range: boolean;
  num_segments: number;
  status: DownloadStatus;
  priority: number;
  retry_count: number;
  error_message: string | null;
  created_at: string;
  updated_at: string;
  progress_percent: number;
  segments?: DownloadSegmentRead[];
  // Live-only fields hydrated via WebSocket
  speed_bps?: number;
  eta_seconds?: number | null;
}

export interface SettingsRead {
  download_dir: string;
  max_concurrent_downloads: number;
  default_segments: number;
  has_omdb_api_key: boolean;
  has_tmdb_api_key: boolean;
}

export interface SettingsUpdate {
  download_dir?: string;
  max_concurrent_downloads?: number;
  default_segments?: number;
  omdb_api_key?: string;
  tmdb_api_key?: string;
}

export interface DownloadWsEvent {
  type:
    | "download.started"
    | "download.progress"
    | "download.paused"
    | "download.completed"
    | "download.failed"
    | "download.cancelled"
    | "ping";
  task_id?: number;
  downloaded_bytes?: number;
  total_bytes?: number;
  progress_percent?: number;
  speed_bps?: number;
  eta_seconds?: number | null;
  target_path?: string;
  error?: string;
}

export interface LocalFileItem {
  file_path: string;
  filename: string;
  file_size: number;
  season_number: number | null;
  episode_number: number | null;
  episode_title: string;
}

export interface LocalMediaCandidate {
  title: string;
  media_type: MediaType;
  category: Category;
  year: number | null;
  tmdb_id: number | null;
  imdb_id: string | null;
  overview: string;
  poster_url: string | null;
  files: LocalFileItem[];
}

export interface LocalScanResponse {
  folder_path: string;
  total_video_files: number;
  items: LocalMediaCandidate[];
  unrecognized_files: string[];
}

export interface LocalImportCommitResponse {
  imported_count: number;
  items: MediaItemRead[];
}

export interface MetadataSearchResultItem {
  provider: SearchProvider;
  external_id: string;
  title: string;
  year: number | null;
  media_type: MediaType;
  category: Category;
  poster_url: string | null;
  episode_count: number | null;
  overview: string;
}


