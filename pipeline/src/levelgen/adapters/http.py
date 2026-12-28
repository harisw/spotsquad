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

MAX_PAUSE = 60.0  # seconds. Asked to wait longer, give up: another model can answer now


class ProviderError(RuntimeError):
    """The API answered, but with an error instead of a result."""


class ProviderDownError(ProviderError):
    """This model can't answer: its provider is down or unreachable, or it is gone. Try another."""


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
            except httpx.TransportError as error:  # timeouts, resets, DNS: it may never have landed
                if attempt == self._max_retries:
                    raise ProviderDownError(f"no connection: {error!r}") from error
                self._sleep(_backoff(attempt))
                continue
            retryable = response.status_code == 429 or response.status_code >= 500
            retry_after = _retry_after(response)
            pause = _backoff(attempt) if retry_after is None else retry_after
            if retryable and attempt < self._max_retries and pause <= MAX_PAUSE:
                self._sleep(pause)
                continue
            if response.status_code == 429:
                raise QuotaExhaustedError(
                    f"still 429 after retries: {response.text[:300]}", retry_after=retry_after
                )
            if response.status_code == 402:
                raise QuotaExhaustedError(f"out of credits: {response.text[:300]}")
            if response.status_code == 404 or response.status_code >= 500:
                raise ProviderDownError(f"HTTP {response.status_code}: {response.text[:300]}")
            if not response.is_success:  # with the body: it says what was wrong
                raise ProviderError(f"HTTP {response.status_code}: {response.text[:300]}")
            data: dict[str, Any] = response.json()
            if "error" in data:  # never treat an error body as a result, whatever the status
                raise _error_in_body(data["error"])
            return data
        raise AssertionError("unreachable: the loop returns or raises")


def _error_in_body(error: object) -> Exception:
    """OpenRouter answers 200 with the model's own status in the body when the model fails late."""
    code = error.get("code") if isinstance(error, dict) else None
    if code in (402, 429):  # out of credits, or over the limit
        return QuotaExhaustedError(str(error))
    if isinstance(code, int) and (code == 404 or 500 <= code < 600):
        return ProviderDownError(str(error))
    return ProviderError(str(error))


def _retry_after(response: httpx.Response) -> float | None:
    header = response.headers.get("retry-after", "")
    return float(header) if header.isdigit() else None


def _backoff(attempt: int) -> float:
    return min(5.0 * 2.0**attempt, MAX_PAUSE)
