import { useEffect, useState } from "react";
import { Check, Film, Loader2, Search, Tv, X } from "lucide-react";
import { api } from "../api";
import type {
  Category,
  MediaType,
  MetadataSearchResultItem,
  SearchProvider,
} from "../types";
import { CATEGORY_LABELS } from "../utils/format";

interface MetadataSearchModalProps {
  open: boolean;
  initialQuery: string;
  initialProvider?: SearchProvider;
  mediaType?: MediaType | null;
  initialManual?: {
    title: string;
    category: Category;
    year: number | null;
    poster_url: string | null;
    overview: string;
  };
  onClose: () => void;
  onSelectMatch: (item: MetadataSearchResultItem) => Promise<void> | void;
  onManualSave?: (manual: {
    title: string;
    category: Category;
    year: number | null;
    poster_url: string | null;
    overview: string;
  }) => Promise<void> | void;
  notify: (message: string, tone?: "success" | "error") => void;
}

export function MetadataSearchModal({
  open,
  initialQuery,
  initialProvider = "omdb",
  mediaType = null,
  initialManual,
  onClose,
  onSelectMatch,
  onManualSave,
  notify,
}: MetadataSearchModalProps) {
  const [mode, setMode] = useState<SearchProvider | "manual">(initialProvider);
  const [query, setQuery] = useState(initialQuery);
  const [searching, setSearching] = useState(false);
  const [applyingId, setApplyingId] = useState<string | null>(null);
  const [results, setResults] = useState<MetadataSearchResultItem[]>([]);
  const [hasSearched, setHasSearched] = useState(false);

  const [manualTitle, setManualTitle] = useState(initialManual?.title ?? initialQuery);
  const [manualCategory, setManualCategory] = useState<Category>(
    initialManual?.category ?? "series"
  );
  const [manualYear, setManualYear] = useState(
    initialManual?.year != null ? String(initialManual.year) : ""
  );
  const [manualPosterUrl, setManualPosterUrl] = useState(
    initialManual?.poster_url ?? ""
  );
  const [manualOverview, setManualOverview] = useState(
    initialManual?.overview ?? ""
  );
  const [savingManual, setSavingManual] = useState(false);

  useEffect(() => {
    if (!open) return;
    setMode(initialProvider);
    setQuery(initialQuery);
    setResults([]);
    setHasSearched(false);
    setApplyingId(null);
    if (initialManual) {
      setManualTitle(initialManual.title);
      setManualCategory(initialManual.category);
      setManualYear(initialManual.year != null ? String(initialManual.year) : "");
      setManualPosterUrl(initialManual.poster_url ?? "");
      setManualOverview(initialManual.overview ?? "");
    }
  }, [open, initialQuery, initialProvider, initialManual]);

  async function runSearch(searchQuery: string, targetProvider: SearchProvider) {
    if (!searchQuery.trim()) return;
    setSearching(true);
    setHasSearched(true);
    try {
      const data = await api.searchMetadata(
        searchQuery.trim(),
        targetProvider,
        targetProvider === "omdb" ? mediaType : null
      );
      setResults(data);
    } catch (err) {
      notify(err instanceof Error ? err.message : "Search failed", "error");
    } finally {
      setSearching(false);
    }
  }

  useEffect(() => {
    if (open && initialQuery.trim() && mode !== "manual") {
      runSearch(initialQuery, mode);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  if (!open) return null;

  async function handlePick(item: MetadataSearchResultItem) {
    setApplyingId(item.external_id);
    try {
      await onSelectMatch(item);
      onClose();
    } catch (err) {
      notify(err instanceof Error ? err.message : "Could not apply match", "error");
    } finally {
      setApplyingId(null);
    }
  }

  async function handleManualSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!onManualSave || !manualTitle.trim()) return;
    setSavingManual(true);
    try {
      const parsedYear = manualYear.trim()
        ? Number.parseInt(manualYear.trim(), 10)
        : null;
      await onManualSave({
        title: manualTitle.trim(),
        category: manualCategory,
        year: parsedYear != null && Number.isFinite(parsedYear) ? parsedYear : null,
        poster_url: manualPosterUrl.trim() || null,
        overview: manualOverview,
      });
      onClose();
    } catch (err) {
      notify(err instanceof Error ? err.message : "Failed to save", "error");
    } finally {
      setSavingManual(false);
    }
  }

  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center bg-black/80 p-4 backdrop-blur-sm">
      <div className="flex max-h-[90vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-slate-800 bg-slate-900 shadow-2xl">
        <div className="flex items-center justify-between border-b border-slate-800 p-5">
          <div>
            <h2 className="text-lg font-semibold text-white">
              Edit Metadata — Search &amp; Match
            </h2>
            <p className="mt-0.5 text-xs text-slate-400">
              Search OMDb or AniList by title and select the exact match.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-800 hover:text-white"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="flex gap-2 border-b border-slate-800 bg-slate-950/60 px-5 py-3">
          {(["omdb", "anilist"] as SearchProvider[]).map((prov) => (
            <button
              key={prov}
              type="button"
              onClick={() => {
                setMode(prov);
                if (query.trim()) {
                  runSearch(query, prov);
                }
              }}
              className={`rounded-lg px-3.5 py-1.5 text-xs font-medium uppercase transition ${
                mode === prov
                  ? "bg-indigo-600 text-white"
                  : "border border-slate-800 bg-slate-900 text-slate-400 hover:text-slate-200"
              }`}
            >
              {prov === "omdb" ? "OMDb (Movies & Series)" : "AniList (Anime)"}
            </button>
          ))}
          {onManualSave && (
            <button
              type="button"
              onClick={() => setMode("manual")}
              className={`rounded-lg px-3.5 py-1.5 text-xs font-medium transition ${
                mode === "manual"
                  ? "bg-indigo-600 text-white"
                  : "border border-slate-800 bg-slate-900 text-slate-400 hover:text-slate-200"
              }`}
            >
              Manual
            </button>
          )}
        </div>

        {mode === "manual" ? (
          <form
            onSubmit={handleManualSubmit}
            className="flex-1 space-y-4 overflow-y-auto p-5"
          >
            <div className="grid gap-3 sm:grid-cols-2">
              <div className="sm:col-span-2">
                <label className="block text-xs font-medium text-slate-400">
                  Title
                </label>
                <input
                  type="text"
                  required
                  value={manualTitle}
                  onChange={(e) => setManualTitle(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
                />
              </div>

              <div>
                <label className="block text-xs font-medium text-slate-400">
                  Category
                </label>
                <select
                  value={manualCategory}
                  onChange={(e) => setManualCategory(e.target.value as Category)}
                  className="mt-1 w-full rounded-xl border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
                >
                  <option value="series">Series</option>
                  <option value="movie">Movie</option>
                  <option value="anime">Anime</option>
                  <option value="animation">Animation</option>
                </select>
              </div>

              <div>
                <label className="block text-xs font-medium text-slate-400">
                  Year
                </label>
                <input
                  type="number"
                  value={manualYear}
                  onChange={(e) => setManualYear(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
                />
              </div>

              <div className="sm:col-span-2">
                <label className="block text-xs font-medium text-slate-400">
                  Poster URL
                </label>
                <input
                  type="url"
                  value={manualPosterUrl}
                  onChange={(e) => setManualPosterUrl(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
                />
              </div>

              <div className="sm:col-span-2">
                <label className="block text-xs font-medium text-slate-400">
                  Overview
                </label>
                <textarea
                  rows={3}
                  value={manualOverview}
                  onChange={(e) => setManualOverview(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
                />
              </div>
            </div>

            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={onClose}
                className="rounded-xl border border-slate-700 px-4 py-2 text-xs text-slate-300 hover:bg-slate-800"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={savingManual}
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-medium text-white hover:bg-indigo-500 disabled:opacity-50"
              >
                {savingManual && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                Save Manual Edits
              </button>
            </div>
          </form>
        ) : (
          <div className="flex-1 space-y-4 overflow-y-auto p-5">
            <form
              onSubmit={(e) => {
                e.preventDefault();
                runSearch(query, mode);
              }}
              className="flex gap-2"
            >
              <input
                type="text"
                required
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={`Search ${mode === "omdb" ? "OMDb" : "AniList"} by name...`}
                className="flex-1 rounded-xl border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 placeholder-slate-500 focus:border-indigo-500 focus:outline-none"
              />
              <button
                type="submit"
                disabled={searching}
                className="inline-flex items-center gap-2 rounded-xl bg-indigo-600 px-4 py-2.5 text-sm font-medium text-white hover:bg-indigo-500 disabled:opacity-50"
              >
                {searching ? (
                  <Loader2 className="h-4 w-4 animate-spin" />
                ) : (
                  <Search className="h-4 w-4" />
                )}
                Search
              </button>
            </form>

            {searching ? (
              <div className="flex items-center justify-center gap-2 py-10 text-sm text-slate-400">
                <Loader2 className="h-4 w-4 animate-spin" />
                Searching {mode === "omdb" ? "OMDb" : "AniList"}...
              </div>
            ) : hasSearched && results.length === 0 ? (
              <div className="rounded-xl border border-dashed border-slate-800 p-8 text-center text-sm text-slate-400">
                No results found for &ldquo;{query}&rdquo;. Try another title or
                switch provider.
              </div>
            ) : (
              <div className="space-y-2.5">
                {results.map((item) => (
                  <div
                    key={`${item.provider}-${item.external_id}`}
                    className="flex items-center gap-3.5 rounded-xl border border-slate-800 bg-slate-950/70 p-3 transition hover:border-slate-700"
                  >
                    <div className="h-20 w-14 shrink-0 overflow-hidden rounded-lg border border-slate-800 bg-slate-900">
                      {item.poster_url ? (
                        <img
                          src={item.poster_url}
                          alt={item.title}
                          className="h-full w-full object-cover"
                        />
                      ) : (
                        <div className="flex h-full w-full items-center justify-center text-slate-600">
                          {item.media_type === "movie" ? (
                            <Film className="h-5 w-5" />
                          ) : (
                            <Tv className="h-5 w-5" />
                          )}
                        </div>
                      )}
                    </div>

                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="truncate font-semibold text-slate-100">
                          {item.title}
                        </span>
                        {item.year != null && (
                          <span className="text-xs text-slate-400">
                            ({item.year})
                          </span>
                        )}
                      </div>

                      <div className="mt-1 flex flex-wrap items-center gap-2 text-xs">
                        <span className="rounded-full bg-slate-800 px-2 py-0.5 text-indigo-300">
                          {CATEGORY_LABELS[item.category] ?? item.category}
                        </span>
                        {item.episode_count != null && (
                          <span className="text-slate-400">
                            {item.episode_count} episodes
                          </span>
                        )}
                        <span className="text-slate-500">
                          ID: {item.external_id}
                        </span>
                      </div>

                      {item.overview && (
                        <p className="mt-1 line-clamp-2 text-xs text-slate-400">
                          {item.overview}
                        </p>
                      )}
                    </div>

                    <button
                      type="button"
                      disabled={applyingId !== null}
                      onClick={() => handlePick(item)}
                      className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-emerald-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-emerald-500 disabled:opacity-50"
                    >
                      {applyingId === item.external_id ? (
                        <Loader2 className="h-3.5 w-3.5 animate-spin" />
                      ) : (
                        <Check className="h-3.5 w-3.5" />
                      )}
                      Select
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
