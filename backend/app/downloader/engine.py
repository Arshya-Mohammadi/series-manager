import asyncio
from dataclasses import dataclass, field
from pathlib import Path

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.events import EventBus
from app.downloader.worker import DownloadWorker
from app.models.download import DownloadStatus, DownloadTask


@dataclass
class _WorkerHandle:
    task: asyncio.Task[None]
    pause_event: asyncio.Event = field(default_factory=asyncio.Event)
    cancel_event: asyncio.Event = field(default_factory=asyncio.Event)


class DownloadEngine:
    """Manages queued downloads, dynamic concurrency limits, pause/resume, and recovery."""

    def __init__(
        self,
        session_factory: async_sessionmaker[AsyncSession],
        event_bus: EventBus,
        max_concurrent: int = 3,
        max_retries: int = 3,
    ) -> None:
        self.session_factory = session_factory
        self.event_bus = event_bus
        self.max_concurrent = max(1, max_concurrent)
        self.max_retries = max_retries
        self._queue_cond = asyncio.Condition()
        self._running_count = 0
        self._handles: dict[int, _WorkerHandle] = {}

    @property
    def active_count(self) -> int:
        return len(self._handles)

    async def set_max_concurrent(self, value: int) -> None:
        async with self._queue_cond:
            self.max_concurrent = max(1, value)
            self._queue_cond.notify_all()

    async def startup(self) -> None:
        """Recover interrupted downloads and resume any queued tasks."""
        async with self.session_factory() as session:
            await session.execute(
                update(DownloadTask)
                .where(DownloadTask.status == DownloadStatus.DOWNLOADING)
                .values(status=DownloadStatus.QUEUED)
            )
            await session.commit()

            stmt = (
                select(DownloadTask.id)
                .where(DownloadTask.status == DownloadStatus.QUEUED)
                .order_by(DownloadTask.priority.desc(), DownloadTask.created_at.asc())
            )
            queued_ids = list((await session.execute(stmt)).scalars().all())

        for task_id in queued_ids:
            await self.enqueue(task_id)

    async def enqueue(self, task_id: int) -> None:
        """Schedule a DownloadTask for execution under the concurrency limit."""
        if task_id in self._handles:
            return

        pause_event = asyncio.Event()
        cancel_event = asyncio.Event()

        async def _runner() -> None:
            acquired = False
            try:
                async with self._queue_cond:
                    await self._queue_cond.wait_for(
                        lambda: (
                            self._running_count < self.max_concurrent
                            or pause_event.is_set()
                            or cancel_event.is_set()
                        )
                    )
                    if not (pause_event.is_set() or cancel_event.is_set()):
                        self._running_count += 1
                        acquired = True

                worker = DownloadWorker(
                    task_id=task_id,
                    session_factory=self.session_factory,
                    event_bus=self.event_bus,
                    pause_event=pause_event,
                    cancel_event=cancel_event,
                    max_retries=self.max_retries,
                )
                await worker.run()
            finally:
                if acquired:
                    async with self._queue_cond:
                        self._running_count = max(0, self._running_count - 1)
                        self._queue_cond.notify_all()
                self._handles.pop(task_id, None)

        async_task = asyncio.create_task(_runner(), name=f"download-task-{task_id}")
        self._handles[task_id] = _WorkerHandle(
            task=async_task,
            pause_event=pause_event,
            cancel_event=cancel_event,
        )

    async def pause(self, task_id: int) -> bool:
        handle = self._handles.get(task_id)
        if handle is not None:
            handle.pause_event.set()
            async with self._queue_cond:
                self._queue_cond.notify_all()
            await asyncio.gather(handle.task, return_exceptions=True)
            return True

        async with self.session_factory() as session:
            result = await session.execute(
                update(DownloadTask)
                .where(
                    DownloadTask.id == task_id,
                    DownloadTask.status.in_([DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING]),
                )
                .values(status=DownloadStatus.PAUSED)
            )
            await session.commit()
            return (result.rowcount or 0) > 0

    async def resume(self, task_id: int) -> bool:
        async with self.session_factory() as session:
            task = (
                await session.execute(
                    select(DownloadTask).where(DownloadTask.id == task_id)
                )
            ).scalar_one_or_none()
            if task is None:
                return False
            if task.status not in {DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.QUEUED}:
                return False
            task.status = DownloadStatus.QUEUED
            task.error_message = None
            await session.commit()

        await self.enqueue(task_id)
        return True

    async def retry(self, task_id: int) -> bool:
        return await self.resume(task_id)

    async def cancel(self, task_id: int) -> bool:
        handle = self._handles.get(task_id)
        if handle is not None:
            handle.cancel_event.set()
            async with self._queue_cond:
                self._queue_cond.notify_all()
            await asyncio.gather(handle.task, return_exceptions=True)
            return True

        async with self.session_factory() as session:
            task = (
                await session.execute(
                    select(DownloadTask).where(DownloadTask.id == task_id)
                )
            ).scalar_one_or_none()
            if task is None:
                return False
            temp_path = Path(task.temp_path)
            if temp_path.exists():
                temp_path.unlink(missing_ok=True)
            task.status = DownloadStatus.CANCELLED
            task.downloaded_bytes = 0
            await session.commit()
            self.event_bus.publish({"type": "download.cancelled", "task_id": task_id})
            return True

    async def shutdown(self) -> None:
        """Pause all running downloads gracefully so byte offsets persist to DB."""
        handles = list(self._handles.values())
        for handle in handles:
            handle.pause_event.set()
        async with self._queue_cond:
            self._queue_cond.notify_all()
        if handles:
            await asyncio.gather(*(h.task for h in handles), return_exceptions=True)
