"""Gradle build, instrumentation session lifecycle, and E2E test execution."""

from __future__ import annotations

import os
import secrets
import subprocess
import sys
import tempfile
import time
from contextlib import ExitStack
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Callable, Iterable

from harness.adb import AdbClient, PreflightResult
from harness.api import Py2niumClient
from harness.assertions import SkipTest
from harness.fixture import FixtureHelper

REPO_ROOT = Path(__file__).resolve().parents[2]
SERVER_PACKAGE = "io.py2nium.server"
TEST_PACKAGE = f"{SERVER_PACKAGE}.test"
FIXTURE_PACKAGE = "io.py2nium.e2e.fixture"

APK_ARTIFACTS: tuple[Path, Path, Path] = (
    REPO_ROOT / "server/build/outputs/apk/debug/server-universal-debug.apk",
    REPO_ROOT / "server/build/outputs/apk/androidTest/debug/server-debug-androidTest.apk",
    REPO_ROOT / "e2e/fixture/build/outputs/apk/debug/e2e-fixture-debug.apk",
)
MANAGED_PACKAGES: tuple[str, str, str] = (SERVER_PACKAGE, TEST_PACKAGE, FIXTURE_PACKAGE)


class TestStatus(str, Enum):
    PASS = "PASS"
    FAIL = "FAIL"
    SKIP = "SKIP"


@dataclass(frozen=True)
class RunOptions:
    clipboard: bool = False
    rotation: bool = False
    startup_timeout: int = 60
    case_filter: str | None = None


@dataclass(frozen=True)
class TestContext:
    api: Py2niumClient
    adb: AdbClient
    fixture: FixtureHelper
    sdk: int
    server_package: str
    fixture_package: str
    options: RunOptions


@dataclass(frozen=True)
class TestCase:
    name: str
    fn: Callable[[TestContext], None]


def build_apks(repo_root: Path = REPO_ROOT) -> None:
    """Build the debug server, instrumentation, and E2E fixture APKs via Gradle."""
    wrapper = (
        [os.environ.get("COMSPEC", "cmd.exe"), "/d", "/c", "gradlew.bat"]
        if os.name == "nt"
        else ["sh", "./gradlew"]
    )
    subprocess.run(
        wrapper
        + [
            ":server:assembleDebug",
            ":server:assembleDebugAndroidTest",
            ":e2e-fixture:assembleDebug",
            "--console=plain",
        ],
        cwd=repo_root,
        check=True,
        timeout=1800,
    )


def verify_apks_exist(repo_root: Path = REPO_ROOT) -> None:
    for apk in APK_ARTIFACTS:
        if not apk.is_file():
            raise RuntimeError(f"Missing APK: {apk.relative_to(repo_root)}; run without --skip-build")


def report_result(
    counts: dict[TestStatus, int],
    status: TestStatus,
    name: str,
    reason: str | None = None,
) -> None:
    counts[status] += 1
    suffix = f" - {reason}" if reason else ""
    print(f"{status.value:4} {name}{suffix}", flush=True)


class InstrumentationSession:
    """Context manager managing APK installation, port forwarding, and instrumentation process."""

    def __init__(
        self,
        adb: AdbClient,
        preflight: PreflightResult,
        startup_timeout: int,
        cleanup_errors: list[str],
        repo_root: Path = REPO_ROOT,
    ) -> None:
        self._adb = adb
        self._preflight = preflight
        self._startup_timeout = startup_timeout
        self._cleanup_errors = cleanup_errors
        self._repo_root = repo_root
        self._stack = ExitStack()
        self._log_file: tempfile._TemporaryFileWrapper[bytes] | None = None
        self.api: Py2niumClient | None = None

    def _safe_cleanup(self, fn: Callable[..., object], *args: object) -> None:
        try:
            fn(*args)
        except Exception as exc:
            self._cleanup_errors.append(str(exc))

    def _install_packages(self) -> None:
        for pkg, apk in zip(MANAGED_PACKAGES, APK_ARTIFACTS):
            if pkg in self._preflight.existing_packages:
                print(f"Updating {pkg}; leaving it installed after the run", flush=True)
                self._adb.install(apk, replace=True)
            else:
                self._adb.install(apk, replace=False)
                # Only register uninstall after installation succeeds so we never remove an unowned package.
                self._stack.callback(self._safe_cleanup, self._adb.uninstall_if_present, pkg)

    def _start_instrumentation(self, remote_port: int) -> subprocess.Popen[bytes]:
        assert self._log_file is not None
        process = subprocess.Popen(
            [
                self._adb.executable,
                "-s",
                self._adb.serial,
                "shell",
                "am",
                "instrument",
                "-w",
                "-e",
                "class",
                f"{SERVER_PACKAGE}.ServerInstrumentation#runInstrumentation",
                "-e",
                "host",
                "127.0.0.1",
                "-e",
                "port",
                str(remote_port),
                f"{TEST_PACKAGE}/androidx.test.runner.AndroidJUnitRunner",
            ],
            cwd=self._repo_root,
            stdout=self._log_file,
            stderr=subprocess.STDOUT,
        )

        def reap_process() -> None:
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=5)

        self._stack.callback(self._safe_cleanup, reap_process)
        self._stack.callback(self._safe_cleanup, self._adb.force_stop, SERVER_PACKAGE)
        return process

    def _wait_until_ready(self, api: Py2niumClient, process: subprocess.Popen[bytes]) -> None:
        deadline = time.monotonic() + self._startup_timeout
        last_error = "not contacted"
        while time.monotonic() < deadline and process.poll() is None:
            try:
                if api.get("/ping", timeout=2) == "pong":
                    return
                last_error = "unexpected ping response"
            except (RuntimeError, OSError) as exc:
                last_error = str(exc)
            time.sleep(0.25)
        raise RuntimeError(
            f"Instrumentation did not become ready (adb exit {process.poll()}): {last_error}"
        )

    def dump_diagnostics(self) -> None:
        if self._log_file is None:
            return
        size = os.fstat(self._log_file.fileno()).st_size
        self._log_file.seek(max(0, size - 6000))
        text = self._log_file.read().decode("utf-8", "replace").strip()
        if text:
            print("Instrumentation output:\n" + text, file=sys.stderr)

    def __enter__(self) -> InstrumentationSession:
        try:
            self._log_file = self._stack.enter_context(tempfile.TemporaryFile())
            self._install_packages()

            remote_port = 20000 + secrets.randbelow(40000)
            local_port = self._adb.forward_random_local(remote_port)
            self._stack.callback(self._safe_cleanup, self._adb.remove_forward, local_port)

            api = Py2niumClient(local_port)
            process = self._start_instrumentation(remote_port)
            self._wait_until_ready(api, process)
            self.api = api
            return self
        except BaseException:
            self.dump_diagnostics()
            self._stack.close()
            raise

    def __exit__(self, exc_type: object, exc: object, tb: object) -> None:
        if exc_type is not None:
            self.dump_diagnostics()
        self._stack.close()


def execute_cases(
    cases: Iterable[TestCase],
    ctx: TestContext,
    counts: dict[TestStatus, int],
) -> None:
    """Run all matching test cases and record their status."""
    filter_text = ctx.options.case_filter.lower() if ctx.options.case_filter else None
    for case in cases:
        if filter_text and filter_text not in case.name.lower():
            continue
        try:
            case.fn(ctx)
        except SkipTest as exc:
            report_result(counts, TestStatus.SKIP, case.name, str(exc))
        except Exception as exc:
            report_result(counts, TestStatus.FAIL, case.name, str(exc) or type(exc).__name__)
        else:
            report_result(counts, TestStatus.PASS, case.name)
