#!/usr/bin/env python3
"""Host-driven restore checks on an explicitly allowed disposable emulator.

Create/start the AVD and install/launch the debug app first. Build and install
the normal and fixture androidTest APKs separately. This driver refuses
physical devices and checks the exact AVD name, installed APK hashes, and a
per-run private marker. The driver never uninstalls, invokes pm clear, or uses
Gradle device tasks.
The guarded fixtures replace the default database/preferences on that disposable
installation; they are not suitable for an existing user installation.

Fixture/fault phases use RestoreFixtureRunner (a bare Application) so startup
cannot consume the journal before a deterministic checkpoint. Verification uses
AndroidJUnitRunner and the actual production App, including attachBaseContext.
The two choice cases and optional final legacy restore use the real settings
dialog, system document picker and production ProcessPhoenix restart outside
target instrumentation. Other nonterminal phases stay alive until the host
sends SIGKILL; their expected instrumentation termination is not counted as a
passing JUnit result.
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
from urllib.parse import unquote, urlsplit
import uuid
import xml.etree.ElementTree as ET
import zipfile


PACKAGE = "org.seventyfiveohmantenna.pvcpipe.debug"
RELEASE_PACKAGE = "org.seventyfiveohmantenna.pvcpipe"
TEST_PACKAGE = PACKAGE + ".test"
FIXTURE_PACKAGE = PACKAGE + ".restorefixture"
TEST = "org.schabi.newpipe.settings.RestoreEmulatorTest#runPhase"
LEGACY_DOWNLOADS = "us.shandian.giga.service.LegacyRestoreDownloadsTest#runPhase"
NORMAL = "androidx.test.runner.AndroidJUnitRunner"
BARE = "org.schabi.newpipe.settings.RestoreFixtureRunner"
CASES = (
    "choice-db", "choice-settings", "staged-db", "reject", "legacy-reject",
    "activation-replace", "activation-wal", "activation-preferences",
    "rollback-main", "rollback-wal", "committed-later",
)


class Driver:
    def __init__(self, args):
        self.args = args
        self.output = args.output.resolve()
        self.output.mkdir(parents=True, exist_ok=False)
        self.nonce = uuid.uuid4().hex
        self.events = (self.output / "events.jsonl").open("x", encoding="utf-8")
        self.active = []
        self.cli_count = 0
        self.journal_present = {}
        self.picker_uris = {}

    def event(self, kind, **fields):
        self.events.write(json.dumps(dict(kind=kind, monotonic=time.monotonic(),
                                         **fields), sort_keys=True) + "\n")
        self.events.flush()

    def adb(self, *args, check=True, data=None):
        result = subprocess.run(["adb", "-s", self.args.serial, *args], input=data,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                timeout=45)
        if check and result.returncode:
            raise RuntimeError(f"ADB failed: {args!r}: {result.stderr.decode(errors='replace')}")
        return result

    def shell(self, *args, check=True, data=None):
        return self.adb("shell", shlex.join(args), check=check, data=data)

    def private(self, path, check=True):
        # exec-out does not propagate a failed remote cat's exit status on this ADB version.
        # Shell v2 without a PTY preserves bytes and reports remote failures separately.
        return self.adb("shell", "-T", shlex.join(["run-as", PACKAGE, "cat", path]), check=check)

    def validate_target(self):
        assert re.fullmatch(r"emulator-\d+", self.args.serial), "Physical devices are refused"
        assert self.args.allow_disposable, "Explicit disposable environment acknowledgement required"
        name = self.adb("emu", "avd", "name").stdout.decode().splitlines()[0].strip()
        assert name == self.args.avd_name, (name, self.args.avd_name)
        assert self.shell("getprop", "ro.kernel.qemu").stdout.strip() == b"1"
        assert self.shell("getprop", "sys.boot_completed").stdout.strip() == b"1"
        versions = {}
        for package, apk in [(PACKAGE, self.args.app_apk), (TEST_PACKAGE, self.args.test_apk),
                             (FIXTURE_PACKAGE, self.args.fixture_apk)]:
            paths = self.shell("pm", "path", package).stdout.decode().splitlines()
            assert len(paths) == 1 and paths[0].startswith("package:"), paths
            installed = self.adb("exec-out", "cat", paths[0][8:]).stdout
            expected = hashlib.sha256(apk.read_bytes()).hexdigest()
            assert hashlib.sha256(installed).hexdigest() == expected, package + " APK mismatch"
            versions[package] = expected
        self.event("target", avd=name, serial=self.args.serial, apk_sha256=versions,
                   sdk=self.shell("getprop", "ro.build.version.sdk").stdout.decode().strip(),
                   fingerprint=self.shell("getprop", "ro.build.fingerprint").stdout.decode().strip())
        self.shell("run-as", PACKAGE, "mkdir", "-p", "files")
        self.shell("run-as", PACKAGE, "tee", "files/restore-emulator-allow", data=self.nonce.encode())

    def start(self, case, phase, bare=True, step=None, occurrence=1):
        runner = BARE if bare else NORMAL
        command = ["am", "instrument", "-w", "-r", "-e", "class", TEST,
                   "-e", "restoreDisposable", "true", "-e", "restoreNonce", self.nonce,
                   "-e", "restoreCase", case, "-e", "restorePhase", phase]
        if step:
            command += ["-e", "restoreStep", step, "-e", "restoreOccurrence", str(occurrence)]
        if self.args.test_storage_budget:
            command += ["-e", "restoreTestStorageBudget", "true"]
        if phase == "verify" and case in self.picker_uris:
            command += ["-e", "restorePickerUri", self.picker_uris[case]]
        command += [(FIXTURE_PACKAGE if bare else TEST_PACKAGE) + "/" + runner]
        log = self.output / f"{case}-{phase}.txt"
        stream = log.open("wb")
        process = subprocess.Popen(["adb", "-s", self.args.serial, "shell", shlex.join(command)],
                                   stdout=stream, stderr=subprocess.STDOUT)
        self.active.append((process, stream))
        self.event("phase-start", case=case, phase=phase, runner=runner, command=command)
        return process, log

    def marker(self, case, phase, process, log):
        path = f"files/restore-emulator-{self.nonce}/{case}/{phase}.json"
        deadline = time.monotonic() + 100
        while time.monotonic() < deadline:
            result = self.private(path, check=False)
            if result.returncode == 0:
                try:
                    value = json.loads(result.stdout)
                except json.JSONDecodeError:
                    time.sleep(0.2)
                    continue
                assert value["nonce"] == self.nonce and value["case"] == case
                (self.output / f"{case}-{phase}.json").write_text(json.dumps(value, indent=2) + "\n")
                self.event("checkpoint", **value)
                return value
            if process.poll() is not None:
                raise AssertionError(f"{case}/{phase} ended without marker:\n{log.read_text()}")
            time.sleep(0.3)
        raise TimeoutError(f"No checkpoint for {case}/{phase}: {log.read_text()}")

    def kill(self, value):
        pid = str(int(value["pid"]))
        command_line = self.private(f"/proc/{pid}/cmdline").stdout.split(b"\0", 1)[0]
        assert command_line == PACKAGE.encode(), command_line
        self.shell("run-as", PACKAGE, "kill", "-9", pid)
        self.await_exit(pid)
        self.event("sigkill", pid=int(pid), command_line=command_line.decode())

    def await_exit(self, pid):
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            result = self.private(f"/proc/{pid}/cmdline", check=False)
            if result.returncode != 0:
                return
            time.sleep(0.25)
        raise AssertionError("Process did not exit: " + str(pid))

    def held(self, case, phase, step=None, occurrence=1):
        process, log = self.start(case, phase, step=step, occurrence=occurrence)
        value = self.marker(case, phase, process, log)
        assert value["state"] == "ready-for-kill"
        if phase == "prepare":
            assert value["mainSha256"] == value["savedMainSha256"]
            assert value["walSha256"] == value["savedWalSha256"]
            assert value["preferenceTag"] == "old"
            self.journal_present[case] = self.private("databases/newpipe.db-journal", check=False).returncode == 0
            self.event("seed-family", case=case, journal_present=self.journal_present[case])
        if phase == "activate":
            assert value["activation"]
            assert value["complete"] == (step == "AFTER_COMMIT")
            assert value["preferenceTag"] == ("new" if step in ("AFTER_PREFERENCES", "AFTER_COMMIT") else "old")
        if phase == "rollback":
            assert value["mainSha256"] == value["savedMainSha256"]
            assert value["preferenceTag"] == "new"
            if case == "rollback-wal":
                assert value["walSha256"] == value["savedWalSha256"]
        self.kill(value)
        process.wait(timeout=15)

    def verify(self, case):
        process, log = self.start(case, "verify", bare=False)
        value = self.marker(case, "verify", process, log)
        process.wait(timeout=45)
        output = log.read_text()
        assert value["state"] == "passed"
        assert "OK (1 test)" in output and "FAILURES" not in output, output
        assert value["productionApp"]
        assert value["application"] == "org.schabi.newpipe.DebugApp"
        self.event("case-pass", case=case)
        print(f"PASS {case}", flush=True)

    def android(self, *args, check=True):
        command = ["android", *map(str, args)]
        result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                timeout=90)
        self.cli_count += 1
        self.output.joinpath(f"android-cli-{self.cli_count:03d}.txt").write_bytes(result.stdout)
        self.event("android-cli", command=command, returncode=result.returncode)
        if check:
            assert result.returncode == 0, result.stdout.decode(errors="replace")
        return result

    def layout(self, case, label):
        for attempt in range(6):
            target = self.output / f"{case}-ui-{label}-{attempt}.json"
            result = self.android("layout", "--device", self.args.serial,
                                  "--flat", "--output", target, check=False)
            if result.returncode == 0:
                return json.loads(target.read_text())
            time.sleep(0.5)
        raise AssertionError("Cannot obtain UI layout: " + label)

    def tap(self, selector):
        self.android("input", "--device", self.args.serial, "tap", selector,
                     "--wait", "20000")

    def restore_with_ui(self, case):
        name = f"{case}-{self.nonce}.zip"
        source = f"files/restore-emulator-{self.nonce}/{case}/source.zip"
        local = self.output / name
        local.write_bytes(self.private(source).stdout)
        include_settings = case != "choice-db"
        uri = self.restore_archive_with_ui(case, local, include_settings)
        with tempfile.TemporaryDirectory(dir=self.output) as scratch:
            database = self.copy_library(PACKAGE, Path(scratch), "restored")
            with closing(sqlite3.connect(database)) as db:
                rows = db.execute("SELECT search FROM search_history ORDER BY id").fetchall()
                assert rows == [("restored",)], rows
        nodes = self.preference_nodes(PACKAGE)
        assert nodes["import_export_data_path"].text == uri
        assert nodes["restore_test_version"].text == ("new" if include_settings else "old")
        if include_settings:
            assert nodes["restore_test_new_only"].get("value") == "true"
            assert "restore_test_old_only" not in nodes
        else:
            assert nodes["restore_test_old_only"].get("value") == "true"
            assert "restore_test_new_only" not in nodes
        self.event("picker-activation", case=case, package=PACKAGE, uri=uri, rows=len(rows))

    def restore_archive_with_ui(self, case, local, include_settings, package=PACKAGE):
        name = local.name
        self.shell("mkdir", "-p", "/sdcard/Download")
        device_zip = "/sdcard/Download/" + name
        self.adb("push", str(local), device_zip)
        transferred = self.shell("sha256sum", device_zip).stdout.decode().split()[0]
        assert transferred == hashlib.sha256(local.read_bytes()).hexdigest()
        # Run outside target instrumentation: Android force-stops an instrumented app when
        # its process dies, which otherwise interferes with ProcessPhoenix's new activity.
        self.start_main_activity(case, package)
        self.layout(case, "main")
        self.tap("desc=Open drawer")
        self.tap("text=/^Settings$/i")
        self.tap("text=/^Backup and restore$/i")
        previous_grants = self.picker_grants(case, package, "before")
        self.tap("text=/^Import database$/i")
        self.layout(case, "picker")
        self.tap("desc=Show roots")
        self.tap("text=/^Downloads$/i,id=android:id/title")
        self.layout(case, "downloads")
        self.tap("text=/^" + re.escape(name) + "$/")
        selected = self.layout(case, "file-selected")
        for window in selected:
            buttons = [node.get("resource-id", "") for node in window.get("content", [])
                       if (node.get("resource-id") or "").endswith(":id/action_menu_select")]
            if buttons:
                self.tap("id=" + buttons[0])
                break
        self.tap("text=/^OK$/i")
        self.layout(case, "restore-choice")
        uri = self.selected_picker_uri(case, package, name, previous_grants)
        prior_preferences = self.preference_nodes(package)
        previous = prior_preferences.get("import_export_data_path")
        assert previous is None or previous.text != uri, (case, uri)
        if case == "legacy-release":
            fixture_note = prior_preferences.get("legacy_fixture_note")
            self.event("legacy-release-before-restore", fixture_note_present=fixture_note is not None,
                       fixture_note=fixture_note.text if fixture_note is not None else None)
        pids = self.shell("pidof", package).stdout.decode().split()
        assert len(pids) == 1, pids
        choice = "Restore with settings" if include_settings else "Restore without settings"
        self.tap("text=/^" + choice + "$/i")
        self.await_exit(pids[0])
        self.await_production_restart(case, int(pids[0]), package)
        self.layout(case, "restarted")
        self.assert_transaction_consumed(package)
        self.picker_uris[case] = uri
        return uri

    def picker_grants(self, case, package, label):
        grants = self.shell("dumpsys", "activity", "permissions").stdout.decode()
        self.output.joinpath(f"{case}-picker-grants-{label}.txt").write_text(grants)
        return set(re.findall(
            r"UriPermission\{\S+ (content://\S+) \[user \d+\]\}\s+"
            r"targetUserId=\d+ sourcePkg=\S+ targetPkg=" + re.escape(package) + r"\s",
            grants,
        ))

    def selected_picker_uri(self, case, package, name, previous_grants):
        granted = self.picker_grants(case, package, "selected") - previous_grants
        documents = {uri for uri in granted if urlsplit(uri).path.startswith("/document/")}
        named = {uri for uri in documents if unquote(urlsplit(uri).path).endswith("/" + name)}
        candidates = named or documents
        assert len(candidates) == 1, (case, name, sorted(documents))
        uri = candidates.pop()
        self.event("picker-document", case=case, package=package, uri=uri)
        return uri

    def assert_transaction_consumed(self, package):
        for path in ("databases/newpipe.db.restore-transaction", "databases/newpipe.db.restore"):
            # Use a successful shell query to distinguish absence from an access failure.
            command = ("run-as", PACKAGE) if package == PACKAGE else ("su", "0")
            location = path if package == PACKAGE else f"/data/user/0/{package}/{path}"
            self.shell(*command, "test", "!", "-e", location)

    def start_main_activity(self, case, package):
        started = self.shell("am", "start", "-n", package + "/org.schabi.newpipe.MainActivity")
        launch = started.stdout.decode(errors="replace")
        assert "Error" not in launch, launch
        self.event("main-start", case=case, package=package, output=launch.strip())

    def normal_test(self, label, test, *arguments):
        result = self.shell("am", "instrument", "-w", "-e", "class", test,
                            *arguments, TEST_PACKAGE + "/" + NORMAL)
        output = result.stdout.decode(errors="replace")
        self.output.joinpath(label + ".txt").write_text(output)
        assert re.search(r"^OK \(1 test\)\s*$", output, flags=re.MULTILINE), output
        self.event("test-pass", label=label, output=output.strip().splitlines()[-1])

    def retained_downloads(self, phase):
        self.normal_test("legacy-downloads-" + phase, LEGACY_DOWNLOADS,
                         "-e", "restoreDisposable", "true", "-e", "restoreNonce", self.nonce,
                         "-e", "restorePhase", phase)

    def download_hashes(self):
        paths = ["databases/downloads.db", "files/pending_downloads/1700000000002",
                 "files/legacy-restore-media/legacy-restore-finished.bin",
                 "files/legacy-restore-media/legacy-restore-pending.bin"]
        return {path: hashlib.sha256(self.private(path).stdout).hexdigest() for path in paths}

    def copy_library(self, package, directory, label):
        database = directory / f"{label}.db"
        database.write_bytes(self.legacy_private(package, "databases/newpipe.db").stdout)
        wal = self.legacy_private(package, "databases/newpipe.db-wal", check=False)
        if wal.returncode == 0:
            database.with_name(database.name + "-wal").write_bytes(wal.stdout)
        return database

    def preference_nodes(self, package):
        preferences_xml = self.legacy_private(package, f"shared_prefs/{package}_preferences.xml")
        return {node.get("name"): node for node in ET.fromstring(preferences_xml.stdout)}

    def verify_legacy_archive(self, archive, package=PACKAGE, picker_uri=None):
        tables = ("subscriptions", "feed_group", "feed_group_subscription_join", "remote_playlists",
                  "streams", "playlists", "playlist_stream_join", "feed", "stream_history",
                  "stream_state", "search_history", "feed_last_updated")
        with tempfile.TemporaryDirectory(dir=self.output) as scratch:
            directory = Path(scratch)
            expected = directory / "archive.db"
            with zipfile.ZipFile(archive) as source:
                expected.write_bytes(source.read("newpipe.db"))
            actual = self.copy_library(package, directory, "restored")
            with closing(sqlite3.connect(expected)) as old, closing(sqlite3.connect(actual)) as restored:
                schema = restored.execute("PRAGMA user_version").fetchone()[0]
                assert schema == old.execute("PRAGMA user_version").fetchone()[0] == 9
                assert restored.execute("PRAGMA integrity_check").fetchall() == [("ok",)]
                assert restored.execute("PRAGMA foreign_key_check").fetchall() == []
                counts = {}
                for table in tables:
                    before = Counter(old.execute(f"SELECT * FROM {table}"))
                    after = Counter(restored.execute(f"SELECT * FROM {table}"))
                    assert before == after, (table, before, after)
                    counts[table] = sum(after.values())
                self.event("legacy-library", package=package, table_rows=counts, schema=schema)
        nodes = self.preference_nodes(package)
        expected_prefs = {
            "last_used_preferences_version": ("int", "10"),
            "minimize_on_exit_key": ("string", "minimize_on_exit_popup_key"),
            "default_download_threads": ("int", "7"),
            "screen_brightness_timestamp_key": ("long", "12345"),
            "playback_speed_key": ("float", "1.25"),
            "enable_watch_history": ("boolean", "false"),
            "legacy_fixture_note": ("string", "synthetic-only"),
        }
        for key, (kind, value) in expected_prefs.items():
            node = nodes[key]
            assert (node.tag, node.attrib.get("value", node.text)) == (kind, value), key
        suggestions = nodes["show_search_suggestions"]
        assert suggestions.tag == "set"
        assert [(child.tag, child.text) for child in suggestions] == [
            ("string", "show_local_search_suggestions")]
        remembered = nodes["import_export_data_path"]
        if picker_uri is None:
            case = "legacy-final" if package == PACKAGE else "legacy-release"
            archive_path = f"files/restore-emulator-{self.nonce}/{case}/source.zip"
            picker_uri = f"file:///data/user/0/{package}/{archive_path}"
        assert remembered.tag == "string" and remembered.text == picker_uri, remembered.text
        self.event("legacy-preferences", package=package,
                   types={key: kind for key, (kind, _) in expected_prefs.items()}
                   | {"show_search_suggestions": "set"})

    def legacy_private(self, package, path, check=True):
        if package == PACKAGE:
            return self.private(path, check=check)
        assert package == RELEASE_PACKAGE
        return self.adb("shell", "-T", shlex.join(
            ["su", "0", "cat", f"/data/user/0/{package}/{path}"]), check=check)

    def legacy(self):
        archive = self.args.legacy_backup.resolve()
        contents = archive.read_bytes()
        digest = hashlib.sha256(contents).hexdigest()
        expected = archive.with_name(archive.name + ".sha256").read_text().split()[0]
        assert digest == expected, (digest, expected)
        self.event("legacy-archive", filename=archive.name, sha256=digest)
        self.retained_downloads("seed")
        before = self.download_hashes()
        picker_uri = None
        if self.args.test_storage_budget:
            case = "legacy-final"
            checkpoint = self.stage_archive(case, "stage-legacy", contents)
            self.start_main_activity(case, PACKAGE)
            self.await_production_restart(case, checkpoint["pid"], PACKAGE)
        else:
            destination = self.output / f"pvcpipe-0.2.8-{self.nonce}.zip"
            destination.write_bytes(contents)
            picker_uri = self.restore_archive_with_ui("legacy-final", destination, True)
        self.verify_legacy_archive(archive, picker_uri=picker_uri)
        after = self.download_hashes()
        assert before == after, (before, after)
        self.event("legacy-retained-downloads", sha256=before)
        self.retained_downloads("verify")
        print("PASS legacy-final", flush=True)

    def stage_archive(self, case, phase, contents):
        path = f"files/restore-emulator-{self.nonce}/{case}"
        self.shell("run-as", PACKAGE, "mkdir", "-p", path)
        self.shell("run-as", PACKAGE, "tee", path + "/source.zip", data=contents)
        assert self.private(path + "/source.zip").stdout == contents
        process, log = self.start(case, phase)
        value = self.marker(case, phase, process, log)
        process.wait(timeout=45)
        assert value["state"] == "staged" and not value["productionApp"]
        assert "OK (1 test)" in log.read_text()
        self.event("legacy-staged-by-test", case=case, reason="Android Files.getFileStore failure")
        return value

    def seed_release(self):
        archive = self.args.legacy_backup.resolve()
        assert self.shell("getprop", "ro.debuggable").stdout.strip() == b"1"
        assert self.shell("su", "0", "id", "-u").stdout.strip() == b"0"
        paths = self.shell("pm", "path", RELEASE_PACKAGE).stdout.decode().splitlines()
        assert len(paths) == 1 and paths[0].startswith("package:"), paths
        installed = self.adb("exec-out", "cat", paths[0][8:]).stdout
        expected = hashlib.sha256(self.args.release_apk.read_bytes()).hexdigest()
        assert hashlib.sha256(installed).hexdigest() == expected
        self.event("legacy-release-apk", package=RELEASE_PACKAGE, sha256=expected)
        picker_uri = None
        if self.args.test_storage_budget:
            original_downloads = self.download_hashes()
            self.seed_release_from_staged_archive(archive.read_bytes())
            assert self.download_hashes() == original_downloads
            self.verify_legacy_archive(archive)
        else:
            destination = self.output / f"pvcpipe-release-0.2.8-{self.nonce}.zip"
            destination.write_bytes(archive.read_bytes())
            picker_uri = self.restore_archive_with_ui("legacy-release", destination, True, RELEASE_PACKAGE)
        self.verify_legacy_archive(archive, RELEASE_PACKAGE, picker_uri=picker_uri)
        print("PASS legacy-release", flush=True)

    def seed_release_from_staged_archive(self, contents):
        # Both packages are verified installations on the already guarded userdebug AVD.
        # Production release startup consumes the transaction. Only the fixture stages it.
        case = "legacy-release"
        self.stage_archive(case, "stage-release", contents)
        for package in (PACKAGE, RELEASE_PACKAGE):
            self.shell("am", "force-stop", package)
            assert not self.shell("pidof", package, check=False).stdout.strip()

        debug_root = f"/data/user/0/{PACKAGE}"
        release_root = f"/data/user/0/{RELEASE_PACKAGE}"
        path = f"files/restore-emulator-{self.nonce}/{case}"
        pending = "databases/newpipe.db.restore-transaction"
        source = f"{debug_root}/{pending}"
        destination = f"{release_root}/{pending}"
        temporary = f"{release_root}/databases/backup-transaction-{self.nonce}"
        release_fixture = f"{release_root}/files/restore-emulator-{self.nonce}"

        owner = self.shell("su", "0", "stat", "-c", "%u:%g", release_root).stdout.decode().strip()
        assert re.fullmatch(r"\d+:\d+", owner) and all(int(uid) >= 10000 for uid in owner.split(":"))
        label = self.shell("su", "0", "ls", "-Zd", release_root).stdout.decode().split()[0]
        assert re.fullmatch(r"u:object_r:app_data_file:s0(?::c\d+(?:,c\d+)*)?", label), label
        for path_to_create in (f"{release_root}/databases", f"{release_root}/files"):
            if self.shell("su", "0", "test", "-d", path_to_create, check=False).returncode:
                self.shell("su", "0", "mkdir", "-m", "700", path_to_create)
                self.shell("su", "0", "chown", owner, path_to_create)
                self.shell("su", "0", "chcon", label, path_to_create)
        for path_to_create in (destination, temporary, release_fixture):
            assert self.shell("su", "0", "test", "!", "-e", path_to_create).returncode == 0
        assert self.shell("su", "0", "test", "!", "-e", f"{release_root}/databases/newpipe.db.restore").returncode == 0
        expected_files = ("database", "intent", "request")
        assert sorted(self.shell("su", "0", "ls", "-A", source).stdout.decode().split()) == list(expected_files)
        hashes = {name: hashlib.sha256(self.private(f"{pending}/{name}").stdout).hexdigest()
                  for name in expected_files}

        self.shell("su", "0", "mkdir", "-p", f"{release_root}/{path}")
        self.shell("su", "0", "cp", f"{debug_root}/{path}/source.zip", f"{release_root}/{path}/source.zip")
        self.shell("su", "0", "chown", "-R", owner, release_fixture)
        self.shell("su", "0", "chcon", "-R", label, release_fixture)
        assert self.legacy_private(RELEASE_PACKAGE, path + "/source.zip").stdout == contents
        self.shell("su", "0", "mv", source, temporary)
        self.shell("su", "0", "chown", "-R", owner, temporary)
        self.shell("su", "0", "chcon", "-R", label, temporary)
        self.shell("su", "0", "mv", temporary, destination)
        for name, digest in hashes.items():
            restored = self.legacy_private(RELEASE_PACKAGE, f"{pending}/{name}").stdout
            assert hashlib.sha256(restored).hexdigest() == digest
        self.shell("sync")
        self.event("legacy-release-private-seed", transaction_sha256=hashes)
        self.start_main_activity(case, RELEASE_PACKAGE)
        self.await_production_restart(case, None, RELEASE_PACKAGE)

    def await_production_restart(self, case, old_pid, package):
        deadline = time.monotonic() + 75
        while time.monotonic() < deadline:
            pids = self.shell("pidof", package, check=False).stdout.decode().split()
            activities = self.shell("dumpsys", "activity", "activities").stdout.decode()
            resumed = [line.strip() for line in activities.splitlines()
                       if ("mResumedActivity" in line or "topResumedActivity" in line)
                       and package + "/" in line
                       and "org.schabi.newpipe.MainActivity" in line]
            if pids and str(old_pid) not in pids and resumed:
                kind = "production-startup" if old_pid is None else "production-restart"
                self.event(kind, case=case, package=package, old_pid=old_pid,
                           new_pids=[int(pid) for pid in pids], resumed=resumed)
                return
            time.sleep(0.3)
        raise AssertionError("Production restart did not launch a new MainActivity process")

    def run(self):
        self.validate_target()
        passed = []
        try:
            for case in self.args.cases:
                self.held(case, "prepare")
                if case.startswith("choice-"):
                    self.restore_with_ui(case)
                elif case.startswith("activation-"):
                    step, count = {"activation-replace": ("AFTER_REPLACE", 1),
                                   "activation-wal": ("AFTER_REMOVE_SIDECAR", 2),
                                   "activation-preferences": ("AFTER_PREFERENCES", 1)}[case]
                    self.held(case, "activate", step, count)
                elif case.startswith("rollback-"):
                    self.held(case, "activate", "AFTER_PREFERENCES")
                    occurrence = 1 if case == "rollback-main" else 2 + int(self.journal_present[case])
                    self.held(case, "rollback", "AFTER_REPLACE", occurrence)
                elif case == "committed-later":
                    self.held(case, "activate", "AFTER_COMMIT")
                    self.held(case, "later")
                self.verify(case)
                passed.append(case)
            if self.args.legacy_backup:
                self.legacy()
                passed.append("legacy-final")
            if self.args.release_apk:
                self.seed_release()
                passed.append("legacy-release")
        finally:
            for process, stream in self.active:
                if process.poll() is None:
                    process.terminate()  # Stop the host client, not an arbitrary Android process.
                    process.wait(timeout=10)
                stream.close()
            expected = list(self.args.cases)
            if self.args.legacy_backup:
                expected.append("legacy-final")
            if self.args.release_apk:
                expected.append("legacy-release")
            summary = dict(nonce=self.nonce, serial=self.args.serial, avd=self.args.avd_name,
                           passed=passed, expected=expected,
                           test_storage_budget=self.args.test_storage_budget)
            self.output.joinpath("summary.json").write_text(json.dumps(summary, indent=2) + "\n")
            self.events.close()
        assert passed == expected


def main():
    if not __debug__:
        raise SystemExit("Run without Python optimization so target and evidence checks remain enabled")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd-name", required=True)
    parser.add_argument("--allow-disposable", action="store_true")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--app-apk", type=Path, default=Path("app/build/outputs/apk/debug/app-debug.apk"))
    parser.add_argument("--test-apk", type=Path, default=Path("app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"))
    parser.add_argument("--fixture-apk", type=Path, required=True)
    parser.add_argument("--cases", nargs="+", choices=CASES, default=CASES)
    parser.add_argument("--test-storage-budget", action="store_true",
                        help="Stage file-URI fixtures with test-only usable-space injection")
    parser.add_argument("--legacy-backup", type=Path,
                        help="Finish by seeding retained downloads and restoring the frozen 0.2.8 ZIP")
    parser.add_argument("--release-apk", type=Path,
                        help="Also seed the matching installed 0.2.8 release on a userdebug AVD")
    args = parser.parse_args()
    if args.release_apk and not args.legacy_backup:
        parser.error("--release-apk requires --legacy-backup")
    if args.test_storage_budget and any(case.startswith("choice-") for case in args.cases):
        parser.error("--test-storage-budget requires non-UI cases")
    Driver(args).run()


if __name__ == "__main__":
    main()
