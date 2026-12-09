import asyncio

from fastapi import APIRouter, WebSocket, WebSocketDisconnect

from app.core.events import event_bus

router = APIRouter(tags=["WebSocket"])


@router.websocket("/ws/downloads")
async def downloads_websocket(websocket: WebSocket) -> None:
    await websocket.accept()
    try:
        async with event_bus.subscribe() as queue:
            while True:
                try:
                    event = await asyncio.wait_for(queue.get(), timeout=20.0)
                    await websocket.send_json(event)
                except asyncio.TimeoutError:
                    await websocket.send_json({"type": "ping"})
    except WebSocketDisconnect:
        return
    except Exception:
        return
