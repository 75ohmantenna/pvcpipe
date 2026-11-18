# Cached feed performance

This benchmark established in Phase 1 exercises a process-cold launch into the cached
subscription feed and a single 850 ms upward swipe through its list. It uses the
shipping activity, Room query and feed renderer from an isolated debug build.
The benchmark seed derives from the [synthetic 0.2.8 backup](../app/src/test/resources/legacy/0.2.8/README.md).
It replaces the feed links in a copy of the exported database with 300 offline
rows in fixed date order. Thumbnails and subscription notifications are disabled.

## Run on a disposable AVD

Use a dedicated KVM AVD on API 34 or newer. For comparisons, use the same image,
CPU count, RAM, renderer, display size and density, host, and app build profile.
Set the device to portrait, default font size and animation scales, airplane
mode on, and Wi-Fi off. Keep the AVD awake and unlocked. Let boot activity
settle and pause other emulators and CPU-intensive work during collection.
Record the host CPU, emulator version and launch flags in the rig notes.
Use the actual guest CPU count when a host limitation changes the requested
count. A fresh AVD may spend several minutes optimizing system packages after
first boot.

Build and install an APK with the benchmark's dedicated package identity.
Substitute the AVD serial, its exact name, and rig details below.

```sh
./gradlew :app:assembleDebug -Ppvcpipe.debugVerificationId=phase1perf
apk=app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5584 install "$apk"
python3 tools/feed_performance.py \
  --serial emulator-5584 --avd-name Phase1_Performance_API34 --allow-disposable \
  --apk "$apk" --build-sha "$(rtk git rev-parse HEAD)" \
  --rig 'Record the host CPU, emulator version, system image, RAM, CPUs and GPU flags' \
  --output build/feed-perf-run-1
```

The driver verifies the emulator's identity, Android version, offline state
and the installed APK hash before replacing the isolated package's database
and preferences. It grants notification permission to keep the prompt out of
the launch path. The output directory must be new. Record any local app changes
alongside the SHA if the APK came from a dirty worktree.

Use the default `--renderer views` for the 0.2.8 baseline and `--renderer compose`
for the migrated feed. Compose mode clears the isolated `phase1perf` app's data
once on the verified disposable, offline AVD before writing the same database
and preferences fixture. This ensures the first warmup imports the seeded legacy
settings even when repeating the run. The Compose list exports the accessibility
resource ID `pvcpipe_feed_list` so the dump can confirm that the selected renderer
shows the fixture rows. Use a separate output directory for each run.

## Read the results

The default is two excluded warmups followed by 20 samples. Each iteration
force-stops the package and checks that Activity Manager reports a cold launch.
The measured startup value is `am start -W`'s `TotalTime` in milliseconds.
The UI dump separately confirms the first fixture row is visible after the
measured first draw. Host filesystem and ART caches stay in their normal
steady state. [Android startup timing](https://developer.android.com/topic/performance/issues/launch-time)

Each swipe starts from row 001. The driver resets HWUI counters, swipes
from 80% to 20% of the list height and waits 400 ms for remaining frames.
A second hierarchy must show the list advanced. The script calculates
`FrameCompleted - IntendedVsync` on unflagged valid HWUI records, plus the
count where `FrameCompleted > FrameDeadline`. It rejects a scroll that yielded
no valid frames or may have filled the 120-frame ring. The summary pools
measured frame records and reports nearest-rank p50, p90, p95 and p99 for both
timing distributions, along with range, sample counts and frames per swipe.
The raw records and per-iteration values remain available to inspect variation.
Check the list bounds and row advance alongside the timing distributions when
row height or viewport size differs between renderers.

Separate startup and scroll Perfetto traces capture CPU scheduling and the
system FrameTimeline. Open the traces locally and inspect the PVCPipe process
and surface. FrameTimeline adds presentation evidence beyond the app-side HWUI
records. The timed sample pool excludes the traced iterations. Compare two
separate complete runs before calling a change a regression. Preserve each
run's rig metadata, APK and fixture hashes, launch logs, feed hierarchy,
raw frames, traces and before/after device and available host power and thermal state.
AVD battery and thermal readings reflect the emulator. Keep these results
separate from physical-device measurements. [Perfetto FrameTimeline](https://perfetto.dev/docs/data-sources/frametimeline)

## 0.2.8 AVD baseline, 2026-11-18

The 20 measured iterations ran from 10:00 to 10:07 UTC after two excluded
warmups. All launches were process-cold, and all swipes advanced the first
visible row from 001 to 005. Each swipe produced 15 to 18 valid HWUI records.
297 of the 324 pooled records missed their app-side frame deadline.

| Metric | Count | Min | p50 | p90 | p95 | p99 | Max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Cold TTID, ms | 20 | 5683 | 6101 | 6427 | 6537 | 6823 | 6823 |
| HWUI frame duration, ms | 324 | 28.178 | 100.201 | 136.439 | 150.214 | 167.928 | 200.139 |

- App sources `1f9d23d79a138cc1729871008feb0147b17611cf`, version 0.2.8
  (1000208), isolated `phase1perf` debug build. A local test-provider change
  preserved the default configuration for this variant. Android reported
  `run-from-apk` before and after the run.
- Pixel 4 profile, Android 14 Google APIs x86_64 image revision 14,
  `google/sdk_gphone64_x86_64/emu64xa:14/UE1A.230829.050/12077443:userdebug/dev-keys`.
  Emulator 37.2.13.0 (16740729), KVM, one effective guest vCPU, 2560 MiB guest
  RAM and SwiftShader at 1080 × 2280, 440 dpi, 60 Hz. Launch flags were
  `-no-window -no-audio -no-boot-anim -no-snapshot -accel on -gpu swiftshader_indirect -cores 1 -memory 2048`.
- Intel Core i7 Q720 host with four cores, eight threads, 7.7 GiB RAM and
  Linux 7.0.0-43-generic. AC stayed connected. The emulator reported thermal
  status 0 and a test sensor reading of 30.8 °C before and after sample capture
  and after traces. Host core sensors rose from 57–58 °C to 62–63 °C.
- A post-boot System UI ANR was dismissed before capture. Setup also briefly
  force-stopped Google Play services, which automatically restarted. Only
  the complete run on the settled AVD contributes to the table.

The retained local artifacts are in `.gradle/phase1-evidence/feed-perf-baseline/` with the measured
and excluded iterations, power and thermal readings, and `summary.json`.
The startup and scroll traces contain scheduler packets and 35 and 25 actual
PVCPipe FrameTimeline surface starts, respectively. The benchmark APK is
`.gradle/phase1-evidence/apks/perf.apk`.

| Artifact | SHA-256 |
| --- | --- |
| `perf.apk` | `d23d3efa37b4a51693e8ebd62a6ffed94bb2708ffb51fb74b829bc5cc1c008c5` |
| `feed-v1.db` | `b849103735c622a8492b6c5e3d488496492efcd3ee1b08115cf0d2ff43743715` |
| `summary.json` | `acf3899084392722466336637d404b478601d7f3ea3177b4290f70b0e03e6591` |
| `pvcpipe-feed-36060-startup.perfetto-trace` | `6872fb633bccc8afb3b2f0eb67cfb9c6f53f386d108924dfd89ad26278eabe05` |
| `pvcpipe-feed-36060-scroll.perfetto-trace` | `407415abd0ee2663d6d653ff2f7caf810cef5999e4770298d18300d32b986d88` |
