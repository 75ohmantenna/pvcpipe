# PVCPipe documentation

The implementation and build configuration define current behavior. Use the
guides to find the relevant code. Check what each test exercises before using
its results to describe device, receiver or service behavior.

## Current guides

| Guide | Scope |
| --- | --- |
| [Building and testing](building.md) | Requirements, build commands, signing, versioning and device-test safety |
| [Services](services.md) | Persistent IDs, implemented capabilities, URL handling and retired services |
| [Playback](playback.md) | Source and queue ownership, FCast, recovery, history and proof tokens |
| [Library data](library-data.md) | Playlists, bookmarks, feeds, subscriptions and backup/restore |
| [Cached feed performance](feed-performance.md) | Repeatable cold-start and equal-work scroll measurements |
| [Release upgrade procedure](release-upgrade-checkpoint.md) | APK identity, in-place upgrade, rollback and settings recovery checks |
| [Downloads](download-preparation.md) | Submission, checkpoints, range recovery, deletion, HLS and sharing |
| [Error reporting](error-reporting.md) | Copy/share, local capture, timestamps and report contents |
| [Glossary](../GLOSSARY.md) | Project terminology |

## Open verification

- The November 20 Phase 6 desktop-receiver runs covered secure v4, decoded
  frames, active connection loss and reconnect, paused seek, duplicate queue
  transport, natural end, Stop, Disconnect and **Play on this device**. The Fire
  Stick played audio and video over IPv4. The November 21 retest preserved
  position, pause intent, and the queue in both directions, including one
  switch through discovery that used IPv4. Fire Stick ADB readback covered
  playback rate, hold cancellation, natural completion, and source replacement.
  A 480p selection and a French-dub selection preserved position and resumed.
  A later November 21 build excluded IPv6 link-local routes and reached the
  discovered dual-stack Fire Stick over IPv4 in active and paused handoffs.
  The 360p label held while paused and the Fire Stick decoded at 640 × 360.
  The indexed DASH fix restored desktop handoff position at 720p60 and
  360p and restored paused seeking on the isolated Pixel build. A subsequent
  cold Fire Stick handoff dropped its control connection just after Load.
  The retry connected and resumed. The intermittent disconnect remains
  open. Host tests covered the unsupported-volume fallback. Hardware
  detection is blocked because the pinned sender SDK always reports FCast
  volume support. Android Auto/Desktop Head Unit verification remains deferred.
  [Phase 6 receiver run](verification/2026-11-20-phase-6.md)
  [November 15 Fire Stick run](https://github.com/75ohmantenna/pvcpipe/blob/e7cb3f6b25b55cc47b2b409e9b2f621fe9e311bb/docs/README.md#later-pixel-and-receiver-verification-2026-11-15)
- Physical rotation and popup-surface behavior still need device checks. The
  fullscreen black-screen report remains an investigation lead. The
  [player mode guide](playback.md#rotation-and-player-modes) identifies the
  controlled coverage.
- The YouTube throttling transform still needs a verified input/output pair
  for the stored player where the matcher selects an unrelated helper.
  [Player JavaScript compatibility](services.md#player-javascript-compatibility)
- [Dependency verification](building.md#dependency-integrity) uses
  reviewed checksums and dependency locks. Build coverage is recorded per host.
  Native dependency attribution should be revisited when a release or dependency
  change requires a broader inventory. [Previous attribution inventory](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/license-audit.json)

Default-English resources are the maintained UI copy. The owner closed the
translation pass in November 2026.

## Historical records

- The [December 4 Phase 6 checkpoint](verification/2026-12-04-phase-6-checkpoint.md)
  records the retained 0.2.8 to signed 0.3.7 upgrade, signed 0.3.8 rollback,
  and the completed WIP gate. It does not certify a public release.

- The [December 3 Pixel 6a inline-controls check](verification/2026-12-03-inline-controls-pixel.md)
  verifies separate Quality and Minimize taps on Android 17.
- The [Phase 5 player and diagnostics rehearsal](verification/2026-11-19-phase-5.md)
  records the local preview's playback, reporting and outstanding release checks.
- The [0.3.2 browsing follow-up](verification/2026-11-19-phase-4.md) records
  API 34 and 37 results, the fold fix, feed measurements and the exit gate.
- The [0.3.2 browsing verification](verification/2026-11-18-phase-4.md) records
  host checks, screenshot coverage and the feed performance rig.
- The [0.3.1 settings verification](verification/2026-11-18-phase-3.md) records
  storage migration, backup compatibility, and screen checks.
- The [0.3.0 upgrade verification](verification/2026-11-18-phase-2.md) records
  the host checks, emulator updates and forward rollback rehearsal.
- The [0.2.8 upgrade baseline](verification/2026-11-18-phase-1.md) records the
  Phase 1 host and emulator results, fixture provenance and physical evidence.
- The [Android restore follow-up](verification/2026-11-18-restore-space.md)
  records the storage correction and verification through the system picker.
- The [November action plan and verification notes](https://github.com/75ohmantenna/pvcpipe/blob/e7cb3f6b25b55cc47b2b409e9b2f621fe9e311bb/docs/README.md)
  preserve the completed findings, test counts and limits for the tested builds.
- The [October documentation audit](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/documentation-alignment.md)
  records the findings from the earlier consolidation. The
  [baseline documentation tree](https://github.com/75ohmantenna/pvcpipe/tree/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs)
  includes protocol observations, device results and attribution records.

Use each record with its stated build and environment. Temporary paths in old
records identify artifacts from those runs. Follow the current
[device-test procedure](building.md#testing-on-an-existing-installation).
