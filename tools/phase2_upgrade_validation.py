#!/usr/bin/env python3
"""Verify a populated Phase 1 clone before or after a direct same-key update.

Run on a booted disposable clone named pvcpipe_phase2_upgrade_api34
(emulator-5584) or pvcpipe_phase2_upgrade_api37 (emulator-5586). Pass the
currently installed release/debug APK pair. Optionally pass an update pair
to install with adb install -r and verify again after launching MainActivity.
"""

import argparse
from collections import Counter
from contextlib import closing
import hashlib
import json
from pathlib import Path
import re
import shlex
import sqlite3
import subprocess
import tempfile
import time
from xml.etree import ElementTree
from zipfile import ZipFile

from restore_emulator_validation import PACKAGE, RELEASE_PACKAGE


ROOT = Path(__file__).resolve().parent.parent
BACKUP = ROOT / "app/src/test/resources/legacy/0.2.8/backup.zip"
TABLES = (
    "subscriptions", "feed_group", "feed_group_subscription_join", "remote_playlists",
    "streams", "playlists", "playlist_stream_join", "feed", "stream_history",
    "stream_state", "search_history", "feed_last_updated",
)
PREFERENCE_TYPES = {
    "last_used_preferences_version": "int",
    "minimize_on_exit_key": "string",
    "default_download_threads": "int",
    "screen_brightness_timestamp_key": "long",
    "playback_speed_key": "float",
    "enable_watch_history": "boolean",
    "legacy_fixture_note": "string",
    "show_search_suggestions": "set",
}
DOWNLOADS = (
    "databases/downloads.db",
    "files/pending_downloads/1700000000002",
    "files/legacy-restore-media/legacy-restore-finished.bin",
    "files/legacy-restore-media/legacy-restore-pending.bin",
)
ACTIVITY = "/org.schabi.newpipe.MainActivity"
TARGETS = {34: "emulator-5584", 37: "emulator-5586"}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def execute(*command, check=True, timeout=90):
    result = subprocess.run(command, capture_output=True, timeout=timeout, check=False)
    if check and result.returncode:
        raise RuntimeError(f"{command!r}: {result.stdout!r} {result.stderr!r}")
    return result


def apk_identity(build_tools, apk, package):
    badging = execute(build_tools / "aapt", "dump", "badging", apk).stdout.decode()
    matches = re.search(
        r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",
        badging, re.MULTILINE,
    )
    require(matches and matches[1] == package, f"Unexpected package in {apk}")
    certificates = execute(build_tools / "apksigner", "verify",
                           "--print-certs", apk).stdout.decode()
    digests = re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})", certificates)
    require(len(digests) == 1, f"Expected a single signer for {apk}")
    return {
        "package": package,
        "version_code": int(matches[2]),
        "version_name": matches[3],
        "min_sdk": int(re.search(r"^sdkVersion:'(\d+)'", badging, re.MULTILINE)[1]),
        "target_sdk": int(re.search(r"^targetSdkVersion:'(\d+)'", badging, re.MULTILINE)[1]),
        "signer_sha256": digests[0],
        "apk_sha256": sha256(apk.read_bytes()),
    }


def typed_preference(node, kind):
    require(node.tag == kind, f"Unexpected preference type for {node.get('name')}")
    if kind == "set":
        require(all(child.tag == "string" for child in node), "Non-string set entry")
        return sorted(child.text for child in node)
    if kind == "string":
        return node.text
    if kind in ("int", "long"):
        return int(node.attrib["value"])
    if kind == "float":
        return float(node.attrib["value"])
    value = node.attrib["value"]
    require(value in ("true", "false"), f"Invalid boolean {value}")
    return value == "true"


class Device:
    def __init__(self, api):
        self.api = api
        self.serial = TARGETS[api]
        self.name = f"pvcpipe_phase2_upgrade_api{api}"

    def adb(self, *args, **kwargs):
        return execute("adb", "-s", self.serial, *args, **kwargs)

    def shell(self, *args, **kwargs):
        return self.adb("shell", "-T", shlex.join(args), **kwargs)

    def prop(self, name):
        return self.shell("getprop", name).stdout.decode().strip()

    def guard(self):
        name = self.adb("emu", "avd", "name").stdout.decode().splitlines()[0].strip()
        require(name == self.name, f"Unexpected AVD {name}")
        require(self.prop("ro.kernel.qemu") == "1", "Expected a QEMU emulator")
        require(self.prop("ro.build.version.sdk") == str(self.api), "Unexpected API")
        require(self.prop("sys.boot_completed") == "1", "Emulator has not booted")
        active_user = self.shell("am", "get-current-user").stdout.strip()
        require(active_user == b"0", f"Unexpected active Android user {active_user!r}")

    def private(self, package, relative, **kwargs):
        # Google APIs emulator images provide su with release app data access.
        if package == RELEASE_PACKAGE:
            return self.shell("su", "0", "cat", f"/data/user/0/{package}/{relative}", **kwargs)
        return self.shell("run-as", PACKAGE, "cat", relative, **kwargs)

    def assert_apk(self, identity):
        package = identity["package"]
        lines = self.shell("pm", "path", package).stdout.decode().splitlines()
        require(len(lines) == 1 and lines[0].startswith("package:"), f"Bad pm path: {lines}")
        installed_path = lines[0].removeprefix("package:")
        installed = sha256(self.shell("cat", installed_path).stdout)
        require(installed == identity["apk_sha256"], f"{package} installed APK digest {installed}")

    def install(self, apk, identity):
        self.guard()
        result = self.adb("install", "-r", str(apk), timeout=240).stdout.decode()
        require(result.strip().endswith("Success"), result)
        self.assert_apk(identity)
        return result.strip()

    def launch(self, package):
        self.shell("am", "force-stop", package)
        component = package + ACTIVITY
        result = self.shell("am", "start", "-W", "-n", component, timeout=110).stdout.decode()
        require("Status: ok" in result, result)
        deadline = time.monotonic() + 45
        while time.monotonic() < deadline:
            resumed = self.shell("dumpsys", "activity", "activities").stdout.decode().splitlines()
            process = self.shell("pidof", package, check=False).stdout.decode().strip()
            if process and any("ResumedActivity" in line and component in line for line in resumed):
                return {"activity": component, "pid": process, "start_output": result.strip()}
            time.sleep(1)
        raise RuntimeError(f"{component} never resumed in a running process: {result}")

    def state(self, package, archive):
        self.shell("am", "force-stop", package)
        with tempfile.TemporaryDirectory(prefix="pvcpipe-upgrade-") as temporary:
            directory = Path(temporary)
            expected = directory / "expected.db"
            actual = directory / "actual.db"
            expected.write_bytes(archive.read("newpipe.db"))
            actual.write_bytes(self.private(package, "databases/newpipe.db").stdout)
            wal = self.private(package, "databases/newpipe.db-wal", check=False)
            if wal.returncode == 0:
                actual.with_name(actual.name + "-wal").write_bytes(wal.stdout)
            with closing(sqlite3.connect(expected)) as old, closing(sqlite3.connect(actual)) as db:
                schema = db.execute("PRAGMA user_version").fetchone()[0]
                require(schema == old.execute("PRAGMA user_version").fetchone()[0] == 9,
                        f"{package} has unexpected schema {schema}")
                require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)],
                        f"{package} failed database integrity check")
                require(db.execute("PRAGMA foreign_key_check").fetchall() == [],
                        f"{package} failed database foreign-key check")
                counts = {}
                for table in TABLES:
                    wanted = Counter(old.execute(f"SELECT * FROM {table}"))
                    rows = Counter(db.execute(f"SELECT * FROM {table}"))
                    require(rows == wanted, f"{package} {table} rows differ from fixture")
                    counts[table] = sum(rows.values())
        expected_prefs = json.loads(archive.read("preferences.json"))
        pref_xml = self.private(package, f"shared_prefs/{package}_preferences.xml").stdout
        nodes = {node.attrib["name"]: node for node in ElementTree.fromstring(pref_xml)}
        prefs = {}
        for name, kind in PREFERENCE_TYPES.items():
            value = typed_preference(nodes[name], kind)
            require(value == expected_prefs[name], f"{package} preference {name} differs from fixture")
            prefs[name] = {"type": kind, "value": value}
        state = {"schema": schema, "table_rows": counts, "preferences": prefs}
        if package == PACKAGE:
            state["downloads"] = {path: sha256(self.private(package, path).stdout)
                                  for path in DOWNLOADS}
        return state


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=int, choices=TARGETS, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--installed", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"),
                        required=True)
    parser.add_argument("--update", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"))
    parser.add_argument("--phase1-events", type=Path,
                        help="Compare debug download hashes with the retained Phase 1 log")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=False)
    device = Device(args.api)
    device.guard()
    fixture_hash = sha256(BACKUP.read_bytes())
    require(fixture_hash == BACKUP.with_suffix(".zip.sha256").read_text().split()[0],
            "Frozen archive digest differs from its manifest")
    metadata = {
        "api": args.api,
        "avd": device.name,
        "serial": device.serial,
        "fingerprint": device.prop("ro.build.fingerprint"),
        "fixture_sha256": fixture_hash,
    }
    (args.output / "target.json").write_text(json.dumps(metadata, indent=2) + "\n")
    packages = (RELEASE_PACKAGE, PACKAGE)
    installed = [apk_identity(args.build_tools, apk, package)
                 for package, apk in zip(packages, args.installed)]
    update = ([apk_identity(args.build_tools, apk, package)
               for package, apk in zip(packages, args.update)] if args.update else [])
    for old, new in zip(installed, update):
        require(old["signer_sha256"] == new["signer_sha256"],
                f'{new["package"]} update signer differs')
        require(new["version_code"] > old["version_code"],
                f'{new["package"]} update must have a higher version code')
        require(new["min_sdk"] == 34 and new["target_sdk"] == 37,
                f'{new["package"]} update has unexpected SDK bounds')
    for current in installed:
        device.assert_apk(current)
    with ZipFile(BACKUP) as archive:
        before = {}
        for current in installed:
            package = current["package"]
            before[package] = device.state(package, archive)
            path = args.output / f"before-{package}.json"
            path.write_text(json.dumps({"apk": current, "state": before[package]}, indent=2) + "\n")
        if args.phase1_events:
            events = [json.loads(line) for line in args.phase1_events.read_text().splitlines()]
            downloads = [event["sha256"] for event in events
                         if event["kind"] == "legacy-retained-downloads"]
            require(downloads == [before[PACKAGE]["downloads"]],
                    "Debug download hashes differ from the retained Phase 1 log")
        for apk, new in zip(args.update or [], update):
            package = new["package"]
            install = device.install(apk, new)
            launch = device.launch(package)
            after = device.state(package, archive)
            require(before[package] == after, f"{package} state changed during update")
            path = args.output / f"after-{package}.json"
            path.write_text(json.dumps({"apk": new, "install": install, "launch": launch,
                                        "state": after}, indent=2) + "\n")
    print(f"PASS API {args.api} {device.name} {args.output}", flush=True)


if __name__ == "__main__":
    main()
