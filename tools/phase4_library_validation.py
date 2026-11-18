"""Exercise mounted Library panes using the retained clone's read-only playlist fixture."""

import re

from phase2_upgrade_validation import require
from restore_emulator_validation import PACKAGE

EDITOR = "library_playlist_editor"
ROOT = "library_bookmarks"
HISTORY = "library_watch_history"
BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def resource(name):
    return lambda node: node.get("resource-id", "").rsplit("/", 1)[-1] == name


def text(value):
    return lambda node: value in (node.get("text"), node.get("content-desc"))


def occurrences(nodes):
    found = []
    prefix = EDITOR + "_row_"
    for node in nodes:
        name = node.get("resource-id", "").rsplit("/", 1)[-1]
        if name.startswith(prefix):
            bounds = tuple(map(int, BOUNDS.fullmatch(node.get("bounds")).groups()))
            found.append((int(name.removeprefix(prefix)), bounds))
    return sorted(found, key=lambda row: row[1][1])


def run_library(journey):
    font = journey.setting("system", "font_scale")
    size = journey.shell("wm", "size").stdout.decode()
    original_override = re.search(r"Override size: (\d+x\d+)", size)
    density_output = journey.shell("wm", "density").stdout.decode()
    density = int(re.findall(r"density: (\d+)", density_output)[-1])

    def resize(width, height):
        size = f"{round(density * width / 160)}x{round(density * height / 160)}"
        journey.shell("wm", "size", size)
        require(f"Override size: {size}" in journey.shell("wm", "size").stdout.decode(),
                "Library display size override did not apply")

    def switch_root(label, root):
        journey.tap(label, resource("browse_" + root))

    try:
        journey.put_setting("system", "font_scale", "1.0")
        resize(1050, 660)
        journey.fresh_home()
        switch_root("open-library", "library")
        journey.visible("expanded-library", resource(ROOT + "_filter"))
        journey.tap("select-upgraded-playlist", text("Fixture playlist"))
        journey.wait_ui("ordered-duplicate-occurrences", lambda nodes:
                        [index for index, _ in occurrences(nodes)] == [0, 1, 2])

        journey.put_setting("system", "font_scale", "2.0")
        resize(410, 460)
        journey.visible("editor-at-compact-width", resource(EDITOR + "_filter"))
        for _ in range(3):
            _, nodes = journey.ui()
            panel = next((n for n in nodes if resource(EDITOR + "_list")(n)), None)
            if panel is None:
                continue
            left, top, right, bottom = map(int, BOUNDS.fullmatch(panel.get("bounds")).groups())
            center = (left + right) // 2
            margin = max(12, (bottom - top) // 5)
            require(top + margin < bottom - margin, "Playlist list is too small to scroll")
            journey.shell("input", "swipe", str(center), str(bottom - margin),
                          str(center), str(top + margin), "500")
        anchored = occurrences(journey.visible("second-duplicate-anchor", resource(EDITOR + "_row_2")))
        require(anchored and anchored[-1][0] == 2 and len(anchored) < 3,
                "Compact viewport did not scroll past the first duplicate")

        filter_query = "no-match-marker"
        journey.tap("focus-playlist-filter", resource(EDITOR + "_filter"))
        journey.shell("input", "text", filter_query)
        journey.visible("filter-hides-occurrences", text("No matches"))
        journey.key("KEYCODE_BACK")
        journey.visible("compact-filter-before-switch", text(filter_query))
        switch_root("library-to-home", "home")
        journey.home("home-between-library-visits")
        switch_root("restore-library-root", "library")
        journey.visible("filter-after-root-switch", text(filter_query))

        old_pid = journey.pid()
        require(old_pid.isdecimal(), "Library process did not start")
        journey.key("KEYCODE_HOME")
        journey.wait_ui("library-backgrounded", lambda nodes: bool(nodes)
                        and not any(node.get("package") == PACKAGE for node in nodes))
        journey.kill_background(old_pid)
        journey.wait_until("library-process-death", lambda: not journey.pid())
        journey.launcher()
        journey.visible("filter-after-library-process-death", text(filter_query))
        require(journey.pid().isdecimal() and journey.pid() != old_pid, "Library PID did not change")
        journey.tap("clear-library-filter", text("Clear filter"))
        journey.wait_ui("exact-second-duplicate-anchor-restored",
                        lambda nodes: occurrences(nodes) == anchored)

        journey.put_setting("system", "font_scale", "1.0")
        resize(1050, 660)
        journey.wait_ui("expanded-editor-retained", lambda nodes:
                        [index for index, _ in occurrences(nodes)] == [0, 1, 2])
        journey.tap("close-selected-editor", text("Back to playlists"))
        journey.tap("watch-history-entry", text("Watch history"))
        journey.visible("retained-history-row", resource(HISTORY + "_row_101"))
        journey.key("KEYCODE_BACK")
        journey.visible("return-from-history", resource(ROOT + "_filter"))
        journey.event("library", observed="duplicate-anchor-filter-root-switch-process-recreation-resize-history")
    finally:
        journey.device.guard()
        journey.put_setting("system", "font_scale", font)
        journey.shell("wm", "size", original_override.group(1) if original_override else "reset")
