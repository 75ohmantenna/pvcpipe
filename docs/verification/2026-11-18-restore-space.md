# Restore on Android 14 and 17

The original 0.2.8 APK failed while checking free space in the app-private
staging directory. Both emulator images threw `SecurityException` from
`Files.getFileStore` before the importer could inspect the database. The
[0.2.8 baseline](2026-11-18-phase-1.md) preserves the original APK, writer
fixtures, failure stacks and populated installations for the 0.3.0 update.

Commit `d52ac7cc9874f7c9b5377afb6d59822ac2439e82` queries the staging
directory with `File.getUsableSpace()`. Export and import use this same copy
budget. Its reserve and periodic free-space checks still apply. These device
runs exercised import. Commit `074990322dd7e1021a19f639f1a93d807a095b4e`
checks the URI granted by the system picker, the new main process and the
activated data before starting another instrumentation process. The app only
needs access to the selected document during inspection and staging.

## Host

Linux x86_64, Gradle 9.9.1, JDK 25 daemon, JDK 21 compiler. The run used an
existing dependency cache and reusable task outputs. The filtered
`Legacy028RestoreContractTest` passed all three cases in 192.73 s. The
subsequent `make ci` passed in 1,526.25 s with concurrent AVD activity.
The app suite ran 1,584 tests with two generator skips. The extractor task
reused its previous successful result of 1,209 tests with three skips.
The gate also verified the converter, ran 17 Python tests, scanned 685
recordings, ran static checks and lint, and assembled debug and shrunk release.
The original 282.76 s planning baseline used warm outputs.

The signed APK identifies `074990322dd7e1021a19f639f1a93d807a095b4e` as its
source. The application ID is `org.seventyfiveohmantenna.pvcpipe`, version
0.2.8 (1000208), minimum API 26, target API 37. The release signer SHA-256 is
`14a4e83570c8d32855ad271c8eec1f5822ba225673c11111c4f653dc0bf996bb`.
The candidate was built for internal verification.

| Artifact | SHA-256 |
| --- | --- |
| Frozen 0.2.8 ZIP | `938c1fc1adc796d6c739446db452b3877822ca42b7f3b1903f9ab530af7c4406` |
| Debug APK | `3ae0b41893d22df214af97ca58da7172cc4e21a74fd03b57188c798fbf5dbc0e` |
| Signed release APK | `611c57303022afb2c412c4ea153579c80864c38e8ef51a00d487eb671f627bf0` |
| Normal instrumentation APK | `24e9985e3a8acf5270046b1f0b6df9022bfd89a897cabb22cef12646b74674b9` |
| Restore fixture instrumentation APK | `4fa5149b30ffb41bbbca24fee4d82ab06a984bce7d28a42d44489bffed13ee94` |

## Disposable Android emulators

| Default production space policy | API 34, build 12077443 | API 37, build 15611780 |
| --- | --- | --- |
| System picker, DB-only and full-settings choices | 2 passed | 2 passed |
| Staged DB-only, invalid candidates, interrupted activation and rollback, and post-commit edits | 9 passed | 9 passed |
| Frozen ZIP through debug and signed release pickers | 2 passed | 2 passed |
| Picker restarts with a new PID and resumed MainActivity | 4 | 4 |
| Fixture processes killed at recorded barriers | 20 | 20 |

The driver checked the APK hashes on each guest and the ZIP hash after
transfer. Each picker run verified the exact remembered document URI and a
consumed transaction. DB-only kept the old settings and full restore applied
the imported settings. After importing the frozen ZIP, both packages matched
the archive across all 12 library tables, including the ordered playlist
occurrences, progress, retired service ID and eight typed preferences. SQLite
integrity and foreign-key checks passed. Both release installations started
without the fixture preference. The debug download DB, serialized pending
mission, finished media and partial media had identical hashes before and
after import. The release checks covered library and preferences.

These were fresh Google APIs x86_64 guests on emulator 37.2.13 with KVM and
one effective vCPU. Five background Google packages were disabled for the
offline runs. API 37 had package-manager stalls and guest-wide ANRs during
setup. After a restart with a smaller display, the nine recovery cases and
four picker cases completed in separate runs. The picker wrapper monitored
for System UI and launcher ANR dialogs and recorded zero dismissals during
the passing run. Failed setup attempts are excluded from the table.

The host logs, tested APKs and signature checks are in the ignored
`.gradle/restore-space/` directory. Raw Android evidence is under
`.gradle/restore-stock-guest/` in `api34-20261118T141527Z`,
`api37-20261118T144451Z-recovery` and `api37-20261118T144658Z-picker`.
Each contains `summary.json`, the event log and instrumentation output.
The picker runs also contain grants and UI captures. The scratch guests
`emulator-5584` and `emulator-5586` were powered off after testing. The
original populated 0.2.8 upgrade disks passed their saved SHA-256 checks.

## Phase exit and physical evidence

The corrected candidate passes the Android restore check that was open in
the baseline record. Phase 2 can use the original populated installations
for its direct same-key update to 0.3.0. That update and its higher-code
rollback are still pending. The Phase 1 benchmark and harness rollback are
recorded against their original builds. This follow-up used no physical
device and adds no physical receiver or performance measurements.
