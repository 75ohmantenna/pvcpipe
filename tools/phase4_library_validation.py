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
        anchored = []
        for height in (540, 520, 500, 480, 460):
            resize(410, height)
            layout = journey.wait_ui(
                f"editor-at-compact-width-{height}",
                lambda nodes: any(map(resource("browse_bar"), nodes))
                and any(map(resource(EDITOR + "_list"), nodes)),
            )
            panel = next(node for node in layout if resource(EDITOR + "_list")(node))
            left, top, right, bottom = map(int, BOUNDS.fullmatch(panel.get("bounds")).groups())
            margin = max(round(12 * density / 160), (bottom - top) // 6)
            if bottom - top - 2 * margin < round(48 * density / 160):
                continue
            center = (left + right) // 2
            for _ in range(3):
                journey.shell("input", "swipe", str(center), str(bottom - margin),
                              str(center), str(top + margin), "400")
                _, nodes = journey.ui()
                visible = occurrences(nodes)
                if visible and visible[-1][0] == 2 and 0 not in [index for index, _ in visible]:
                    anchored = visible
                    break
            if anchored:
                break
        require(anchored, "No compact viewport scrolled past the first duplicate with a full-length swipe")

        filter_query = "no-match-marker"
        playlist_filter = resource(EDITOR + "_filter")
        journey.tap("focus-playlist-filter", playlist_filter)
        journey.visible("playlist-filter-focused",
                        lambda node: playlist_filter(node) and node.get("focused") == "true")
        journey.shell("input", "text", filter_query)
        journey.visible("entered-playlist-filter",
                        lambda node: playlist_filter(node) and node.get("text") == filter_query)
        # The IME can cover the results at this viewport height.
        journey.key("KEYCODE_BACK")
        journey.visible("filter-hides-occurrences", text("No matches"))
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
