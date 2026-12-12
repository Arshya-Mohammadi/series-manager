import { useState } from "react";
import {
  CheckSquare,
  Download,
  Film,
  FolderPlus,
  Loader2,
  Pencil,
  Search,
  Sparkles,
  Square,
  Tv,
} from "lucide-react";
import { api, toEpisodeCreates } from "../api";
import type {
  AnalyzeLinkResponse,
  MetadataProvider,
  MetadataSearchResultItem,
} from "../types";
import { CATEGORY_LABELS } from "../utils/format";
import { MetadataSearchModal } from "./MetadataSearchModal";

interface AddMediaViewProps {
  onQueued: () => void;
  onSavedLibrary: () => void;
  notify: (message: string, tone?: "success" | "error") => void;
}

export function AddMediaView({
  onQueued,
  onSavedLibrary,
  notify,
}: AddMediaViewProps) {
  const [url, setUrl] = useState("");
  const [episodeOverride, setEpisodeOverride] = useState("");
  const [analyzing, setAnalyzing] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [provider, setProvider] = useState<MetadataProvider>("auto");
  const [analysis, setAnalysis] = useState<AnalyzeLinkResponse | null>(null);
  const [selectedEps, setSelectedEps] = useState<Set<number>>(new Set());
  const [searchModalOpen, setSearchModalOpen] = useState(false);

  async function runAnalyze(
    targetProvider: MetadataProvider,
    overrides?: {
      externalId?: string;
      titleOverride?: string;
      seasonOverride?: number;
      episodeCountOverride?: number;
    }
  ) {
    if (!url.trim()) return;
    setAnalyzing(true);
    try {
      const topEpOverride = episodeOverride.trim()
        ? Number.parseInt(episodeOverride.trim(), 10)
        : undefined;

      const result = await api.analyzeLink(url.trim(), {
        provider: targetProvider,
        externalId: overrides?.externalId,
        episodeCountOverride: overrides?.episodeCountOverride ?? topEpOverride,
        titleOverride: overrides?.titleOverride,
        seasonOverride: overrides?.seasonOverride,
      });
      setProvider(targetProvider);
      setAnalysis(result);
      setSelectedEps(new Set(result.episodes.map((ep) => ep.episode_number)));
    } catch (err) {
      notify(err instanceof Error ? err.message : "Failed to analyze link", "error");
    } finally {
      setAnalyzing(false);
    }
  }

  async function handleAnalyze(e: React.FormEvent) {
    e.preventDefault();
    await runAnalyze("auto");
  }

  async function handleUseAniList() {
    await runAnalyze("anilist");
    notify("Fetched metadata from AniList");
  }

  async function handleSelectSearchMatch(match: MetadataSearchResultItem) {
    await runAnalyze(match.provider, {
      externalId: match.external_id,
      titleOverride: match.title,
    });
    notify(`Matched "${match.title}" via ${match.provider.toUpperCase()}`);
  }

  function toggleEpisode(epNum: number) {
    setSelectedEps((prev) => {
      const next = new Set(prev);
      if (next.has(epNum)) next.delete(epNum);
      else next.add(epNum);
      return next;
    });
  }

  function selectAll() {
    if (!analysis) return;
    setSelectedEps(new Set(analysis.episodes.map((ep) => ep.episode_number)));
  }

  function selectNone() {
    setSelectedEps(new Set());
  }

  async function handleSave(startDownloads: boolean) {
    if (!analysis) return;

    if (
      startDownloads &&
      analysis.media_type === "series" &&
      analysis.episodes.length > 0 &&
      selectedEps.size === 0
    ) {
      notify("Select at least one episode to download", "error");
      return;
    }

    setSubmitting(true);
    try {
      const fallbackSingleEpisode =
        analysis.media_type === "series" && analysis.episodes.length === 0
          ? [
              {
                episode_number: 1,
                title: "Episode 1",
                url: analysis.download_url,
              },
            ]
          : analysis.episodes;

      const saved = await api.addToLibrary({
        title: analysis.title,
        media_type: analysis.media_type,
        category: analysis.category,
        year: analysis.year,
        overview: analysis.overview,
        poster_url: analysis.poster_url,
        tmdb_id: analysis.tmdb_id,
        imdb_id: analysis.imdb_id,
        season_number: analysis.season,
        episodes: toEpisodeCreates(fallbackSingleEpisode),
      });

      if (startDownloads) {
        if (analysis.media_type === "movie") {
          await api.enqueueSingleDownload({
            url: analysis.download_url,
            title: analysis.title,
            media_type: "movie",
            category: analysis.category,
            year: analysis.year,
            media_item_id: saved.id,
          });
          notify(`Queued "${analysis.title}" for download`);
        } else {
          const targetEpIds =
            analysis.episodes.length === 0
              ? saved.episodes.map((ep) => ep.id)
              : saved.episodes
                  .filter(
                    (ep) =>
                      ep.season_number === analysis.season &&
                      selectedEps.has(ep.episode_number)
                  )
                  .map((ep) => ep.id);

          const tasks = await api.enqueueEpisodes({
            media_item_id: saved.id,
            episode_ids: targetEpIds,
          });
          notify(`Queued ${tasks.length} episode(s) of "${analysis.title}"`);
        }
        onQueued();
      } else {
        notify(`Saved "${analysis.title}" to library`);
        onSavedLibrary();
      }
    } catch (err) {
      notify(err instanceof Error ? err.message : "Operation failed", "error");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="mx-auto max-w-5xl space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-white">
          Add Media from URL
        </h1>
        <p className="mt-1 text-sm text-slate-400">
          Paste a direct link to any episode or movie. Series Manager detects the
          title, season, category, and generates episode links automatically.
        </p>
      </div>

      <form
        onSubmit={handleAnalyze}
        className="rounded-2xl border border-slate-800 bg-slate-900/70 p-5 shadow-lg"
      >
        <div className="flex flex-col gap-3 md:flex-row">
          <input
            type="url"
            required
            value={url}
            onChange={(e) => setUrl(e.target.value)}
            placeholder="https://example.com/series/Attack.on.Titan.S01E01.1080p.mkv"
            className="flex-1 rounded-xl border border-slate-700 bg-slate-950 px-4 py-3 text-sm text-slate-100 placeholder-slate-500 focus:border-indigo-500 focus:outline-none"
          />
          <input
            type="number"
            min={1}
            max={5000}
            value={episodeOverride}
            onChange={(e) => setEpisodeOverride(e.target.value)}
            placeholder="Episodes (opt.)"
            title="Optional manual episode count override"
            className="w-full rounded-xl border border-slate-700 bg-slate-950 px-3 py-3 text-sm text-slate-100 placeholder-slate-500 focus:border-indigo-500 focus:outline-none md:w-36"
          />
          <button
            type="submit"
            disabled={analyzing}
            className="inline-flex items-center justify-center gap-2 rounded-xl bg-indigo-600 px-5 py-3 text-sm font-medium text-white transition hover:bg-indigo-500 disabled:opacity-50"
          >
            {analyzing ? (
              <Loader2 className="h-4 w-4 animate-spin" />
            ) : (
              <Search className="h-4 w-4" />
            )}
            Analyze Link
          </button>
        </div>
      </form>

      {analysis && (
        <div className="overflow-hidden rounded-2xl border border-slate-800 bg-slate-900/70 shadow-xl">
          <div className="flex flex-col gap-6 p-6 md:flex-row">
            <div className="h-64 w-44 shrink-0 overflow-hidden rounded-xl border border-slate-800 bg-slate-950">
              {analysis.poster_url ? (
                <img
                  src={analysis.poster_url}
                  alt={analysis.title}
                  className="h-full w-full object-cover"
                />
              ) : (
                <div className="flex h-full w-full items-center justify-center text-slate-600">
                  {analysis.media_type === "movie" ? (
                    <Film className="h-12 w-12" />
                  ) : (
                    <Tv className="h-12 w-12" />
                  )}
                </div>
              )}
            </div>

            <div className="flex flex-1 flex-col justify-between gap-4">
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <span className="rounded-full bg-indigo-500/20 px-2.5 py-0.5 text-xs font-medium text-indigo-300">
                    {CATEGORY_LABELS[analysis.category] ?? analysis.category}
                  </span>
                  {analysis.season != null && (
                    <span className="rounded-full bg-slate-800 px-2.5 py-0.5 text-xs font-medium text-slate-300">
                      Season {analysis.season}
                    </span>
                  )}
                  {analysis.year != null && (
                    <span className="rounded-full bg-slate-800 px-2.5 py-0.5 text-xs font-medium text-slate-300">
                      {analysis.year}
                    </span>
                  )}
                  {provider === "anilist" && (
                    <span className="rounded-full bg-cyan-500/20 px-2.5 py-0.5 text-xs font-medium text-cyan-300">
                      AniList
                    </span>
                  )}
                </div>

                <h2 className="mt-2 text-2xl font-bold text-white">
                  {analysis.title}
                </h2>
                <p className="mt-2 line-clamp-3 text-sm leading-relaxed text-slate-300">
                  {analysis.overview || "No overview available."}
                </p>
              </div>

              <div className="flex flex-wrap items-center gap-2.5 pt-2">
                <button
                  type="button"
                  disabled={submitting}
                  onClick={() => handleSave(true)}
                  className="inline-flex items-center gap-2 rounded-xl bg-emerald-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-emerald-500 disabled:opacity-50"
                >
                  {submitting ? (
                    <Loader2 className="h-4 w-4 animate-spin" />
                  ) : (
                    <Download className="h-4 w-4" />
                  )}
                  {analysis.media_type === "movie"
                    ? "Save & Download Movie"
                    : analysis.episodes.length === 0
                    ? "Save & Download This Link"
                    : `Save & Download (${selectedEps.size})`}
                </button>

                <button
                  type="button"
                  disabled={submitting}
                  onClick={() => handleSave(false)}
                  className="inline-flex items-center gap-2 rounded-xl border border-slate-700 bg-slate-800/80 px-4 py-2.5 text-sm font-medium text-slate-200 transition hover:bg-slate-700 disabled:opacity-50"
                >
                  <FolderPlus className="h-4 w-4" />
                  Save to Library Only
                </button>

                <button
                  type="button"
                  disabled={analyzing}
                  onClick={handleUseAniList}
                  title="Fetch anime episode count and metadata from AniList instead of OMDb"
                  className={`inline-flex items-center gap-1.5 rounded-xl border px-3.5 py-2.5 text-sm font-medium transition disabled:opacity-50 ${
                    provider === "anilist"
                      ? "border-cyan-500/50 bg-cyan-500/20 text-cyan-200"
                      : "border-slate-700 bg-slate-800/80 text-cyan-300 hover:bg-slate-700"
                  }`}
                >
                  <Sparkles className="h-4 w-4" />
                  Use AniList
                </button>

                <button
                  type="button"
                  onClick={() => setSearchModalOpen(true)}
                  className="inline-flex items-center gap-1.5 rounded-xl border border-slate-700 bg-slate-800/80 px-3.5 py-2.5 text-sm font-medium text-slate-200 transition hover:bg-slate-700"
                >
                  <Pencil className="h-4 w-4" />
                  Edit Metadata
                </button>
              </div>
            </div>
          </div>

          {analysis.episodes.length > 0 && (
            <div className="border-t border-slate-800 bg-slate-950/50 p-6">
              <div className="mb-4 flex items-center justify-between">
                <h3 className="text-sm font-semibold text-slate-200">
                  Episodes ({selectedEps.size} / {analysis.episodes.length} selected)
                </h3>
                <div className="flex gap-2">
                  <button
                    type="button"
                    onClick={selectAll}
                    className="rounded-lg px-2.5 py-1 text-xs font-medium text-indigo-400 hover:bg-indigo-500/10"
                  >
                    Select All
                  </button>
                  <button
                    type="button"
                    onClick={selectNone}
                    className="rounded-lg px-2.5 py-1 text-xs font-medium text-slate-400 hover:bg-slate-800"
                  >
                    Clear
                  </button>
                </div>
              </div>

              <div className="grid max-h-80 gap-2 overflow-y-auto pr-1 sm:grid-cols-2">
                {analysis.episodes.map((ep) => {
                  const checked = selectedEps.has(ep.episode_number);
                  return (
                    <button
                      key={ep.episode_number}
                      type="button"
                      onClick={() => toggleEpisode(ep.episode_number)}
                      className={`flex items-center gap-3 rounded-xl border px-3 py-2.5 text-left transition ${
                        checked
                          ? "border-indigo-500/50 bg-indigo-500/10"
                          : "border-slate-800 bg-slate-900/60 hover:border-slate-700"
                      }`}
                    >
                      {checked ? (
                        <CheckSquare className="h-4 w-4 shrink-0 text-indigo-400" />
                      ) : (
                        <Square className="h-4 w-4 shrink-0 text-slate-500" />
                      )}
                      <div className="min-w-0 flex-1">
                        <div className="truncate text-sm font-medium text-slate-100">
                          E{String(ep.episode_number).padStart(2, "0")} · {ep.title}
                        </div>
                        <div className="truncate text-xs text-slate-500">
                          {ep.url}
                        </div>
                      </div>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {analysis.media_type === "series" && analysis.episodes.length === 0 && (
            <div className="border-t border-slate-800 bg-amber-500/10 px-6 py-3 text-sm text-amber-300">
              {analysis.tmdb_warning ? `${analysis.tmdb_warning} ` : ""}
              Try &ldquo;Use AniList&rdquo; or &ldquo;Edit Metadata&rdquo; to
              search manually, or click &ldquo;Save &amp; Download This Link&rdquo;
              for just this file.
            </div>
          )}

          {analysis.media_type === "movie" && analysis.tmdb_warning && (
            <div className="border-t border-slate-800 bg-amber-500/10 px-6 py-3 text-sm text-amber-300">
              {analysis.tmdb_warning}
            </div>
          )}
        </div>
      )}

      {analysis && (
        <MetadataSearchModal
          open={searchModalOpen}
          initialQuery={analysis.title}
          initialProvider={
            provider === "anilist" || analysis.category === "anime"
              ? "anilist"
              : "omdb"
          }
          mediaType={analysis.media_type}
          initialManual={{
            title: analysis.title,
            category: analysis.category,
            year: analysis.year,
            poster_url: analysis.poster_url,
            overview: analysis.overview,
          }}
          onClose={() => setSearchModalOpen(false)}
          onSelectMatch={handleSelectSearchMatch}
          onManualSave={(manual) => {
            setAnalysis({ ...analysis, ...manual });
            notify("Metadata updated manually");
          }}
          notify={notify}
        />
      )}
    </div>
  );
}
