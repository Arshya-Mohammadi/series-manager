import { useMemo, useState } from "react";
import {
  CheckCircle2,
  Download,
  Film,
  FolderOpen,
  Play,
  Search,
  Trash2,
  Tv,
  X,
} from "lucide-react";
import { api, resolvePosterSrc } from "../api";
import type { Category, EpisodeRead, MediaItemRead } from "../types";
import { CATEGORY_LABELS, formatBytes } from "../utils/format";

interface LibraryViewProps {
  items: MediaItemRead[];
  onRefresh: () => void;
  onQueued: () => void;
  notify: (message: string, tone?: "success" | "error") => void;
}

const CATEGORIES: ("all" | Category)[] = [
  "all",
  "series",
  "movie",
  "anime",
  "animation",
];

export function LibraryView({
  items,
  onRefresh,
  onQueued,
  notify,
}: LibraryViewProps) {
  const [categoryFilter, setCategoryFilter] = useState<"all" | Category>("all");
  const [query, setQuery] = useState("");
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [activeSeason, setActiveSeason] = useState<number | null>(null);

  const selected = useMemo(
    () => items.find((i) => i.id === selectedId) ?? null,
    [items, selectedId]
  );

  const filteredItems = useMemo(() => {
    return items.filter((item) => {
      if (categoryFilter !== "all" && item.category !== categoryFilter) {
        return false;
      }
      if (
        query.trim() &&
        !item.title.toLowerCase().includes(query.trim().toLowerCase())
      ) {
        return false;
      }
      return true;
    });
  }, [items, categoryFilter, query]);

  const seasons = useMemo(() => {
    if (!selected) return [];
    const set = new Set(selected.episodes.map((ep) => ep.season_number));
    return Array.from(set).sort((a, b) => a - b);
  }, [selected]);

  const currentSeason =
    activeSeason && seasons.includes(activeSeason)
      ? activeSeason
      : seasons[0] ?? null;

  const seasonEpisodes: EpisodeRead[] = useMemo(() => {
    if (!selected || currentSeason == null) return [];
    return selected.episodes
      .filter((ep) => ep.season_number === currentSeason)
      .sort((a, b) => a.episode_number - b.episode_number);
  }, [selected, currentSeason]);

  async function handleDownloadEpisodes(itemId: number, episodeIds?: number[]) {
    try {
      const tasks = await api.enqueueEpisodes({
        media_item_id: itemId,
        episode_ids: episodeIds,
        season_number: episodeIds ? undefined : currentSeason ?? undefined,
      });
      if (tasks.length === 0) {
        notify("All selected episodes are already downloaded or queued");
        return;
      }
      notify(`Queued ${tasks.length} episode(s)`);
      onQueued();
    } catch (err) {
      notify(err instanceof Error ? err.message : "Failed to queue", "error");
    }
  }

  async function handleCategoryChange(itemId: number, category: Category) {
    try {
      await api.updateCategory(itemId, category);
      notify("Category updated");
      onRefresh();
    } catch (err) {
      notify(err instanceof Error ? err.message : "Update failed", "error");
    }
  }

  async function handleDelete(item: MediaItemRead) {
    try {
      await api.deleteLibraryItem(item.id);
      if (selectedId === item.id) setSelectedId(null);
      notify(`Removed "${item.title}" from library`);
      onRefresh();
    } catch (err) {
      notify(err instanceof Error ? err.message : "Delete failed", "error");
    }
  }

  async function handleOpenFolder(itemId: number) {
    try {
      await api.openMediaFolder(itemId);
    } catch (err) {
      notify(err instanceof Error ? err.message : "Folder not found", "error");
    }
  }

  async function handleOpenEpisode(epId: number) {
    try {
      await api.openEpisodeFile(epId);
    } catch (err) {
      notify(err instanceof Error ? err.message : "File not found", "error");
    }
  }

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <div className="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">
            Media Library
          </h1>
          <p className="mt-1 text-sm text-slate-400">
            Browse your saved series, movies, and anime — works completely offline.
          </p>
        </div>

        <div className="relative w-full md:w-72">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-500" />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Search library..."
            className="w-full rounded-xl border border-slate-800 bg-slate-900 py-2 pl-9 pr-3 text-sm text-slate-100 placeholder-slate-500 focus:border-indigo-500 focus:outline-none"
          />
        </div>
      </div>

      <div className="flex flex-wrap gap-2">
        {CATEGORIES.map((cat) => (
          <button
            key={cat}
            type="button"
            onClick={() => setCategoryFilter(cat)}
            className={`rounded-full px-3.5 py-1.5 text-xs font-medium capitalize transition ${
              categoryFilter === cat
                ? "bg-indigo-600 text-white"
                : "border border-slate-800 bg-slate-900 text-slate-400 hover:text-slate-200"
            }`}
          >
            {cat === "all" ? "All" : CATEGORY_LABELS[cat]}
          </button>
        ))}
      </div>

      {filteredItems.length === 0 ? (
        <div className="rounded-2xl border border-dashed border-slate-800 bg-slate-900/40 p-12 text-center text-sm text-slate-400">
          Your library is empty for this filter. Analyze a link to add your first
          series or movie.
        </div>
      ) : (
        <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
          {filteredItems.map((item) => {
            const poster = resolvePosterSrc(item);
            const downloadedCount = item.episodes.filter(
              (ep) => ep.is_downloaded
            ).length;

            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setSelectedId(item.id);
                  setActiveSeason(null);
                }}
                className="group overflow-hidden rounded-2xl border border-slate-800 bg-slate-900/70 text-left transition hover:-translate-y-0.5 hover:border-indigo-500/60"
              >
                <div className="relative aspect-[2/3] w-full overflow-hidden bg-slate-950">
                  {poster ? (
                    <img
                      src={poster}
                      alt={item.title}
                      className="h-full w-full object-cover transition duration-300 group-hover:scale-105"
                    />
                  ) : (
                    <div className="flex h-full w-full items-center justify-center text-slate-600">
                      {item.media_type === "movie" ? (
                        <Film className="h-10 w-10" />
                      ) : (
                        <Tv className="h-10 w-10" />
                      )}
                    </div>
                  )}
                  <span className="absolute left-2 top-2 rounded-full bg-slate-950/80 px-2 py-0.5 text-[11px] font-medium text-indigo-300 backdrop-blur">
                    {CATEGORY_LABELS[item.category] ?? item.category}
                  </span>
                </div>

                <div className="p-3">
                  <div className="truncate text-sm font-semibold text-slate-100">
                    {item.title}
                  </div>
                  <div className="mt-1 text-xs text-slate-400">
                    {item.media_type === "movie"
                      ? item.is_downloaded
                        ? "Downloaded"
                        : "Not downloaded"
                      : `${downloadedCount} / ${item.episodes.length} episodes`}
                  </div>
                </div>
              </button>
            );
          })}
        </div>
      )}

      {selected && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-sm">
          <div className="flex max-h-[90vh] w-full max-w-3xl flex-col overflow-hidden rounded-2xl border border-slate-800 bg-slate-900 shadow-2xl">
            <div className="flex items-start justify-between gap-4 border-b border-slate-800 p-5">
              <div className="flex gap-4">
                <div className="h-28 w-20 shrink-0 overflow-hidden rounded-xl border border-slate-800 bg-slate-950">
                  {resolvePosterSrc(selected) ? (
                    <img
                      src={resolvePosterSrc(selected)!}
                      alt={selected.title}
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <div className="flex h-full w-full items-center justify-center text-slate-600">
                      <Tv className="h-7 w-7" />
                    </div>
                  )}
                </div>

                <div>
                  <h2 className="text-xl font-bold text-white">
                    {selected.title}
                  </h2>
                  <p className="mt-1 line-clamp-2 text-xs text-slate-400">
                    {selected.overview || "No overview available."}
                  </p>
                  <div className="mt-3 flex flex-wrap items-center gap-2">
                    <select
                      value={selected.category}
                      onChange={(e) =>
                        handleCategoryChange(selected.id, e.target.value as Category)
                      }
                      className="rounded-lg border border-slate-700 bg-slate-950 px-2.5 py-1 text-xs text-slate-200 focus:border-indigo-500 focus:outline-none"
                    >
                      <option value="series">Series</option>
                      <option value="movie">Movie</option>
                      <option value="anime">Anime</option>
                      <option value="animation">Animation</option>
                    </select>

                    <button
                      type="button"
                      onClick={() => handleOpenFolder(selected.id)}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-slate-700 bg-slate-800 px-2.5 py-1 text-xs text-slate-200 hover:bg-slate-700"
                    >
                      <FolderOpen className="h-3.5 w-3.5" />
                      Open Folder
                    </button>

                    <button
                      type="button"
                      onClick={() => handleDelete(selected)}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-rose-500/30 bg-rose-500/10 px-2.5 py-1 text-xs text-rose-300 hover:bg-rose-500/20"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                      Remove
                    </button>
                  </div>
                </div>
              </div>

              <button
                type="button"
                onClick={() => setSelectedId(null)}
                className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            {selected.media_type === "series" && (
              <div className="flex-1 overflow-y-auto p-5">
                <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap gap-1.5">
                    {seasons.map((s) => (
                      <button
                        key={s}
                        type="button"
                        onClick={() => setActiveSeason(s)}
                        className={`rounded-lg px-3 py-1.5 text-xs font-medium transition ${
                          currentSeason === s
                            ? "bg-indigo-600 text-white"
                            : "bg-slate-800 text-slate-300 hover:bg-slate-700"
                        }`}
                      >
                        Season {s}
                      </button>
                    ))}
                  </div>

                  {seasonEpisodes.some((e) => !e.is_downloaded) && (
                    <button
                      type="button"
                      onClick={() => handleDownloadEpisodes(selected.id)}
                      className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-500"
                    >
                      <Download className="h-3.5 w-3.5" />
                      Download Missing
                    </button>
                  )}
                </div>

                <div className="space-y-2">
                  {seasonEpisodes.map((ep) => (
                    <div
                      key={ep.id}
                      className="flex items-center justify-between gap-3 rounded-xl border border-slate-800 bg-slate-950/60 px-3.5 py-2.5"
                    >
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <span className="text-xs font-semibold text-indigo-300">
                            S{String(ep.season_number).padStart(2, "0")}E
                            {String(ep.episode_number).padStart(2, "0")}
                          </span>
                          <span className="truncate text-sm font-medium text-slate-100">
                            {ep.title}
                          </span>
                          {ep.is_downloaded && (
                            <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-400" />
                          )}
                        </div>
                        {ep.file_size != null && (
                          <div className="mt-0.5 text-xs text-slate-500">
                            {formatBytes(ep.file_size)}
                          </div>
                        )}
                      </div>

                      {ep.is_downloaded ? (
                        <button
                          type="button"
                          onClick={() => handleOpenEpisode(ep.id)}
                          className="inline-flex items-center gap-1 rounded-lg bg-slate-800 px-3 py-1.5 text-xs font-medium text-emerald-300 hover:bg-slate-700"
                        >
                          <Play className="h-3.5 w-3.5" />
                          Play
                        </button>
                      ) : (
                        <button
                          type="button"
                          onClick={() =>
                            handleDownloadEpisodes(selected.id, [ep.id])
                          }
                          className="inline-flex items-center gap-1 rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-indigo-500"
                        >
                          <Download className="h-3.5 w-3.5" />
                          Download
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
