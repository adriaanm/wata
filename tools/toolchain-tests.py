#!/usr/bin/env python3
"""Test compiler bootstrap ordering without building a compiler or using Git."""

import contextlib
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location(
    "toolchain", Path(__file__).with_name("toolchain.py"))
toolchain = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(toolchain)


class BootstrapTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="wata-toolchain-test-")
        self.addCleanup(self.tmp.cleanup)
        self.home = Path(self.tmp.name)
        for relative in (
            "sgo/sgo",
            "plugin/target/scala-test/sgola-plugin_test.jar",
            "tools/frontend/frontend.jar",
        ):
            path = self.home / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.touch()
        self.calls = []
        self.output = io.StringIO()

    def build(self, *, prepared=None, fail=None):
        env = {}
        if prepared is not None:
            env["SGOLA_CLASSIFIER_CHECKOUT"] = str(prepared)

        def run(command, **kwargs):
            self.calls.append(command)
            expected_cwd = self.home / "sgo" if command[0] == "go" else self.home
            self.assertEqual(kwargs["cwd"], expected_cwd)
            self.assertEqual(kwargs["env"], env)
            self.assertTrue(kwargs.get("check", True), command)
            if fail and command[1:] == fail:
                raise SystemExit(1)

        with patch.object(toolchain, "resolve_home", return_value=self.home), \
                patch.object(toolchain, "build_env", return_value=env), \
                patch.object(toolchain, "run", side_effect=run), \
                contextlib.redirect_stdout(self.output):
            toolchain.cmd_build(None)

    def stages(self):
        return [command[1:] for command in self.calls]

    def test_installed_bundle_is_verified_before_restart(self):
        self.build()
        self.assertEqual(self.stages(), [
            ["build", "-o", "sgo", "."],
            ["classifier", "verify"],
            ["frontend", "restart"],
        ])
        self.assertIn("toolchain: ready", self.output.getvalue())

    def test_explicit_input_is_provisioned_then_verified(self):
        prepared = self.home / "prepared"
        self.build(prepared=prepared)
        self.assertEqual(self.stages()[1:], [
            ["classifier", "provision", str(prepared.resolve())],
            ["classifier", "verify"],
            ["frontend", "restart"],
        ])

    def test_failed_provision_does_not_verify_or_restart(self):
        prepared = self.home / "prepared"
        with self.assertRaises(SystemExit):
            self.build(prepared=prepared, fail=[
                "classifier", "provision", str(prepared.resolve())])
        self.assertEqual(len(self.calls), 2)
        self.assertNotIn("toolchain: ready", self.output.getvalue())

    def test_failed_verification_does_not_restart(self):
        with self.assertRaises(SystemExit):
            self.build(fail=["classifier", "verify"])
        self.assertEqual(self.stages()[-1], ["classifier", "verify"])
        self.assertNotIn("toolchain: ready", self.output.getvalue())

    def test_failed_restart_is_not_ready(self):
        with self.assertRaises(SystemExit):
            self.build(fail=["frontend", "restart"])
        self.assertNotIn("toolchain: ready", self.output.getvalue())


if __name__ == "__main__":
    unittest.main()
