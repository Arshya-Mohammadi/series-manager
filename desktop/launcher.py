import logging
import os
import socket
import sys
import threading
import time
import urllib.request
import webbrowser
from pathlib import Path


def _find_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def _configure_runtime_paths() -> None:
    repo_root = Path(__file__).resolve().parents[1]
    backend_dir = repo_root / "backend"

    if getattr(sys, "frozen", False):
        data_dir = Path.home() / ".series-manager"
        data_dir.mkdir(parents=True, exist_ok=True)
        os.chdir(data_dir)
        logging.basicConfig(
            filename=str(data_dir / "launcher.log"),
            level=logging.INFO,
            format="%(asctime)s [%(levelname)s] %(message)s",
        )
    else:
        if str(backend_dir) not in sys.path:
            sys.path.insert(0, str(backend_dir))
        os.chdir(backend_dir)

    if sys.platform.startswith("linux"):
        os.environ.setdefault("QT_API", "pyside6")
        if getattr(sys, "frozen", False):
            os.environ.setdefault("QTWEBENGINE_DISABLE_SANDBOX", "1")


def _wait_for_health(url: str, timeout: float = 20.0) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=1.0) as resp:
                if resp.status == 200:
                    return
        except Exception:
            time.sleep(0.1)
    raise RuntimeError("Backend server failed to start in time")


def main() -> None:
    _configure_runtime_paths()

    import uvicorn
    from app.main import app

    port = _find_free_port()
    base_url = f"http://127.0.0.1:{port}"
    config = uvicorn.Config(
        app,
        host="127.0.0.1",
        port=port,
        log_level="warning",
        log_config=None,
    )
    server = uvicorn.Server(config)

    thread = threading.Thread(target=server.run, daemon=True)
    thread.start()

    _wait_for_health(f"{base_url}/health")

    if "--smoke-test" in sys.argv:
        with urllib.request.urlopen(base_url, timeout=5.0) as resp:
            body = resp.read().decode("utf-8", errors="ignore")
            assert resp.status == 200 and "<title>Series Manager</title>" in body
        server.should_exit = True
        thread.join(timeout=5.0)
        print(f"SMOKE_TEST_OK ({base_url})")
        return

    use_browser = "--browser" in sys.argv
    if not use_browser:
        try:
            import webview

            window = webview.create_window(
                "Series Manager",
                base_url,
                width=1280,
                height=820,
                min_size=(960, 640),
            )
            app.state.webview_window = window
            gui_backend = "qt" if sys.platform.startswith("linux") else None
            webview.start(gui=gui_backend)
        except Exception as exc:
            logging.warning("Native webview unavailable (%s); opening browser", exc)
            print(f"Native webview unavailable ({exc}); opening default browser...")
            use_browser = True

    if use_browser:
        webbrowser.open(base_url)
        try:
            while thread.is_alive():
                time.sleep(0.5)
        except KeyboardInterrupt:
            pass

    server.should_exit = True
    thread.join(timeout=5.0)


if __name__ == "__main__":
    main()
