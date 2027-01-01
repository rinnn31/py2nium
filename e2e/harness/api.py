"""HTTP client for the Py2nium server API."""

from __future__ import annotations

import http.client
import json
from typing import Any

from harness.assertions import assert_equal, assert_true

API_PREFIX = "/py2nium"


class ApiError(RuntimeError):
    """Raised when the Py2nium server returns a non-200 status or error envelope."""

    def __init__(self, method: str, path: str, status: int, envelope: dict[str, Any]) -> None:
        self.status = status
        self.error: dict[str, Any] = envelope.get("error") or {}
        super().__init__(f"{method} {path}: HTTP {status}: {self.error}")


class Py2niumClient:
    """Minimal stdlib-only HTTP client for Py2nium endpoints."""

    def __init__(self, port: int, host: str = "127.0.0.1") -> None:
        self.host = host
        self.port = port

    def request(
        self,
        method: str,
        path: str,
        body: Any = None,
        timeout: float = 15.0,
    ) -> Any:
        full_path = API_PREFIX + path
        conn = http.client.HTTPConnection(self.host, self.port, timeout=timeout)
        try:
            payload = None if body is None else json.dumps(body)
            conn.request(method, full_path, payload, {"Content-Type": "application/json"})
            response = conn.getresponse()
            raw = response.read()
            content_type = response.getheader("Content-Type", "")

            if full_path == f"{API_PREFIX}/ping" and response.status == 200:
                if not content_type.startswith("text/plain"):
                    raise RuntimeError(
                        f"GET {full_path}: unexpected ping Content-Type: {content_type!r}"
                    )
                return raw.decode("ascii", "replace")

            try:
                envelope = json.loads(raw)
            except ValueError as exc:
                raise RuntimeError(
                    f"{method} {full_path}: HTTP {response.status}, invalid JSON: {raw[:160]!r}"
                ) from exc

            if (
                not content_type.startswith("application/json")
                or not isinstance(envelope, dict)
                or type(envelope.get("success")) is not bool
            ):
                raise RuntimeError(
                    f"{method} {full_path}: invalid response envelope: {raw[:160]!r}"
                )

            if response.status != 200 or not envelope["success"]:
                raise ApiError(method, full_path, response.status, envelope)

            if "error" in envelope:
                raise RuntimeError(f"{method} {full_path}: success with an error payload")

            # Gson omits null fields, so absent "data" maps to None.
            return envelope.get("data")
        except (OSError, http.client.HTTPException) as exc:
            raise RuntimeError(
                f"{method} {full_path}: {type(exc).__name__}: {exc}"
            ) from exc
        finally:
            conn.close()

    def get(self, path: str, **kwargs: Any) -> Any:
        return self.request("GET", path, **kwargs)

    def post(self, path: str, body: Any = None, **kwargs: Any) -> Any:
        return self.request("POST", path, body, **kwargs)

    def expect_error(
        self,
        method: str,
        path: str,
        body: Any,
        expected_status: int,
        expected_type: str,
    ) -> None:
        """Assert that a request fails with the expected HTTP status and errorType."""
        try:
            self.request(method, path, body)
        except ApiError as exc:
            assert_equal(exc.status, expected_status)
            assert_equal(exc.error.get("errorType"), expected_type)
            assert_true(bool(exc.error.get("errorMessage")), f"missing error message: {exc}")
        else:
            raise AssertionError(f"{method} {path}: expected {expected_type}")
