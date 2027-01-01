"""Device info, shell, network, rotation, toast, clipboard, events, and global actions."""

from __future__ import annotations

import time
from concurrent.futures import ThreadPoolExecutor

from harness.assertions import SkipTest, assert_equal, assert_true, parse_png_size, wait_until
from harness.runner import TestCase, TestContext

EVENT_TYPE_VIEW_CLICKED = 1
EVENT_TYPE_UNUSED = 1 << 28
GLOBAL_ACTION_BACK = 1
ROTATION_UNFREEZE = -2

_NETWORK_HARDWARE_FEATURES: dict[str, str] = {
    "mobile_data": "telephony",
    "wifi": "wifi",
}


def test_device_info_and_shell(ctx: TestContext) -> None:
    info = ctx.api.get("/device/info")
    assert_equal(info["sdk"], ctx.sdk)
    assert_true(isinstance(info["screenSize"], str) and bool(info["screenSize"]), "missing screen size")
    assert_true(type(info.get("rooted")) is bool, f"rooted is not a boolean: {info.get('rooted')!r}")
    assert_equal(ctx.api.post("/device/shell", {"cmd": "echo py2nium-e2e"}).strip(), "py2nium-e2e")


def _query_network(ctx: TestContext, network_type: str) -> None:
    hardware = _NETWORK_HARDWARE_FEATURES.get(network_type)
    if hardware:
        features = ctx.adb.shell("pm", "list", "features").splitlines()
        if f"feature:android.hardware.{hardware}" not in features:
            raise SkipTest(f"target has no Android {hardware} feature")

    result = ctx.api.post("/device/network", {"action": "query", "networkType": network_type})
    assert_true(type(result) is bool, f"{network_type} query did not return a boolean: {result!r}")
    if network_type == "airplane":
        expected = ctx.adb.shell("settings", "get", "global", "airplane_mode_on") == "1"
        assert_equal(result, expected)


def test_network_setters_skipped(_ctx: TestContext) -> None:
    raise SkipTest("setters may disconnect ADB; require an isolated network target and credentials")


def test_device_rotation(ctx: TestContext) -> None:
    if not ctx.options.rotation:
        raise SkipTest("use --rotation on a target that permits display rotation")

    ctx.fixture.reset()
    setting_keys = ("user_rotation", "accelerometer_rotation")
    snapshot = {
        key: ctx.adb.shell("settings", "get", "system", key)
        for key in setting_keys
    }
    width, height = parse_png_size(ctx.api.post("/capture/take", {}))
    if width == height:
        raise SkipTest("square display cannot be verified by a change in screenshot orientation")

    target_rotation = 90 if height > width else 0
    try:
        assert_equal(ctx.api.post("/device/rotation", {"rotation": target_rotation}), None)
        wait_until(
            lambda: parse_png_size(ctx.api.post("/capture/take", {})),
            lambda size: (size[0] > size[1]) != (width > height),
            "display did not rotate",
        )
    finally:
        try:
            ctx.api.post("/device/rotation", {"rotation": ROTATION_UNFREEZE})
        finally:
            for key, value in snapshot.items():
                if value == "null":
                    ctx.adb.shell("settings", "delete", "system", key)
                else:
                    ctx.adb.shell("settings", "put", "system", key, value)


def test_device_toast(ctx: TestContext) -> None:
    assert_equal(ctx.api.post("/device/toast", {"text": "Py2nium E2E", "duration": 0}), None)


def test_clipboard(ctx: TestContext) -> None:
    if not ctx.options.clipboard:
        raise SkipTest("use --clipboard on a disposable target; clears the existing clipboard")
    if ctx.sdk < 28:
        ctx.api.expect_error("POST", "/device/clipboard/clear", {}, 500, "FeatureNotSupportedException")
        raise SkipTest("clear requires API 28+")
    if ctx.sdk >= 29:
        raise SkipTest("Android 10+ restricts reads for the background instrumentation app")

    payload = {"dataType": "PLAIN_TEXT", "data": "Py2nium E2E – clipboard"}
    try:
        assert_equal(ctx.api.post("/device/clipboard/set", payload), True)
        assert_equal(ctx.api.get("/device/clipboard/get"), payload)
    finally:
        assert_equal(ctx.api.post("/device/clipboard/clear", {}), None)
    assert_equal(ctx.api.get("/device/clipboard/get"), None)


def wait_for_click_history(ctx: TestContext, after_timestamp: int) -> None:
    """Verify both count-based and deltaTime-based event history modes record the click."""
    for query_body in ({"count": 100}, {"deltaTime": 10000}):
        def read_clicks(body: dict[str, int] = query_body) -> list[tuple[int, int]]:
            events = ctx.api.post("/device/event/query", body)
            return [
                (event["timestamp"], event["queryTime"])
                for event in events
                if event["eventId"] == EVENT_TYPE_VIEW_CLICKED
            ]

        wait_until(
            read_clicks,
            lambda clicks: any(
                timestamp > after_timestamp and query_time > 0
                for timestamp, query_time in clicks
            ),
            f"no click after {after_timestamp} in {query_body} history (click timestamp, queryTime)",
            timeout=4.0,
        )


def test_accessibility_events(ctx: TestContext) -> None:
    ctx.fixture.reset()
    wait_path = "/device/event/wait"
    query_path = "/device/event/query"

    assert_equal(ctx.api.post(wait_path, {"eventId": EVENT_TYPE_UNUSED, "timeout": 300}), False)

    # Initialize the listener and capture the latest event timestamp before tapping.
    history = ctx.api.post(query_path, {"count": 1})
    before_timestamp = max((event["timestamp"] for event in history), default=0)
    center = ctx.fixture.center("counter_button")

    def tap_via_adb() -> None:
        # Use ADB so the tap does not serialize behind the blocking HTTP event wait.
        time.sleep(0.7)
        ctx.adb.shell("input", "tap", str(center["x"]), str(center["y"]))

    with ThreadPoolExecutor(max_workers=1) as executor:
        tap_future = executor.submit(tap_via_adb)
        matched = ctx.api.post(wait_path, {"eventId": EVENT_TYPE_VIEW_CLICKED, "timeout": 5000})
        tap_future.result()

    assert_equal(matched, True)
    wait_until(
        lambda: ctx.fixture.get_counter("clicks"),
        lambda count: count == 1,
        "fixture click not observed",
    )
    wait_for_click_history(ctx, before_timestamp)


def test_global_back(ctx: TestContext) -> None:
    ctx.fixture.reset()
    assert_equal(ctx.api.get(f"/device/global_action?action={GLOBAL_ACTION_BACK}"), True)
    wait_until(
        lambda: ctx.fixture.find("counter_button"),
        lambda ids: not ids,
        "global Back did not leave fixture",
    )


CORE_CASES: tuple[TestCase, ...] = (
    TestCase("Device: info and harmless shell output", test_device_info_and_shell),
    TestCase("Network: Wi-Fi query", lambda ctx: _query_network(ctx, "wifi")),
    TestCase("Network: mobile data query", lambda ctx: _query_network(ctx, "mobile_data")),
    TestCase("Network: airplane mode query", lambda ctx: _query_network(ctx, "airplane")),
    TestCase("Network: setters and Wi-Fi credentials", test_network_setters_skipped),
    TestCase("Device: rotation and restoration", test_device_rotation),
    TestCase("Device: toast request (not visual rendering)", test_device_toast),
    TestCase("Clipboard: get/set/clear plain text", test_clipboard),
)

EVENT_CASES: tuple[TestCase, ...] = (
    TestCase("Events: timeout, click wait and recent history", test_accessibility_events),
)

NAVIGATION_CASES: tuple[TestCase, ...] = (
    TestCase("Device: global Back leaves fixture", test_global_back),
)
