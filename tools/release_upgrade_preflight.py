# SPDX-FileCopyrightText: 2026 PVCPipe contributors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify a frozen upgrade and rollback APK set without touching any device."""

import argparse
import json
from pathlib import Path
import re
import sys

from phase2_upgrade_validation import (
    BASELINE, RELEASE_PACKAGE, apk_identity, require, sha256,
)


ROLES = ("baseline", "candidate", "rollback")


def inspect_set(build_tools, artifacts, baseline_provenance):
    identities = {}
    for role in ROLES:
        apk, expected = artifacts[role]
        require(re.fullmatch(r"[0-9a-f]{64}", expected), f"{role}: invalid expected SHA-256")
        require(sha256(apk.read_bytes()) == expected, f"{role}: APK digest differs from pin")
        identity = apk_identity(build_tools, apk, RELEASE_PACKAGE, require_nondebuggable=True)
        require(identity["apk_sha256"] == expected, f"{role}: APK changed during inspection")
        require(identity["min_sdk"] <= 34 and identity["target_sdk"] == 37,
                f"{role}: unexpected SDK bounds for the API 34/37 checkpoint")
        identities[role] = identity

    source = identities["baseline"]
    require((source["version_name"], source["version_code"]) == BASELINE,
            "baseline: expected PVCpipe 0.2.8")
    before, update, rollback = (identities[role]["version_code"] for role in ROLES)
    require(before < update < rollback,
            "version codes must strictly increase from baseline to candidate to rollback")
    return {
        "check": "offline-apk-identity-only",
        "declared_baseline_provenance": baseline_provenance,
        "artifacts": identities,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-tools", required=True, type=Path)
    parser.add_argument("--baseline-provenance", choices=("retained", "distributed"),
                        required=True, help="recorded as a declaration, not verified by this tool")
    for role in ROLES:
        parser.add_argument(f"--{role}", nargs=2, required=True, metavar=("APK", "PINNED_SHA256"))
    args = parser.parse_args()
    artifacts = {}
    for role in ROLES:
        path, digest = getattr(args, role)
        artifacts[role] = (Path(path), digest)
    try:
        result = inspect_set(args.build_tools, artifacts, args.baseline_provenance)
    except (OSError, RuntimeError, TypeError, ValueError) as error:
        print(f"Release preflight rejected: {error}", file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
