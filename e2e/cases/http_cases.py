"""HTTP routing and request model validation test cases."""

from __future__ import annotations

from harness.assertions import assert_equal
from harness.runner import TestCase, TestContext

_INVALID_MODEL_PAYLOADS: tuple[tuple[str, dict[str, object]], ...] = (
    ("/app/info", {}),
    ("/app/install", {"apkPath": "/not-an-apk.txt"}),
    ("/device/event/query", {}),
    ("/device/event/wait", {"eventId": 1, "timeout": -1}),
    ("/device/network", {"networkType": "invalid", "action": "query"}),
    ("/device/rotation", {"rotation": 45}),
    ("/device/clipboard/set", {"dataType": "bogus", "data": "x"}),
    ("/capture/take", {"scale": 0}),
    ("/capture/match", {}),
    ("/capture/match_list", {}),
    ("/elements/find_element", {"locator": "invalid", "value": "x"}),
    ("/gestures/click", {"x": 0}),
)


def test_http_ping(ctx: TestContext) -> None:
    assert_equal(ctx.api.get("/ping"), "pong")


def test_http_unknown_route(ctx: TestContext) -> None:
    ctx.api.expect_error("GET", "/e2e-not-a-route", None, 404, "UnknowPathException")


def test_http_invalid_models(ctx: TestContext) -> None:
    for path, body in _INVALID_MODEL_PAYLOADS:
        ctx.api.expect_error("POST", path, body, 400, "InvalidInputException")


CASES: tuple[TestCase, ...] = (
    TestCase("HTTP ping", test_http_ping),
    TestCase("HTTP unknown route", test_http_unknown_route),
    TestCase("HTTP invalid models", test_http_invalid_models),
)
