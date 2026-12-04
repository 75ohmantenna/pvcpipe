# Inline controls on Pixel 6a (2026-12-03 UTC)

The local Phase 6 worktree at HEAD
`c8c02d223781a81ae074675e50eb3b49057eb8ac` (including uncommitted changes)
passed the named regression test
`Phase5PipDeviceTest#inlineQualityAndMinimizeHaveSeparateTouchTargets`
on a physical Pixel 6a running Android 17 (API 37).

- The expanded inline player showed non-overlapping visible touch bounds
  for Quality and Minimize. Espresso tapped Quality and saw a 360p menu
  entry. Dismissing the menu left the player expanded.
- A separate tap on Minimize collapsed the sheet and moved the visible,
  valid video surface into the compact slot while retaining the playback
  engine and queue occurrence.
- The run used a silent, video-only local fixture and two uniquely named
  debug packages. The installed APK bytes and runner target were checked.
  Both temporary packages were removed and existing PVCPipe package
  metadata matched before and after.

The strict offline debug and instrumentation builds passed. AndroidJUnitRunner
reported the named case started and succeeded (status 1 then 0, one test).

| Artifact | SHA-256 |
| --- | --- |
| Debug APK | `0b774a492723f28e09deba66bff290ddbc0e8685912fa66d3853ec1cc6d60b20` |
| Instrumentation APK | `1459a55aa4645004713acd74bfd724976d94ba7f8d1928c6f31419c36c8036f9` |

An earlier run on the same Pixel stopped at the immediate Quality bounds
assertion. This rerun waited for the actual expanded controls to lay out
before comparing their bounds and tapping them. It removed the fixed-pixel
width cutoff in favor of checking the actual compact slot. Neither change
modified the production layout.

This did not select a different resolution, measure continuity of the
playback clock, exercise Android system picture-in-picture or certify a
signed-release upgrade or rollback.
