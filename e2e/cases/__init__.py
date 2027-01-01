"""E2E test case registry across all Py2nium API domains."""

from __future__ import annotations

from cases import app_cases, capture_cases, device_cases, http_cases, ui_cases
from harness.runner import TestCase


def collect_cases() -> list[TestCase]:
    """Return all E2E test cases in deterministic execution order."""
    return [
        *http_cases.CASES,
        *app_cases.CASES,
        *device_cases.CORE_CASES,
        *ui_cases.CASES,
        *device_cases.EVENT_CASES,
        *capture_cases.CASES,
        *device_cases.NAVIGATION_CASES,
    ]
