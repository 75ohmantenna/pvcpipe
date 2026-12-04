#!/usr/bin/env python3
"""Verify a populated Phase 1 clone and the Phase 2 forward updates.

Run on a booted disposable clone named pvcpipe_phase2_upgrade_api34
(emulator-5584) or pvcpipe_phase2_upgrade_api37 (emulator-5586). Pass the
currently installed release/debug APK pair and the corresponding Phase 1
event log. An update pair installs 0.3.0 over 0.2.8 or 0.3.1 over 0.3.0
with adb install -r, then verifies the fixture again after launching MainActivity.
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
BASELINE = ("0.2.8", 1000208)
CANDIDATE = ("0.3.0", 1000300)
ROLLBACK = ("0.3.1", 1000301)
UPDATES = {BASELINE: CANDIDATE, CANDIDATE: ROLLBACK}
CERTIFICATES = {
    RELEASE_PACKAGE: "14a4e83570c8d32855ad271c8eec1f5822ba225673c11111c4f653dc0bf996bb",
    PACKAGE: "305d1c0bac2bfae4f1ff572c2a5653a3686dcf2615d72a0984110aaebb36b070",
}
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


def apk_identity(build_tools, apk, package, *, require_nondebuggable=False):
    badging = execute(build_tools / "aapt", "dump", "badging", apk).stdout.decode()
    if require_nondebuggable:
        require("application-debuggable" not in badging.splitlines(), f"Debuggable APK: {apk}")
    matches = re.search(
        r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",
        badging, re.MULTILINE,
    )
    require(matches and matches[1] == package, f"Unexpected package in {apk}")
    certificates = execute(build_tools / "apksigner", "verify",
                           "--print-certs", apk).stdout.decode()
    digests = re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})", certificates)
    require(digests == [CERTIFICATES[package]], f"Unexpected signer for {apk}")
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


def phase1_fixture(args, fingerprint):
    events = [json.loads(line) for line in args.phase1_events.read_text().splitlines()]
    targets = [event for event in events if event["kind"] == "target"]
    require(len(targets) == 1 and targets[0]["sdk"] == str(args.api)
            and targets[0]["fingerprint"] == fingerprint, "Phase 1 target differs from clone")
    releases = [event["sha256"] for event in events
                if event["kind"] == "legacy-release-apk" and event["package"] == RELEASE_PACKAGE]
    downloads = [event["sha256"] for event in events if event["kind"] == "legacy-retained-downloads"]
    require(len(releases) == 1 and len(downloads) == 1 and downloads[0].keys() == set(DOWNLOADS),
            "Phase 1 events lack the expected release or downloads evidence")
    return {RELEASE_PACKAGE: releases[0], PACKAGE: targets[0]["apk_sha256"][PACKAGE]}, downloads[0]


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
        previous = self.shell("pidof", package, check=False).stdout.strip()
        self.shell("am", "force-stop", package)
        require(not self.shell("pidof", package, check=False).stdout.strip(),
                f"{package} still running after force-stop")
        component = package + ACTIVITY
        not_before = float(self.shell("date", "+%s").stdout)
        result = self.shell("am", "start", "-W", "-n", component, timeout=110).stdout.decode()
        return self.await_launch(package, result, not_before, previous.decode())

    def await_launch(self, package, result, not_before, previous=""):
        component = package + ACTIVITY
        status = re.search(r"^Status: (ok|timeout)$", result, re.MULTILINE)
        require(status, result)
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            activities = self.shell("dumpsys", "activity", "activities").stdout.decode().splitlines()
            resumed = next((line for line in activities
                            if "ResumedActivity" in line and component in line), None)
            process = self.shell("pidof", package, check=False).stdout.decode().strip()
            if process.isdigit() and process != previous and resumed:
                # A loaded emulator can draw after ActivityManager's start -W deadline.
                record = re.search(r"ActivityRecord\{(\w+)", resumed)
                if record:
                    evidence = self.launch_events(package, component, record[1], process, not_before)
                    if evidence:
                        return {"activity": component, "pid": process,
                                "start_output": result.strip(), **evidence}
            time.sleep(1)
        raise RuntimeError(f"{component} never resumed in a running process: {result}")

    def launch_events(self, package, component, record, process, not_before):
        events = self.adb("logcat", "-b", "events", "-d", "-v", "epoch",
                          "-s", "am_proc_start:I", "wm_activity_launch_time:I").stdout.decode()
        # API 34 dumps the ActivityRecord identity in hex. EventLog uses decimal.
        event_record = str(int(record, 16)) if self.api == 34 else record
        header = r"^\s*(\d+\.\d+)\s+\d+\s+\d+\s+I "
        started = re.findall(header + r"am_proc_start\s*:\s*\[\d+," + process
                             + r",\d+," + re.escape(package) + r",[^,]+,\{"
                             + re.escape(component) + r"\}\]", events, re.MULTILINE)
        drawn = re.findall(header + r"wm_activity_launch_time\s*:\s*\[\d+,"
                           + re.escape(event_record) + "," + re.escape(component) + r",(\d+)\]",
                           events, re.MULTILINE)
        if started and drawn and not_before <= float(started[-1]) <= float(drawn[-1][0]):
            return {"launch_not_before_epoch": not_before, "process_started_epoch": float(started[-1]),
                    "first_draw_epoch": float(drawn[-1][0]), "first_draw_ms": int(drawn[-1][1])}
        return None

    def copy_database(self, package, name, destination):
        remote = f"databases/{name}"
        contents = self.private(package, remote).stdout
        destination.write_bytes(contents)
        wal = self.private(package, remote + "-wal", check=False)
        if wal.returncode == 0:
            destination.with_name(destination.name + "-wal").write_bytes(wal.stdout)
        return sha256(contents)

    def download_state(self, directory):
        downloads = directory / "downloads.db"
        digest = self.copy_database(PACKAGE, "downloads.db", downloads)
        with closing(sqlite3.connect(downloads)) as db:
            require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)],
                    "Finished downloads database failed integrity check")
            rows = db.execute("SELECT timestamp, path, bytes_downloaded FROM finished_missions").fetchall()
        finished_path = f"{PACKAGE}/{DOWNLOADS[2]}"
        expected = [
            [(1700000000001, f"file:///{app_data}/{finished_path}", len(b"finished fixture"))]
            for app_data in ("data/user/0", "data/data")
        ]
        require(rows in expected, "Finished downloads rows differ from the fixture")
        hashes = {DOWNLOADS[0]: digest}
        hashes.update({path: sha256(self.private(PACKAGE, path).stdout) for path in DOWNLOADS[1:]})
        return hashes, [list(row) for row in rows]

    def state(self, package, archive):
        self.shell("am", "force-stop", package)
        with tempfile.TemporaryDirectory(prefix="pvcpipe-upgrade-") as temporary:
            directory = Path(temporary)
            expected = directory / "expected.db"
            actual = directory / "actual.db"
            expected.write_bytes(archive.read("newpipe.db"))
            self.copy_database(package, "newpipe.db", actual)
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
            downloads = self.download_state(directory) if package == PACKAGE else None
        expected_prefs = json.loads(archive.read("preferences.json"))
        pref_xml = self.private(package, f"shared_prefs/{package}_preferences.xml").stdout
        nodes = {node.attrib["name"]: node for node in ElementTree.fromstring(pref_xml)}
        prefs = {}
        for name, kind in PREFERENCE_TYPES.items():
            value = typed_preference(nodes[name], kind)
            require(value == expected_prefs[name], f"{package} preference {name} differs from fixture")
            prefs[name] = {"type": kind, "value": value}
        state = {"schema": schema, "table_rows": counts, "preferences": prefs}
        if downloads is not None:
            state["downloads"], state["finished_download_rows"] = downloads
        return state


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=int, choices=TARGETS, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--installed", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"),
                        required=True)
    parser.add_argument("--update", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"))
    parser.add_argument("--phase1-events", type=Path, required=True,
                        help="Retained Phase 1 log for this API and emulator image")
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
    phase1_apks, phase1_downloads = phase1_fixture(args, metadata["fingerprint"])
    (args.output / "target.json").write_text(json.dumps(metadata, indent=2) + "\n")
    packages = (RELEASE_PACKAGE, PACKAGE)
    installed = [apk_identity(args.build_tools, apk, package)
                 for package, apk in zip(packages, args.installed)]
    update = ([apk_identity(args.build_tools, apk, package)
               for package, apk in zip(packages, args.update)] if args.update else [])
    source_versions = {(apk["version_name"], apk["version_code"]) for apk in installed}
    require(len(source_versions) == 1, "Installed APK variants have different versions")
    source_version = source_versions.pop()
    require(source_version in (BASELINE, CANDIDATE, ROLLBACK), "Unexpected installed APK version")
    if source_version == BASELINE:
        require({apk["package"]: apk["apk_sha256"] for apk in installed} == phase1_apks,
                "Baseline APK digests differ from the Phase 1 log")
    if update:
        expected = UPDATES.get(source_version)
        require(expected and all((apk["version_name"], apk["version_code"]) == expected for apk in update),
                "Update must follow the Phase 2 version sequence")
    for apk in installed + update:
        min_sdk = 26 if apk["version_name"] == BASELINE[0] else 34
        require(apk["min_sdk"] == min_sdk and apk["target_sdk"] == 37,
                f'{apk["package"]} {apk["version_name"]} APK has unexpected SDK bounds')
    for current in installed:
        device.assert_apk(current)
    with ZipFile(BACKUP) as archive:
        before = {}
        for current in installed:
            package = current["package"]
            before[package] = device.state(package, archive)
            path = args.output / f"before-{package}.json"
            path.write_text(json.dumps({"apk": current, "state": before[package]}, indent=2) + "\n")
        require(before[PACKAGE]["downloads"] == phase1_downloads,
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
