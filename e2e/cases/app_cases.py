"""App listing, metadata, and APK installation test cases."""

from __future__ import annotations

import re
import time

from harness.assertions import SkipTest, assert_equal, assert_true
from harness.runner import TestCase, TestContext


def test_app_packages_and_metadata(ctx: TestContext) -> None:
    packages = ctx.api.get("/app/packages")
    assert_true(
        isinstance(packages, list)
        and ctx.fixture_package in packages
        and ctx.server_package in packages,
        "package list does not contain installed server and fixture",
    )

    info = ctx.api.post("/app/info", {"packageName": ctx.fixture_package, "shouldDumpInfo": True})
    assert_equal(info["packageName"], ctx.fixture_package)
    assert_equal(info["applicationName"], "Py2nium E2E Fixture")
    assert_true(type(info["uid"]) is int and info["uid"] > 0, f"invalid app UID: {info['uid']}")
    assert_true(
        f"{ctx.fixture_package}.FixtureActivity" in info["activities"],
        f"unexpected activities: {info['activities']}",
    )
    assert_true(
        ctx.fixture_package in info["dumpInfo"],
        "requested package dump lacks the fixture package",
    )
    ctx.api.expect_error(
        "POST",
        "/app/info",
        {"packageName": f"{ctx.fixture_package}.missing"},
        400,
        "InvalidInputException",
    )


def test_reinstall_fixture_via_http(ctx: TestContext) -> None:
    # Reuse the installed fixture's immutable base APK, which is readable by the package manager.
    output = ctx.adb.shell("pm", "path", ctx.fixture_package)
    paths = [
        line.removeprefix("package:")
        for line in output.splitlines()
        if line.startswith("package:")
    ]
    assert_true(
        len(paths) == 1 and paths[0].endswith("/base.apk"),
        f"unexpected fixture APK path: {output}",
    )

    def read_last_update_time() -> str:
        dump = ctx.adb.shell("dumpsys", "package", ctx.fixture_package)
        match = re.search(r"lastUpdateTime=(.+)", dump)
        assert_true(match is not None, "package manager did not report lastUpdateTime")
        return match[1].strip()  # type: ignore[index]

    before = read_last_update_time()
    time.sleep(1.1)  # dumpsys package timestamps have 1-second resolution.
    assert_equal(
        ctx.api.post("/app/install", {"apkPath": paths[0], "flags": "-r"}, timeout=60),
        None,
    )
    after = read_last_update_time()
    assert_true(
        after != before,
        f"APK install accepted but {ctx.fixture_package} lastUpdateTime is unchanged "
        f"(before={before!r}, after={after!r}, apkPath={paths[0]!r})",
    )


def test_xapk_and_obb_skipped(_ctx: TestContext) -> None:
    raise SkipTest("no signed split/XAPK and OBB fixture; only single-APK install is covered")


CASES: tuple[TestCase, ...] = (
    TestCase("Apps: package list and metadata", test_app_packages_and_metadata),
    TestCase("Apps: reinstall fixture via HTTP", test_reinstall_fixture_via_http),
    TestCase("Apps: XAPK/splits and OBB", test_xapk_and_obb_skipped),
)
