import httpx


def is_retryable_error(exc: Exception) -> bool:
    """Return True for transient network/server failures worth retrying."""
    if isinstance(exc, (httpx.TimeoutException, httpx.NetworkError, httpx.RemoteProtocolError)):
        return True
    if isinstance(exc, httpx.HTTPStatusError):
        status = exc.response.status_code
        return status == 429 or status >= 500
    return False


def compute_backoff(attempt: int, base_delay: float = 1.0, max_delay: float = 30.0) -> float:
    """Exponential backoff delay in seconds for retry attempt (1-based)."""
    delay = base_delay * (2 ** max(0, attempt - 1))
    return min(delay, max_delay)
