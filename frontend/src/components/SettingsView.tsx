import { useEffect, useState } from "react";
import { Check, FolderOpen, Loader2, Save } from "lucide-react";
import { api } from "../api";
import type { SettingsRead } from "../types";

interface SettingsViewProps {
  notify: (message: string, tone?: "success" | "error") => void;
}

export function SettingsView({ notify }: SettingsViewProps) {
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [browsing, setBrowsing] = useState(false);
  const [downloadDir, setDownloadDir] = useState("");
  const [maxConcurrent, setMaxConcurrent] = useState(3);
  const [defaultSegments, setDefaultSegments] = useState(4);
  const [hasOmdbKey, setHasOmdbKey] = useState(false);
  const [omdbApiKey, setOmdbApiKey] = useState("");
  const [hasTmdbKey, setHasTmdbKey] = useState(false);
  const [tmdbApiKey, setTmdbApiKey] = useState("");

  useEffect(() => {
    api
      .getSettings()
      .then((data: SettingsRead) => {
        setDownloadDir(data.download_dir);
        setMaxConcurrent(data.max_concurrent_downloads);
        setDefaultSegments(data.default_segments);
        setHasOmdbKey(data.has_omdb_api_key);
        setHasTmdbKey(data.has_tmdb_api_key);
      })
      .catch((err) =>
        notify(err instanceof Error ? err.message : "Failed to load settings", "error")
      )
      .finally(() => setLoading(false));
  }, [notify]);

  async function handleBrowse() {
    setBrowsing(true);
    try {
      const res = await api.browseFolder(downloadDir);
      if (!res.cancelled && res.path) {
        setDownloadDir(res.path);
      }
    } catch (err) {
      notify(
        err instanceof Error ? err.message : "Could not open folder picker",
        "error"
      );
    } finally {
      setBrowsing(false);
    }
  }

  async function handleSave(e: React.FormEvent) {
    e.preventDefault();
    setSaving(true);
    try {
      const updated = await api.updateSettings({
        download_dir: downloadDir,
        max_concurrent_downloads: maxConcurrent,
        default_segments: defaultSegments,
        omdb_api_key: omdbApiKey.trim() ? omdbApiKey.trim() : undefined,
        tmdb_api_key: tmdbApiKey.trim() ? tmdbApiKey.trim() : undefined,
      });
      setHasOmdbKey(updated.has_omdb_api_key);
      setOmdbApiKey("");
      setHasTmdbKey(updated.has_tmdb_api_key);
      setTmdbApiKey("");
      notify("Settings saved");
    } catch (err) {
      notify(err instanceof Error ? err.message : "Failed to save settings", "error");
    } finally {
      setSaving(false);
    }
  }

  if (loading) {
    return (
      <div className="flex items-center gap-2 text-sm text-slate-400">
        <Loader2 className="h-4 w-4 animate-spin" />
        Loading settings...
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-white">
          Settings
        </h1>
        <p className="mt-1 text-sm text-slate-400">
          Configure download storage location, concurrency, and OMDb / TMDb API access.
        </p>
      </div>

      <form
        onSubmit={handleSave}
        className="space-y-5 rounded-2xl border border-slate-800 bg-slate-900/70 p-6 shadow-lg"
      >
        <div>
          <label className="block text-sm font-medium text-slate-200">
            Download Directory
          </label>
          <div className="mt-1.5 flex gap-2">
            <input
              type="text"
              required
              value={downloadDir}
              onChange={(e) => setDownloadDir(e.target.value)}
              className="flex-1 rounded-xl border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
            />
            <button
              type="button"
              disabled={browsing}
              onClick={handleBrowse}
              className="inline-flex items-center gap-2 rounded-xl border border-slate-700 bg-slate-800 px-3.5 py-2.5 text-sm font-medium text-slate-200 transition hover:bg-slate-700 disabled:opacity-50"
            >
              {browsing ? (
                <Loader2 className="h-4 w-4 animate-spin" />
              ) : (
                <FolderOpen className="h-4 w-4" />
              )}
              Browse
            </button>
          </div>
          <p className="mt-1 text-xs text-slate-500">
            Media files are organized into Series / Movies / Anime subfolders
            here.
          </p>
        </div>

        <div className="grid gap-4 sm:grid-cols-2">
          <div>
            <label className="block text-sm font-medium text-slate-200">
              Max Concurrent Downloads
            </label>
            <input
              type="number"
              min={1}
              max={10}
              value={maxConcurrent}
              onChange={(e) => setMaxConcurrent(Number(e.target.value))}
              className="mt-1.5 w-full rounded-xl border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
            />
          </div>

          <div>
            <label className="block text-sm font-medium text-slate-200">
              Segments Per File
            </label>
            <input
              type="number"
              min={1}
              max={16}
              value={defaultSegments}
              onChange={(e) => setDefaultSegments(Number(e.target.value))}
              className="mt-1.5 w-full rounded-xl border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 focus:border-indigo-500 focus:outline-none"
            />
          </div>
        </div>

        <div>
          <div className="flex items-center justify-between">
            <label className="block text-sm font-medium text-slate-200">
              OMDb API Key (Recommended)
            </label>
            {hasOmdbKey && (
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2 py-0.5 text-xs font-medium text-emerald-300">
                <Check className="h-3 w-3" /> Configured
              </span>
            )}
          </div>
          <input
            type="password"
            value={omdbApiKey}
            onChange={(e) => setOmdbApiKey(e.target.value)}
            placeholder={
              hasOmdbKey ? "Leave blank to keep existing key" : "Enter OMDb API key"
            }
            className="mt-1.5 w-full rounded-xl border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 placeholder-slate-500 focus:border-indigo-500 focus:outline-none"
          />
        </div>

        <div>
          <div className="flex items-center justify-between">
            <label className="block text-sm font-medium text-slate-200">
              TMDb API Key (Optional)
            </label>
            {hasTmdbKey && (
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2 py-0.5 text-xs font-medium text-emerald-300">
                <Check className="h-3 w-3" /> Configured
              </span>
            )}
          </div>
          <input
            type="password"
            value={tmdbApiKey}
            onChange={(e) => setTmdbApiKey(e.target.value)}
            placeholder={
              hasTmdbKey ? "Leave blank to keep existing key" : "Enter TMDb API key"
            }
            className="mt-1.5 w-full rounded-xl border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 placeholder-slate-500 focus:border-indigo-500 focus:outline-none"
          />
        </div>

        <button
          type="submit"
          disabled={saving}
          className="inline-flex items-center gap-2 rounded-xl bg-indigo-600 px-5 py-2.5 text-sm font-medium text-white transition hover:bg-indigo-500 disabled:opacity-50"
        >
          {saving ? (
            <Loader2 className="h-4 w-4 animate-spin" />
          ) : (
            <Save className="h-4 w-4" />
          )}
          Save Settings
        </button>
      </form>
    </div>
  );
}
