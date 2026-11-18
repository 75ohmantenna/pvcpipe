#!/usr/bin/env bash
# Provision a fresh API 34 Pixel Fold for the guarded Phase 4 posture check.
set -euo pipefail

if [[ $# != 2 || "${2:-}" != --allow-disposable || ! "${1:-}" =~ ^[a-z0-9]{8,24}$ ]]; then
  printf 'Usage: %s RUN_ID --allow-disposable\n' "$0" >&2
  exit 2
fi

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
sdk="$root/.gradle/phase1-evidence/sdk"
run_id=$1
profile=pixel_fold
api=34
port=5592
serial="emulator-$port"
name="pvcpipe_phase4_fold_api${api}_$run_id"
destination="$root/.gradle/phase4-evidence/fold-$run_id-api$api"
image="system-images;android-34;google_apis;x86_64"
adb="$sdk/platform-tools/adb"

[[ -x "$sdk/emulator/emulator" && -x "$sdk/cmdline-tools/latest/bin/avdmanager" && -x "$adb" ]]
[[ -f "$sdk/system-images/android-34/google_apis/x86_64/package.xml" ]]
if "$adb" devices | awk -v serial="$serial" 'NR > 1 && $1 == serial {present=1} END {exit !present}'; then
  printf '%s is occupied\n' "$serial" >&2
  exit 1
fi

mkdir -p -- "$(dirname -- "$destination")"
mkdir -- "$destination"
export ANDROID_HOME="$sdk"
export ANDROID_SDK_ROOT="$sdk"
export ANDROID_USER_HOME="$destination/user"
export ANDROID_AVD_HOME="$destination/avd"
mkdir -- "$ANDROID_USER_HOME" "$ANDROID_AVD_HOME"
config="$ANDROID_AVD_HOME/$name.avd/config.ini"
printf 'no\n' | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd \
  --name "$name" --device "$profile" --package "$image" \
  --path "$ANDROID_AVD_HOME/$name.avd" > "$destination/provision.log" 2>&1
rg -qxF "hw.device.name=$profile" "$config"
rg -qxF "hw.sensor.hinge=yes" "$config"
printf 'profile=%s\nimage=%s\nserial=%s\nname=%s\n' "$profile" "$image" "$serial" "$name" \
  > "$destination/profile.txt"

"$sdk/emulator/emulator" -avd "$name" -port "$port" -no-window -no-snapshot \
  -no-boot-anim -no-audio -gpu swiftshader -cores 2 -memory 3072 \
  >> "$destination/boot.log" 2>&1 &
emulator_pid=$!
# The EXIT trap only stops the child spawned above.
# shellcheck disable=SC2317
stop_emulator() {
  if jobs -pr | rg -xqF "$emulator_pid"; then
    kill -TERM "$emulator_pid" 2>/dev/null || true
    wait "$emulator_pid" || true
  fi
}
trap stop_emulator EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
for ((attempt=0; attempt<360; attempt++)); do
  kill -0 "$emulator_pid"
  current=$("$adb" -s "$serial" emu avd name 2>/dev/null | tr -d '\r' | head -n1 || true)
  if [[ "$current" == "$name" ]] &&
     [[ "$("$adb" -s "$serial" shell getprop ro.build.version.sdk 2>/dev/null)" == "$api" ]] &&
     [[ "$("$adb" -s "$serial" shell getprop ro.kernel.qemu 2>/dev/null)" == 1 ]] &&
     [[ "$("$adb" -s "$serial" shell getprop sys.boot_completed 2>/dev/null)" == 1 ]]; then
    printf 'Serial %s, AVD %s, API %s\n' "$serial" "$name" "$api" | tee "$destination/boot-ready.txt"
    wait "$emulator_pid"
    exit
  fi
  sleep 2
done
printf 'Timed out verifying %s\n' "$serial" >&2
exit 1
