#!/usr/bin/env python3
"""Collect process-cold launch and offline feed scroll on a disposable PVCPipe AVD."""

import argparse
import csv
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import re
import shlex
import sqlite3
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

PACKAGE = "org.seventyfiveohmantenna.pvcpipe.verification.phase1perf.debug"
COMPONENT = PACKAGE + "/org.schabi.newpipe.MainActivity"
DATABASE = "databases/newpipe.db"
PREFS = f"shared_prefs/{PACKAGE}_preferences.xml"
FEED_RESOURCE_IDS = {"views": PACKAGE + ":id/items_list", "compose": "pvcpipe_feed_list"}
ARCHIVE = (Path(__file__).resolve().parents[1] /
           "app/src/test/resources/legacy/0.2.8/backup.zip")
ROW_COUNT = 300
TITLE_PREFIX = "Performance feed row "
EPOCH = 1700000000000
WARMUPS = 2
SWIPE_MS = 850
TRACE_MS = 15000
TRACE_CONFIG = f"""
buffers {{ size_kb: 32768 fill_policy: RING_BUFFER }}
duration_ms: {TRACE_MS}
data_sources {{
  config {{
    name: "linux.ftrace"
    ftrace_config {{
      ftrace_events: "sched/sched_switch"
      ftrace_events: "sched/sched_waking"
      ftrace_events: "power/cpu_frequency"
      atrace_categories: "am"
      atrace_categories: "wm"
      atrace_categories: "gfx"
      atrace_categories: "view"
      atrace_categories: "input"
      atrace_apps: "{PACKAGE}"
    }}
  }}
}}
data_sources {{ config {{ name: "linux.process_stats" }} }}
data_sources {{ config {{ name: "android.surfaceflinger.frametimeline" }} }}
"""


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def seed_feed(database):
    with zipfile.ZipFile(ARCHIVE) as archive:
        database.write_bytes(archive.read("newpipe.db"))
    with sqlite3.connect(database) as conn:
        conn.execute("PRAGMA foreign_keys=ON")
        conn.execute("PRAGMA journal_mode=DELETE")
        conn.execute("DELETE FROM feed")
        conn.execute(
            "INSERT OR REPLACE INTO feed_last_updated (subscription_id,last_updated) VALUES (11,?)",
            (EPOCH,),
        )
        conn.executemany(
            """INSERT INTO streams
               (uid,service_id,url,title,stream_type,duration,uploader,uploader_url,upload_date)
               VALUES (?,0,?,?,'VIDEO_STREAM',180,'Fixture channel',
                       'https://video.example.invalid/channel/fixture',?)""",
            ((1000 + index, f"https://video.example.invalid/performance/{index}",
              f"{TITLE_PREFIX}{index:03}", EPOCH - index * 60000)
             for index in range(1, ROW_COUNT + 1)),
        )
        conn.execute("INSERT INTO feed SELECT uid,11 FROM streams WHERE uid BETWEEN ? AND ?",
                     (1001, 1000 + ROW_COUNT))
        require(conn.execute("SELECT COUNT(*) FROM feed").fetchone() == (ROW_COUNT,),
                "Unexpected fixture population")
        require(conn.execute("PRAGMA integrity_check").fetchall() == [("ok",)],
                "Corrupt fixture DB")
        require(not conn.execute("PRAGMA foreign_key_check").fetchall(), "Broken seed references")


def distribution(values):
    ordered = sorted(values)
    return {f"p{p}": round(ordered[math.ceil(len(ordered) * p / 100) - 1], 3)
            for p in (50, 90, 95, 99)} | {"min": round(ordered[0], 3),
                                          "max": round(ordered[-1], 3),
                                          "count": len(ordered)}


def host_power_and_thermal():
    sysfs = Path("/sys/class")
    readings = {}
    for pattern in ("power_supply/*/online", "thermal/thermal_zone*/temp",
                    "hwmon/hwmon*/name", "hwmon/hwmon*/temp*_input"):
        for path in sorted(sysfs.glob(pattern)):
            try:
                readings[str(path)] = path.read_text().strip()
            except OSError:
                continue
    return readings


def render_frames(raw):
    frames = {}
    for block in raw.split("---PROFILEDATA---")[1::2]:
        lines = block.strip().splitlines()
        require(len(lines) <= 120, "HWUI ring buffer may have overwritten frames")
        rows = csv.DictReader(lines)
        for row in rows:
            if row["Flags"] != "0":
                continue
            intended = int(row["IntendedVsync"])
            completed = int(row["FrameCompleted"])
            deadline = int(row["FrameDeadline"])
            if 0 < completed - intended < 10_000_000_000 and 0 < deadline - intended < 1_000_000_000:
                frames[intended] = {"duration_ms": (completed - intended) / 1e6,
                                    "missed_deadline": completed > deadline}
    return list(frames.values())


def feed_viewport(root, renderer, label):
    scrollables = [node for node in root.iter("node")
                   if node.get("package") == PACKAGE
                   and node.get("resource-id") == FEED_RESOURCE_IDS[renderer]
                   and node.get("scrollable") == "true"]
    if not scrollables:
        return None
    require(len(scrollables) == 1, f"{label}: multiple matching feed lists")
    feed = scrollables[0]
    bounds = tuple(map(int, re.findall(r"-?\d+", feed.get("bounds", ""))))
    require(len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1],
            f"{label}: invalid list bounds")

    rows = []
    for node in feed.iter("node"):
        title = re.fullmatch(TITLE_PREFIX + r"(\d{3})", node.get("text", ""))
        if title:
            rows.append(int(title.group(1)))
    if not rows:
        return None
    require(1 <= rows[0] <= rows[-1] <= ROW_COUNT
            and rows == list(range(rows[0], rows[-1] + 1)),
            f"{label}: unexpected visible fixture rows {rows}")
    return rows[0], bounds


class Benchmark:
    def __init__(self, args):
        self.args = args
        self.output = args.output.resolve()
        self.prefix = f"/data/local/tmp/pvcpipe-feed-{os.getpid()}"
        self.adb_prefix = ["adb", "-s", args.serial]

    def adb(self, *args, data=None):
        return subprocess.run([*self.adb_prefix, *args], input=data, check=True,
                              stdout=subprocess.PIPE, timeout=45).stdout

    def shell(self, *args, data=None):
        return self.adb("shell", "-T", shlex.join(args), data=data)

    def save(self, name, data):
        (self.output / name).write_bytes(data)

    def save_json(self, name, data):
        self.save(name, (json.dumps(data, indent=2, sort_keys=True) + "\n").encode())

    def validate_target(self):
        require(self.args.allow_disposable and re.fullmatch(r"emulator-\d+", self.args.serial),
                "Select a disposable emulator explicitly. Physical devices are refused.")
        name = self.adb("emu", "avd", "name").decode().splitlines()[0].strip()
        require(name == self.args.avd_name, f"Unexpected AVD name: {name!r}")
        require(self.shell("getprop", "ro.kernel.qemu").strip() == b"1", "Not an emulator")
        require(self.shell("getprop", "sys.boot_completed").strip() == b"1", "Boot incomplete")
        require(int(self.shell("getprop", "ro.build.version.sdk").strip()) >= 34,
                "Use an API 34 or newer AVD")
        require(self.shell("am", "get-current-user").strip() == b"0", "Expected Android user 0")
        paths = self.shell("pm", "path", "--user", "0", PACKAGE).decode().splitlines()
        require(len(paths) == 1 and paths[0].startswith("package:"),
                f"Install the isolated benchmark APK ({PACKAGE}) first")
        apk_hash = digest(self.args.apk.read_bytes())
        require(digest(self.shell("cat", paths[0][8:])) == apk_hash, "Installed APK hash mismatch")
        self.check_offline()
        return apk_hash

    def check_offline(self):
        require(self.shell("settings", "get", "global", "airplane_mode_on").strip() == b"1"
                and self.shell("settings", "get", "global", "wifi_on").strip() == b"0",
                "Turn on airplane mode and turn off Wi-Fi on the disposable AVD")
        require(not self.shell("ip", "route", "show", "default").strip()
                and not self.shell("ip", "-6", "route", "show", "default").strip(),
                "The disposable AVD must have no default network route")

    def state(self, phase):
        for service in ("battery", "thermalservice", "power"):
            self.save(f"{phase}-{service}.txt", self.shell("dumpsys", service))
        self.save(f"{phase}-compilation.txt", self.shell("pm", "art", "dump", PACKAGE))
        self.save_json(f"{phase}-host.json",
                       {"load_average": os.getloadavg(), "platform": platform.platform(),
                        "power_and_thermal_sysfs": host_power_and_thermal(),
                        "utc": datetime.now(timezone.utc).isoformat()})

    def prepare(self):
        seed = self.output / "feed-v1.db"
        seed_feed(seed)
        prefs = b"""<map>
    <int name="last_used_preferences_version" value="10" />
    <string name="saved_tabs_key">{"tabs":[{"tab_id":2}]}</string>
    <string name="list_view_mode">list</string>
    <string name="image_quality_key">image_quality_none</string>
    <string name="theme">light_theme</string>
    <boolean name="enable_streams_notifications" value="false" />
</map>
"""
        self.force_stop()
        if self.args.renderer == "compose":
            # Reimport the same legacy settings seed even after previous Compose runs.
            cleared = self.shell("pm", "clear", "--user", "0", PACKAGE)
            require(cleared.strip() == b"Success", "Could not reset the isolated benchmark app")
        # Only this isolated package is touched. Remove its stale journals before installing the seed.
        self.shell("run-as", PACKAGE, "mkdir", "-p", "databases", "shared_prefs")
        self.shell("run-as", PACKAGE, "rm", "-f", DATABASE + "-wal", DATABASE + "-shm",
                   DATABASE + "-journal", PREFS + ".bak")
        for path, data in ((DATABASE, seed.read_bytes()), (PREFS, prefs)):
            self.shell("run-as", PACKAGE, "dd", f"of={path}", data=data)
            require(digest(self.shell("run-as", PACKAGE, "cat", path)) == digest(data),
                    f"Fixture write failed: {path}")
        self.shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
        self.save("feed-v1-preferences.xml", prefs)
        return digest(seed.read_bytes())

    def force_stop(self):
        self.shell("am", "force-stop", PACKAGE)
        time.sleep(0.5)

    def launch(self, label):
        result = self.shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                            "-c", "android.intent.category.LAUNCHER", "-n", COMPONENT)
        self.save(f"{label}-launch.txt", result)
        ttid = re.search(rb"^TotalTime:\s*(\d+)", result, re.M)
        require(b"LaunchState: COLD" in result and b"Status: ok" in result and ttid
                and int(ttid.group(1)) > 0, f"{label} did not perform a timed cold launch")
        return int(ttid.group(1))

    def feed_ui(self, label):
        path = self.prefix + ".xml"
        for _ in range(3):
            self.shell("uiautomator", "dump", path)
            try:
                xml = self.shell("cat", path)
            except subprocess.CalledProcessError:
                # A hierarchy request can finish before Android exposes a root node.
                time.sleep(0.5)
                continue
            self.shell("rm", "-f", path)
            self.save(f"{label}.xml", xml)
            root = ET.fromstring(xml)
            require(root.get("rotation") == "0", f"{label}: run with the AVD in portrait")
            viewport = feed_viewport(root, self.args.renderer, label)
            if viewport is not None:
                return viewport
        raise RuntimeError(f"{label}: no populated {self.args.renderer} feed in three hierarchy dumps")

    def top_of_feed(self, label):
        first, bounds = self.feed_ui(f"{label}-before")
        require(first == 1, f"{label}: feed did not start at row 001")
        return bounds

    def swipe(self, bounds):
        left, top, right, bottom = bounds
        x = str((left + right) // 2)
        start_y = str(top + (bottom - top) * 4 // 5)
        end_y = str(top + (bottom - top) // 5)
        self.shell("input", "swipe", x, start_y, x, end_y, str(SWIPE_MS))

    def scroll(self, label, bounds):
        self.shell("dumpsys", "gfxinfo", PACKAGE, "reset")
        self.swipe(bounds)
        time.sleep(0.4)
        raw = self.shell("dumpsys", "gfxinfo", PACKAGE, "framestats")
        self.save(f"{label}-framestats.txt", raw)
        first, _ = self.feed_ui(f"{label}-after")
        require(1 < first < ROW_COUNT, f"{label}: scroll did not advance through fixture rows")
        frames = render_frames(raw.decode())
        require(frames, f"{label}: no valid HWUI frame records")
        return first, frames

    def trace_start(self, scenario):
        trace = f"/data/misc/perfetto-traces/pvcpipe-feed-{os.getpid()}-{scenario}.perfetto-trace"
        self.shell("perfetto", "--background-wait", "--txt", "-c", "-", "-o", trace,
                   data=TRACE_CONFIG.encode())
        return trace, time.monotonic() + TRACE_MS / 1000 + 0.5

    def trace_save(self, trace, deadline):
        time.sleep(max(0, deadline - time.monotonic()))
        local = self.output / Path(trace).name
        self.adb("pull", trace, str(local))
        self.shell("rm", "-f", trace)
        require(local.stat().st_size > 1024, f"Empty trace: {local}")
        return {"file": local.name, "sha256": digest(local.read_bytes())}

    def browse_item(self, label, item, selected=None):
        path = self.prefix + "-browse.xml"
        for _ in range(6):
            self.shell("uiautomator", "dump", path)
            try:
                xml = self.shell("cat", path)
            except subprocess.CalledProcessError:
                continue
            finally:
                self.shell("rm", "-f", path)
            root = ET.fromstring(xml)
            for node in root.iter("node"):
                if (node.get("package") == PACKAGE and node.get("resource-id") == f"browse_{item}"
                        and (selected is None or node.get("selected") == selected)):
                    self.save(f"{label}.xml", xml)
                    left, top, right, bottom = map(int, re.findall(r"\d+", node.attrib["bounds"]))
                    require(left < right and top < bottom, f"{label}: invalid browse target")
                    return (left + right) // 2, (top + bottom) // 2
        raise RuntimeError(f"{label}: expected Browse {item} destination item")

    def verify_restoration(self):
        self.validate_target()
        self.output.mkdir(parents=True, exist_ok=False)
        seed_hash = self.prepare()
        self.launch("restoration-start")
        self.browse_item("restoration-home-selected", "home", "true")
        x, y = self.browse_item("restoration-initial-feed-button", "feed", "false")
        self.shell("input", "tap", str(x), str(y))
        self.browse_item("restoration-feed-selected", "feed", "true")
        bounds = self.top_of_feed("restoration")
        self.swipe(bounds)
        first, _ = self.feed_ui("restoration-after-swipe")
        require(1 < first < ROW_COUNT, "Feed swipe did not advance the viewport")

        self.shell("input", "keyevent", "KEYCODE_BACK")
        self.browse_item("restoration-back-home", "home", "true")
        x, y = self.browse_item("restoration-feed-button", "feed", "false")
        self.shell("input", "tap", str(x), str(y))
        self.browse_item("restoration-feed-reselected", "feed", "true")
        after_back, back_bounds = self.feed_ui("restoration-after-back")
        require((after_back, back_bounds) == (first, bounds),
                f"Feed viewport after back and re-entry changed from row {first} to {after_back}")

        original_pid = self.shell("pidof", PACKAGE).decode().strip()
        require(original_pid.isdecimal(), "Expected a single benchmark app process")
        self.shell("input", "keyevent", "KEYCODE_HOME")
        # Keep the app's saved task state available for recreation after SIGKILL.
        for _ in range(30):
            activities = self.shell("dumpsys", "activity", "activities")
            for activity in re.split(rb"^\s*\* Hist  #\d+:", activities, flags=re.M)[1:]:
                if (COMPONENT.encode() in activity.splitlines()[0]
                        and b"state=STOPPED" in activity and b"mHaveState=true" in activity):
                    break
            else:
                time.sleep(0.5)
                continue
            self.save("restoration-task-before-kill.txt", activities)
            break
        else:
            self.save("restoration-task-before-kill.txt", activities)
            raise RuntimeError("Android did not save the stopped Feed activity")
        require(self.shell("pidof", PACKAGE).decode().strip() == original_pid,
                "App process changed before the planned kill")
        self.shell("run-as", PACKAGE, "kill", "-9", original_pid)
        for _ in range(20):
            if not self.shell("sh", "-c", f"pidof {PACKAGE} || true").strip():
                break
            time.sleep(0.25)
        else:
            raise RuntimeError("App process remained alive after SIGKILL")
        launch = self.shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                            "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", COMPONENT)
        self.save("restoration-launch-after-kill.txt", launch)
        self.save("restoration-task-after-kill.txt", self.shell("dumpsys", "activity", "activities"))
        self.browse_item("restoration-selected-after-kill", "feed", "true")
        after_kill, killed_bounds = self.feed_ui("restoration-after-kill")
        new_pid = self.shell("pidof", PACKAGE).decode().strip()
        require(new_pid.isdecimal() and new_pid != original_pid, "No new app process after SIGKILL")
        require((after_kill, killed_bounds) == (first, bounds),
                f"Feed viewport after process death changed from row {first} to {after_kill}")
        self.check_offline()
        summary = {"renderer": self.args.renderer, "serial": self.args.serial,
                   "avd_name": self.args.avd_name, "build_sha": self.args.build_sha,
                   "seed_db_sha256": seed_hash, "apk_sha256": digest(self.args.apk.read_bytes()),
                   "first_visible_after_swipe": first, "first_visible_after_back": after_back,
                   "first_visible_after_process_death": after_kill,
                   "pid_before": original_pid, "pid_after": new_pid}
        self.save_json("restoration.json", summary)
        print(json.dumps(summary, indent=2))

    def run(self):
        apk_hash = self.validate_target()
        self.output.mkdir(parents=True, exist_ok=False)
        data_sources = self.shell("perfetto", "--query")
        require(b"android.surfaceflinger.frametimeline" in data_sources,
                "The AVD must expose the Perfetto FrameTimeline data source")
        self.save("perfetto-data-sources.txt", data_sources)
        self.save_json("rig.json", {"serial": self.args.serial, "avd": self.args.avd_name,
                                   "rig": self.args.rig, "apk_sha256": apk_hash,
                                   "build_sha": self.args.build_sha, "variant": "debug",
                                   "renderer": self.args.renderer,
                                   "seed_archive_sha256": digest(ARCHIVE.read_bytes()),
                                   "requested_samples": self.args.samples, "warmups": WARMUPS})
        for name, command in {
            "fingerprint": ("getprop", "ro.build.fingerprint"),
            "sdk": ("getprop", "ro.build.version.sdk"),
            "guest_cpus_online": ("cat", "/sys/devices/system/cpu/online"),
            "display": ("dumpsys", "display"),
            "density": ("wm", "density"),
            "package": ("dumpsys", "package", PACKAGE),
        }.items():
            self.save(f"{name}.txt", self.shell(*command))
        animations = ("window_animation_scale", "transition_animation_scale",
                      "animator_duration_scale")
        self.save_json("ui-settings.json", {
            name: self.shell("settings", "get", "global", name).decode().strip()
            for name in animations
        } | {"font_scale": self.shell("settings", "get", "system", "font_scale").decode().strip()})
        self.save("trace-config.pbtxt", TRACE_CONFIG.encode())
        seed_hash = self.prepare()
        self.state("before")
        samples = []
        for iteration in range(-WARMUPS, self.args.samples):
            label = f"warmup-{iteration + WARMUPS + 1}" if iteration < 0 else f"sample-{iteration + 1:02}"
            self.force_stop()
            ttid = self.launch(label)
            bounds = self.top_of_feed(label)
            first, frames = self.scroll(label, bounds)
            sample = {"ttid_ms": ttid, "first_visible_after": first, "feed_bounds": bounds,
                      "frames": frames}
            self.save_json(f"{label}.json", sample)
            if iteration >= 0:
                samples.append(sample)
        self.state("after")
        self.check_offline()

        self.force_stop()
        trace = self.trace_start("startup")
        self.launch("trace-startup")
        bounds = self.top_of_feed("trace-startup")
        startup_trace = self.trace_save(*trace)
        trace = self.trace_start("scroll")
        self.scroll("trace-scroll", bounds)
        scroll_trace = self.trace_save(*trace)

        frames = [frame for sample in samples for frame in sample["frames"]]
        first_visible_rows = [sample["first_visible_after"] for sample in samples]
        frames_per_swipe = [len(sample["frames"]) for sample in samples]
        summary = {"samples": len(samples), "seed_db_sha256": seed_hash,
                   "traces": {"startup": startup_trace, "scroll": scroll_trace},
                   "ttid_ms": distribution([sample["ttid_ms"] for sample in samples]),
                   "frame_duration_ms": distribution([frame["duration_ms"] for frame in frames]),
                   "first_visible_after_swipe": {"min": min(first_visible_rows),
                                                 "max": max(first_visible_rows)},
                   "valid_frames_per_swipe": {"min": min(frames_per_swipe),
                                              "max": max(frames_per_swipe)},
                   "missed_frame_deadlines": sum(frame["missed_deadline"] for frame in frames)}
        self.save_json("summary.json", summary)
        print(json.dumps(summary, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd-name", required=True)
    parser.add_argument("--allow-disposable", action="store_true")
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--build-sha", required=True)
    parser.add_argument("--rig", required=True, help="Host and AVD hardware/configuration")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--samples", default=20, type=int, help="Use fewer only for smoke checks")
    parser.add_argument("--renderer", choices=FEED_RESOURCE_IDS, default="views",
                        help="Require the selected renderer in the UI. Compose resets isolated app data.")
    parser.add_argument("--restore-only", action="store_true",
                        help="Seed the Compose fixture and verify scrolled feed restoration without timing.")
    args = parser.parse_args()
    if args.restore_only and args.renderer != "compose":
        parser.error("--restore-only requires the Compose renderer")
    if args.samples < 1 or not re.fullmatch(r"[0-9a-f]{40}", args.build_sha):
        parser.error("Provide a positive sample count and a full build commit SHA")
    benchmark = Benchmark(args)
    if args.restore_only:
        benchmark.verify_restoration()
    else:
        benchmark.run()


if __name__ == "__main__":
    main()
