#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later

import argparse
import json
from collections import Counter
from pathlib import Path


def verify(golden_dir, report):
    expected = Counter(path.resolve() for path in golden_dir.rglob("*.png") if path.is_file())
    captures = json.loads(report.read_text(encoding="utf-8"))["results"]
    observed = Counter(Path(capture["golden_file_path"]).resolve() for capture in captures)
    if not expected:
        print(f"No golden PNG files in {golden_dir}")
    for path in sorted(expected - observed):
        print(f"Golden has no verified capture: {path}")
    for path in sorted(observed - expected):
        print(f"Unexpected or duplicate capture: {path}")
    mismatches = [capture for capture in captures if capture["type"] != "unchanged"]
    for capture in mismatches:
        print(f"Capture is {capture['type']}: {capture['golden_file_path']}")
    if not expected or observed != expected or mismatches:
        return False
    print(f"Verified {len(expected)} golden screenshots in {golden_dir}")
    return True


def main():
    parser = argparse.ArgumentParser(description="Verify Roborazzi golden inventories.")
    parser.add_argument("paths", type=Path, nargs="+", metavar="PATH")
    args = parser.parse_args()
    if len(args.paths) % 2:
        parser.error("expected a golden directory and comparison report for each module")
    success = True
    for golden_dir, report in zip(args.paths[::2], args.paths[1::2]):
        try:
            success &= verify(golden_dir, report)
        except (OSError, ValueError, KeyError, TypeError) as error:
            print(f"Cannot verify {report}: {error}")
            success = False
    return 0 if success else 1


if __name__ == "__main__":
    raise SystemExit(main())
