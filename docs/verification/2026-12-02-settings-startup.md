# Settings startup verification: December 2, 2026

The settings generation gate validates the selected snapshot before legacy
restore, credential migration or publication. Offline domain and storage
tests exercised zero-byte and corrupt files, unsupported versions, invalid
known types, a valid empty generation and interrupted first staging.
Rejected fixtures kept their bytes and did not call the activation hook.
Twenty-five focused Robolectric tests passed first using checksum-verified
cached jars and retained host-test resources, then again via the ordinary
`:app:testDebugUnitTest` task. The tests cover the settings bridge, startup
routing and restore sequencing, including rejection of a typed-but-invalid
settings file without replacing legacy settings.

The default build initially could not read some locked AndroidX dependency
metadata. For the later run, a local, temporary Gradle repository supplied
the exact archived metadata and artifacts for 17 components. Every supplied
file matched the checked-in SHA-256 pin; Gradle's strict verification and
dependency locks stayed enabled. No checked-in repository setup, artifact
version, or lock entry changed. The normal debug APK built successfully and
passed the packaged playback and startup manifest check.

A disposable Android 14 clone ran a separately signed component harness,
not a PVCpipe release build. It used the recovery activity, service and
component factory from the working tree. The harness app supplied synthetic
startup outcomes and probe implementations of the normal activities and
services. The installed harness APK SHA-256 was
`2e9f7e3177adff645b80065eea773ae3f797366a99153f444abde00a4873077b`.

- The healthy launcher used the original probe activity.
- Damaged launcher and incompatible deep-link starts displayed different
  recovery explanations, without starting the original activity.
- Unavailable storage showed the manual Retry control. The harness did not
  exercise the restart itself.
- A blocked media browser bind returned no binder. Foreground starts for
  both the media and download components stopped without starting their
  normal service implementations or crashing the harness process.
- The isolated Android manifest merge selected the custom factory for both
  normal and debug configurations while keeping their application classes.
  The packaged-manifest check accepted the harness's factory and rejected
  the factory in the old APK.

## Normal debug build on Android 14

A second run used the ordinary debug APK from the restored Gradle build,
signed with the laptop's existing debug key. The installed APK SHA-256 was
`4f550c19b32b77ea3888c522744ec81741166a9785f873fa1e454d473076d272`. This was not a release artifact.
A healthy cold launch created the actual settings store in the synthetic
installation. An unreadable protobuf, a known preference with the wrong
type and a readable future format were injected separately. The launcher
and deep link reached the expected recovery screen. Settings bytes,
legacy preferences, database files and the restore sentinel stayed
unchanged; the legacy credential canary was not migrated.

An exported PlayerService foreground start did not crash the blocked
process, leave the player service running, or change the protected files.
For otherwise unavailable storage, replacing the test obstruction with
the exact previously saved settings and tapping Retry launched a clean
MainActivity in a new process without replaying the deep link.

The normal task saved an Android activity-state bundle, then the app process
was killed in the background. After injecting corruption, opening the same
task from Recents restored it into the recovery screen in a new process.
The original task ID matched and the protected files were unchanged.
The emulator was shut down; the original synthetic source image hashes
were unchanged.

The production release APK, Android 17, persisted document grants for the
next release, real queued-worker resumption, and direct Android starts of
the private DownloadManagerService remain separate checks. See the
[release upgrade checkpoint](../release-upgrade-checkpoint.md).

See the [December 4 signed Phase 6 checkpoint](2026-12-04-phase-6-checkpoint.md)
for the subsequent candidate and rollback results.
