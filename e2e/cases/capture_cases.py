"""Screenshot capture and OpenCV template matching test cases."""

from __future__ import annotations

import base64
import tempfile
from pathlib import Path
from typing import Any

from harness.assertions import assert_equal, assert_true, parse_png_size
from harness.runner import TestCase, TestContext


def test_capture_screenshot(ctx: TestContext) -> None:
    ctx.fixture.reset()
    width, height = parse_png_size(ctx.api.post("/capture/take", {}))
    left, top, right, bottom = ctx.fixture.bounds("touch_area")
    assert_true(
        0 <= left < right <= width and 0 <= top < bottom <= height,
        "fixture is outside the capture",
    )

    crop = [left, top, left + 40, top + 32]
    scaled_image = ctx.api.post("/capture/take", {"cropArea": crop, "scale": 0.5})
    assert_equal(parse_png_size(scaled_image), (20, 16))


def test_template_matching(ctx: TestContext) -> None:
    ctx.fixture.reset()
    left, top, right, bottom = ctx.fixture.bounds("touch_area")
    crop = [left + 3, top + 3, right - 3, bottom - 3]
    expected_rect = (crop[0], crop[1], crop[2] - crop[0], crop[3] - crop[1])

    encoded = ctx.api.post("/capture/take", {"cropArea": crop})
    assert_equal(parse_png_size(encoded), expected_rect[2:])

    def verify_match(match: Any) -> None:
        assert_true(isinstance(match, dict), f"template not found: {match!r}")
        actual_rect = tuple(match[key] for key in ("x", "y", "width", "height"))
        assert_equal(actual_rect, expected_rect)

    def match_single(**template_args: Any) -> None:
        matches = ctx.api.post("/capture/match", {**template_args, "threshold": 0.97}, timeout=30)
        assert_equal(len(matches), 1)
        verify_match(matches[0])

    match_single(encodedImage=encoded)

    cache_dir = f"/data/user/0/{ctx.server_package}/cache/py2nium-e2e"
    template_path = f"{cache_dir}/fixture.png"
    try:
        ctx.adb.shell("run-as", ctx.server_package, "mkdir", "-p", cache_dir)
        assert_equal(
            ctx.api.post("/capture/take", {"cropArea": crop, "savePath": template_path}),
            None,
        )
        ctx.adb.shell("run-as", ctx.server_package, "test", "-s", template_path)
        match_single(imagePath=template_path)

        for payload in ({"imagePaths": [template_path]}, {"imageFolder": cache_dir}):
            result = ctx.api.post("/capture/match_list", {**payload, "threshold": 0.97}, timeout=30)
            verify_match(result)
            assert_equal(result["imagePath"], template_path)
    finally:
        ctx.adb.shell("run-as", ctx.server_package, "rm", "-rf", cache_dir)

    # Also verify reading an ADB-pushed template from shared external storage (/sdcard/Download).
    download_dir = "/sdcard/Download/py2nium-e2e"
    download_template = f"{download_dir}/fixture.png"
    with tempfile.TemporaryDirectory() as host_dir:
        local_template = Path(host_dir) / "fixture.png"
        local_template.write_bytes(base64.b64decode(encoded))
        try:
            ctx.adb.shell("mkdir", "-p", download_dir)
            ctx.adb.run("push", str(local_template), download_template)
            match_single(imagePath=download_template)
            for payload in ({"imagePaths": [download_template]}, {"imageFolder": download_dir}):
                result = ctx.api.post("/capture/match_list", {**payload, "threshold": 0.97}, timeout=30)
                verify_match(result)
                assert_equal(result["imagePath"], download_template)
        finally:
            ctx.adb.shell("rm", "-rf", download_dir)


CASES: tuple[TestCase, ...] = (
    TestCase("Capture: full PNG and cropped/scaled screenshot", test_capture_screenshot),
    TestCase("Capture: template matching (base64, path, list and folder)", test_template_matching),
)
