"""Helper for interacting with the Android E2E FixtureActivity."""

from __future__ import annotations

import re
from typing import Any, Callable

from harness.adb import AdbClient
from harness.api import Py2niumClient
from harness.assertions import assert_true, wait_until


class FixtureHelper:
    """Encapsulates FixtureActivity lifecycle, element queries, and telemetry parsing."""

    def __init__(self, api: Py2niumClient, adb: AdbClient, package: str) -> None:
        self.api = api
        self.adb = adb
        self.package = package

    def resource_id(self, view_name: str) -> str:
        return f"{self.package}:id/{view_name}"

    def selector(self, view_name: str) -> dict[str, Any]:
        return {
            "locator": "selector",
            "value": [
                {
                    "attribute": "resource-id",
                    "strategy": "equals",
                    "value": self.resource_id(view_name),
                }
            ],
        }

    def element_path(self, element_id: str, suffix: str) -> str:
        return f"/elements/{element_id}/{suffix}"

    def find(self, view_name: str, root_id: str = "", many: bool = False) -> list[str]:
        scope = f"/{root_id}" if root_id else ""
        endpoint = "/find_elements" if many else "/find_element"
        result = self.api.post(f"/elements{scope}{endpoint}", self.selector(view_name))
        assert_true(isinstance(result, list), f"lookup did not return a list: {result!r}")
        return [entry["elementId"] for entry in result]

    def find_one(self, view_name: str, root_id: str = "") -> str:
        matches = self.find(view_name, root_id=root_id)
        assert_true(
            len(matches) == 1 and bool(matches[0]),
            f"expected one visible fixture node {view_name}; got {matches}",
        )
        return matches[0]

    def get_attribute(self, element_id: str, attribute_name: str) -> Any:
        return self.api.get(self.element_path(element_id, f"attribute/{attribute_name}"))

    def reset(self) -> None:
        """Force-stop and relaunch FixtureActivity until its UI is visible."""
        self.adb.force_stop(self.package)
        output = self.adb.shell("am", "start", "-W", "-n", f"{self.package}/.FixtureActivity")
        assert_true("Status: ok" in output, f"could not launch fixture: {output}")
        wait_until(
            lambda: self.find("counter_button"),
            bool,
            "fixture not visible; check lock screen or system dialogs",
        )

    def wait_for_text(self, view_name: str, expected: str) -> None:
        wait_until(
            lambda: self.get_attribute(self.find_one(view_name), "text"),
            lambda value: value == expected,
            f"expected {view_name} text {expected!r}",
        )

    def get_counter(self, metric_name: str) -> int:
        text = self.get_attribute(self.find_one("telemetry"), "text")
        metrics = dict(item.split("=", 1) for item in text.split())
        return int(metrics[metric_name])

    def assert_counter_changes(
        self,
        metric_name: str,
        operation: Callable[[], Any],
        delta: int | None = None,
    ) -> None:
        """Run `operation()` and wait until `metric_name` increments by `delta` (or > 0)."""
        before = self.get_counter(metric_name)
        operation()
        wait_until(
            lambda: self.get_counter(metric_name),
            lambda value: value == before + delta if delta is not None else value > before,
            f"fixture {metric_name} did not change as expected (previously {before}, delta {delta})",
        )

    def bounds(self, view_name: str) -> tuple[int, int, int, int]:
        raw_bounds = self.get_attribute(self.find_one(view_name), "bounds")
        coords = tuple(int(n) for n in re.findall(r"-?\d+", raw_bounds))
        assert_true(
            len(coords) == 4 and coords[2] > coords[0] and coords[3] > coords[1],
            f"bad bounds for {view_name}: {raw_bounds}",
        )
        return coords  # type: ignore[return-value]

    def center(self, view_name: str) -> dict[str, int]:
        left, top, right, bottom = self.bounds(view_name)
        return {"x": (left + right) // 2, "y": (top + bottom) // 2}
