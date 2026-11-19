#!/usr/bin/env python3
"""Record TalkBack focus and folded/unfolded browsing on a guarded disposable clone.

The state scenario in phase4_device_validation.py covers D-pad input, 200% font
and display resizing. This driver uses a real TalkBack service and Android's
reported fold postures when available. TalkBack speech is not measured. Start
with the exact candidate APK and (where TalkBack is installed) its matching
debug instrumentation APK already installed. Use English app labels. Use
--foldable with a fresh API 34 Pixel Fold started by phase4_foldable.sh.
"""

import argparse
import json
from pathlib import Path
import re
import shlex
import struct
import subprocess
import time
import uuid

from phase2_upgrade_validation import ROOT, Device, require, sha256
from phase3_device_validation import Clone, PORTS
from phase4_device_validation import Journey, MAIN, SEARCH, identified
from restore_emulator_validation import NORMAL, PACKAGE, TEST_PACKAGE
from subscriptions_screen_validation import TALKBACK

TALKBACK_PACKAGE = TALKBACK.split("/")[0]
TEST = "org.schabi.newpipe.navigation.BrowseTalkBackDeviceTest"
POSTURE = re.compile(r"DeviceState\{identifier=(\d+), name='([^']+)'")
TALKBACK_STAGES = ("library", "bookmarks-heading", "history-button", "history-heading")


# InputReader reports both the app's logical coordinates and the physical touch surface.
INPUT_VIEWPORT = re.compile(
    r"Viewport INTERNAL: displayId=0,[^\n]*orientation=([0-3]), [^\n]*?"
    r"logicalFrame=\[([^\]]+)\], physicalFrame=\[([^\]]+)\], deviceSize=\[([^\]]+)\], isActive=\[1\]"
)
TOUCH_AXES = re.compile(r"Raw Touch Axes:\s+X: min=(-?\d+), max=(-?\d+)[^\n]*\n"
                        r"\s+Y: min=(-?\d+), max=(-?\d+)")


def raw_touch_point(input_dump, x, y):
    for block in re.split(r"^  Device \d+: ", input_dump, flags=re.MULTILINE):
        if not block.startswith("virtio_input_multi_touch_"):
            continue
        viewport = INPUT_VIEWPORT.search(block)
        axes = TOUCH_AXES.search(block)
        if viewport and axes and "Touch Input Mapper (mode - DIRECT)" in block:
            break
    else:
        raise AssertionError("No active display-0 virtual touchscreen viewport")

    require("OrientationAware: true" in block
            and re.search(r"^[ \t]+InputDeviceOrientation: (?:0|Rotation0)$", block, re.MULTILINE),
            "Unexpected virtual touchscreen calibration")
    rotation, logical, physical, device = viewport.groups()
    left, top, right, bottom = map(int, logical.split(", "))
    p_left, p_top, p_right, p_bottom = map(int, physical.split(", "))
    device_width, device_height = map(int, device.split(", "))
    require(left <= x < right and top <= y < bottom, f"Touch target {(x, y)} outside logical viewport {logical}")
    require(0 <= p_left < p_right <= device_width and 0 <= p_top < p_bottom <= device_height,
            f"Invalid physical touch viewport {physical} in {device}")
    u = (p_left + (x - left) * (p_right - p_left) / (right - left)) / device_width
    v = (p_top + (y - top) * (p_bottom - p_top) / (bottom - top)) / device_height
    # Undo the display rotation to address the touchscreen's natural axes.
    u, v = ((u, v), (1 - v, u), (1 - u, 1 - v), (v, 1 - u))[int(rotation)]
    x_min, x_max, y_min, y_max = map(int, axes.groups())
    return (round(x_min + u * (x_max - x_min)), round(y_min + v * (y_max - y_min)))


class Foldable(Device):
    def __init__(self, run_id):
        self.api = 34
        self.serial = "emulator-5592"
        self.name = f"pvcpipe_phase4_fold_api34_{run_id}"
        directory = ROOT / f".gradle/phase4-evidence/fold-{run_id}-api34"
        config = directory / f"avd/{self.name}.avd/config.ini"
        profile = directory / "profile.txt"
        boot = directory / "boot-ready.txt"
        require(config.is_file() and profile.is_file() and boot.is_file(),
                "Expected a fresh local Pixel Fold AVD created by phase4_foldable.sh")
        require(boot.read_text().strip() == f"Serial {self.serial}, AVD {self.name}, API {self.api}",
                "Pixel Fold boot marker differs from the expected target")
        require({"hw.device.name=pixel_fold", "hw.sensor.hinge=yes"} <= set(config.read_text().splitlines()),
                "Pixel Fold AVD configuration changed")
        require({f"serial={self.serial}", f"name={self.name}",
                 "profile=pixel_fold", "image=system-images;android-34;google_apis;x86_64"}
                == set(profile.read_text().splitlines()), "Unexpected Pixel Fold profile metadata")


class AccessibilityJourney(Journey):
    def fold(self):
        available = self.shell("cmd", "device_state", "print-states", check=False)
        contents = (available.stdout + available.stderr).decode(errors="replace")
        self.output.joinpath("supported-postures.txt").write_text(contents)
        states = {name.upper(): index for index, name in POSTURE.findall(contents)}
        folded = states.get("CLOSED") or states.get("FOLDED")
        unfolded = states.get("OPEN") or states.get("OPENED") or states.get("UNFOLDED")
        if folded is None or unfolded is None or folded == unfolded:
            self.event("fold", status="skipped", reason="AVD has no identified closed/open posture pair",
                       supported_states=states)
            return

        native_fold = isinstance(self.device, Foldable)
        original = self.shell("cmd", "device_state", "state").stdout.decode()
        previous_override = re.search(r"Override state: DeviceState\{identifier=(\d+)", original)
        original_id = self.current_posture()
        require(original_id.isdecimal(), f"Unexpected original posture: {original_id}")
        self.output.joinpath("initial-posture.txt").write_text(original)
        if native_fold:
            require(previous_override is None and original_id in (folded, unfolded),
                    "The fresh Pixel Fold must begin in its physical folded or unfolded state")
        try:
            self.fresh_home()
            self.shortcut("SEARCH")
            self.tap("fold-search-field", identified(SEARCH))
            self.shell("input", "text", "phase4fold")
            match_draft = lambda n: identified(SEARCH)(n) and n.get("text") == "phase4fold"
            self.visible("fold-search-draft", match_draft)
            self.key("KEYCODE_BACK")
            first, second = (
                (("folded", folded), ("unfolded", unfolded)) if original_id != folded
                else (("unfolded", unfolded), ("folded", folded))
            )
            for name, state in (first, second):
                if native_fold:
                    self.set_physical_fold(name == "folded")
                else:
                    self.shell("cmd", "device_state", "state", state)
                self.wait_until(name + " state", lambda: self.current_posture() == state)
                self.key("KEYCODE_WAKEUP")
                self.shell("wm", "dismiss-keyguard")
                self.visible(name + "-keeps-search-draft", match_draft)
                require(self.current_posture() == state, f"App lost committed {name} posture")
                self.output.joinpath(name + "-displays.txt").write_bytes(
                    self.shell("dumpsys", "window", "displays").stdout)
                screenshot = self.posture_screenshot(name, native_fold)
                self.output.joinpath(name + ".png").write_bytes(screenshot)
                self.event("fold", status="observed", posture=name, committed_state=state,
                           method="emulated-hinge" if native_fold else "android-state-override",
                           display_pixels=struct.unpack(">II", screenshot[16:24]), search_draft_retained=True)
        finally:
            self.device.guard()
            if native_fold:
                if self.current_posture() != original_id:
                    self.set_physical_fold(original_id == folded)
            else:
                self.shell("cmd", "device_state", "state", previous_override[1] if previous_override else "reset")
            self.wait_until("original posture", lambda: self.current_posture() == original_id)

    def posture_screenshot(self, name, native_fold):
        screenshot = b""

        def capture():
            nonlocal screenshot
            arguments = ["exec-out", "screencap", "-p"]
            if native_fold:
                devices = self.shell("dumpsys", "display").stdout
                active = re.findall(
                    rb'DisplayDeviceInfo\{"Built-in Screen": uniqueId="local:(\d+)",'
                    rb'[^\n]*?, state ON, committedState ON,', devices)
                if len(active) != 1:
                    return False
                # Android swaps the physical panel while retaining logical display 0.
                arguments.extend(("-d", active[0].decode()))
                self.output.joinpath(name + "-display-devices.txt").write_bytes(devices)
            result = self.device.adb(*arguments, check=False)
            screenshot = result.stdout
            return result.returncode == 0 and screenshot.startswith(b"\x89PNG\r\n\x1a\n")

        self.wait_until(name + " screen capture", capture)
        return screenshot

    def set_physical_fold(self, folded):
        command = "fold" if folded else "unfold"
        result = self.device.adb("emu", command)
        require(b"OK" in result.stdout and b"KO" not in result.stdout,
                f"Emulator console rejected {command}: {result.stdout!r}")

    def current_posture(self):
        return self.shell("cmd", "device_state", "print-state").stdout.decode().strip()

    def touch(self, target, double=False):
        # Console event send writes Linux MT slot events directly to display 0.
        # Console mouse input can be scaled differently by emulator feature flags.
        dump = self.shell("dumpsys", "input").stdout.decode(errors="replace")
        x, y = raw_touch_point(dump, target["x"], target["y"])
        self.event("talkback-touch", label=target["label"], logical=[target["x"], target["y"]],
                   raw=[x, y], gesture="double-tap" if double else "explore")
        for contact in range(2 if double else 1):
            tracking_id = (time.monotonic_ns() + contact) % 65535
            press = ("3:47:0", f"3:57:{tracking_id}", f"3:53:{x}", f"3:54:{y}",
                     "3:58:512", "3:48:96", "0:0:0")
            release = ("3:47:0", "3:58:0", "3:57:-1", "0:0:0")
            try:
                self.send_touch_events(press)
                # A held finger lets TalkBack synthesize its touch-exploration hover.
                time.sleep(.06 if double else .65)
            finally:
                self.send_touch_events(release)
            if double and contact == 0:
                time.sleep(.06)

    def send_touch_events(self, events):
        result = self.device.adb("emu", "event", "send", *events)
        require(b"OK" in result.stdout and b"KO" not in result.stdout,
                f"Emulator rejected raw touchscreen input: {result.stdout!r}")

    def read_marker(self, exchange, name, process, timeout=100, on_poll=None):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            result = self.shell("run-as", PACKAGE, "cat", f"{exchange}/{name}.json", check=False)
            if result.returncode == 0:
                self.output.joinpath(name + ".json").write_bytes(result.stdout)
                return json.loads(result.stdout)
            if process.poll() is not None:
                break
            if on_poll is not None:
                on_poll()
            time.sleep(1)
        raise AssertionError(f"Missing TalkBack checkpoint {name}. See talkback-instrumentation.txt")

    def talkback(self, test_apk):
        installed = self.shell("pm", "list", "packages", "--user", "0", TALKBACK_PACKAGE).stdout
        if f"package:{TALKBACK_PACKAGE}".encode() not in installed.splitlines():
            self.event("talkback", status="skipped", reason="TalkBack package is absent")
            return
        require(test_apk is not None, "--test-apk required when TalkBack is installed")
        digest = sha256(test_apk.read_bytes())
        self.device.assert_apk({"package": TEST_PACKAGE, "apk_sha256": digest})
        keys = ("enabled_accessibility_services", "accessibility_enabled")
        settings = {key: self.setting("secure", key) for key in keys}
        self.output.joinpath("accessibility-settings-before.json").write_text(json.dumps(settings, indent=2))
        nonce = uuid.uuid4().hex
        exchange = "files/phase4-accessibility-" + nonce
        self.shell("run-as", PACKAGE, "mkdir", "-p", exchange)
        try:
            self.shell("run-as", PACKAGE, "touch", f"{exchange}/allow")
            self.shell("am", "force-stop", "--user", "0", "com.android.cli.interact.instrumentation")
            self.shell("am", "force-stop", "--user", "0", PACKAGE)
            self.key("KEYCODE_WAKEUP")
            self.shell("wm", "dismiss-keyguard")
            self.put_setting("secure", keys[0], TALKBACK)
            self.put_setting("secure", keys[1], "1")
            command = ("am", "instrument", "--user", "0", "-w", "-r", "-e", "class", TEST,
                       "-e", "phase4AccessibilityNonce", nonce, f"{TEST_PACKAGE}/{NORMAL}")
            log = self.output / "talkback-instrumentation.txt"
            with log.open("wb") as stream:
                process = subprocess.Popen(
                    ["adb", "-s", self.device.serial, "shell", "-T", shlex.join(command)],
                    stdout=stream, stderr=subprocess.STDOUT)
                recoveries = 0

                def record_recovery(focus_stage=None, target=None):
                    nonlocal recoveries
                    if recoveries >= 2:
                        return
                    name = f"dialog-recovery-{recoveries + 1}"
                    marker = self.shell("run-as", PACKAGE, "cat", f"{exchange}/{name}.json", check=False)
                    if marker.returncode != 0:
                        return
                    recoveries += 1
                    self.output.joinpath(name + ".json").write_bytes(marker.stdout)
                    event = json.loads(marker.stdout)
                    self.event("talkback-dialog-recovery", **event)
                    if event.get("appRestored") and event["phase"] == "focus" and event["stage"] == focus_stage:
                        self.touch(target)

                try:
                    for stage, timeout in (("runner-started", 180), ("talkback-bound", 150),
                                           ("automation-connected", 90)):
                        self.read_marker(exchange, stage, process, timeout)
                        self.event("talkback-startup", stage=stage)
                    launch = self.shell("am", "start", "--user", "0", "-n", MAIN, "-f", "0x10008000",
                                        "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER")
                    self.output.joinpath("talkback-activity-launch.txt").write_bytes(launch.stdout + launch.stderr)
                    require(b"Error" not in launch.stdout + launch.stderr, "Could not launch TalkBack browse activity")
                    for stage in TALKBACK_STAGES:
                        target = self.read_marker(exchange, stage + "-ready", process)
                        self.touch(target)
                        focus_retry_at = time.monotonic() + 5

                        def retry_exploration():
                            nonlocal focus_retry_at
                            record_recovery(stage, target)
                            if time.monotonic() >= focus_retry_at:
                                # TalkBack can still be assigning focus as the new page appears.
                                focus_retry_at = float("inf")
                                self.event("talkback-exploration-retry", stage=stage)
                                self.touch(target)

                        focus = self.read_marker(exchange, stage + "-focused", process,
                                                 on_poll=retry_exploration)
                        require(focus["accessibilityFocused"] and focus["heading"] == stage.endswith("-heading"),
                                f"Unexpected accessibility focus for {stage}")
                        self.event("talkback-focus", stage=stage, **focus)
                        if target["activate"]:
                            # Let the exploration tap expire before sending a distinct double tap.
                            time.sleep(.45)
                            self.touch(target, double=True)
                            # Give TalkBack time to place its initial focus on the new screen.
                            time.sleep(.45)
                    require(process.wait(timeout=25) == 0, "TalkBack instrumentation command failed")
                except (AssertionError, subprocess.TimeoutExpired):
                    tree = self.shell("run-as", PACKAGE, "cat", f"{exchange}/failure-tree.json", check=False)
                    if tree.returncode == 0:
                        self.output.joinpath("failure-tree.json").write_bytes(tree.stdout)
                    raise
                finally:
                    record_recovery()
                    record_recovery()
                    if process.poll() is None:
                        process.terminate()
                        process.wait(timeout=10)
                        self.device.guard()
                        self.shell("am", "force-stop", "--user", "0", PACKAGE)
            require("OK (1 test)" in log.read_text(), "See talkback-instrumentation.txt")
            self.event("talkback", status="passed", test_apk_sha256=digest,
                       observed="touch exploration, heading focus, and double-tap navigation",
                       speech_verified=False)
        finally:
            self.device.guard()
            try:
                for key, value in settings.items():
                    self.put_setting("secure", key, value)
                require(all(self.setting("secure", key) == value for key, value in settings.items()),
                        "Accessibility settings did not restore")
            finally:
                self.shell("run-as", PACKAGE, "rm", "-r", exchange)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=int, choices=PORTS, required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--foldable", action="store_true", help="Use the API 34 Pixel Fold at emulator-5592")
    parser.add_argument("--allow-disposable", action="store_true", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--test-apk", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--scenario", choices=("fold", "talkback", "all"), default="all")
    args = parser.parse_args()
    require(re.fullmatch(r"[a-z0-9]{8,24}", args.run_id), "Invalid disposable clone run ID")
    require(not args.foldable or args.api == 34, "The foldable AVD is available for API 34 only")
    device = Foldable(args.run_id) if args.foldable else Clone(args.api, args.run_id)
    device.guard()
    digest = sha256(args.apk.read_bytes())
    device.assert_apk({"package": PACKAGE, "apk_sha256": digest})
    args.output.mkdir(parents=True, exist_ok=False)
    journey = AccessibilityJourney(device, args.output)
    journey.event("target", serial=device.serial, avd=device.name, apk_sha256=digest,
                  api=args.api, fingerprint=device.prop("ro.build.fingerprint"))
    if args.scenario in ("fold", "all"):
        try:
            journey.fold()
        finally:
            device.guard()
            journey.shell("rm", "-f", journey.ui_path)
    if args.scenario in ("talkback", "all"):
        device.guard()
        journey.talkback(args.test_apk)


if __name__ == "__main__":
    main()
