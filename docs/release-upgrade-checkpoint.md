# Direct release upgrade checkpoint

Use this procedure to verify a candidate and a compatible forward rollback
against an existing signed installation. Passing is not an instruction to
publish. The [December 4 Phase 6 checkpoint](verification/2026-12-04-phase-6-checkpoint.md)
passed for a retained 0.2.8 baseline, signed 0.3.7 candidate, and signed 0.3.8
rollback. It does not establish that the retained baseline was distributed.
Older previews are separate [upgrade](verification/2026-12-02-direct-upgrade-rehearsal.md)
and [download](verification/2026-12-03-pixel-release-downloads.md) rehearsals.

## Freeze the inputs

- For public-upgrade verification, use the APK that was actually distributed.
  For a work-in-progress rehearsal, use a retained production-signed APK and
  label it accordingly. Record the baseline provenance,
  production application ID, version code, signer and APK SHA-256. Compare
  its digest with the [Phase 2 baseline receipt](verification/2026-11-18-phase-2.md#upgrade-and-rollback-inputs).
  If they differ, seed a fresh synthetic baseline from the distributed APK.
  If the distributed bytes cannot be verified, label the run a retained
  signed baseline rehearsal, not a certified public upgrade.
- Select a clean source revision and an unused production version code after
  checking the release history and outstanding candidates. Freeze one shrunk,
  production-signed candidate and one tested rollback build with a strictly
  higher code. Record the source revision (and any version-only overlay),
  application ID, SDK bounds, version name/code, signer and SHA-256 for every
  APK. Use the same candidate bytes on both targets; a rebuild or resign needs
  fresh verification. Do not use the preview or debug package as a substitute.
- Complete the offline `make ci` gate. Clone the retained synthetic Phase 1
  guests separately on API 34 and API 37. Leave originals untouched, check the
  clone disk backing chains, and record original image hashes before and after.
  Check AVD name, serial, API, fingerprint, boot completion and a responsive
  package manager. Use synthetic data in disposable guests. A separately
  approved physical test must use a fresh app install with no existing app
  data; verify cleanup and never overwrite a working installation.

### Check the frozen APK identities offline

Before attaching a test device, compare the APKs with the SHA-256 pins from
the frozen build records (not hashes taken from the files being checked):

```sh
python3 tools/release_upgrade_preflight.py --build-tools "$ANDROID_HOME/build-tools/37.0.0" \
  --baseline-provenance retained \
  --baseline "$BASELINE_APK" "$BASELINE_SHA256" \
  --candidate "$CANDIDATE_APK" "$CANDIDATE_SHA256" \
  --rollback "$ROLLBACK_APK" "$ROLLBACK_SHA256"
```

The JSON records the package, signer, SDKs, versions and digests. This check
rejects debug or differently signed APKs and requires the rollback version
code to be higher than the candidate. It cannot verify distribution provenance,
source revisions, source compatibility, or device behavior. Use
`--baseline-provenance distributed` only after verifying where the baseline
was distributed. Recheck the exact file digest before each installation and
the installed digest afterward.

On December 3 the host preflight passed for the retained 0.2.8 baseline,
the settings-startup 0.3.2 signed preview and the retained 0.3.4 rollback.
Their production version codes are 1000208, 1000302 and 1000304. A debug
APK and an equal-version rollback were rejected. This was not an
installation test and does not qualify the next release.

## Verify before and after each in-place update

1. Confirm the installed bytes match the pinned baseline and cold launch it. Check the seeded production package's DB integrity, foreign keys,
   library rows, history and nonzero resume position, duplicate playlist
   occurrences in order, and typed preferences including an explicit privacy
   opt-out. Add any missing fixture data through the baseline before upgrading.
2. Seed a synthetic pending/finished download and deliberately pause pending
   work at a known checkpoint. Use the Android system picker to persist a
   grant for a controlled provider. Finish a synthetic download in folder A,
   switch the same download setting to folder B, and keep the old row in
   place. Before updating, prove PVCpipe can still read that finished file in A
   and write a controlled fixture document in B. Matching the debug package's
   hashes or seeing only the active grant for B does not check old downloads.
3. Install the candidate with `adb -s <emulator-serial> install -r` only.
   Verify the installed SHA-256, then cold launch and wait for a resumed,
   drawn activity in a new process. Read back the records from steps 1–2
   without reseeding. Open the duplicate playlist through the UI. For
   playback, cold-start the same canonical video with no timestamp or active
   queue, and verify that the saved position produces advancing rendered
   frames, not just a retained database value. Verify that a controlled
   download continues from its
   checkpoint rather than restarting. Exercise both provider grants without
   granting them again: read the older finished file in A and write in B.
4. Change one typed setting and save a disposable marker on the candidate.
   Record the expected state immediately before rollback and take another
   controlled download checkpoint if the previous one finished or advanced.
   Update the same installation in place to the frozen higher-code rollback
   build. Verify its identity and cold launch, then check that the same state,
   new writes, download checkpoint and both grants remain usable. Do not use
   uninstall, clear, downgrade flags, or reseeding to reach a passing result.

Record exact target and APK identity, install/launch output, before-and-after
state and each behavioral check. An unavailable fixture, unresponsive package
manager, skipped assertion or different APK is not a pass. Preserve historical
rehearsals separately; do not relabel them as this checkpoint.

## Settings startup

A genuinely absent store can migrate from legacy XML. A staged first
migration can replay without re-reading that projection. An unreadable or
unsupported existing store is different: it may be the only authoritative
copy, while the XML might reflect a generation that was never promoted.
Do not reset, downgrade, or promote the XML automatically.

The settings generation tests cover unreadable and empty on-disk files,
invalid generation markers, unsupported formats, invalid known value types
and replay of valid interrupted stages. They verify that a rejected store
keeps its original bytes and does not publish a replacement projection.
During normal app startup this admission check precedes the legacy restore
and credential migration. The current restore transaction still installs
after the settings writer is ready; unrecoverable database undo failures
remain separate from settings errors.

On a settings startup failure, protected app activities open a
settings-independent recovery screen. It advises using a compatible app
for incompatible formats, preserves a damaged file, and offers manual
Retry only for the unavailable settings state. The normal player and download
services do not open sessions or missions, and app workers defer through
WorkManager rather than claiming success. Panic can still close the task.
Existing read-only file grants remain independent of this gate.

The [December 2 component checks](verification/2026-12-02-settings-startup.md)
exercised a subset of this path. Use the normal APK for the recovery check,
not a test runner that substitutes a different Application or an isolated
component harness. Exercise launcher and deep link, a
restored task, both foreground-service entry points and queued work.
Check the protected files before and after with synthetic data only,
including an interrupted restore journal and legacy preference XML.
