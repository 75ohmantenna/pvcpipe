"""Check playback and startup declarations in each packaged APK produced by CI."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

REMOVED = (
    "android.permission.SYSTEM_ALERT_WINDOW",
    "com.github.logviewer.LogcatActivity",
    "com.github.logviewer.FloatingLogcatService",
    "com.github.logviewer.FloatingWebViewService",
)
REPORT_PROVIDER = "com.github.logviewer.LogcatFileProvider"
STARTUP_FACTORY = "org.schabi.newpipe.settings.SettingsStartupComponentFactory"


def find_aapt2():
    if executable := shutil.which("aapt2"):
        return Path(executable)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk and Path("local.properties").is_file():
        for line in Path("local.properties").read_text().splitlines():
            if line.startswith("sdk.dir="):
                sdk = line.split("=", 1)[1]
                break
    if sdk:
        build_tools = Path(sdk) / "build-tools"
        versions = [path for path in build_tools.glob("*")
                    if re.fullmatch(r"\d+\.\d+\.\d+", path.name)
                    and (path / "aapt2").is_file()]
        if versions:
            return max(versions, key=lambda path: tuple(map(int, path.name.split(".")))) / "aapt2"
    raise SystemExit("Set ANDROID_HOME to an SDK with aapt2 in its build-tools directory")


def main():
    aapt2 = find_aapt2()
    failed = False
    for path in map(Path, sys.argv[1:]):
        metadata = json.loads((path / "output-metadata.json").read_text())
        if not metadata["elements"]:
            raise SystemExit(f"No APKs listed in {path}")
        for element in metadata["elements"]:
            apk = path / element["outputFile"]
            manifest = subprocess.check_output(
                [aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk],
                text=True,
            )
            violations = [f"still declares {name}" for name in REMOVED if f'"{name}"' in manifest]
            if f'"{REPORT_PROVIDER}"' not in manifest:
                violations.append(f"missing {REPORT_PROVIDER}")
            if not re.search(r"supportsPictureInPicture\(0x[0-9a-f]+\)=true", manifest):
                violations.append("Picture-in-picture support is missing or disabled")
            if not re.search(r'appComponentFactory\(0x[0-9a-f]+\)="' + re.escape(STARTUP_FACTORY) + '"', manifest):
                violations.append("settings startup component factory is missing")
            if violations:
                failed = True
                print(f"{apk}: {', '.join(violations)}", file=sys.stderr)
            else:
                print(f"Verified playback and startup manifest in {apk}")
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
