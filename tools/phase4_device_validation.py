#!/usr/bin/env python3
"""Exercise browsing on a populated, disposable phase3_clone.sh guest.

Install the candidate debug APK separately using the clone-guarded update path.
Use English app labels and a fresh output directory per scenario. The corpus
records chooser/cancel and the mounted destination UI. The state scenario
uses display-size overrides and D-pad input at 200% font. Feed covers
network-constrained queued work, a repeated pull, process death and cancel.
The optional instrumentation covers a running work interruption and retry.
Live pages, fold postures and TalkBack speech require separate runs.
"""

import argparse
from contextlib import closing
import csv
import json
from pathlib import Path
import re
import secrets
import sqlite3
import time
from xml.etree import ElementTree

from phase2_upgrade_validation import ROOT, require, sha256
from phase3_device_validation import Clone, PORTS
from phase4_library_validation import run_library
from restore_emulator_validation import NORMAL, PACKAGE, TEST_PACKAGE

CORPUS = ROOT / "app/src/test/resources/routing/exported-links.tsv"
MAIN = PACKAGE + "/org.schabi.newpipe.MainActivity"
ACTION_PREFIX = "org.schabi.newpipe.action.OPEN_"
ACTIONS = {
    "VIEW": "android.intent.action.VIEW",
    "NDEF": "android.nfc.action.NDEF_DISCOVERED",
    "MEDIA_SEARCH": "android.media.action.MEDIA_PLAY_FROM_SEARCH",
    "SEND": "android.intent.action.SEND",
}
FRAGMENTS = {"STREAM": "VideoDetailFragment", "CHANNEL": "ChannelFragment", "PLAYLIST": "PlaylistFragment"}
WORK = "FeedRefreshWorker"
WORK_DB = "no_backup/androidx.work.workdb"
ACTIVE_WORK_TEST = (
    "org.schabi.newpipe.local.feed.service.FeedWorkerInterruptionDeviceTest"
    "#runningJobRetriesOnlyUncommittedChannelsAfterConnectivityStopsWork"
)
ALLOW_FILE = "files/phase4-feed-worker-allow"
BOUNDS = re.compile(r"\[(\d+),(\d+)]\[(\d+),(\d+)]")
SEARCH = "toolbar_search_edit_text"


def named(text):
    return lambda node: text in (node.get("text"), node.get("content-desc"))


def one_time_choice(node):
    return (node.get("package") == PACKAGE and node.get("resource-id") == "android:id/button2"
            and node.get("text", "").casefold() == "just once")


def identified(resource):
    return lambda node: node.get("resource-id", "").rsplit("/", 1)[-1] == resource


def matches(nodes, predicate):
    return [node for node in nodes if predicate(node)]


class Journey:
    def __init__(self, device, output):
        self.device = device
        self.output = output
        self.sequence = 0
        self.system_anr_waits = 0
        self.ui_path = f"/data/local/tmp/pvcpipe-phase4-{secrets.token_hex(8)}.xml"

    def event(self, kind, **values):
        record = json.dumps(dict(kind=kind, **values))
        with self.output.joinpath("events.jsonl").open("a") as stream:
            stream.write(record + "\n")
        print(record, flush=True)

    def shell(self, *args, **kwargs):
        return self.device.shell(*args, **kwargs)

    def ui(self):
        dump = self.shell("uiautomator", "dump", self.ui_path, check=False, timeout=25)
        if dump.returncode or b"dumped to" not in dump.stdout:
            return b"", []
        result = self.shell("cat", self.ui_path, check=False)
        if result.returncode:
            return b"", []
        try:
            root = ElementTree.fromstring(result.stdout)
        except ElementTree.ParseError:
            return b"", []
        return result.stdout, list(root.iter("node"))

    def wait_ui(self, label, predicate, seconds=35):
        deadline = time.monotonic() + seconds
        xml = b""
        while time.monotonic() < deadline:
            current, nodes = self.ui()
            if current:
                xml = current
                dialog = self.system_anr_dialog(nodes)
                if dialog is not None:
                    self.wait_for_system_anr(label, xml, *dialog)
                elif predicate(nodes):
                    self.save_ui(label, xml)
                    return nodes
            time.sleep(0.25)
        self.save_ui(label + "-failed", xml)
        raise AssertionError(f"Missing UI state: {label}")

    @staticmethod
    def system_anr_dialog(nodes):
        # Only the platform-owned dialogs observed on the disposable clones are recoverable.
        android_nodes = [node for node in nodes if node.get("package") == "android"]
        titles = [node for node in android_nodes
                  if node.get("resource-id") == "android:id/alertTitle"
                  and node.get("text") in {"System UI isn't responding", "Pixel Launcher isn't responding"}]
        buttons = [node for node in android_nodes
                   if node.get("resource-id") == "android:id/aerr_wait" and node.get("text") == "Wait"
                   and node.get("clickable") == "true" and node.get("enabled") == "true"]
        if len(titles) == len(buttons) == 1:
            return titles[0].get("text"), buttons[0]
        return None

    def wait_for_system_anr(self, label, xml, title, button):
        self.save_ui(label + "-system-anr", xml)
        require(self.system_anr_waits < 2, f"{title} after two Wait attempts")
        self.device.guard()
        self.tap_node(button)
        self.system_anr_waits += 1
        self.event("system-anr-wait", label=label, title=title, attempt=self.system_anr_waits)
        time.sleep(1)

    def save_ui(self, label, xml):
        self.sequence += 1
        self.output.joinpath(f"{self.sequence:03d}-{label}.xml").write_bytes(xml)

    def visible(self, label, selector):
        return self.wait_ui(label, lambda nodes: any(selector(node) for node in nodes))

    def tap(self, label, selector):
        nodes = matches(self.visible(label, selector), selector)
        # Text and content-description can coexist on the same bounds. Require one hit.
        areas = {node.attrib["bounds"] for node in nodes if node.get("enabled") == "true"}
        require(len(areas) == 1, f"Expected one enabled match for {label}, got {areas}")
        self.tap_bounds(areas.pop())

    def tap_node(self, node):
        self.tap_bounds(node.attrib["bounds"])

    def tap_bounds(self, bounds):
        coordinates = BOUNDS.fullmatch(bounds)
        require(coordinates is not None, f"Invalid visible hit area: {bounds}")
        left, top, right, bottom = map(int, coordinates.groups())
        require(left < right and top < bottom, f"Empty visible hit area: {bounds}")
        self.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def key(self, name):
        self.shell("input", "keyevent", name)

    def recover_system_anr(self, label):
        xml, nodes = self.ui()
        dialog = self.system_anr_dialog(nodes)
        if dialog is None:
            return False
        self.wait_for_system_anr(label, xml, *dialog)
        return True

    def confirm_slow_launch(self, label, component, marker):
        expected = re.compile(r"(?<![\w./])" + re.escape(component) + r"(?![\w./])")

        def mounted(nodes):
            if not any(node.get("package") == PACKAGE and identified(marker)(node) for node in nodes):
                return False
            output = self.shell("dumpsys", "activity", "activities").stdout.decode(errors="replace")
            resumed = [line.strip() for line in output.splitlines()
                       if "topResumedActivity" in line or "mResumedActivity" in line]
            if not any(expected.search(line) for line in resumed):
                return False
            self.output.joinpath(f"start-{label}-resumed.txt").write_text("\n".join(resumed) + "\n")
            return True

        try:
            self.wait_ui(label + "-mounted-after-timeout", mounted, seconds=30)
        except AssertionError:
            return False
        self.event("launch-mounted-after-timeout", label=label, component=component, marker=marker)
        return True

    def start(self, label, *intent, expected=MAIN, slow_marker=None):
        for attempt in range(2):
            result = self.shell("am", "start", "-W", "--user", "0", *intent, check=False)
            output = (result.stdout + result.stderr).decode(errors="replace")
            if (expected and attempt == 0 and "Status: timeout" in output
                    and self.recover_system_anr(label + "-launch-timeout")):
                self.output.joinpath(f"start-{label}-initial-timeout.txt").write_text(output)
                continue
            self.output.joinpath(f"start-{label}.txt").write_text(output)
            break
        if expected:
            started = "Status: ok" in output or "intent has been delivered" in output
            if (not started and isinstance(expected, str) and slow_marker
                    and "Status: timeout" in output):
                started = self.confirm_slow_launch(label, expected, slow_marker)
            require(started, f"Activity launch failed ({label}): {output}")
            actual = re.search(r"^Activity: (\S+)", output, re.MULTILINE)
            if actual and isinstance(expected, str):
                require(actual[1] == expected, f"{label} opened {actual[1]} instead of {expected}")
        else:
            require("unable to resolve Intent" in output, f"Unexpected launch ({label}): {output}")

    def launcher(self, category="LAUNCHER"):
        label = category.lower()
        intent = ("-a", "android.intent.action.MAIN", "-c", "android.intent.category." + category)
        # Launchers discover MAIN activities without MATCH_DEFAULT_ONLY and then
        # start the selected component. A direct implicit am start uses that flag.
        result = self.shell("cmd", "package", "query-activities", "--components", "--user", "0",
                            "--query-flags", "0", *intent, "-p", PACKAGE, check=False)
        output = (result.stdout + result.stderr).decode(errors="replace")
        self.output.joinpath(f"resolve-{label}.txt").write_text(output)
        components = [line.strip() for line in output.splitlines() if "/" in line]
        require(result.returncode == 0 and components == [MAIN],
                f"Expected {MAIN} as the sole {category} entry: {output}")
        self.start(label, *intent, "-f", "0x10200000", "-n", MAIN, slow_marker="browse_content")

    def shortcut(self, name):
        marker = {"SEARCH": SEARCH, "FEED": "compose_feed_screen"}.get(name)
        self.start(name.lower(), "-a", ACTION_PREFIX + name, "-n", MAIN,
                   expected=MAIN if name != "DOWNLOADS" else True, slow_marker=marker)

    def home(self, label):
        def home_visible(nodes):
            app_nodes = [node for node in nodes if node.get("package") == PACKAGE]
            return (
                bool(matches(app_nodes, identified("pager")))
                and any(identified("browse_home")(node) and node.get("selected") == "true"
                        for node in app_nodes)
                and not matches(app_nodes, one_time_choice)
                and not matches(app_nodes, named("Unsupported URL"))
            )

        self.wait_ui(label, home_visible)

    def fresh_home(self):
        self.shell("am", "force-stop", "--user", "0", PACKAGE)
        self.recover_system_anr("before-cold-launch")
        self.launcher()
        self.home("home")

    def mounted_destination(self, destination):
        fragment = FRAGMENTS[destination]
        layout = self.shell("dumpsys", "activity", "top").stdout.decode(errors="replace")
        return layout if re.search(r"#\d+: " + fragment + r"\{", layout) else None

    def route_surface(self, nodes, destination):
        nodes = [node for node in nodes if node.get("package") == PACKAGE]
        markers = {
            "STREAM": ("video_item_detail", "detail_main_content"),
            "CHANNEL": ("app_bar_layout", "error_message_view"),
            "PLAYLIST": ("items_list", "loading_progress_bar", "error_message_view"),
        }
        if destination != "STREAM" and matches(nodes, identified("pager")):
            return False
        return any(matches(nodes, identified(marker)) for marker in markers[destination])

    def route_destination(self, label, destination):
        def mounted(nodes):
            if not self.route_surface(nodes, destination):
                return False
            layout = self.mounted_destination(destination)
            if not layout:
                return False
            self.output.joinpath(f"{label}-fragments.txt").write_text(layout)
            return True

        self.wait_ui(label + "-destination", mounted, seconds=80)

    def corpus(self, only):
        self.fresh_home()
        with CORPUS.open() as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        require(rows, "The exported link corpus is empty")
        require(not only - {row["id"] for row in rows}, f"Unknown route IDs: {only}")
        opened_mirror = False
        cancelled_chooser = False
        for row in rows:
            label, action, uri, accepted, service, dest = (
                row[key] for key in ("id", "action", "uri", "manifest", "service", "type")
            )
            if only and label not in only:
                continue
            require(re.fullmatch(r"[a-zA-Z0-9_.-]+", label), f"Invalid route ID {label}")
            intent = ["-a", ACTIONS[action], "-p", PACKAGE]
            if action == "SEND":
                intent += ["-t", "text/plain", "--es", "android.intent.extra.TEXT", f"Fixture {uri}"]
            else:
                intent += ["-c", "android.intent.category.BROWSABLE", "-d", uri]
            require(accepted in {"true", "false"}, f"Invalid manifest expectation: {accepted}")
            # am may report MainActivity when RouterActivity hands off before first draw.
            self.start(label, *intent, expected=accepted == "true")
            if accepted == "false":
                observed = "manifest-rejected"
            elif dest == "NONE":
                self.visible(label + "-unsupported", named("Unsupported URL"))
                self.key("KEYCODE_BACK")
                observed = "unsupported-dialog"
            else:
                # All links carrying playable content may expose the existing router choices.
                # Channel and playlist use the Show info dispatch even without playback.
                nodes = self.wait_ui(label + "-accepted", lambda nodes: (
                    bool(matches(nodes, one_time_choice))
                    or (self.route_surface(nodes, dest) and self.mounted_destination(dest))
                ), seconds=80)
                chooser = bool(matches(nodes, one_time_choice))
                if chooser:
                    require(matches(nodes, named("Show info")), f"{label} lost the Show info choice")
                mirror = label.startswith("yt-mirror-")
                should_open = bool(only) or not mirror or not opened_mirror
                if chooser and should_open:
                    if not any(named("Show info")(n) and n.get("checked") == "true" for n in nodes):
                        self.tap(label + "-show-info", named("Show info"))
                    self.tap(label + "-open", one_time_choice)
                if not chooser or should_open:
                    self.route_destination(label, dest)
                    observed = "destination-ui"
                    opened_mirror = opened_mirror or mirror
                else:
                    observed = "choice-cancel"
                    cancelled_chooser = True
                self.key("KEYCODE_BACK")
            self.home(label + "-back-home")
            activity = self.shell("dumpsys", "activity", "activities").stdout.decode(errors="replace")
            resumed = [line.strip() for line in activity.splitlines()
                       if "topResumedActivity=" in line or "mResumedActivity:" in line]
            require(any(f" {MAIN} " in line for line in resumed)
                    and not any(f" {PACKAGE}/org.schabi.newpipe.RouterActivity " in line for line in resumed),
                    f"{label}: expected MainActivity after Back, found {resumed}")
            self.event("exported-route", id=label, expected_service=service, input_uri=uri,
                       expected_type=dest, action=action, observed=observed, back="home",
                       resumed=resumed)
            if dest == "STREAM" and observed == "destination-ui":
                # Leaving detail can collapse it into a mini player. Keep that
                # retained fragment from satisfying the next route assertion.
                self.fresh_home()
        if not only:
            require(opened_mirror, "No declared Invidious mirror mounted a stream destination")
            require(cancelled_chooser, "No router choice was canceled with Back")

    def actions(self):
        self.fresh_home()
        self.launcher("LEANBACK_LAUNCHER")
        self.home("leanback-home")
        self.shortcut("SEARCH")
        self.visible("shortcut-search", identified(SEARCH))
        self.fresh_home()
        self.shortcut("FEED")
        self.visible("shortcut-feed", named("Refresh feed"))
        self.fresh_home()
        self.shortcut("DOWNLOADS")
        self.visible("shortcut-downloads", named("Downloads"))
        self.fresh_home()
        self.shortcut("SEARCH")
        self.visible("search-before-panic", identified(SEARCH))
        old_pid = self.pid()
        require(old_pid.isdecimal(), "Missing process before panic")
        self.start("panic", "-a", "info.guardianproject.panic.action.TRIGGER", "-p", PACKAGE,
                   expected=True)
        self.wait_until("process rebirth after panic",
                        lambda: (pid := self.pid()).isdecimal() and pid != old_pid)
        self.home("panic-clears-search")
        require(not matches(self.ui()[1], identified(SEARCH)), "Search remained visible after panic")
        self.event("actions", observed=["launcher", "leanback", "search", "feed", "downloads", "panic"])

    def setting(self, namespace, key):
        return self.shell("settings", "get", namespace, key).stdout.decode().strip()

    def put_setting(self, namespace, key, value):
        if value == "null":
            self.shell("settings", "delete", namespace, key)
        else:
            self.shell("settings", "put", namespace, key, value)

    def keyboard_focus(self, target, selector, directions=("KEYCODE_DPAD_UP", "KEYCODE_DPAD_DOWN")):
        path = []
        trace = "focus-" + target.lower().replace(" ", "-")

        def focused_after(key):
            xml, nodes = self.ui()
            focused = [node for node in nodes
                       if node.get("package") == PACKAGE and node.get("focused") == "true"]
            snapshot = [{field: node.get(field, "") for field in
                         ("resource-id", "class", "text", "content-desc", "bounds")}
                        for node in focused]
            path.append({"key": key, "focused": snapshot})
            if xml:
                self.save_ui(trace, xml)
            return focused, snapshot

        try:
            focused, current = focused_after(None)
            if any(selector(node) for node in focused):
                return
            for direction in directions:
                seen = []
                for _ in range(16):
                    self.key(direction)
                    focused, updated = focused_after(direction)
                    if any(selector(node) for node in focused):
                        return
                    if updated and (updated == current or updated in seen):
                        break
                    seen.append(updated)
                    current = updated
            raise AssertionError(f"Keyboard focus could not reach {target}")
        finally:
            self.output.joinpath(f"{trace}.json").write_text(json.dumps(path, indent=2) + "\n")

    def state(self):
        old_font = self.setting("system", "font_scale")
        original_size = self.shell("wm", "size").stdout.decode()
        override = re.search(r"Override size: (\d+x\d+)", original_size)
        try:
            self.put_setting("system", "font_scale", "2.0")
            require(float(self.setting("system", "font_scale")) == 2.0, "200% font did not apply")
            density_output = self.shell("wm", "density").stdout.decode()
            density = int(re.findall(r"density: (\d+)", density_output)[-1])
            compact = f"{round(density * 2.5)}x{round(density * 4.8)}"
            expanded = f"{round(density * 4.8)}x{round(density * 3.1)}"
            self.shell("wm", "size", compact)
            self.fresh_home()
            self.visible("compact-navigation", identified("browse_bar"))
            self.shortcut("SEARCH")
            self.visible("large-font-search", identified(SEARCH))
            marker = "phase4draft"
            draft = lambda node: identified(SEARCH)(node) and node.get("text") == marker
            self.tap("search-field", identified(SEARCH))
            self.shell("input", "text", marker)
            self.visible("search-draft", draft)

            # Emulator display override recreates the actual screen at a second size.
            self.shell("wm", "size", expanded)
            require(f"Override size: {expanded}" in self.shell("wm", "size").stdout.decode(),
                    "Window resize did not apply")
            self.visible("resized-navigation", identified("browse_rail"))
            self.visible("resized-draft", draft)
            self.tap("switch-to-feed", identified("browse_feed"))
            self.tap("open-subscriptions", named("Subscriptions"))
            self.visible("feed-subscriptions", identified("compose_subscriptions_screen"))
            self.key("KEYCODE_BACK")
            self.visible("back-to-feed", identified("compose_feed_screen"))
            self.tap("switch-to-search", identified("browse_search"))
            self.visible("draft-after-root-switch", draft)
            old_pid = self.pid()
            require(old_pid.isdecimal(), "Main process did not start")
            self.key("KEYCODE_HOME")
            self.wait_ui("backgrounded", lambda nodes: bool(nodes)
                         and not any(n.get("package") == PACKAGE for n in nodes))
            self.kill_background(old_pid)
            self.wait_until("process-death", lambda: not self.pid())
            self.launcher()
            self.visible("restored-draft", draft)
            new_pid = self.pid()
            require(new_pid.isdecimal() and new_pid != old_pid, "PID did not change")
            self.event("search-restored", before_pid=old_pid, after_pid=new_pid, font_scale=2.0)

            self.fresh_home()
            self.visible("large-font-rail", identified("browse_rail"))
            # Forward focus enters the rail across the native and Compose view
            # hierarchy. Once anchored, exercise actual one-step D-pad traversal.
            self.keyboard_focus("Home rail action", identified("browse_home"),
                                ("KEYCODE_TAB", "KEYCODE_DPAD_LEFT"))
            self.key("KEYCODE_DPAD_DOWN")
            feed = identified("browse_feed")
            self.visible("dpad-focuses-feed", lambda node: node.get("package") == PACKAGE
                         and feed(node) and node.get("focused") == "true")
            self.key("KEYCODE_DPAD_CENTER")
            self.visible("dpad-opens-feed", identified("compose_feed_screen"))
            self.key("KEYCODE_BACK")
            self.home("dpad-back-home")
            router = PACKAGE + "/org.schabi.newpipe.RouterActivity"
            self.start("dpad-stream", "-a", ACTIONS["VIEW"], "-c", "android.intent.category.BROWSABLE",
                       "-p", PACKAGE, "-d", "vnd.youtube:aB012345678",
                       expected=router, slow_marker="button2")
            nodes = self.visible("large-font-choice", one_time_choice)

            def radio(label):
                return lambda n: (n.get("package") == PACKAGE and n.get("checkable") == "true"
                                  and named(label)(n))

            # Select an unchecked choice. Activating the last-used radio button
            # again runs its action immediately instead of only changing selection.
            target, choice = next(((label, radio(label)) for label in ("Show info", "Download")
                                   if any(radio(label)(n) and n.get("checked") == "false" for n in nodes)),
                                  (None, None))
            require(choice is not None, "No unchecked chooser action found")
            self.keyboard_focus(target, choice)
            self.key("KEYCODE_DPAD_CENTER")
            self.visible("dpad-selects-action",
                         lambda n: choice(n) and n.get("checked") == "true")
            self.key("KEYCODE_BACK")
            self.home("dpad-cancel-home")
            self.event("dpad", observed="focus-and-select")
        finally:
            self.device.guard()
            self.put_setting("system", "font_scale", old_font)
            self.shell("wm", "size", override.group(1) if override else "reset")

    def pid(self):
        return self.shell("pidof", PACKAGE, check=False).stdout.decode().strip()

    def kill_background(self, pid):
        self.device.guard()
        require(pid.isdecimal() and self.pid() == pid, "Process changed before kill")
        # SIGKILL retains the Android task and its saved Activity state.
        self.shell("run-as", PACKAGE, "kill", "-9", pid)

    @staticmethod
    def wait_until(label, condition):
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            if condition():
                return
            time.sleep(0.5)
        raise AssertionError(f"Timed out waiting for {label}")

    def work_rows(self):
        # Copy the real persistent WorkManager DB and WAL into a run-local snapshot.
        # The network constraint keeps queued work stable during the active assertions.
        snapshot = self.output / "work-snapshot.db"
        main = self.shell("run-as", PACKAGE, "cat", WORK_DB, check=False)
        if main.returncode:
            return None
        snapshot.write_bytes(main.stdout)
        for suffix in ("-wal", "-shm"):
            snapshot.with_name(snapshot.name + suffix).unlink(missing_ok=True)
        wal = self.shell("run-as", PACKAGE, "cat", WORK_DB + "-wal", check=False)
        if wal.returncode == 0:
            snapshot.with_name(snapshot.name + "-wal").write_bytes(wal.stdout)
        try:
            with closing(sqlite3.connect(snapshot)) as db:
                return db.execute("""
                    SELECT w.id, w.state
                    FROM workspec AS w JOIN workname AS n ON w.id = n.work_spec_id
                    WHERE n.name = ?
                    ORDER BY w.id
                    """, (WORK,)).fetchall()
        except sqlite3.OperationalError:
            # A main/WAL publication may occur between reads. The caller polls.
            return None

    def active_work(self):
        rows = self.work_rows()
        return None if rows is None else [row for row in rows if row[1] in (0, 1, 4)]

    def has_phone_service(self):
        status = self.shell("service", "check", "phone").stdout.decode().strip()
        require(status in {"Service phone: found", "Service phone: not found"},
                f"Unexpected phone service status: {status}")
        return status == "Service phone: found"

    def feed(self):
        wifi = self.setting("global", "wifi_on")
        has_phone = self.has_phone_service()
        data = self.setting("global", "mobile_data")
        airplane = self.setting("global", "airplane_mode_on")
        try:
            self.shell("cmd", "connectivity", "airplane-mode", "enable")
            self.shell("svc", "wifi", "disable")
            if has_phone:
                self.shell("svc", "data", "disable")
            self.wait_until("no default network", lambda: any(
                line.strip() == "Active default network: none"
                for line in self.shell("dumpsys", "connectivity").stdout.decode().splitlines()))
            self.fresh_home()
            self.shortcut("FEED")
            self.wait_until("idle feed work", lambda: self.active_work() == [])
            self.tap("refresh-feed", named("Refresh feed"))
            self.visible("queued-refresh", named("Cancel refresh"))
            self.wait_until("one constrained feed job",
                            lambda: (active := self.active_work()) is not None
                            and len(active) == 1 and active[0][1] == 0)
            before = self.active_work()
            # Re-entry while constrained must surface the same request rather than a duplicate.
            self.shortcut("FEED")
            feed = identified("compose_feed_screen")
            panel = matches(self.visible("queued-feed-screen", feed), feed)[0]
            left, top, right, bottom = map(int, BOUNDS.fullmatch(panel.attrib["bounds"]).groups())
            center = (left + right) // 2
            height = bottom - top
            self.shell("input", "swipe", str(center), str(top + height // 4),
                       str(center), str(top + height * 3 // 4), "400")
            self.visible("still-queued-after-pull", named("Cancel refresh"))
            require(self.active_work() == before, "Second pull or feed entry changed the active job")
            require(not matches(self.ui()[1], named("Refresh feed")),
                    "Refresh remained actionable with work queued")
            old_pid = self.pid()
            self.key("KEYCODE_HOME")
            self.wait_ui("feed-backgrounded", lambda nodes: bool(nodes)
                         and not any(n.get("package") == PACKAGE for n in nodes))
            self.kill_background(old_pid)
            self.wait_until("interrupted process", lambda: not self.pid())
            self.shortcut("FEED")
            self.visible("same-refresh-after-kill", named("Cancel refresh"))
            require(self.pid() != old_pid and self.active_work() == before,
                    "Cold feed restart lost the persisted request")
            self.tap("cancel-refresh", named("Cancel refresh"))
            self.visible("refresh-after-cancel", named("Refresh feed"))
            self.wait_until("cancelled persistent feed work",
                            lambda: (before[0][0], 5) in (self.work_rows() or []))
            require(self.active_work() == [], "Feed work remained active after explicit cancellation")
            self.event("feed", observed="network-constrained-process-death-and-cancel",
                       work_id=before[0][0])
        finally:
            self.device.guard()
            self.shell("cmd", "connectivity", "airplane-mode", "enable" if airplane == "1" else "disable")
            self.shell("svc", "wifi", "enable" if wifi in {"1", "2"} else "disable")
            if has_phone:
                self.shell("svc", "data", "disable" if data == "0" else "enable")

    def active_feed(self, test_apk):
        digest = sha256(test_apk.read_bytes())
        self.device.assert_apk({"package": TEST_PACKAGE, "apk_sha256": digest})
        airplane = self.setting("global", "airplane_mode_on")
        wifi = self.setting("global", "wifi_on")
        has_phone = self.has_phone_service()
        data = self.setting("global", "mobile_data")
        self.output.joinpath("active-feed-radios-before.json").write_text(json.dumps({
            "airplane_mode_on": airplane, "wifi_on": wifi, "mobile_data": data,
            "has_phone_service": has_phone,
        }) + "\n")
        nonce = secrets.token_hex(16)
        self.shell("run-as", PACKAGE, "mkdir", "-p", "files")
        self.shell("run-as", PACKAGE, "sh", "-c", f"printf '%s' {nonce} > {ALLOW_FILE}")
        try:
            result = self.shell("am", "instrument", "-w", "-r", "-e", "class", ACTIVE_WORK_TEST,
                                "-e", "feedWorkerDisposable", "true", "-e", "feedWorkerNonce", nonce,
                                TEST_PACKAGE + "/" + NORMAL, timeout=210, check=False)
            output = (result.stdout + result.stderr).decode(errors="replace")
            self.output.joinpath("active-feed-instrumentation.txt").write_text(output)
            require(re.search(r"^OK \(1 test\)\s*$", output, re.MULTILINE)
                    and "INSTRUMENTATION_STATUS_CODE: 0" in output,
                    "Active feed job instrumentation failed or was skipped")
            self.event("feed", observed="running-constraint-stop-and-retry", test_apk_sha256=digest)
        finally:
            self.device.guard()
            # A guest instrumentation crash can bypass its own finally block.
            try:
                self.shell("cmd", "connectivity", "airplane-mode", "enable" if airplane == "1" else "disable")
            finally:
                try:
                    self.shell("svc", "wifi", "enable" if wifi in {"1", "2"} else "disable")
                finally:
                    try:
                        if has_phone:
                            self.shell("svc", "data", "disable" if data == "0" else "enable")
                    finally:
                        self.shell("run-as", PACKAGE, "rm", "-f", ALLOW_FILE)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=int, choices=PORTS, required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--allow-disposable", action="store_true", required=True)
    parser.add_argument("--apk", type=Path, required=True,
                        help="Exact preinstalled debug APK. The driver never installs packages.")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--test-apk", type=Path, help="Exact preinstalled test APK for active-feed.")
    parser.add_argument("--scenario",
                        choices=("corpus", "actions", "state", "library", "feed", "active-feed", "all"),
                        default="all")
    parser.add_argument("--route", action="append", default=[], help="Limit a corpus run to named fixture IDs")
    args = parser.parse_args()
    require(re.fullmatch(r"[a-z0-9]{8,24}", args.run_id), "Invalid disposable clone run ID")
    require(not args.route or args.scenario == "corpus", "--route requires --scenario corpus")
    require(args.scenario != "active-feed" or args.test_apk is not None,
            "active-feed requires --test-apk")
    device = Clone(args.api, args.run_id)
    device.guard()
    digest = sha256(args.apk.read_bytes())
    device.assert_apk({"package": PACKAGE, "apk_sha256": digest})
    args.output.mkdir(parents=True, exist_ok=False)
    journey = Journey(device, args.output)
    journey.event("target", serial=device.serial, avd=device.name, apk_sha256=digest,
                  api=args.api, fingerprint=device.prop("ro.build.fingerprint"),
                  corpus_sha256=sha256(CORPUS.read_bytes()))
    try:
        scenarios = ("corpus", "actions", "state", "library", "feed") if args.scenario == "all" else (args.scenario,)
        if args.scenario == "all" and args.test_apk is not None:
            scenarios += ("active-feed",)
        for scenario in scenarios:
            device.guard()
            if scenario == "corpus":
                journey.corpus(set(args.route))
            elif scenario == "active-feed":
                journey.active_feed(args.test_apk)
            elif scenario == "library":
                run_library(journey)
            else:
                getattr(journey, scenario)()
            journey.event("scenario-pass", scenario=scenario)
    finally:
        device.guard()
        journey.shell("rm", "-f", journey.ui_path)


if __name__ == "__main__":
    main()
