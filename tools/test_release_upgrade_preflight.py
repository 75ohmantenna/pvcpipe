# SPDX-FileCopyrightText: 2026 PVCPipe contributors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for the host-only identity gate, not a device or provenance check."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import release_upgrade_preflight as preflight


class ReleaseUpgradePreflightTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.artifacts = {}
        self.inputs = {}
        self.tools = Path(tmp.name)
        for role, version_name, code in zip(preflight.ROLES,
                                            ("0.2.8", "0.3.2", "0.3.4"),
                                            (1000208, 1000302, 1000304)):
            artifact = self.tools / f"{role}.apk"
            contents = role.encode()
            artifact.write_bytes(contents)
            digest = preflight.sha256(contents)
            self.artifacts[role] = (artifact, digest)
            self.inputs[artifact] = {
                "version_name": version_name, "version_code": code,
                "min_sdk": 26 if role == "baseline" else 34, "target_sdk": 37,
                "apk_sha256": digest,
            }
        mocked = patch.object(preflight, "apk_identity",
                              side_effect=lambda _tools, artifact, *_args, **_kwargs: self.inputs[artifact])
        self.verify = mocked.start()
        self.addCleanup(mocked.stop)

    def inspect(self):
        return preflight.inspect_set(self.tools, self.artifacts, "retained")

    def test_inspects_all_roles_as_nondebuggable_production(self):
        result = self.inspect()
        self.assertEqual("offline-apk-identity-only", result["check"])
        self.assertEqual("retained", result["declared_baseline_provenance"])
        self.assertEqual(set(preflight.ROLES), set(result["artifacts"]))
        for role, call in zip(preflight.ROLES, self.verify.call_args_list, strict=True):
            self.assertEqual((self.tools, self.artifacts[role][0], preflight.RELEASE_PACKAGE), call.args)
            self.assertEqual({"require_nondebuggable": True}, call.kwargs)

    def test_rejects_malformed_pin(self):
        self.artifacts["baseline"] = (self.artifacts["baseline"][0], "oops")
        with self.assertRaisesRegex(RuntimeError, "invalid expected SHA-256"):
            self.inspect()
        self.verify.assert_not_called()

    def test_rejects_apk_changed_before_inspection(self):
        self.artifacts["baseline"][0].write_bytes(b"replacement")
        with self.assertRaisesRegex(RuntimeError, "differs from pin"):
            self.inspect()
        self.verify.assert_not_called()

    def test_rejects_apk_changed_during_inspection(self):
        self.inputs[self.artifacts["candidate"][0]]["apk_sha256"] = "1" * 64
        with self.assertRaisesRegex(RuntimeError, "changed during inspection"):
            self.inspect()

    def test_rejects_wrong_baseline_and_incompatible_candidate(self):
        baseline = self.inputs[self.artifacts["baseline"][0]]
        original = baseline["version_name"]
        baseline["version_name"] = "0.2.7"
        with self.assertRaisesRegex(RuntimeError, "expected PVCpipe 0.2.8"):
            self.inspect()
        baseline["version_name"] = original
        self.inputs[self.artifacts["candidate"][0]]["min_sdk"] = 35
        with self.assertRaisesRegex(RuntimeError, "unexpected SDK bounds"):
            self.inspect()

    def test_rejects_equal_or_lower_rollback_version_code(self):
        rollback = self.inputs[self.artifacts["rollback"][0]]
        for version_code in (1000302, 1000301):
            with self.subTest(version_code=version_code):
                rollback["version_code"] = version_code
                with self.assertRaisesRegex(RuntimeError, "must strictly increase"):
                    self.inspect()
