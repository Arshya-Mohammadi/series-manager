import type {
  AnalyzeLinkResponse,
  Category,
  DownloadTaskRead,
  EpisodeLinkItem,
  MediaItemRead,
  MediaType,
  MetadataProvider,
  MetadataSearchResultItem,
  SearchProvider,
  SettingsRead,
  SettingsUpdate,
} from "./types";

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    headers: {
      "Content-Type": "application/json",
      ...(init?.headers ?? {}),
    },
    ...init,
  });

  if (!res.ok) {
    let detail = `Request failed (${res.status})`;
    try {
      const data = await res.json();
      if (typeof data?.detail === "string") {
        detail = data.detail;
      }
    } catch {
      // ignore non-JSON error body
    }
    throw new Error(detail);
  }

  if (res.status === 204) {
    return undefined as T;
  }
  return res.json() as Promise<T>;
}

export const api = {
  analyzeLink(
    url: string,
    options?: {
      episodeCountOverride?: number;
      provider?: MetadataProvider;
      externalId?: string;
      titleOverride?: string;
      seasonOverride?: number;
      mediaTypeOverride?: MediaType;
      episodeStart?: number;
      episodeEnd?: number;
      zeroPad?: boolean;
    }
  ) {
    return request<AnalyzeLinkResponse>("/api/parser/analyze", {
      method: "POST",
      body: JSON.stringify({
        url,
        episode_count_override: options?.episodeCountOverride ?? null,
        provider: options?.provider ?? "auto",
        external_id: options?.externalId ?? null,
        title_override: options?.titleOverride ?? null,
        season_override: options?.seasonOverride ?? null,
        media_type_override: options?.mediaTypeOverride ?? null,
        episode_start: options?.episodeStart ?? null,
        episode_end: options?.episodeEnd ?? null,
        zero_pad: options?.zeroPad ?? true,
      }),
    });
  },

  searchMetadata(
    query: string,
    provider: SearchProvider,
    mediaType?: MediaType | null
  ) {
    return request<MetadataSearchResultItem[]>("/api/parser/search", {
      method: "POST",
      body: JSON.stringify({
        query,
        provider,
        media_type: mediaType ?? null,
      }),
    });
  },

  addToLibrary(payload: {
    title: string;
    media_type: MediaType;
    category: Category;
    year: number | null;
    overview: string;
    poster_url: string | null;
    tmdb_id: number | null;
    imdb_id: string | null;
    season_number: number | null;
    episodes: { episode_number: number; title: string; download_url: string }[];
  }) {
    return request<MediaItemRead>("/api/library", {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  listLibrary(category?: Category) {
    const query = category ? `?category=${encodeURIComponent(category)}` : "";
    return request<MediaItemRead[]>(`/api/library${query}`);
  },

  getLibraryItem(itemId: number) {
    return request<MediaItemRead>(`/api/library/${itemId}`);
  },

  updateCategory(itemId: number, category: Category) {
    return request<MediaItemRead>(`/api/library/${itemId}/category`, {
      method: "PATCH",
      body: JSON.stringify({ category }),
    });
  },

  updateLibraryItem(
    itemId: number,
    payload: {
      title?: string;
      category?: Category;
      year?: number | null;
      overview?: string;
      poster_url?: string | null;
    }
  ) {
    return request<MediaItemRead>(`/api/library/${itemId}`, {
      method: "PATCH",
      body: JSON.stringify(payload),
    });
  },

  applyLibraryMatch(
    itemId: number,
    provider: SearchProvider,
    externalId: string
  ) {
    return request<MediaItemRead>(`/api/library/${itemId}/apply-match`, {
      method: "POST",
      body: JSON.stringify({ provider, external_id: externalId }),
    });
  },

  deleteLibraryItem(itemId: number) {
    return request<void>(`/api/library/${itemId}`, { method: "DELETE" });
  },

  openMediaFolder(itemId: number) {
    return request<{ opened: string }>(`/api/library/${itemId}/open-folder`, {
      method: "POST",
    });
  },

  openEpisodeFile(episodeId: number) {
    return request<{ opened: string }>(
      `/api/library/episodes/${episodeId}/open-file`,
      { method: "POST" }
    );
  },

  openMovieFile(itemId: number) {
    return request<{ opened: string }>(
      `/api/library/${itemId}/open-file`,
      { method: "POST" }
    );
  },

  scanLocalFolder(folderPath: string) {
    return request<import("./types").LocalScanResponse>(
      "/api/library/import/scan",
      {
        method: "POST",
        body: JSON.stringify({ folder_path: folderPath }),
      }
    );
  },

  commitLocalImport(
    items: import("./types").LocalMediaCandidate[],
    organizeFiles: boolean
  ) {
    return request<import("./types").LocalImportCommitResponse>(
      "/api/library/import/commit",
      {
        method: "POST",
        body: JSON.stringify({ items, organize_files: organizeFiles }),
      }
    );
  },

  enqueueSingleDownload(payload: {
    url: string;
    title: string;
    media_type: MediaType;
    category: Category;
    year: number | null;
    season_number?: number | null;
    media_item_id?: number | null;
  }) {
    return request<DownloadTaskRead>("/api/downloads", {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  enqueueEpisodes(payload: {
    media_item_id: number;
    episode_ids?: number[];
    season_number?: number;
  }) {
    return request<DownloadTaskRead[]>("/api/downloads/enqueue-episodes", {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  listDownloads() {
    return request<DownloadTaskRead[]>("/api/downloads");
  },

  getDownloadDetail(taskId: number) {
    return request<DownloadTaskRead>(`/api/downloads/${taskId}`);
  },

  pauseDownload(taskId: number) {
    return request<DownloadTaskRead>(`/api/downloads/${taskId}/pause`, {
      method: "POST",
    });
  },

  resumeDownload(taskId: number) {
    return request<DownloadTaskRead>(`/api/downloads/${taskId}/resume`, {
      method: "POST",
    });
  },

  retryDownload(taskId: number) {
    return request<DownloadTaskRead>(`/api/downloads/${taskId}/retry`, {
      method: "POST",
    });
  },

  cancelDownload(taskId: number) {
    return request<DownloadTaskRead>(`/api/downloads/${taskId}/cancel`, {
      method: "POST",
    });
  },

  deleteDownload(taskId: number) {
    return request<void>(`/api/downloads/${taskId}`, { method: "DELETE" });
  },

  getSettings() {
    return request<SettingsRead>("/api/settings");
  },

  updateSettings(payload: SettingsUpdate) {
    return request<SettingsRead>("/api/settings", {
      method: "PATCH",
      body: JSON.stringify(payload),
    });
  },

  browseFolder(initialDir?: string) {
    return request<{ path: string | null; cancelled: boolean }>(
      "/api/system/browse-folder",
      {
        method: "POST",
        body: JSON.stringify({ initial_dir: initialDir || null }),
      }
    );
  },

  checkUpdate() {
    return request<{
      current_version: string;
      latest_version: string | null;
      update_available: boolean;
      release_notes: string;
      release_url: string;
      download_url: string | null;
      asset_name: string | null;
      asset_size: number | null;
      can_self_update: boolean;
      message?: string | null;
    }>("/api/system/check-update");
  },

  applyUpdate(downloadUrl: string, assetName: string) {
    return request<{
      status: string;
      path: string;
      restart_required: boolean;
      message: string;
    }>("/api/system/apply-update", {
      method: "POST",
      body: JSON.stringify({
        download_url: downloadUrl,
        asset_name: assetName,
      }),
    });
  },
};

export function toEpisodeCreates(episodes: EpisodeLinkItem[]) {
  return episodes.map((ep) => ({
    episode_number: ep.episode_number,
    title: ep.title,
    download_url: ep.url,
  }));
}

export function resolvePosterSrc(item: MediaItemRead): string | null {
  if (item.poster_local_path) {
    return `/api/library/${item.id}/poster`;
  }
  return item.poster_url;
}
