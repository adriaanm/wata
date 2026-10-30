#!/usr/bin/env python3
"""Test the sandbox command environment without building a compiler."""

import os
from pathlib import Path
import shlex
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import sandbox


class SandboxEnvironmentTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="wata-sandbox-test-")
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.source = {
            "PATH": os.defpath,
            "SGOLA_SBT_RUNTIME_DIR": str(self.root / "runtime"),
            "SGOLA_SANDBOX_TMPDIR": str(self.root / "tmp"),
        }
        platform = patch.object(sandbox.sys, "platform", "linux")
        platform.start()
        self.addCleanup(platform.stop)

    def test_overrides_and_instrumentation_survive(self):
        self.source.update(JAVA_TOOL_OPTIONS="-javaagent:proxy.jar", SBT_OPTS="-Xmx2G")
        original = dict(self.source)
        env = sandbox.build_env(self.root, self.source)
        self.assertEqual(self.source, original)
        self.assertEqual(env["JAVA_TOOL_OPTIONS"], "-javaagent:proxy.jar")
        self.assertEqual(env["XDG_RUNTIME_DIR"], self.source["SGOLA_SBT_RUNTIME_DIR"])
        self.assertEqual(env["TMPDIR"], self.source["SGOLA_SANDBOX_TMPDIR"])
        self.assertTrue(Path(env["TMPDIR"]).is_dir())
        options = shlex.split(env["SBT_OPTS"])
        self.assertIn("-Xmx2G", options)
        self.assertIn(f"-Dsbt.global.base={self.root / '.toolchain/sandbox/sbt'}", options)
        self.assertIn(f"-Dsbt.ivy.home={self.root / '.toolchain/sandbox/ivy'}", options)
        self.assertIn("-Dsbt.server.autostart=false", options)

    def test_zig_cache_is_workspace_owned_and_override_survives(self):
        env = sandbox.build_env(self.root, self.source)
        self.assertEqual(env["ZIG_GLOBAL_CACHE_DIR"], str(self.root / ".toolchain/sandbox/zig"))
        self.assertTrue(Path(env["ZIG_GLOBAL_CACHE_DIR"]).is_dir())
        self.source["ZIG_GLOBAL_CACHE_DIR"] = str(self.root / "chosen-zig")
        env = sandbox.build_env(self.root, self.source)
        self.assertEqual(env["ZIG_GLOBAL_CACHE_DIR"], self.source["ZIG_GLOBAL_CACHE_DIR"])

    def test_integration_filter_rejects_typos_and_extra_arguments(self):
        script = Path(__file__).with_name("wataclient-integ.sh")
        for args, message in ((["not-a-scenario"], "unknown scenario"),
                              (["client-handle", "extra"], "usage:")):
            result = subprocess.run(["bash", str(script), *args],
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 2, result.stderr)
            self.assertIn(message, result.stderr)
            self.assertNotIn("ALL GREEN", result.stdout)

    def test_runtime_default_is_uid_based_not_generic_tmpdir(self):
        with patch.object(sandbox.os, "getuid", return_value=1234), \
                patch.object(sandbox.Path, "mkdir"):
            env = sandbox.build_env(self.root, {"PATH": os.defpath, "TMPDIR": "/other"})
        self.assertEqual(env["XDG_RUNTIME_DIR"], "/tmp/sgo-1234")
        self.assertEqual(env["TMPDIR"], "/tmp/sgo-1234/tmp")

    def test_explicit_java_home_wins(self):
        self.source["JAVA_HOME"] = str(self.root / "chosen-jdk")
        with patch.object(sandbox.subprocess, "run") as run:
            env = sandbox.build_env(self.root, self.source)
        run.assert_not_called()
        self.assertEqual(env["JAVA_HOME"], self.source["JAVA_HOME"])
        self.assertTrue(env["PATH"].startswith(self.source["JAVA_HOME"] + "/bin" + os.pathsep))

    def test_homebrew_jdk_is_discovered_without_fixed_machine_path(self):
        prefix = self.root / "openjdk"
        java_home = prefix / "libexec/openjdk.jdk/Contents/Home"
        (java_home / "bin").mkdir(parents=True)
        (java_home / "bin/java").touch()
        result = subprocess.CompletedProcess([], 0, str(prefix) + "\n", "")
        with patch.object(sandbox.sys, "platform", "darwin"), \
                patch.object(sandbox.shutil, "which", return_value="brew"), \
                patch.object(sandbox.subprocess, "run", return_value=result) as run:
            env = sandbox.build_env(self.root, self.source)
        self.assertEqual(run.call_args.args[0], ["brew", "--prefix", "openjdk"])
        self.assertEqual(env["JAVA_HOME"], str(java_home))

    def test_absent_homebrew_preserves_path(self):
        with patch.object(sandbox.sys, "platform", "darwin"), \
                patch.object(sandbox.shutil, "which", return_value=None):
            env = sandbox.build_env(self.root, self.source)
        self.assertNotIn("JAVA_HOME", env)
        self.assertEqual(env["PATH"], self.source["PATH"])

    def test_explicit_mktemp_templates_use_configured_directory(self):
        env = sandbox.build_env(self.root, self.source)
        for flags in ([], ["-d"]):
            result = subprocess.run([
                "mktemp", *flags, str(Path(env["TMPDIR"]) / "probe.XXXXXX"),
            ], env=env, capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(Path(result.stdout.strip()).parent, Path(env["TMPDIR"]))

    def test_command_arguments_and_failing_exit_are_preserved(self):
        env = dict(os.environ, **self.source)
        script = Path(__file__).with_name("sandbox.py")
        result = subprocess.run([
            sys.executable, str(script), sys.executable, "-c",
            "import sys; print(sys.argv[1]); sys.exit(7)", "two words",
        ], env=env, capture_output=True, text=True)
        self.assertEqual(result.returncode, 7, result.stderr)
        self.assertEqual(result.stdout.strip(), "two words")


if __name__ == "__main__":
    unittest.main()
