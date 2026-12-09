import { useCallback, useEffect, useState } from "react";
import { Download, Film, Library, PlusCircle, Settings } from "lucide-react";
import { api } from "./api";
import { AddMediaView } from "./components/AddMediaView";
import { DownloadQueueView } from "./components/DownloadQueueView";
import { LibraryView } from "./components/LibraryView";
import { SettingsView } from "./components/SettingsView";
import type { DownloadTaskRead, DownloadWsEvent, MediaItemRead } from "./types";

type Tab = "add" | "queue" | "library" | "settings";

interface Toast {
  id: number;
  message: string;
  tone: "success" | "error";
}

export default function App() {
  const [tab, setTab] = useState<Tab>("add");
  const [downloads, setDownloads] = useState<DownloadTaskRead[]>([]);
  const [library, setLibrary] = useState<MediaItemRead[]>([]);
  const [toast, setToast] = useState<Toast | null>(null);

  const notify = useCallback(
    (message: string, tone: "success" | "error" = "success") => {
      const id = Date.now();
      setToast({ id, message, tone });
      setTimeout(() => {
        setToast((prev) => (prev?.id === id ? null : prev));
      }, 3500);
    },
    []
  );

  const refreshDownloads = useCallback(async () => {
    try {
      const list = await api.listDownloads();
      setDownloads(list);
    } catch {
      // silent during initial boot
    }
  }, []);

  const refreshLibrary = useCallback(async () => {
    try {
      const list = await api.listLibrary();
      setLibrary(list);
    } catch {
      // silent during initial boot
    }
  }, []);

  useEffect(() => {
    refreshDownloads();
    refreshLibrary();
  }, [refreshDownloads, refreshLibrary]);

  useEffect(() => {
    let ws: WebSocket | null = null;
    let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
    let closed = false;

    function connect() {
      const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
      ws = new WebSocket(`${protocol}//${window.location.host}/ws/downloads`);

      ws.onmessage = (event) => {
        try {
          const msg = JSON.parse(event.data) as DownloadWsEvent;
          if (msg.type === "ping" || !msg.task_id) return;

          if (msg.type === "download.progress") {
            setDownloads((prev) =>
              prev.map((t) =>
                t.id === msg.task_id
                  ? {
                      ...t,
                      status: "downloading",
                      downloaded_bytes: msg.downloaded_bytes ?? t.downloaded_bytes,
                      total_bytes: msg.total_bytes ?? t.total_bytes,
                      progress_percent: msg.progress_percent ?? t.progress_percent,
                      speed_bps: msg.speed_bps,
                      eta_seconds: msg.eta_seconds,
                    }
                  : t
              )
            );
            return;
          }

          refreshDownloads();
          if (msg.type === "download.completed") {
            refreshLibrary();
          }
        } catch {
          // ignore malformed WS frames
        }
      };

      ws.onclose = () => {
        if (!closed) {
          reconnectTimer = setTimeout(connect, 2000);
        }
      };
    }

    connect();
    return () => {
      closed = true;
      if (reconnectTimer) clearTimeout(reconnectTimer);
      ws?.close();
    };
  }, [refreshDownloads, refreshLibrary]);

  const activeCount = downloads.filter(
    (d) => d.status === "downloading" || d.status === "queued"
  ).length;

  const navItems: {
    id: Tab;
    label: string;
    icon: typeof PlusCircle;
    badge?: number;
  }[] = [
    { id: "add", label: "Add Media", icon: PlusCircle },
    { id: "queue", label: "Downloads", icon: Download, badge: activeCount },
    { id: "library", label: "Library", icon: Library, badge: library.length },
    { id: "settings", label: "Settings", icon: Settings },
  ];

  return (
    <div className="flex min-h-screen bg-slate-950 text-slate-100">
      <aside className="flex w-60 shrink-0 flex-col border-r border-slate-800/80 bg-slate-900/50 p-4">
        <div className="mb-8 flex items-center gap-2.5 px-2 pt-1">
          <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-indigo-600 text-white shadow-lg shadow-indigo-600/20">
            <Film className="h-5 w-5" />
          </div>
          <div>
            <div className="text-sm font-bold text-white">Series Manager</div>
            <div className="text-[11px] text-slate-400">Downloader & Archive</div>
          </div>
        </div>

        <nav className="flex flex-1 flex-col gap-1">
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = tab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setTab(item.id)}
                className={`flex items-center justify-between rounded-xl px-3 py-2.5 text-sm font-medium transition ${
                  active
                    ? "bg-indigo-600/20 text-indigo-300"
                    : "text-slate-400 hover:bg-slate-800/60 hover:text-slate-200"
                }`}
              >
                <span className="flex items-center gap-2.5">
                  <Icon className="h-4 w-4" />
                  {item.label}
                </span>
                {item.badge != null && item.badge > 0 && (
                  <span className="rounded-full bg-slate-800 px-2 py-0.5 text-xs text-slate-200">
                    {item.badge}
                  </span>
                )}
              </button>
            );
          })}
        </nav>
      </aside>

      <main className="flex-1 overflow-y-auto p-6 md:p-8">
        {tab === "add" && (
          <AddMediaView
            notify={notify}
            onQueued={() => {
              refreshDownloads();
              refreshLibrary();
              setTab("queue");
            }}
            onSavedLibrary={() => {
              refreshLibrary();
              setTab("library");
            }}
          />
        )}

        {tab === "queue" && (
          <DownloadQueueView
            tasks={downloads}
            onRefresh={refreshDownloads}
            notify={notify}
          />
        )}

        {tab === "library" && (
          <LibraryView
            items={library}
            onRefresh={refreshLibrary}
            onQueued={() => {
              refreshDownloads();
              setTab("queue");
            }}
            notify={notify}
          />
        )}

        {tab === "settings" && <SettingsView notify={notify} />}
      </main>

      {toast && (
        <div
          className={`fixed bottom-5 right-5 z-50 rounded-xl border px-4 py-3 text-sm font-medium shadow-xl backdrop-blur ${
            toast.tone === "error"
              ? "border-rose-500/40 bg-rose-950/90 text-rose-200"
              : "border-emerald-500/40 bg-emerald-950/90 text-emerald-200"
          }`}
        >
          {toast.message}
        </div>
      )}
    </div>
  );
}
