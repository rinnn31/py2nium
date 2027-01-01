"""ADB discovery, command execution, target selection, and device preflight checks."""

from __future__ import annotations

import os
import re
import shutil
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Sequence

SUPPORTED_ABIS = frozenset({"arm64-v8a", "armeabi-v7a", "x86", "x86_64"})
MIN_SUPPORTED_SDK = 24


def run_command(args: Sequence[str], cwd: Path, timeout: float = 30.0) -> str:
    """Execute a subprocess and return stripped combined stdout/stderr."""
    completed = subprocess.run(
        args,
        cwd=cwd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )
    if completed.returncode != 0:
        cmd_str = subprocess.list2cmdline(args)
        raise RuntimeError(f"{cmd_str} exited {completed.returncode}: {completed.stdout.strip()}")
    return completed.stdout.strip()


def find_adb() -> str:
    """Locate the `adb` binary from PATH or ANDROID_HOME / ANDROID_SDK_ROOT."""
    if adb := shutil.which("adb"):
        return adb

    binary_name = "adb.exe" if os.name == "nt" else "adb"
    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if sdk_root := os.environ.get(env_var):
            candidate = Path(sdk_root) / "platform-tools" / binary_name
            if candidate.is_file():
                return str(candidate)

    raise RuntimeError(
        "ADB not found: install Android Platform Tools and set PATH or ANDROID_HOME"
    )


def select_target(adb_executable: str, preferred_serial: str | None, cwd: Path) -> str:
    """Select an online ADB device serial, failing if ambiguous or unavailable."""
    output = run_command([adb_executable, "devices"], cwd=cwd)
    lines = output.splitlines()[1:]
    states: dict[str, str] = {}
    for line in lines:
        if "\t" in line:
            serial, state = line.split("\t", 1)
            states[serial.strip()] = state.strip()

    if preferred_serial:
        state = states.get(preferred_serial, "not connected")
        if state != "device":
            raise RuntimeError(f"ADB target {preferred_serial!r} is {state}")
        return preferred_serial

    ready = [serial for serial, state in states.items() if state == "device"]
    if len(ready) != 1:
        raise RuntimeError(
            f"Expected one online ADB target; use --serial for multiple targets. ADB: {states}"
        )
    return ready[0]


@dataclass(frozen=True)
class PreflightResult:
    sdk: int
    existing_packages: tuple[str, ...]


class AdbClient:
    """Thin wrapper around `adb -s <serial>` commands for a single Android target."""

    def __init__(self, executable: str, serial: str, cwd: Path) -> None:
        self.executable = executable
        self.serial = serial
        self.cwd = cwd

    def run(self, *args: str, timeout: float = 30.0) -> str:
        return run_command([self.executable, "-s", self.serial, *args], cwd=self.cwd, timeout=timeout)

    def shell(self, *args: str, timeout: float = 30.0) -> str:
        return self.run("shell", *args, timeout=timeout)

    def wait_for_boot(self, timeout: float) -> None:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if self.shell("getprop", "sys.boot_completed", timeout=5) == "1":
                return
            time.sleep(1.0)
        raise RuntimeError(
            "Android did not finish booting; start and unlock a test target first"
        )

    def is_package_installed(self, package: str) -> bool:
        lines = self.shell("pm", "list", "packages", package).splitlines()
        return f"package:{package}" in lines

    def install(self, apk_path: Path, replace: bool = False, timeout: float = 120.0) -> str:
        flags = ["install", "-t"]
        if replace:
            flags.append("-r")
        flags.append(str(apk_path))
        return self.run(*flags, timeout=timeout)

    def uninstall_if_present(self, package: str) -> None:
        if self.is_package_installed(package):
            self.run("uninstall", package)

    def forward_random_local(self, remote_port: int) -> int:
        local = self.run("forward", "tcp:0", f"tcp:{remote_port}")
        if not local.isdigit():
            raise RuntimeError(f"ADB failed to allocate a local forward: {local!r}")
        return int(local)

    def remove_forward(self, local_port: int) -> None:
        self.run("forward", "--remove", f"tcp:{local_port}")

    def force_stop(self, package: str) -> None:
        self.shell("am", "force-stop", package)


def preflight_target(
    adb: AdbClient,
    managed_packages: tuple[str, str, str],
    fixture_package: str,
    allow_overwrite: bool = False,
) -> PreflightResult:
    """Validate that the target device is disposable, clean, and ABI/SDK compatible."""
    users_output = adb.shell("pm", "list", "users")
    if re.findall(r"UserInfo\{(\d+):", users_output) != ["0"]:
        raise RuntimeError("Use a disposable, single-user Android target (user 0)")

    installed = set(adb.shell("pm", "list", "packages", "-u").splitlines())
    existing = tuple(pkg for pkg in managed_packages if f"package:{pkg}" in installed)
    if existing and (not allow_overwrite or fixture_package in existing):
        raise RuntimeError(
            "Refusing to overwrite pre-existing packages: "
            + ", ".join(existing)
            + ". Use a clean target; --allow-overwrite permits only server and instrumentation updates."
        )

    sdk = int(adb.shell("getprop", "ro.build.version.sdk"))
    abis = adb.shell("getprop", "ro.product.cpu.abilist").split(",")
    if sdk < MIN_SUPPORTED_SDK or not SUPPORTED_ABIS.intersection(abis):
        raise RuntimeError(
            f"Need Android API {MIN_SUPPORTED_SDK}+ and an ABI with bundled OpenCV; "
            f"got SDK {sdk}, {abis}"
        )

    return PreflightResult(sdk=sdk, existing_packages=existing)
