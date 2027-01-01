#!/usr/bin/env python3
"""Build and exercise Py2nium on one disposable Android target (stdlib only)."""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from typing import Sequence

from cases import collect_cases
from harness.adb import AdbClient, find_adb, preflight_target, select_target
from harness.fixture import FixtureHelper
from harness.runner import (
    FIXTURE_PACKAGE,
    MANAGED_PACKAGES,
    REPO_ROOT,
    SERVER_PACKAGE,
    InstrumentationSession,
    RunOptions,
    TestContext,
    TestStatus,
    build_apks,
    execute_cases,
    report_result,
    verify_apks_exist,
)


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
    parser.add_argument("--skip-build", action="store_true", help="use existing debug APKs")
    parser.add_argument("--build-only", action="store_true", help="build APKs without using ADB")
    parser.add_argument(
        "--allow-overwrite",
        action="store_true",
        help="update existing server and instrumentation packages and leave them installed",
    )
    parser.add_argument("--clipboard", action="store_true", help="allow destructive clipboard tests")
    parser.add_argument(
        "--rotation",
        action="store_true",
        help="test display rotation and restore settings",
    )
    parser.add_argument(
        "-k",
        "--filter",
        dest="case_filter",
        default=None,
        help="only run test cases whose name contains this substring (case-insensitive)",
    )
    parser.add_argument("--startup-timeout", type=int, default=60, metavar="SECONDS")

    args = parser.parse_args(argv)
    if args.startup_timeout <= 0 or (args.build_only and args.skip_build):
        parser.error("invalid startup timeout or contradictory build flags")
    return args


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    counts: dict[TestStatus, int] = {status: 0 for status in TestStatus}
    cleanup_errors: list[str] = []

    try:
        if args.build_only:
            build_apks()
            return 0

        adb_executable = find_adb()
        serial = select_target(adb_executable, args.serial, cwd=REPO_ROOT)
        adb = AdbClient(adb_executable, serial, cwd=REPO_ROOT)

        print(f"ADB target: {serial}", flush=True)
        adb.wait_for_boot(args.startup_timeout)
        preflight_target(
            adb,
            managed_packages=MANAGED_PACKAGES,
            fixture_package=FIXTURE_PACKAGE,
            allow_overwrite=args.allow_overwrite,
        )

        if not args.skip_build:
            build_apks()
        verify_apks_exist()

        # Re-check device state after the build completes.
        preflight = preflight_target(
            adb,
            managed_packages=MANAGED_PACKAGES,
            fixture_package=FIXTURE_PACKAGE,
            allow_overwrite=args.allow_overwrite,
        )

        options = RunOptions(
            clipboard=args.clipboard,
            rotation=args.rotation,
            startup_timeout=args.startup_timeout,
            case_filter=args.case_filter,
        )

        with InstrumentationSession(
            adb=adb,
            preflight=preflight,
            startup_timeout=args.startup_timeout,
            cleanup_errors=cleanup_errors,
        ) as session:
            assert session.api is not None
            ctx = TestContext(
                api=session.api,
                adb=adb,
                fixture=FixtureHelper(session.api, adb, FIXTURE_PACKAGE),
                sdk=preflight.sdk,
                server_package=SERVER_PACKAGE,
                fixture_package=FIXTURE_PACKAGE,
                options=options,
            )
            execute_cases(collect_cases(), ctx, counts)
            if counts[TestStatus.FAIL]:
                session.dump_diagnostics()
    except KeyboardInterrupt:
        print("Interrupted", file=sys.stderr)
        return 130
    except (RuntimeError, ValueError, OSError, subprocess.SubprocessError) as exc:
        report_result(counts, TestStatus.FAIL, "setup", str(exc))
    finally:
        for error in cleanup_errors:
            report_result(counts, TestStatus.FAIL, "cleanup", error)

    summary = ", ".join(f"{counts[status]} {status.value}" for status in TestStatus)
    print(f"Summary: {summary}", flush=True)
    return int(bool(counts[TestStatus.FAIL]))


if __name__ == "__main__":
    sys.exit(main())
