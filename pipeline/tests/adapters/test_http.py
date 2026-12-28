"""The shared client against a fake server: httpx.MockTransport answers in-process, no network."""

from collections.abc import Callable

import httpx
import pytest

from levelgen.adapters.http import ApiClient, ProviderDownError, ProviderError, Throttle
from levelgen.application.ports import QuotaExhaustedError

Handler = Callable[[httpx.Request], httpx.Response]


def client(handler: Handler, sleeps: list[float] | None = None) -> ApiClient:
    recorded = sleeps if sleeps is not None else []
    return ApiClient(
        "https://api.test/v1/",
        "test-key",
        sleep=recorded.append,
        transport=httpx.MockTransport(handler),
    )


def test_sends_the_token_to_the_right_path() -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"ok": True})

    with client(handler) as api:
        assert api.post("images", {"prompt": "x"}) == {"ok": True}
    assert seen[0].url == "https://api.test/v1/images"
    assert seen[0].headers["authorization"] == "Bearer test-key"


def test_429_is_retried_with_its_retry_after_then_stops_the_run() -> None:
    sleeps: list[float] = []
    api = client(lambda _: httpx.Response(429, headers={"retry-after": "7"}), sleeps)
    with pytest.raises(QuotaExhaustedError) as stopped:
        api.post("images", {})
    assert stopped.value.retry_after == 7.0
    assert sleeps == [7.0, 7.0]  # two retries, then give up: each try spends quota


def test_a_long_retry_after_is_not_slept_through() -> None:
    sleeps: list[float] = []
    api = client(lambda _: httpx.Response(429, headers={"retry-after": "3600"}), sleeps)
    with pytest.raises(QuotaExhaustedError) as stopped:
        api.post("images", {})
    assert stopped.value.retry_after == 3600
    assert sleeps == []


def test_a_server_error_that_stays_means_the_provider_is_down() -> None:
    with pytest.raises(ProviderDownError):
        client(lambda _: httpx.Response(503)).post("images", {})


def test_a_model_that_is_gone_lets_another_one_answer() -> None:
    with pytest.raises(ProviderDownError, match="No endpoints found"):
        client(lambda _: httpx.Response(404, text="No endpoints found")).post("images", {})


def test_a_refused_request_says_why() -> None:
    with pytest.raises(ProviderError, match="HTTP 400: bad image"):
        client(lambda _: httpx.Response(400, text="bad image")).post("images", {})


def test_no_credits_left_counts_as_a_used_up_quota_and_is_not_retried() -> None:
    sleeps: list[float] = []
    with pytest.raises(QuotaExhaustedError, match="credits"):
        client(lambda _: httpx.Response(402), sleeps).post("images", {})
    assert sleeps == []


@pytest.mark.parametrize(
    ("code", "error"),
    [
        (402, QuotaExhaustedError),
        (429, QuotaExhaustedError),
        (502, ProviderDownError),
        (404, ProviderDownError),
    ],
)
def test_a_status_inside_a_200_counts_like_a_real_one(code: int, error: type[Exception]) -> None:
    body = {"error": {"code": code, "message": "upstream"}}
    with pytest.raises(error):
        client(lambda _: httpx.Response(200, json=body)).post("images", {})


def test_a_server_error_that_clears_is_retried() -> None:
    answers = iter([httpx.Response(503), httpx.Response(200, json={"ok": True})])
    assert client(lambda _: next(answers)).post("images", {}) == {"ok": True}


def test_a_dropped_connection_is_retried() -> None:
    calls = iter([None, httpx.Response(200, json={"ok": True})])

    def handler(request: httpx.Request) -> httpx.Response:
        response = next(calls)
        if response is None:
            raise httpx.ConnectError("connection reset", request=request)
        return response

    assert client(handler).post("images", {}) == {"ok": True}


def test_a_connection_that_stays_broken_lets_another_model_answer() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectTimeout("timed out", request=request)

    with pytest.raises(ProviderDownError):
        client(handler).post("images", {})


def test_an_error_inside_a_200_is_still_an_error() -> None:
    api = client(lambda _: httpx.Response(200, json={"error": {"message": "overloaded"}}))
    with pytest.raises(ProviderError, match="overloaded"):
        api.post("images", {})


def test_the_throttle_spaces_requests() -> None:
    now = [0.0]
    sleeps: list[float] = []

    def sleep(seconds: float) -> None:
        sleeps.append(seconds)
        now[0] += seconds

    throttle = Throttle(interval=3.0, clock=lambda: now[0], sleep=sleep)
    throttle.wait()
    now[0] += 1.0
    throttle.wait()
    throttle.wait()
    assert sleeps == [2.0, 3.0]
