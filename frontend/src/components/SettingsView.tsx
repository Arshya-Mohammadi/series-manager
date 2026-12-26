import { useEffect, useState } from "react";
import { Check, Download, ExternalLink, FolderOpen, Loader2, RefreshCw, Save } from "lucide-react";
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
  const [checkingUpdate, setCheckingUpdate] = useState(false);
  const [applyingUpdate, setApplyingUpdate] = useState(false);
  const [updateInfo, setUpdateInfo] = useState<{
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
  } | null>(null);

  async function handleCheckUpdate() {
    setCheckingUpdate(true);
    try {
      const info = await api.checkUpdate();
      setUpdateInfo(info);
      if (info.update_available && info.latest_version) {
        notify(`New version v${info.latest_version} is available!`);
      } else if (info.message) {
        notify(info.message);
      } else {
        notify("You are on the latest version");
      }
    } catch (err) {
      notify(err instanceof Error ? err.message : "Update check failed", "error");
    } finally {
      setCheckingUpdate(false);
    }
  }

  async function handleApplyUpdate() {
    if (!updateInfo?.download_url || !updateInfo.asset_name) return;
    setApplyingUpdate(true);
    try {
      const res = await api.applyUpdate(
        updateInfo.download_url,
        updateInfo.asset_name
      );
      notify(res.message);
    } catch (err) {
      notify(err instanceof Error ? err.message : "Update failed", "error");
    } finally {
      setApplyingUpdate(false);
    }
  }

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

      <div className="space-y-4 rounded-2xl border border-slate-800 bg-slate-900/70 p-6 shadow-lg">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-base font-semibold text-white">App Updates</h2>
            <p className="mt-0.5 text-xs text-slate-400">
              Current version: v{updateInfo?.current_version ?? "1.1.0"} · Checks GitHub Releases
            </p>
          </div>
          <button
            type="button"
            disabled={checkingUpdate}
            onClick={handleCheckUpdate}
            className="inline-flex items-center gap-2 rounded-xl border border-slate-700 bg-slate-800 px-4 py-2 text-xs font-medium text-slate-200 transition hover:bg-slate-700 disabled:opacity-50"
          >
            {checkingUpdate ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <RefreshCw className="h-3.5 w-3.5" />
            )}
            Check for Updates
          </button>
        </div>

        {updateInfo && (
          <div className="space-y-3 rounded-xl border border-slate-800 bg-slate-950/60 p-4 text-sm">
            {updateInfo.update_available ? (
              <div className="text-emerald-300 font-medium">
                New version available: v{updateInfo.latest_version}
              </div>
            ) : (
              <div className="text-slate-300">
                {updateInfo.message ?? "You are up to date."}
              </div>
            )}

            {updateInfo.release_notes && (
              <pre className="max-h-36 overflow-y-auto whitespace-pre-wrap rounded-lg bg-slate-900/70 p-3 text-xs text-slate-400">
                {updateInfo.release_notes}
              </pre>
            )}

            <div className="flex flex-wrap gap-2">
              {updateInfo.update_available &&
                updateInfo.download_url &&
                updateInfo.asset_name && (
                  <button
                    type="button"
                    disabled={applyingUpdate}
                    onClick={handleApplyUpdate}
                    className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-medium text-white transition hover:bg-emerald-500 disabled:opacity-50"
                  >
                    {applyingUpdate ? (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <Download className="h-3.5 w-3.5" />
                    )}
                    {updateInfo.can_self_update
                      ? "Download & Update"
                      : "Download Release Binary"}
                  </button>
                )}

              <a
                href={updateInfo.release_url}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1.5 rounded-xl border border-slate-700 px-4 py-2 text-xs font-medium text-slate-300 transition hover:bg-slate-800"
              >
                <ExternalLink className="h-3.5 w-3.5" />
                Open GitHub Release
              </a>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
