# Retained-build direct upgrade rehearsal: December 2, 2026

A disposable Android 14 (API 34) clone of the Phase 1 synthetic fixture
booted with a responsive package manager, airplane mode on and Wi-Fi off.
The production package opened with the retained 0.2.8 APK, then updated
directly to the sealed Phase 6 preview and forward to the Phase 5 rollback
rehearsal build, without clearing data between versions.

| Retained APK | Code | Installed APK SHA-256 |
| --- | ---: | --- |
| 0.2.8 baseline | 1000208 | `dc1fb8fc9d04a1e0a3fd7d41f5448a1089459257139ebfdea8ab9730c8d6e871` |
| 0.3.2 Phase 6 preview | 1000302 | `647512401169be5aeb23f51247f3e87d4de922b601981558cbe84014165f7022` |
| 0.3.4 rollback rehearsal | 1000304 | `7664c5542d8339171d71d173ec2d506312f49d521a240452223745d4d272965b` |

All three APKs matched the production package and signing certificate.
Every step cold-launched in a new process, drew its main activity, and
preserved the exact rows in twelve library tables and the eight typed
fixture preferences. That includes the playlist occurrence order and
duplicate, the history and resume rows, and disabled watch history.
SQLite integrity and foreign keys passed at each step. The emulator was
shut down and the retained source image hashes matched their pre-run values.

The baseline was authenticated against the retained local receipt, not
independently against distributed APK bytes. Downloads, persisted document
grants, new writes before rollback, and API 37 were not exercised. None of
these APKs includes the new protection for invalid settings metadata.
This rehearsal does not close the [direct release upgrade
checkpoint](../release-upgrade-checkpoint.md).

See the [December 4 signed Phase 6 checkpoint](2026-12-04-phase-6-checkpoint.md)
for the subsequent candidate and rollback results.
