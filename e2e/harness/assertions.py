"""Assertion helpers, polling utilities, and PNG validation for E2E tests."""

from __future__ import annotations

import base64
import struct
import time
from typing import Callable, TypeVar

T = TypeVar("T")

_PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
_PNG_END_MARKER = b"IEND\xaeB`\x82"


class SkipTest(Exception):
    """Raised when an expected prerequisite is absent (not a test failure)."""


def assert_true(condition: object, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def assert_equal(actual: object, expected: object) -> None:
    # Strict type check prevents Python's bool/int equality (e.g. True == 1).
    assert_true(
        type(actual) is type(expected) and actual == expected,
        f"expected {expected!r}, got {actual!r}",
    )


def wait_until(
    producer: Callable[[], T],
    predicate: Callable[[T], object],
    description: str,
    timeout: float = 8.0,
    interval: float = 0.2,
) -> T:
    """Poll `producer()` until `predicate(value)` is truthy or `timeout` elapses."""
    deadline = time.monotonic() + timeout
    while True:
        last_value = producer()
        if predicate(last_value):
            return last_value
        if time.monotonic() >= deadline:
            raise AssertionError(f"{description}; last value: {str(last_value)[:200]}")
        time.sleep(interval)


def parse_png_size(encoded_base64: str) -> tuple[int, int]:
    """Decode a base64 PNG and return its (width, height) dimensions."""
    data = base64.b64decode(encoded_base64, validate=True)
    assert_true(
        data.startswith(_PNG_SIGNATURE)
        and data[12:16] == b"IHDR"
        and data.endswith(_PNG_END_MARKER),
        "not a complete PNG",
    )
    width, height = struct.unpack_from(">II", data, 16)
    assert_true(width > 0 and height > 0, f"invalid PNG dimensions: {(width, height)}")
    return width, height
