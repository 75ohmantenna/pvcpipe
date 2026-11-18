#!/usr/bin/env bash
# Clone a retained Phase 1 guest into a new Phase 3 workspace and cold boot it.
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
case "${1:-}" in
  34)
    port=5588
    sdk="$root/.gradle/phase1-evidence/sdk"
    ;;
  37)
    port=5590
    sdk="${ANDROID_HOME:?Set the Android SDK path}"
    ;;
  *)
    printf 'Usage: %s {34|37} RUN_ID [--resume]\n' "$0" >&2
    exit 2
    ;;
esac

api=$1
run_id=${2:?Specify a unique lowercase alphanumeric run ID}
[[ "$run_id" =~ ^[a-z0-9]{8,24}$ ]]
mode="${3:-}"
[[ "$mode" == "" || "$mode" == --resume ]]
serial="emulator-$port"
name="pvcpipe_phase3_api${api}_$run_id"
phase="$root/.gradle/phase1-evidence"
baseline="pvcpipe_phase1_api${api}_20261118"
source="$phase/avd/$baseline.avd"
destination="$root/.gradle/phase3-evidence/clone-$run_id-api$api"
[[ -x "$sdk/emulator/emulator" && -f "$source/config.ini" ]]
if adb devices | awk -v serial="$serial" 'NR > 1 && $1 == serial {present=1} END {exit !present}'; then
  printf '%s is occupied\n' "$serial" >&2
  exit 1
fi
if pgrep -fa -- '[q]emu-system-.*-avd pvcpipe_phase1_api' >/dev/null; then
  printf 'A Phase 1 source guest is running\n' >&2
  exit 1
fi
mkdir -p "$root/.gradle/phase3-evidence"
export ANDROID_AVD_HOME="$destination"
source_images=("$source"/userdata*.img* "$source"/encryptionkey.img* "$source"/cache.img*)
if [[ "$mode" == --resume ]]; then
  [[ -f "$destination/boot-ready.txt" && -f "$destination/source-after.sha256" ]]
  cmp "$destination/source-before.sha256" "$destination/source-after.sha256"
  [[ "$(sed -n 's/^path=//p' "$destination/$name.ini")" == "$destination/$name.avd" ]]
else
  mkdir "$destination"
  sha256sum "${source_images[@]}" > "$destination/source-before.sha256"
  cp -a --reflink=auto -- "$source" "$destination/$name.avd"
  printf 'avd.ini.encoding=UTF-8\npath=%s/%s.avd\ntarget=android-%s\n' \
    "$destination" "$name" "$api" > "$destination/$name.ini"
fi
# Remove clone lock metadata only. The source is outside this destination.
rm -f -- "$destination/$name.avd/multiinstance.lock" "$destination/$name.avd/hardware-qemu.ini"
sha256sum --quiet -c "$destination/source-before.sha256"
for original in "${source_images[@]}"; do
  copy="$destination/$name.avd/${original##*/}"
  [[ -f "$copy" && ! -L "$copy" ]]
  if [[ "$copy" == *.qcow2 ]]; then
    qemu-img info --backing-chain --output=json "$copy" |
      python3 -c 'import json, pathlib, sys
directory = pathlib.Path(sys.argv[1]).resolve()
for disk in json.load(sys.stdin):
    path = pathlib.Path(disk["filename"]).resolve()
    if path.parent != directory:
        raise SystemExit(f"Clone disk references a file outside its own directory: {path}")' \
        "$destination/$name.avd"
  fi
done
# No snapshots or activity on a pre-existing VM. The port is paired with the device driver.
ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk" \
  "$sdk/emulator/emulator" -avd "$name" -port "$port" -no-window -no-snapshot \
  -no-boot-anim -no-audio -gpu swiftshader -cores 2 -memory 2048 \
  >> "$destination/boot.log" 2>&1 &
emulator_pid=$!
# The EXIT trap invokes this function.
# shellcheck disable=SC2317
record_baseline_after_run() {
  if jobs -pr | rg -xqF "$emulator_pid"; then
    kill -TERM "$emulator_pid" 2>/dev/null || true
    wait "$emulator_pid" || true
  fi
  sha256sum "${source_images[@]}" > "$destination/source-after.sha256"
  cmp "$destination/source-before.sha256" "$destination/source-after.sha256"
}
trap record_baseline_after_run EXIT
for ((n=0; n<360; n++)); do
  kill -0 "$emulator_pid"
  current=$(adb -s "$serial" emu avd name 2>/dev/null | tr -d '\r' | head -n1 || true)
  if [[ "$current" == "$name" ]] &&
     [[ "$(adb -s "$serial" shell getprop ro.build.version.sdk 2>/dev/null)" == "$api" ]] &&
     [[ "$(adb -s "$serial" shell getprop ro.kernel.qemu 2>/dev/null)" == 1 ]] &&
     [[ "$(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null)" == 1 ]]; then
    printf 'Serial %s, AVD %s, API %s\n' "$serial" "$name" "$api" |
      tee "$destination/boot-ready.txt"
    wait "$emulator_pid"
    exit
  fi
  sleep 2
done
printf 'Timed out verifying %s\n' "$serial" >&2
exit 1
