"""Host-only regression checks; run with `python -m unittest discover -s e2e`."""

from __future__ import annotations

import contextlib
import io
import json
import unittest
from pathlib import Path
from unittest.mock import Mock, call, patch

import run
from cases import collect_cases, device_cases, ui_cases
from harness.adb import AdbClient, PreflightResult, preflight_target, select_target
from harness.api import ApiError, Py2niumClient
from harness.assertions import SkipTest
from harness.runner import (
    APK_ARTIFACTS,
    FIXTURE_PACKAGE,
    MANAGED_PACKAGES,
    SERVER_PACKAGE,
    TEST_PACKAGE,
    RunOptions,
    TestCase,
    TestContext,
    TestStatus,
    execute_cases,
)


class ClientTests(unittest.TestCase):
    def setUp(self) -> None:
        connection_patcher = patch("harness.api.http.client.HTTPConnection")
        self.connection = connection_patcher.start().return_value
        self.addCleanup(connection_patcher.stop)
        self.response = self.connection.getresponse.return_value
        self.api = Py2niumClient(12345)

    def respond(self, code: int, content_type: str, data: bytes) -> None:
        self.response.status = code
        self.response.getheader.return_value = content_type
        self.response.read.return_value = data

    def test_plain_text_ping(self) -> None:
        self.respond(200, "text/plain", b"pong")
        self.assertEqual(self.api.get("/ping"), "pong")
        self.assertEqual(self.connection.request.call_args.args[:2], ("GET", "/py2nium/ping"))
        self.connection.close.assert_called_once()

    def test_json_post_and_omitted_data(self) -> None:
        self.respond(200, "application/json", b'{"success":true}')
        self.assertIsNone(self.api.post("/device/toast", {"text": "fixture", "duration": 0}))
        method, path, body, _ = self.connection.request.call_args.args
        self.assertEqual((method, path), ("POST", "/py2nium/device/toast"))
        self.assertEqual(json.loads(body), {"text": "fixture", "duration": 0})

    def test_json_error_preserves_status_and_type(self) -> None:
        self.respond(
            400,
            "application/json",
            b'{"success":false,"error":{"errorType":"InvalidInputException"}}',
        )
        with self.assertRaises(ApiError) as caught:
            self.api.post("/app/info", {})
        self.assertEqual(caught.exception.status, 400)
        self.assertEqual(caught.exception.error["errorType"], "InvalidInputException")
        self.connection.close.assert_called_once()


class SuiteTests(unittest.TestCase):
    def test_all_cases_have_unique_names_and_separate_swipe_fling(self) -> None:
        cases = collect_cases()
        names = [case.name for case in cases]
        self.assertEqual(len(names), len(set(names)))

        by_name = {case.name: case.fn for case in cases}
        self.assertEqual(by_name["UI: scrollable element swipe"], ui_cases.test_element_swipe)
        self.assertEqual(by_name["UI: scrollable element fling"], ui_cases.test_element_fling)

    def test_history_modes_retry_until_a_new_click_is_appended(self) -> None:
        api = Mock(spec=Py2niumClient)
        ctx = TestContext(
            api=api,
            adb=Mock(spec=AdbClient),
            fixture=Mock(),
            sdk=34,
            server_package=SERVER_PACKAGE,
            fixture_package=FIXTURE_PACKAGE,
            options=RunOptions(),
        )
        stale = {"eventId": 1, "timestamp": 10, "queryTime": 100}
        current = {"eventId": 1, "timestamp": 11, "queryTime": 101}
        api.post.side_effect = [[stale], [stale, current], [], [current]]

        with patch("harness.assertions.time.sleep"):
            device_cases.wait_for_click_history(ctx, after_timestamp=10)

        path = "/device/event/query"
        self.assertEqual(
            api.post.call_args_list,
            [call(path, {"count": 100})] * 2 + [call(path, {"deltaTime": 10000})] * 2,
        )

    def test_case_filter_selects_matching_cases_only(self) -> None:
        executed: list[str] = []
        cases = [
            TestCase("HTTP ping", lambda _ctx: executed.append("ping")),
            TestCase("UI: element click", lambda _ctx: executed.append("click")),
            TestCase("Capture: screenshot", lambda _ctx: executed.append("capture")),
        ]
        ctx = TestContext(
            api=Mock(spec=Py2niumClient),
            adb=Mock(spec=AdbClient),
            fixture=Mock(),
            sdk=34,
            server_package=SERVER_PACKAGE,
            fixture_package=FIXTURE_PACKAGE,
            options=RunOptions(case_filter="http"),
        )
        counts = {status: 0 for status in TestStatus}

        with contextlib.redirect_stdout(io.StringIO()):
            execute_cases(cases, ctx, counts)

        self.assertEqual(executed, ["ping"])
        self.assertEqual(counts[TestStatus.PASS], 1)


class RunnerTests(unittest.TestCase):
    def _mock_adb(self, replies: dict[tuple[str, ...], str]) -> AdbClient:
        adb = Mock(spec=AdbClient)
        adb.shell.side_effect = lambda *args, **_kwargs: replies[args]
        return adb

    def test_target_selection(self) -> None:
        with patch(
            "harness.adb.run_command",
            return_value="List of devices attached\nA\tdevice\nB\tunauthorized",
        ):
            self.assertEqual(select_target("adb", None, cwd=Path(".")), "A")
            with self.assertRaisesRegex(RuntimeError, "unauthorized"):
                select_target("adb", "B", cwd=Path("."))

    def test_preflight_refuses_existing_server(self) -> None:
        adb = self._mock_adb(
            {
                ("pm", "list", "users"): "Users:\n    UserInfo{0:Owner:13} running",
                ("pm", "list", "packages", "-u"): f"package:{SERVER_PACKAGE}",
            }
        )
        with self.assertRaisesRegex(RuntimeError, "Refusing to overwrite"):
            preflight_target(adb, MANAGED_PACKAGES, FIXTURE_PACKAGE)

    def test_preflight_overwrite_allows_only_server_and_instrumentation(self) -> None:
        cases = (
            (SERVER_PACKAGE, TEST_PACKAGE),
            (SERVER_PACKAGE, TEST_PACKAGE, FIXTURE_PACKAGE),
        )
        for existing in cases:
            with self.subTest(existing=existing):
                adb = self._mock_adb(
                    {
                        ("pm", "list", "users"): "Users:\n    UserInfo{0:Owner:13} running",
                        ("pm", "list", "packages", "-u"): "\n".join(
                            f"package:{pkg}" for pkg in existing
                        ),
                        ("getprop", "ro.build.version.sdk"): "34",
                        ("getprop", "ro.product.cpu.abilist"): "arm64-v8a",
                    }
                )
                if FIXTURE_PACKAGE in existing:
                    with self.assertRaisesRegex(RuntimeError, FIXTURE_PACKAGE):
                        preflight_target(
                            adb, MANAGED_PACKAGES, FIXTURE_PACKAGE, allow_overwrite=True
                        )
                else:
                    result = preflight_target(
                        adb, MANAGED_PACKAGES, FIXTURE_PACKAGE, allow_overwrite=True
                    )
                    self.assertEqual(result, PreflightResult(sdk=34, existing_packages=existing))

    def test_preflight_accepts_32_bit_arm(self) -> None:
        adb = self._mock_adb(
            {
                ("pm", "list", "users"): "Users:\n    UserInfo{0:Owner:13} running",
                ("pm", "list", "packages", "-u"): "",
                ("getprop", "ro.build.version.sdk"): "24",
                ("getprop", "ro.product.cpu.abilist"): "armeabi-v7a,armeabi",
            }
        )
        self.assertEqual(
            preflight_target(adb, MANAGED_PACKAGES, FIXTURE_PACKAGE),
            PreflightResult(sdk=24, existing_packages=()),
        )

    def test_failed_install_does_not_uninstall_unowned_package(self) -> None:
        def fake_run_command(args: list[str], cwd: Path, timeout: float = 30.0) -> str:
            action = args[3:]
            if action == ["install", "-t", str(APK_ARTIFACTS[1])]:
                raise RuntimeError("INSTALL_FAILED_ALREADY_EXISTS")
            if action[:4] == ["shell", "pm", "list", "packages"]:
                return f"package:{action[-1]}"
            return ""

        with contextlib.ExitStack() as stack:
            stack.enter_context(patch("run.find_adb", return_value="adb"))
            stack.enter_context(patch("run.select_target", return_value="emulator-test"))
            stack.enter_context(patch("harness.adb.AdbClient.wait_for_boot"))
            stack.enter_context(
                patch("run.preflight_target", return_value=PreflightResult(sdk=34, existing_packages=()))
            )
            stack.enter_context(patch("pathlib.Path.is_file", return_value=True))
            commands = stack.enter_context(patch("harness.adb.run_command", side_effect=fake_run_command))
            out = stack.enter_context(contextlib.redirect_stdout(io.StringIO()))

            self.assertEqual(run.main(["--skip-build"]), 1)
            self.assertIn("INSTALL_FAILED_ALREADY_EXISTS", out.getvalue())
            uninstalled = [
                c.args[0][-1] for c in commands.call_args_list if c.args[0][3] == "uninstall"
            ]
            self.assertEqual(uninstalled, [SERVER_PACKAGE])

    def test_summary_and_cleanup_after_case_failure(self) -> None:
        self._check_cleanup_after_case_failure(())

    def test_overwrite_keeps_existing_packages_and_cleans_fixture(self) -> None:
        self._check_cleanup_after_case_failure((SERVER_PACKAGE, TEST_PACKAGE))

    def _check_cleanup_after_case_failure(self, existing: tuple[str, ...]) -> None:
        def fake_run_command(args: list[str], cwd: Path, timeout: float = 30.0) -> str:
            action = args[3:]
            if action[:2] == ["forward", "tcp:0"]:
                return "23456"
            if action[:4] == ["shell", "pm", "list", "packages"]:
                return f"package:{action[-1]}"
            return ""

        def skip_case(_ctx: TestContext) -> None:
            raise SkipTest("unsupported test feature")

        def fail_case(_ctx: TestContext) -> None:
            raise AssertionError("fixture mismatch")

        sample_cases = [
            TestCase("pass", lambda _ctx: None),
            TestCase("skip", skip_case),
            TestCase("fail", fail_case),
        ]

        with contextlib.ExitStack() as stack:
            def mock(target: str, **kwargs: object) -> Mock:
                return stack.enter_context(patch(target, **kwargs))

            argv = ["--skip-build", *(["--allow-overwrite"] if existing else [])]
            mock("run.find_adb", return_value="adb")
            mock("run.select_target", return_value="emulator-test")
            mock("harness.adb.AdbClient.wait_for_boot")
            preflight = mock(
                "run.preflight_target",
                return_value=PreflightResult(sdk=34, existing_packages=existing),
            )
            mock("pathlib.Path.is_file", return_value=True)
            mock("harness.runner.subprocess.Popen").return_value.poll.return_value = None
            mock("harness.runner.Py2niumClient").return_value.get.return_value = "pong"
            mock("run.collect_cases", return_value=sample_cases)
            commands = mock("harness.adb.run_command", side_effect=fake_run_command)
            out = stack.enter_context(contextlib.redirect_stdout(io.StringIO()))

            self.assertEqual(run.main(argv), 1)
            self.assertIn("1 PASS, 1 FAIL, 1 SKIP", out.getvalue())
            self.assertEqual(preflight.call_count, 2)
            self.assertTrue(
                all(c.kwargs["allow_overwrite"] == bool(existing) for c in preflight.call_args_list)
            )

            prefix = ["adb", "-s", "emulator-test"]
            actions = [c.args[0] for c in commands.call_args_list]
            self.assertIn(prefix + ["forward", "--remove", "tcp:23456"], actions)
            self.assertIn(prefix + ["shell", "am", "force-stop", SERVER_PACKAGE], actions)
            for pkg, apk in zip(MANAGED_PACKAGES, APK_ARTIFACTS):
                install = prefix + ["install", "-t"]
                if pkg in existing:
                    self.assertIn(install + ["-r", str(apk)], actions)
                    self.assertNotIn(prefix + ["uninstall", pkg], actions)
                else:
                    self.assertIn(install + [str(apk)], actions)
                    self.assertIn(prefix + ["uninstall", pkg], actions)
