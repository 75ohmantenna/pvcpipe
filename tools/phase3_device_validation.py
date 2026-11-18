#!/usr/bin/env python3
"""Exercise Phase 3 upgrades, picker restores and rollback on a new disposable clone.

Start the clone with phase3_clone.sh. Stage values are checked against the
installed signed APKs and the retained Phase 1 fixtures. No Gradle connected
task, package removal or data clear is used.
"""

import argparse
from contextlib import closing
import json
from pathlib import Path
import re
import shlex
import sqlite3
import subprocess
import time
from xml.etree import ElementTree
from zipfile import BadZipFile, ZipFile

from phase2_upgrade_validation import (
    BACKUP, BASELINE, CANDIDATE, CERTIFICATES, PREFERENCE_TYPES, ROOT, TABLES,
    Device, apk_identity, execute, require, sha256, typed_preference,
)
from restore_emulator_validation import (
    BARE, Driver, FIXTURE_PACKAGE, NORMAL, PACKAGE, RELEASE_PACKAGE, TEST_PACKAGE,
)

PORTS = {34: "emulator-5588", 37: "emulator-5590"}
SERIALIZED_BACKUP = BACKUP.parent.parent / "v0.19.0/backup.zip"
PHASE3 = ("0.3.1", 1000301)
ROLLBACK = ("0.3.2", 1000302)
CAPTURE = "pvc_diagnostic_log_capture_opt_in_v1"
RESOLUTION = "default_resolution"
EXCLUDED = {
    CAPTURE, "player_service_security", "mission_file_grants",
    "recaptcha_cookies", "recaptcha_cookies_key", "captcha_cookies",
    "internal_start_token", "pvc_settings_debug_logcat_dumper_key",
    "pvc_odysee_visitor_token_key", "odysee_visitor_credentials",
}
MIGRATION = "org.schabi.newpipe.settings.Phase3SettingsDeviceTest#migration"
ACRA_SMOKE = "org.schabi.newpipe.settings.Phase3SettingsDeviceTest#enqueueSyntheticCrashReport"
REPORT = "org.schabi.newpipe.error.ReportingActionsTest"
LOCAL_CREDENTIALS = {
    "captcha_cookies": ("recaptcha_cookies_key", "phase3_cookie=synthetic-destination"),
    "odysee_visitor_credentials": ("pvc_odysee_visitor_token_key", "synthetic-phase3-visitor"),
}
LOCAL_FILES = ("player_service_security.xml", "mission_file_grants.xml")


class Clone(Device):
    def __init__(self, api, run_id):
        self.api = api
        self.serial = PORTS[api]
        self.name = f"pvcpipe_phase3_api{api}_{run_id}"
        directory = ROOT / f".gradle/phase3-evidence/clone-{run_id}-api{api}"
        require((directory / f"{self.name}.avd/config.ini").is_file(),
                "Expected a fresh local clone created by phase3_clone.sh")
        require((directory / "boot-ready.txt").is_file(), "Clone has no verified boot marker")


class Journey(Driver):
    """Reuse the verified picker, ProcessPhoenix and document grant flow."""

    def __init__(self, args, clone):
        args.serial = clone.serial
        args.test_storage_budget = False
        super().__init__(args)
        self.clone = clone

    def install_tests(self):
        for package, apk in ((TEST_PACKAGE, self.args.test_apk),
                             (FIXTURE_PACKAGE, self.args.fixture_apk)):
            self.clone.guard()
            manifest = execute(self.args.build_tools / "aapt", "dump", "badging", apk).stdout
            require(manifest.startswith(f"package: name='{package}' ".encode()),
                    f"Unexpected instrumentation package in {apk}")
            certs = execute(self.args.build_tools / "apksigner", "verify",
                            "--print-certs", apk).stdout.decode()
            digest = re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})", certs)
            require(digest == [CERTIFICATES[PACKAGE]], "Instrumentation signer differs from debug app")
            self.clone.install(apk, {"package": package, "apk_sha256": sha256(apk.read_bytes())})
        self.shell("run-as", PACKAGE, "mkdir", "-p", "files")
        self.shell("run-as", PACKAGE, "tee", "files/restore-emulator-allow", data=self.nonce.encode())

    def seed_local_settings(self):
        self.clone.guard()
        self.clone.shell("am", "force-stop", PACKAGE)
        prefs = f"shared_prefs/{PACKAGE}_preferences.xml"
        root = ElementTree.fromstring(self.private(prefs).stdout)
        for key, value in LOCAL_CREDENTIALS.values():
            require(all(node.get("name") != key for node in root),
                    f"Disposable baseline already contains {key}")
            ElementTree.SubElement(root, "string", name=key).text = value
        self.shell("run-as", PACKAGE, "tee", prefs,
                   data=ElementTree.tostring(root, encoding="utf-8", xml_declaration=True))
        for name, key in zip(LOCAL_FILES, ("internal_start_token", "phase3-synthetic-file-grant")):
            location = "shared_prefs/" + name
            result = self.private(location, check=False)
            if result.returncode == 0:
                continue
            root = ElementTree.Element("map")
            ElementTree.SubElement(root, "string", name=key).text = self.nonce
            self.shell("run-as", PACKAGE, "tee", location,
                       data=ElementTree.tostring(root, encoding="utf-8", xml_declaration=True))
        self.local_hashes = {name: sha256(self.private("shared_prefs/" + name).stdout)
                             for name in LOCAL_FILES}
        self.event("local-test-fixtures", sha256=self.local_hashes)

    def verify_local_settings(self, label):
        nodes = self.preference_nodes(PACKAGE)
        for preference_file, (key, value) in LOCAL_CREDENTIALS.items():
            require(key not in nodes, f"{key} remained in portable projection")
            private = self.private(f"shared_prefs/{preference_file}.xml").stdout
            credential = ElementTree.fromstring(private).find(f"./string[@name='{key}']")
            require(credential is not None and credential.text == value,
                    f"Private credential changed: {key}")
        for name, digest in self.local_hashes.items():
            require(sha256(self.private("shared_prefs/" + name).stdout) == digest,
                    f"Local preference file changed: {name}")
        self.event("private-settings-preserved", check=label,
                   files=[*self.local_hashes, *LOCAL_CREDENTIALS])

    def migration_checkpoint(self):
        self.clone.guard()
        pref_path = f"shared_prefs/{PACKAGE}_preferences.xml"
        before = self.private(pref_path).stdout
        args = ("-e", "class", MIGRATION, "-e", "restoreDisposable", "true",
                "-e", "restoreNonce", self.nonce)
        command = ("am", "instrument", "-w", "-r", *args, "-e", "phase3Phase", "stage",
                   FIXTURE_PACKAGE + "/" + BARE)
        log = self.output / "migration-stage.txt"
        with log.open("wb") as stream:
            process = subprocess.Popen(["adb", "-s", self.clone.serial, "shell", shlex.join(command)],
                                       stdout=stream, stderr=subprocess.STDOUT)
            try:
                marker = self.marker("migration", "stage", process, log)
                staged = self.private("files/settings.preferences_pb").stdout
                require(len(staged) == marker["stagedBytes"] and b"staged/legacy_fixture_note" in staged,
                        "Migration did not stage the typed legacy values")
                require(self.private(pref_path).stdout == before, "Legacy projection changed before publication")
                self.kill(marker)
                process.wait(timeout=15)
            finally:
                if process.poll() is None:
                    process.terminate()
                    process.wait(timeout=10)
        self.start_main_activity("migration-resume", PACKAGE)
        self.await_production_restart("migration-resume", int(marker["pid"]), PACKAGE)
        self.verify_migration_replay(sha256(staged))

    def verify_migration_replay(self, staged_sha256=None):
        deadline = time.monotonic() + 90
        while time.monotonic() < deadline:
            active = self.private("files/settings.preferences_pb").stdout
            published = b"active/legacy_fixture_note" in active
            subsequent_write = b"staged/" in active or b"\x0a\x07pending" in active
            self.event("verify-generation", active=published, pending=subsequent_write,
                       sha256=sha256(active))
            if published and not subsequent_write:
                break
            time.sleep(2)
        else:
            raise RuntimeError("Cold startup did not settle the staged migration")
        self.normal_test("migration-verify", MIGRATION, "-e", "restoreDisposable", "true",
                         "-e", "restoreNonce", self.nonce, "-e", "phase3Phase", "verify")
        self.event("migration-replayed", staged_sha256=staged_sha256, active_sha256=sha256(active))

    def restore_checkpoints(self):
        self.clone.guard()
        for case, step in (("settings-staged", "AFTER_SETTINGS_STAGE"),
                           ("activation-preferences", "AFTER_PREFERENCES"),
                           ("committed-later", "AFTER_COMMIT")):
            self.held(case, "prepare")
            if case == "settings-staged":
                process, log = self.start(case, "activate", step=step)
                marker = self.marker(case, "activate", process, log)
                require(marker["state"] == "ready-for-kill" and not marker["activation"]
                        and marker["preferenceTag"] == "old"
                        and marker["mainSha256"] == marker["savedMainSha256"],
                        "Staged restore changed the live pair before activation")
                self.kill(marker)
                process.wait(timeout=15)
            else:
                self.held(case, "activate", step)
            if case == "committed-later":
                self.held(case, "later")
            self.verify(case)

    def acra_helper(self):
        self.clone.guard()
        self.clone.shell("am", "force-stop", PACKAGE)
        not_before = float(self.clone.shell("date", "+%s").stdout)
        self.normal_test("acra-helper-enqueue", ACRA_SMOKE, "-e", "restoreDisposable", "true",
                         "-e", "restoreNonce", self.nonce)
        scheduled = self.clone.shell("cmd", "jobscheduler", "run", "-f", "-u", "0", PACKAGE, "0",
                                     check=False)
        self.output.joinpath("acra-helper-job.txt").write_bytes(scheduled.stdout + scheduled.stderr)
        deadline = time.monotonic() + 40
        process_name = re.escape(PACKAGE + ":acra")
        pattern = re.compile(r"^\s*(\d+\.\d+).*am_proc_start\s*:\s*\[0,\d+,\d+,"
                             + process_name + r",[^\n]*JobSenderService[^\n]*$", re.MULTILINE)
        while time.monotonic() < deadline:
            events = self.clone.adb("logcat", "-b", "events", "-d", "-v", "epoch",
                                    "-s", "am_proc_start:I").stdout.decode()
            startup = [match for match in pattern.finditer(events)
                       if float(match[1]) >= not_before]
            if startup:
                self.output.joinpath("acra-helper-process.txt").write_text(startup[-1][0] + "\n")
                self.event("acra-helper-started", process=PACKAGE + ":acra",
                           process_started_epoch=float(startup[-1][1]))
                return
            time.sleep(1)
        raise AssertionError("No ACRA sender-service process start after the synthetic report")

    def capture_opt_in(self):
        self.clone.guard()
        self.find_setting("capture", "dumper", "Logcat dumper")
        self.tap("text=/^Logcat dumper$/")
        self.await_preference(CAPTURE, "true")
        self.event("local-opt-in-edited", key=CAPTURE, value=True)

    def report_checks(self):
        self.clone.guard()
        tests = [f"{REPORT}#{method}" for method in
                 ("uncheckedShareUsesCurrentJsonAndHasNoAttachmentOrUriGrant",
                  "copyUsesCurrentMarkdownAndNeverAttachesSelectedLog",
                  "recreationResetsLogSelection", "newReportResetsLogSelectionAndUsesNewReportData")]
        tests.append("org.schabi.newpipe.error.ErrorReportTest"
                     "#acraSenderCreatesANewTimestampRatherThanUsingOriginalCrashDate")
        result = self.clone.shell("am", "instrument", "-w", "-r", "-e", "class", ",".join(tests),
                                  TEST_PACKAGE + "/" + NORMAL, timeout=540)
        output = result.stdout.decode(errors="replace")
        self.output.joinpath("report-consent.txt").write_text(output)
        require(re.search(rf"^OK \({len(tests)} tests\)\s*$", output, re.MULTILINE)
                and output.count("INSTRUMENTATION_STATUS_CODE: 0") == len(tests),
                "Per-report consent tests did not pass")
        self.event("test-pass", label="report-consent", tests=tests)

    def open_settings(self, case):
        self.clone.guard()
        self.clone.shell("am", "force-stop", PACKAGE)
        self.start_main_activity(case, PACKAGE)
        self.tap("desc=Open drawer")
        self.tap("text=/^Settings$/i")

    @staticmethod
    def nodes(layout):
        return [node for window in layout for node in window.get("content", [])]

    def tap(self, selector):
        selectors = {"id": "resource-id", "desc": "content-desc", "text": "text"}
        predicates = []
        for clause in selector.split(","):
            field, value = clause.split("=", 1)
            if value.startswith("/"):
                pattern, flags = value[1:].rsplit("/", 1)
                pattern = re.compile(pattern, re.IGNORECASE if flags == "i" else 0)
            else:
                pattern = re.compile(re.escape(value) + "$")
            predicates.append((selectors[field], pattern))
        deadline = time.monotonic() + 60
        scrolls = 0
        while time.monotonic() < deadline:
            path = self.output / f"tap-{self.cli_count:03d}.json"
            result = self.android("layout", "--device", self.args.serial, "--flat",
                                  "--output", path, check=False)
            if result.returncode == 0:
                windows = json.loads(path.read_text())
                active = [window for window in windows if window.get("active") or window.get("focused")]
                matches = [node for node in self.nodes(active or windows)
                           if all(pattern.match(node.get(field) or "") for field, pattern in predicates)
                           and not node.get("hidden", False) and not node.get("off-screen", False)]
                if len(matches) == 1:
                    center = re.findall(r"\d+", matches[0]["center"])
                    self.clone.shell("input", "tap", *center)
                    self.event("ui-tap", selector=selector, center=center)
                    return
                if not matches and selector.startswith("text=/^") and "\\.zip$/" in selector:
                    lists = [node for node in self.nodes(active)
                             if (node.get("resource-id") or "").endswith("documentsui:id/dir_list")]
                    if len(lists) == 1 and scrolls < 4:
                        left, top, right, bottom = map(int, re.findall(r"-?\d+", lists[0]["bounds"]))
                        center = str((left + right) // 2)
                        height = bottom - top
                        self.clone.shell("input", "swipe", center, str(top + 4 * height // 5),
                                         center, str(top + height // 3), "700")
                        self.event("picker-scroll", selector=selector, bounds=lists[0]["bounds"])
                        scrolls += 1
            time.sleep(1)
        raise RuntimeError(f"No unique visible UI node matched {selector}")

    def find_setting(self, case, query, result):
        self.open_settings(case)
        self.tap("id=" + PACKAGE + ":id/action_search")
        search = self.nodes(self.layout(case, "search"))
        fields = [node for node in search if node.get("class") == "android.widget.EditText"]
        require(len(fields) == 1, "Settings query field is missing or ambiguous")
        if "FOCUSED" not in fields[0].get("state", []):
            center = re.findall(r"\d+", fields[0]["center"])
            self.clone.shell("input", "tap", *center)
            search = self.nodes(self.layout(case, "search-focused"))
            require(any("FOCUSED" in node.get("state", []) and
                        node.get("class") == "android.widget.EditText" for node in search),
                    "Settings query did not receive focus")
        typed = query.replace("%s", " ")
        if self.clone.api >= 37:
            self.android("input", "--device", self.args.serial, "text", typed,
                         "class=android.widget.EditText,focused=true", "--wait", "20000")
        else:
            # A burst of injected key events can outpace Compose text updates on an emulated CPU.
            for character in typed:
                self.clone.shell("input", "text", "%s" if character == " " else character)
                time.sleep(0.25)
        for attempt in range(4):
            label = "results" if attempt == 0 else f"results-settled-{attempt}"
            results = self.nodes(self.layout(case, label))
            if any(node.get("text") == typed and node.get("class") == "android.widget.EditText"
                   for node in results):
                break
            time.sleep(1)
        else:
            raise RuntimeError(f"Search input did not contain the full query {typed!r}")
        self.tap("text=/^" + re.escape(result) + "$/")

    def require_exact_highlight(self, case, title):
        path = self.output / f"{case}-full-target-layout.json"
        self.android("layout", "--device", self.args.serial, "--flat", "--full", "--output", path)
        nodes = self.nodes(json.loads(path.read_text()))
        target = next(node for node in nodes if node.get("text") == title)
        x, target_top, _, target_bottom = map(int, re.findall(r"-?\d+", target["bounds"]))
        icons = [node for node in nodes if (node.get("resource-id") or "").endswith(":id/icon")
                 and not node.get("hidden", False) and not node.get("off-screen", False)]
        for icon in icons:
            left, top, right, bottom = map(int, re.findall(r"-?\d+", icon["bounds"]))
            if left < right <= x and top <= target_bottom and target_top <= bottom:
                return
        raise AssertionError(f"Exact target {title!r} has no visible row marker")

    def search(self):
        self.clone.guard()
        case = "settings-search"
        scale = self.clone.shell("settings", "get", "system", "font_scale").stdout.decode().strip()
        try:
            self.clone.shell("cmd", "locale", "set-app-locales", PACKAGE,
                             "--user", "0", "--locales", "tr-TR")
            active_locale = self.clone.shell(
                "cmd", "locale", "get-app-locales", PACKAGE, "--user", "0").stdout.decode()
            require("tr-TR" in active_locale, active_locale)
            self.clone.shell("settings", "put", "system", "font_scale", "2.0")
            require(self.clone.shell("settings", "get", "system", "font_scale").stdout.strip() == b"2.0",
                    "Large-font configuration was not applied")
            self.find_setting(case, "VIDEO%sQUALITY", "Default resolution")
            routed = self.nodes(self.layout(case, "routed"))
            require(any(node.get("text") == "Video and audio" for node in routed)
                    and any(node.get("text") == "Default resolution" for node in routed),
                    "Exact preference destination did not become visible")
            self.require_exact_highlight(case, "Default resolution")
            self.clone.shell("input", "keyevent", "KEYCODE_BACK")
            returned = self.nodes(self.layout(case, "returned"))
            require(any(node.get("text") == "VIDEO QUALITY" for node in returned)
                    and any(node.get("text") == "Default resolution" for node in returned),
                    "Going back lost the search query or matching result")
            self.event("settings-search-pass", locale=active_locale.strip(), font_scale=2.0,
                       query="VIDEO QUALITY", target="Default resolution")
        finally:
            self.clone.guard()
            self.clone.shell("cmd", "locale", "set-app-locales", PACKAGE, "--user", "0")
            if scale == "null":
                self.clone.shell("settings", "delete", "system", "font_scale")
            else:
                self.clone.shell("settings", "put", "system", "font_scale", scale)

    def edit_resolution(self, label, resolution, previously_selected=None):
        self.open_settings(label)
        self.tap("text=/^Video and audio$/")
        self.tap("text=/^Default resolution$/")
        if previously_selected is not None:
            choices = self.nodes(self.layout(label, "legacy-dialog"))
            require(any(node.get("text") == previously_selected
                        and {"CHECKED", "SELECTED"}.intersection(node.get("state", []))
                        for node in choices),
                    "Rollback dialog did not display the candidate's selected value")
        self.tap("text=/^" + re.escape(resolution) + "$/")
        self.verify_resolution(resolution)
        self.event("portable-setting-edited", label=label, key=RESOLUTION, value=resolution)

    def verify_resolution(self, resolution):
        self.await_preference(RESOLUTION, resolution)
        # The unique active key and serialized value occur together in the preferences map.
        active_record = ("active/" + RESOLUTION).encode() + b"\x12" + bytes([len(resolution) + 2])
        active_record += b"\x2a" + bytes([len(resolution)]) + resolution.encode()
        require(active_record in self.private("files/settings.preferences_pb").stdout,
                f"Active DataStore generation lacks {RESOLUTION}={resolution}")

    def await_preference(self, key, value):
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            node = self.preference_nodes(PACKAGE).get(key)
            if node is not None and node.attrib.get("value", node.text) == value:
                return
            time.sleep(0.25)
        raise AssertionError(f"Preference {key} never reached {value!r}")

    def export(self):
        self.clone.guard()
        case = "phase3-export"
        self.open_settings(case)
        self.tap("text=/^Backup and restore$/i")
        notice = json.dumps(self.layout(case, "notice"))
        for term in ("reCAPTCHA", "Odysee visitor tokens", "playback credentials", "download file grants",
                     "diagnostic log consent"):
            require(term in notice, f"Backup notice lacks {term}")
        self.tap("text=/^Export database$/i")
        self.layout(case, "create-document")
        self.tap("desc=Show roots")
        self.tap("text=/^Downloads$/i,id=android:id/title")
        filenames = [node.get("text", "") for node in self.nodes(self.layout(case, "save"))
                     if node.get("class") == "android.widget.EditText"]
        require(len(filenames) == 1 and re.fullmatch(r"PVCPipe-data-\d{8}_\d{6}\.zip", filenames[0]),
                f"Unexpected suggested export filename: {filenames}")
        name = filenames[0]
        location = "/sdcard/Download/" + name
        self.tap("text=/^Save$/i")
        archive = self.output / name
        deadline = time.monotonic() + 40
        while time.monotonic() < deadline:
            export = self.clone.shell("cat", location, check=False)
            if export.returncode == 0:
                archive.write_bytes(export.stdout)
                if export.stdout.startswith(b"PK"):
                    try:
                        with ZipFile(archive) as snapshot:
                            require(snapshot.testzip() is None, "Export failed ZIP CRC")
                            preferences = json.loads(snapshot.read("preferences.json"))
                            break
                    except (OSError, ValueError, BadZipFile):
                        pass
            time.sleep(0.5)
        else:
            raise AssertionError("Document picker did not create the expected archive")
        require(not (preferences.keys() & EXCLUDED), "Export contains a local-only setting")
        require(preferences.get("legacy_fixture_note") == "synthetic-only",
                "Export dropped an unknown legacy value")
        self.event("production-archive", sha256=sha256(archive.read_bytes()),
                   preference_count=len(preferences), excluded=sorted(EXCLUDED))
        return archive

    def archive_with_local_keys(self, archive):
        control = self.output / "phase3-archive-with-local-keys.zip"
        with ZipFile(archive) as source, ZipFile(control, "w") as target:
            for name in source.namelist():
                contents = source.read(name)
                if name == "preferences.json":
                    prefs = json.loads(contents)
                    prefs.update({key: "untrusted-archive-sentinel" for key in EXCLUDED})
                    prefs[CAPTURE] = False
                    contents = json.dumps(prefs).encode()
                target.writestr(name, contents)
        return control

    def restore(self, case, source, include_settings):
        self.clone.guard()
        self.await_preference(CAPTURE, "true")
        self.verify_local_settings(f"{case}-before")
        archive = self.output / f"{case}-{self.nonce}.zip"
        archive.write_bytes(source.read_bytes())
        uri = self.restore_archive_with_ui(case, archive, include_settings)
        self.await_preference(CAPTURE, "true")
        self.verify_local_settings(case)
        self.event("picker-restore-pass", case=case, uri=uri, settings=include_settings,
                   archive_sha256=sha256(archive.read_bytes()))

    def serialized_picker(self):
        digest = sha256(SERIALIZED_BACKUP.read_bytes())
        require(digest == SERIALIZED_BACKUP.with_suffix(".zip.sha256").read_text().split()[0],
                "Serialized restore fixture digest differs from its manifest")
        self.restore("frozen-serialized", SERIALIZED_BACKUP, True)
        self.clone.shell("am", "force-stop", PACKAGE)
        with closing(sqlite3.connect(self.copy_library(PACKAGE, self.output, "serialized"))) as database:
            require(database.execute("PRAGMA user_version").fetchone() == (9,), "Wrong migrated schema")
            require(database.execute("PRAGMA integrity_check").fetchall() == [("ok",)],
                    "Migrated archive integrity failed")
            require(database.execute("PRAGMA foreign_key_check").fetchall() == [],
                    "Migrated archive foreign keys failed")
            rows = database.execute(
                "SELECT playlist_id,join_index,stream_id FROM playlist_stream_join ORDER BY join_index"
            ).fetchall()
            require(rows == [(31, 0, 21), (31, 1, 22), (31, 2, 21)],
                    "Serialized archive changed ordered library occurrences")
        self.await_preference("legacy_fixture_note", "synthetic intermediate")
        self.await_preference("last_used_preferences_version", "10")

    def release_picker(self, source):
        case = "phase3-release-full"
        archive = self.output / f"{case}-{self.nonce}.zip"
        archive.write_bytes(source.read_bytes())
        uri = self.restore_archive_with_ui(case, archive, True, RELEASE_PACKAGE)
        nodes = self.preference_nodes(RELEASE_PACKAGE)
        require(nodes[RESOLUTION].text == "480p", "Release did not activate the imported edit")
        require(nodes["import_export_data_path"].text == uri, "Release did not retain the picker URI")
        self.event("picker-restore-pass", case=case, uri=uri, settings=True,
                   archive_sha256=sha256(archive.read_bytes()))

    def snapshot(self, package, label):
        self.clone.guard()
        self.clone.shell("am", "force-stop", package)
        with closing(sqlite3.connect(self.copy_library(package, self.output, label))) as database:
            require(database.execute("PRAGMA integrity_check").fetchall() == [("ok",)],
                    "Library integrity failed")
            require(database.execute("PRAGMA foreign_key_check").fetchall() == [],
                    "Library foreign keys failed")
            schema = database.execute("PRAGMA user_version").fetchone()[0]
            require(schema == 9, f"Unexpected Room schema {schema}")
            rows = {table: [list(row) for row in
                            database.execute(f"SELECT * FROM {table} ORDER BY rowid")]
                    for table in TABLES}
        nodes = self.preference_nodes(package)
        prefs = {name: typed_preference(nodes[name], kind)
                 for name, kind in PREFERENCE_TYPES.items()}
        if RESOLUTION in nodes:
            prefs[RESOLUTION] = typed_preference(nodes[RESOLUTION], "string")
        state = dict(schema=schema, rows=rows, preferences=prefs)
        if package == PACKAGE:
            state["downloads"] = self.download_hashes()
        (self.output / f"{label}.json").write_text(json.dumps(state, indent=2) + "\n")
        return state

    def install_stage(self, label, apks, version, installed=None, before_launch=None):
        packages = (RELEASE_PACKAGE, PACKAGE)
        identities = [apk_identity(self.args.build_tools, apk, package)
                      for package, apk in zip(packages, apks)]
        for identity in identities:
            require((identity["version_name"], identity["version_code"]) == version,
                    f"Unexpected {label} APK version")
            require(identity["target_sdk"] == 37 and
                    identity["min_sdk"] == (26 if version == BASELINE else 34),
                    f"Unexpected SDK bounds for {label} APK")
            package = identity["package"]
            self.clone.assert_apk(installed[package] if installed is not None else identity)
        for apk, identity in zip(apks, identities):
            package = identity["package"]
            launch = None
            if installed is not None:
                self.clone.install(apk, identity)
                if before_launch is not None and package == PACKAGE:
                    before_launch()
                launch = self.clone.launch(package)
            self.event("stage-apk", stage=label, apk=identity, launch=launch)
        return {identity["package"]: identity for identity in identities}

    def close(self):
        try:
            for process, stream in self.active:
                if process.poll() is None:
                    process.terminate()
                    process.wait(timeout=10)
                stream.close()
        finally:
            self.events.close()


def verify_baseline(journey, target, completed):
    args, clone = journey.args, journey.clone
    require(sha256(BACKUP.read_bytes()) == BACKUP.with_suffix(".zip.sha256").read_text().split()[0],
            "Frozen archive digest differs from its manifest")
    if args.resume_phase2:
        retained = json.loads(args.resume_phase2.read_text())
        require(retained["target"] == target, "Baseline evidence refers to another guest")
        original = retained["state"]
        phase2 = journey.install_stage("phase2-reconfirmed", args.phase2, CANDIDATE)
        require(phase2 == retained["apks"], "Phase 2 APKs differ from baseline evidence")
    else:
        baseline = journey.install_stage("phase1", args.baseline, BASELINE)
        with ZipFile(BACKUP) as archive:
            original = {package: clone.state(package, archive) for package in baseline}
        journey.event("phase1-state", state=original)
        phase2 = journey.install_stage("phase2", args.phase2, CANDIDATE, baseline)
    phase2_state = {}
    with ZipFile(BACKUP) as archive:
        for package in phase2:
            phase2_state[package] = clone.state(package, archive)
            require(phase2_state[package] == original[package],
                    f"0.3.0 upgrade changed populated fixture for {package}")
    journey.event("phase2-state", state=phase2_state)
    completed.append("phase2-populated")
    return phase2, original


def verify_candidate(journey, phase2, original, completed):
    args, clone = journey.args, journey.clone
    journey.seed_local_settings()
    def stop_inside_migration():
        journey.install_tests()
        journey.migration_checkpoint()

    candidate = journey.install_stage("candidate", args.candidate, PHASE3, phase2,
                                      before_launch=stop_inside_migration)
    completed.append("cold-migration")
    return candidate, exercise_candidate(journey, candidate, original, completed)


def exercise_candidate(journey, candidate, original, completed):
    clone = journey.clone
    with ZipFile(BACKUP) as archive:
        for package in candidate:
            require(clone.state(package, archive) == original[package],
                    f"0.3.1 upgrade changed populated fixture for {package}")
    completed.append("candidate-populated")
    journey.verify_local_settings("migration")
    journey.search()
    completed.append("localized-large-font-search")
    journey.capture_opt_in()
    journey.report_checks()
    completed.append("report-consent")
    return exercise_archives(journey, candidate, completed)


def exercise_archives(journey, candidate, completed):
    args = journey.args
    original_state = journey.snapshot(PACKAGE, "candidate-before-restore")
    journey.edit_resolution("candidate-before-export", "480p")
    archive = journey.export()
    completed.append("production-export")
    verified = restore_candidate(journey, candidate, archive, original_state, completed)
    if args.acra_smoke:
        journey.acra_helper()
        completed.append("acra-helper")
    return verified


def restore_candidate(journey, candidate, archive, original_state, completed):
    journey.restore_checkpoints()
    completed.append("restore-process-death")
    journey.serialized_picker()
    completed.append("serialized-old-picker")
    journey.restore("frozen-028", BACKUP, True)
    original_state["preferences"].pop(RESOLUTION, None)
    old = journey.snapshot(PACKAGE, "candidate-after-old-restore")
    old["preferences"].pop(RESOLUTION, None)
    require(old == original_state,
            "Old backup altered library, typed settings or downloads")
    completed.append("old-picker")
    return restore_modern_pickers(journey, candidate, archive, original_state, completed)


def restore_modern_pickers(journey, candidate, archive, original_state, completed):
    original_state["preferences"].pop(RESOLUTION, None)
    journey.restore("phase3-full", journey.archive_with_local_keys(archive), True)
    journey.await_preference(RESOLUTION, "480p")
    completed.append("new-picker-with-settings")
    journey.edit_resolution("candidate-after-full-restore", "360p")
    journey.restore("phase3-database-only", archive, False)
    original_state["preferences"][RESOLUTION] = "360p"
    require(journey.snapshot(PACKAGE, "candidate-after-new-restore") == original_state,
            "New database-only restore altered library, typed settings or downloads")
    completed.append("new-picker-database-only")
    journey.release_picker(archive)
    completed.append("new-picker-signed-release")
    verified = {package: journey.snapshot(package, f"candidate-final-{package}")
                for package in candidate}
    return verified


def verify_rollback(journey, candidate, verified, completed):
    args, clone = journey.args, journey.clone
    rollback = journey.install_stage("rollback", args.rollback, ROLLBACK, candidate)
    for package in rollback:
        require(journey.snapshot(package, f"rollback-final-{package}") == verified[package],
                f"Rollback changed candidate state for {package}")
    journey.await_preference(CAPTURE, "true")
    journey.verify_resolution("360p")
    journey.verify_local_settings("rollback")
    journey.edit_resolution("rollback-legacy-screen", "480p", previously_selected="360p")
    clone.launch(PACKAGE)
    journey.verify_resolution("480p")
    verified[PACKAGE]["preferences"][RESOLUTION] = "480p"
    require(journey.snapshot(PACKAGE, "rollback-after-legacy-edit") == verified[PACKAGE],
            "Legacy screen edit changed unrelated settings, library or downloads")
    journey.verify_local_settings("rollback-after-legacy-edit")
    completed.append("rollback")


def main():
    if not __debug__:
        raise SystemExit("Run with Python assertions enabled")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=int, choices=PORTS, required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--allow-disposable", action="store_true", required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    stop_mode = parser.add_mutually_exclusive_group()
    stop_mode.add_argument("--baseline-only", action="store_true",
                           help="Save the verified 0.3.0 state and stop before Phase 3")
    stop_mode.add_argument("--candidate-only", action="store_true",
                           help="Save the verified 0.3.1 state and stop before rollback")
    baseline_mode = parser.add_mutually_exclusive_group()
    baseline_mode.add_argument("--resume-phase2", type=Path, metavar="RESUME_JSON",
                               help="Resume from the verified 0.3.0 state on this same clone")
    baseline_mode.add_argument("--resume-candidate", type=Path, metavar="RESUME_JSON",
                               help="Resume from the verified 0.3.1 state on this same clone")
    parser.add_argument("--baseline", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"))
    parser.add_argument("--phase2", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"))
    parser.add_argument("--candidate", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"))
    parser.add_argument("--rollback", nargs=2, type=Path, metavar=("RELEASE", "DEBUG"))
    parser.add_argument("--test-apk", type=Path)
    parser.add_argument("--fixture-apk", type=Path)
    parser.add_argument("--acra-smoke", action="store_true",
                        help="Also schedule a synthetic report through the real Android :acra job")
    args = parser.parse_args()
    if args.resume_candidate and (args.baseline_only or args.candidate_only):
        parser.error("--resume-candidate runs the rollback stage")
    if not args.resume_candidate:
        if not args.phase2:
            parser.error("--phase2 requires the verified 0.3.0 APK pair")
        if not args.resume_phase2 and not args.baseline:
            parser.error("--baseline is required for a fresh clone")
        if not args.baseline_only and not (args.test_apk and args.fixture_apk):
            parser.error("The Phase 3 candidate journey requires both instrumentation APKs")
    if not args.baseline_only and not args.candidate:
        parser.error("--candidate requires the verified 0.3.1 APK pair")
    if not (args.baseline_only or args.candidate_only) and not args.rollback:
        parser.error("--rollback requires the verified 0.3.2 APK pair")
    for path in (*(args.baseline or []), *(args.phase2 or []), *(args.candidate or []),
                 *(args.rollback or []), args.test_apk, args.fixture_apk):
        if path is not None and not path.is_file():
            parser.error(f"APK file is unavailable: {path}")
    require(re.fullmatch("[a-z0-9]{8,24}", args.run_id), "Invalid clone run ID")
    clone = Clone(args.api, args.run_id)
    clone.guard()
    journey = Journey(args, clone)
    completed = []
    try:
        target = dict(serial=clone.serial, avd=clone.name, api=args.api,
                      fingerprint=clone.prop("ro.build.fingerprint"))
        journey.event("target", **target)
        if args.resume_candidate:
            retained = json.loads(args.resume_candidate.read_text())
            require(retained["target"] == target, "Candidate evidence refers to another guest")
            candidate = journey.install_stage("candidate-reconfirmed", args.candidate, PHASE3)
            require(candidate == retained["apks"], "Candidate APKs differ from recorded evidence")
            verified = retained["state"]
            journey.local_hashes = retained["local_hashes"]
            for package in candidate:
                state = journey.snapshot(package, f"candidate-reconfirmed-{package}")
                require(state == verified[package], f"Candidate state changed for {package}")
            journey.verify_local_settings("candidate-reconfirmed")
            completed.append("candidate-reconfirmed")
        else:
            phase2, original = verify_baseline(journey, target, completed)
            if args.baseline_only:
                resume = dict(target=target, state=original, apks=phase2)
                journey.output.joinpath("resume.json").write_text(json.dumps(resume, indent=2) + "\n")
                print(f"PASS API {args.api}: verified populated 0.3.0 baseline", flush=True)
                return
            candidate, verified = verify_candidate(journey, phase2, original, completed)

        if args.candidate_only:
            resume = dict(target=target, state=verified, apks=candidate, local_hashes=journey.local_hashes)
            journey.output.joinpath("resume-candidate.json").write_text(json.dumps(resume, indent=2) + "\n")
        else:
            verify_rollback(journey, candidate, verified, completed)
        print(f"PASS API {args.api}: {', '.join(completed)}", flush=True)
    finally:
        journey.event("completed", checks=completed)
        journey.close()


if __name__ == "__main__":
    main()
