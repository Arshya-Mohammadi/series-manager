import { useState } from "react";
import {
  ChevronDown,
  ChevronUp,
  Layers,
  Pause,
  Play,
  RotateCcw,
  Trash2,
  X,
} from "lucide-react";
import { api } from "../api";
import type { DownloadStatus, DownloadTaskRead } from "../types";
import { formatBytes, formatEta, formatSpeed } from "../utils/format";

interface DownloadQueueViewProps {
  tasks: DownloadTaskRead[];
  onRefresh: () => void;
  notify: (message: string, tone?: "success" | "error") => void;
}

const STATUS_BADGE: Record<DownloadStatus, string> = {
  queued: "bg-slate-700/60 text-slate-200",
  downloading: "bg-indigo-500/20 text-indigo-300",
  paused: "bg-amber-500/20 text-amber-300",
  completed: "bg-emerald-500/20 text-emerald-300",
  failed: "bg-rose-500/20 text-rose-300",
  cancelled: "bg-slate-800 text-slate-400",
};

type FilterTab = "all" | "active" | "paused" | "completed" | "failed";

export function DownloadQueueView({
  tasks,
  onRefresh,
  notify,
}: DownloadQueueViewProps) {
  const [filter, setFilter] = useState<FilterTab>("all");
  const [expandedId, setExpandedId] = useState<number | null>(null);
  const [detailsMap, setDetailsMap] = useState<Record<number, DownloadTaskRead>>({});

  const filtered = tasks.filter((t) => {
    if (filter === "all") return true;
    if (filter === "active")
      return t.status === "downloading" || t.status === "queued";
    return t.status === filter;
  });

  async function toggleSegments(taskId: number) {
    if (expandedId === taskId) {
      setExpandedId(null);
      return;
    }
    try {
      const detail = await api.getDownloadDetail(taskId);
      setDetailsMap((prev) => ({ ...prev, [taskId]: detail }));
      setExpandedId(taskId);
    } catch (err) {
      notify(err instanceof Error ? err.message : "Could not load segments", "error");
    }
  }

  async function runAction(fn: () => Promise<unknown>, successMsg?: string) {
    try {
      await fn();
      if (successMsg) notify(successMsg);
      onRefresh();
    } catch (err) {
      notify(err instanceof Error ? err.message : "Action failed", "error");
    }
  }

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">
            Download Queue
          </h1>
          <p className="mt-1 text-sm text-slate-400">
            Multi-segment HTTP downloads with live speed, pause/resume, and
            automatic retries.
          </p>
        </div>

        <div className="flex flex-wrap gap-1.5 rounded-xl border border-slate-800 bg-slate-900 p-1">
          {(["all", "active", "paused", "completed", "failed"] as FilterTab[]).map(
            (tab) => (
              <button
                key={tab}
                type="button"
                onClick={() => setFilter(tab)}
                className={`rounded-lg px-3 py-1.5 text-xs font-medium capitalize transition ${
                  filter === tab
                    ? "bg-indigo-600 text-white"
                    : "text-slate-400 hover:text-slate-200"
                }`}
              >
                {tab}
              </button>
            )
          )}
        </div>
      </div>

      {filtered.length === 0 ? (
        <div className="rounded-2xl border border-dashed border-slate-800 bg-slate-900/40 p-12 text-center text-sm text-slate-400">
          No downloads in this view yet. Add a URL to start downloading.
        </div>
      ) : (
        <div className="space-y-3">
          {filtered.map((task) => {
            const isExpanded = expandedId === task.id;
            const detail = detailsMap[task.id];
            const progress = Math.min(100, Math.max(0, task.progress_percent));

            return (
              <div
                key={task.id}
                className="rounded-2xl border border-slate-800 bg-slate-900/70 p-4 shadow-sm"
              >
                <div className="flex flex-col gap-3 md:flex-row md:items-center md:justify-between">
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span
                        className={`rounded-full px-2.5 py-0.5 text-xs font-medium capitalize ${
                          STATUS_BADGE[task.status]
                        }`}
                      >
                        {task.status}
                      </span>
                      <span className="truncate font-medium text-slate-100">
                        {task.filename}
                      </span>
                    </div>

                    <div className="mt-1.5 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-400">
                      <span>
                        {formatBytes(task.downloaded_bytes)} /{" "}
                        {task.total_bytes > 0 ? formatBytes(task.total_bytes) : "?"}
                      </span>
                      <span>{progress.toFixed(1)}%</span>
                      {task.status === "downloading" && (
                        <>
                          <span className="text-indigo-300">
                            {formatSpeed(task.speed_bps)}
                          </span>
                          <span>ETA {formatEta(task.eta_seconds)}</span>
                        </>
                      )}
                      {task.supports_range && (
                        <span className="inline-flex items-center gap-1 text-slate-500">
                          <Layers className="h-3 w-3" />
                          {task.num_segments} segments
                        </span>
                      )}
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center gap-1.5">
                    {(task.status === "downloading" || task.status === "queued") && (
                      <button
                        type="button"
                        onClick={() => runAction(() => api.pauseDownload(task.id))}
                        title="Pause"
                        className="rounded-lg border border-slate-700 bg-slate-800 p-2 text-amber-300 hover:bg-slate-700"
                      >
                        <Pause className="h-4 w-4" />
                      </button>
                    )}

                    {task.status === "paused" && (
                      <button
                        type="button"
                        onClick={() => runAction(() => api.resumeDownload(task.id))}
                        title="Resume"
                        className="rounded-lg border border-slate-700 bg-slate-800 p-2 text-emerald-300 hover:bg-slate-700"
                      >
                        <Play className="h-4 w-4" />
                      </button>
                    )}

                    {task.status === "failed" && (
                      <button
                        type="button"
                        onClick={() => runAction(() => api.retryDownload(task.id))}
                        title="Retry"
                        className="rounded-lg border border-slate-700 bg-slate-800 p-2 text-indigo-300 hover:bg-slate-700"
                      >
                        <RotateCcw className="h-4 w-4" />
                      </button>
                    )}

                    {(task.status === "downloading" ||
                      task.status === "queued" ||
                      task.status === "paused") && (
                      <button
                        type="button"
                        onClick={() => runAction(() => api.cancelDownload(task.id))}
                        title="Cancel"
                        className="rounded-lg border border-slate-700 bg-slate-800 p-2 text-slate-300 hover:bg-slate-700"
                      >
                        <X className="h-4 w-4" />
                      </button>
                    )}

                    <button
                      type="button"
                      onClick={() => toggleSegments(task.id)}
                      title="Inspect Segments"
                      className="rounded-lg border border-slate-700 bg-slate-800 p-2 text-slate-300 hover:bg-slate-700"
                    >
                      {isExpanded ? (
                        <ChevronUp className="h-4 w-4" />
                      ) : (
                        <ChevronDown className="h-4 w-4" />
                      )}
                    </button>

                    <button
                      type="button"
                      onClick={() =>
                        runAction(() => api.deleteDownload(task.id), "Removed from queue")
                      }
                      title="Delete"
                      className="rounded-lg border border-slate-700 bg-slate-800 p-2 text-rose-400 hover:bg-slate-700"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  </div>
                </div>

                <div className="mt-3 h-2 w-full overflow-hidden rounded-full bg-slate-800">
                  <div
                    className={`h-full transition-all duration-200 ${
                      task.status === "completed"
                        ? "bg-emerald-500"
                        : task.status === "failed"
                        ? "bg-rose-500"
                        : task.status === "paused"
                        ? "bg-amber-500"
                        : "bg-indigo-500"
                    }`}
                    style={{ width: `${progress}%` }}
                  />
                </div>

                {task.error_message && (
                  <p className="mt-2 text-xs text-rose-400">
                    Error: {task.error_message}
                  </p>
                )}

                {isExpanded && detail && (
                  <div className="mt-3 rounded-xl border border-slate-800 bg-slate-950/70 p-3 text-xs">
                    <div className="mb-2 truncate text-slate-400">
                      Target: <span className="text-slate-300">{detail.target_path}</span>
                    </div>
                    {detail.segments && detail.segments.length > 0 ? (
                      <div className="grid gap-2 sm:grid-cols-2 md:grid-cols-4">
                        {detail.segments.map((seg) => {
                          const totalSeg = seg.end_byte - seg.start_byte + 1;
                          const pct =
                            totalSeg > 0
                              ? Math.min(100, (seg.downloaded_bytes / totalSeg) * 100)
                              : 0;
                          return (
                            <div
                              key={seg.id}
                              className="rounded-lg border border-slate-800 bg-slate-900 p-2"
                            >
                              <div className="flex justify-between text-slate-300">
                                <span>Part #{seg.segment_index + 1}</span>
                                <span>{pct.toFixed(0)}%</span>
                              </div>
                              <div className="mt-1.5 h-1.5 overflow-hidden rounded-full bg-slate-800">
                                <div
                                  className="h-full bg-indigo-400"
                                  style={{ width: `${pct}%` }}
                                />
                              </div>
                            </div>
                          );
                        })}
                      </div>
                    ) : (
                      <span className="text-slate-500">
                        Single-stream download (no byte segments).
                      </span>
                    )}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
