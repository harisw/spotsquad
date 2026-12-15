"""A small HTTP client for model APIs: auth, pacing and a short retry policy, shared by adapters.

Free tiers count failed requests too, which shapes three choices here: a throttle, a short retry,
and giving up with QuotaExhaustedError, so the runner stops instead of failing level after level.
"""

import time
from collections.abc import Callable
from types import TracebackType
from typing import Any, Self

import httpx

from levelgen.application.ports import QuotaExhaustedError


class ProviderError(RuntimeError):
    """The API answered, but with an error instead of a result."""


class Throttle:
    """At most one request per `interval` seconds."""

    def __init__(
        self,
        interval: float,
        clock: Callable[[], float] = time.monotonic,
        sleep: Callable[[float], None] = time.sleep,
    ) -> None:
        self._interval = interval
        self._clock = clock
        self._sleep = sleep
        self._last: float | None = None

    def wait(self) -> None:
        now = self._clock()
        if self._last is not None:
            pause = self._last + self._interval - now
            if pause > 0:
                self._sleep(pause)
                now += pause
        self._last = now


class ApiClient:
    """One API, one token. Use it in a `with` block: it holds open connections until closed."""

    def __init__(
        self,
        base_url: str,
        token: str,
        *,
        interval: float = 0.0,
        max_retries: int = 2,
        sleep: Callable[[float], None] = time.sleep,
        transport: httpx.BaseTransport | None = None,
    ) -> None:
        self._http = httpx.Client(
            base_url=base_url,
            headers={"Authorization": f"Bearer {token}"},
            timeout=httpx.Timeout(300, connect=10),
            transport=transport,  # tests pass httpx.MockTransport here
        )
        self._throttle = Throttle(interval, sleep=sleep)
        self._sleep = sleep
        self._max_retries = max_retries

    def __enter__(self) -> Self:
        return self

    def __exit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        self._http.close()

    def get(self, path: str) -> dict[str, Any]:
        response = self._http.get(path)
        response.raise_for_status()
        data: dict[str, Any] = response.json()
        return data

    def post(self, path: str, body: dict[str, Any]) -> dict[str, Any]:
        """POST with a short retry on 429, 5xx and network errors. Each try spends quota: short."""
        for attempt in range(self._max_retries + 1):
            self._throttle.wait()
            try:
                response = self._http.post(path, json=body)
            except httpx.TransportError:  # timeouts, resets, DNS: the request may never have landed
                if attempt == self._max_retries:
                    raise
                self._sleep(_backoff(attempt))
                continue
            retryable = response.status_code == 429 or response.status_code >= 500
            if retryable and attempt < self._max_retries:
                self._sleep(_retry_after(response, attempt))
                continue
            if response.status_code == 429:
                raise QuotaExhaustedError(f"still 429 after retries: {response.text[:300]}")
            response.raise_for_status()
            data: dict[str, Any] = response.json()
            if "error" in data:  # never treat an error body as a result, whatever the status
                raise ProviderError(str(data["error"]))
            return data
        raise AssertionError("unreachable: the loop returns or raises")


def _retry_after(response: httpx.Response, attempt: int) -> float:
    header = response.headers.get("retry-after", "")
    return float(header) if header.isdigit() else _backoff(attempt)


def _backoff(attempt: int) -> float:
    return min(5.0 * 2.0**attempt, 60.0)
