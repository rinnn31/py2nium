"""UI hierarchy, element lookups, cache, text editing, actions, gestures, and key injection."""

from __future__ import annotations

import xml.etree.ElementTree as ET

from harness.assertions import assert_equal, assert_true
from harness.runner import TestCase, TestContext

ACTION_CLICK = 16
ACTION_SET_TEXT = 0x200000  # AccessibilityNodeInfo.ACTION_SET_TEXT (2097152)
KEYCODE_A = 29
KEYCODE_B = 30
KEYCODE_C = 31


def test_locators(ctx: TestContext) -> None:
    ctx.fixture.reset()
    rid = ctx.fixture.resource_id("counter_button")

    xml_root = ET.fromstring(ctx.api.get("/device/source"))
    assert_true(
        any(
            node.get("resource-id") == rid and node.get("text") == "E2E Counter"
            for node in xml_root.iter()
        ),
        "fixture button not present in parsed hierarchy",
    )

    xpath_matches = ctx.api.post(
        "/elements/find_elements",
        {"locator": "xpath", "value": f"//*[@resource-id='{rid}']"},
    )
    assert_equal(len(xpath_matches), 1)
    assert_equal(ctx.fixture.get_attribute(xpath_matches[0]["elementId"], "text"), "E2E Counter")
    assert_equal(ctx.fixture.get_attribute(ctx.fixture.find_one("counter_button"), "resource-id"), rid)
    assert_equal(ctx.fixture.find("never_exists", many=True), [])


def test_tree_traversal(ctx: TestContext) -> None:
    ctx.fixture.reset()
    root = ctx.fixture.find_one("fixture_root")
    button = ctx.fixture.find_one("counter_button", root_id=root)

    scoped = ctx.fixture.find("counter_button", root_id=root, many=True)
    assert_equal(len(scoped), 1)
    assert_equal(ctx.fixture.get_attribute(scoped[0], "text"), "E2E Counter")
    assert_equal(ctx.fixture.find("never_exists", root_id=root, many=True), [])

    parent = ctx.api.get(ctx.fixture.element_path(button, "parent"))
    assert_equal(
        ctx.fixture.get_attribute(parent, "resource-id"),
        ctx.fixture.resource_id("fixture_root"),
    )

    children = ctx.api.get(ctx.fixture.element_path(root, "children"))
    assert_true(len(children) >= 5, f"missing expected children: {children}")
    assert_equal(ctx.api.get(ctx.fixture.element_path(root, "children?query=count")), len(children))

    first_child = ctx.api.get(ctx.fixture.element_path(root, "children?query=get&index=0"))
    assert_equal(len(first_child), 1)
    assert_equal(
        ctx.fixture.get_attribute(first_child[0]["elementId"], "resource-id"),
        ctx.fixture.resource_id("telemetry"),
    )


def test_element_cache(ctx: TestContext) -> None:
    ctx.fixture.reset()
    button = ctx.fixture.find_one("counter_button")
    assert_equal(ctx.api.get(ctx.fixture.element_path(button, "refresh")), True)
    ctx.api.get(ctx.fixture.element_path(button, "delete"))
    ctx.api.expect_error(
        "GET",
        ctx.fixture.element_path(button, "attribute/text"),
        None,
        500,
        "ElementNotFoundException",
    )
    assert_equal(ctx.fixture.get_attribute(ctx.fixture.find_one("counter_button"), "text"), "E2E Counter")


def test_edit_text(ctx: TestContext) -> None:
    ctx.fixture.reset()
    edit = ctx.fixture.find_one("edit")
    assert_equal(ctx.fixture.get_attribute(edit, "text"), "fixture seed")

    ctx.api.post(ctx.fixture.element_path(edit, "text"), {"text": "hello"})
    ctx.fixture.wait_for_text("edit", "hello")

    ctx.api.post(
        ctx.fixture.element_path(ctx.fixture.find_one("edit"), "text"),
        {"text": " world", "isAppendMode": True},
    )
    ctx.fixture.wait_for_text("edit", "hello world")


def test_accessibility_action(ctx: TestContext) -> None:
    ctx.fixture.reset()
    button_action = ctx.fixture.element_path(ctx.fixture.find_one("counter_button"), "action")
    ctx.fixture.assert_counter_changes(
        "clicks",
        lambda: assert_equal(ctx.api.post(button_action, {"action": ACTION_CLICK}), True),
        delta=1,
    )
    ctx.fixture.assert_counter_changes(
        "clicks",
        lambda: assert_equal(ctx.api.post(button_action, {"action": ACTION_CLICK, "args": {}}), True),
        delta=1,
    )

    edit_action = ctx.fixture.element_path(ctx.fixture.find_one("edit"), "action")
    assert_equal(
        ctx.api.post(
            edit_action,
            {
                "action": ACTION_SET_TEXT,
                "args": {"ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE": "via action"},
            },
        ),
        True,
    )
    ctx.fixture.wait_for_text("edit", "via action")


def test_element_click(ctx: TestContext) -> None:
    ctx.fixture.reset()
    click_path = ctx.fixture.element_path(ctx.fixture.find_one("counter_button"), "click")
    ctx.fixture.assert_counter_changes("clicks", lambda: ctx.api.get(click_path), delta=1)
    ctx.fixture.assert_counter_changes(
        "clicks",
        lambda: ctx.api.post(click_path, {"xOffset": 0, "yOffset": 0}),
        delta=1,
    )


def test_element_double_click(ctx: TestContext) -> None:
    ctx.fixture.reset()
    double_click_path = ctx.fixture.element_path(ctx.fixture.find_one("counter_button"), "double_click")
    ctx.fixture.assert_counter_changes("clicks", lambda: ctx.api.get(double_click_path), delta=2)
    ctx.fixture.assert_counter_changes("clicks", lambda: ctx.api.post(double_click_path, {}), delta=2)


def test_coordinate_click(ctx: TestContext) -> None:
    ctx.fixture.reset()
    center = ctx.fixture.center("counter_button")
    ctx.fixture.assert_counter_changes("clicks", lambda: ctx.api.post("/gestures/click", center), delta=1)
    ctx.fixture.assert_counter_changes(
        "clicks",
        lambda: ctx.api.post("/gestures/double_click", center),
        delta=2,
    )


def test_element_drag(ctx: TestContext) -> None:
    ctx.fixture.reset()
    left, top, right, bottom = ctx.fixture.bounds("touch_area")
    drag_path = ctx.fixture.element_path(ctx.fixture.find_one("touch_area"), "drag")
    ctx.fixture.assert_counter_changes(
        "moves",
        lambda: ctx.api.post(
            drag_path,
            {"destX": (left + 3 * right) // 4, "destY": (top + bottom) // 2},
        ),
    )


def test_coordinate_swipe_and_touch_stream(ctx: TestContext) -> None:
    ctx.fixture.reset()
    left, top, right, bottom = ctx.fixture.bounds("touch_area")
    start_x = (3 * left + right) // 4
    end_x = (left + 3 * right) // 4
    mid_y = (top + bottom) // 2

    ctx.fixture.assert_counter_changes(
        "moves",
        lambda: ctx.api.post(
            "/gestures/swipe",
            {"startX": start_x, "startY": mid_y, "endX": end_x, "endY": mid_y},
        ),
    )
    ctx.fixture.assert_counter_changes(
        "moves",
        lambda: ctx.api.post(
            "/gestures/perform",
            [
                {"action": "touch_down", "x": start_x, "y": mid_y},
                {"action": "wait", "duration": 75},
                {"action": "touch_move", "x": end_x, "y": mid_y},
                {"action": "touch_up", "x": end_x, "y": mid_y},
            ],
        ),
    )


def test_element_swipe(ctx: TestContext) -> None:
    ctx.fixture.reset()
    scroll_area = ctx.fixture.find_one("scroll_area")
    ctx.fixture.assert_counter_changes(
        "scroll",
        lambda: ctx.api.post(
            ctx.fixture.element_path(scroll_area, "swipe"),
            {"direction": "UP", "percent": 1.0},
        ),
    )


def test_element_fling(ctx: TestContext) -> None:
    ctx.fixture.reset()
    scroll_area = ctx.fixture.find_one("scroll_area")

    def perform_fling() -> None:
        result = ctx.api.post(ctx.fixture.element_path(scroll_area, "fling"), {"direction": "DOWN"})
        assert_true(type(result) is bool, f"invalid fling response: {result!r}")

    ctx.fixture.assert_counter_changes("scroll", perform_fling)


def test_element_pinch(ctx: TestContext) -> None:
    ctx.fixture.reset()
    touch_area = ctx.fixture.find_one("touch_area")
    for route in ("pinch_open", "pinch_close"):
        ctx.fixture.assert_counter_changes(
            "multi",
            lambda r=route: ctx.api.post(ctx.fixture.element_path(touch_area, r), {"percent": 0.65}),
        )


def test_key_injection(ctx: TestContext) -> None:
    ctx.fixture.reset()
    ctx.api.post(ctx.fixture.element_path(ctx.fixture.find_one("edit"), "text"), {"text": ""})
    ctx.api.post("/gestures/click", ctx.fixture.center("edit"))

    assert_equal(ctx.api.post("/device/key", {"keyCode": KEYCODE_A}), True)
    ctx.fixture.wait_for_text("edit", "a")

    assert_equal(ctx.api.post("/device/keys", {"keyCodes": [KEYCODE_B, KEYCODE_C]}), True)
    ctx.fixture.wait_for_text("edit", "abc")


CASES: tuple[TestCase, ...] = (
    TestCase("UI: XML hierarchy, XPath and selector lookups", test_locators),
    TestCase("UI: scoped lookups, attributes and tree traversal", test_tree_traversal),
    TestCase("UI: refresh, delete and stale cache ID", test_element_cache),
    TestCase("UI: edit text replacement and append", test_edit_text),
    TestCase("UI: accessibility ACTION_CLICK", test_accessibility_action),
    TestCase("UI: element GET/POST click", test_element_click),
    TestCase("UI: element GET/POST double click", test_element_double_click),
    TestCase("UI: coordinate click and double click", test_coordinate_click),
    TestCase("UI: element drag", test_element_drag),
    TestCase("UI: coordinate swipe and raw touch stream", test_coordinate_swipe_and_touch_stream),
    TestCase("UI: scrollable element swipe", test_element_swipe),
    TestCase("UI: scrollable element fling", test_element_fling),
    TestCase("UI: element pinch open and close", test_element_pinch),
    TestCase("UI: key and multi-key injection", test_key_injection),
)
