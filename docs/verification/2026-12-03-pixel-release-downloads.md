# Signed preview download rehearsal on Pixel 6a (2026-12-03 UTC)

The production application ID was absent before testing. The installs ran in
an ephemeral Android user on a physical Pixel 6a (API 37). The baseline is the
retained, production-signed 0.2.8 APK, not independently verified distribution
bytes. The original 0.3.2 preview had SHA-256
`8043e8bef6f20c1d9c48ce919e85b49bcd3001f2d0716de15ee89f60578e0022`.

1. The baseline acquired both read/write tree grants through the system picker.
   It finished Blender's [Big Buck Bunny](https://www.youtube.com/watch?v=YE7VzlLtp-4)
   in folder B, changed the active video destination to A, and paused a second
   download in A at 1.20%.
2. Android installed the original preview over the baseline with no data clear.
   The preview cold-launched, showed A as the active destination, and kept
   both persisted grants. It recomputed the finished file's SHA-1 in folder B
   without reopening the picker. It matched the baseline checksum
   `1920327e901ad060cc43154f3f99718d6bafe00e`. A fresh clipboard marker
   was overwritten by the preview checksum to exclude a stale result.
3. The pending download was not displayed. The preview logged a Java
   `InvalidClassException` reading its pending-mission file:
   the legacy merged `M4aNoDash` descriptor had UID
   `-2944342792490131494`; the preview expected `-2386128312678100758`.
   The failed checkpoint was not intentionally removed by the loader.

ART descriptor inspection of the exact APK bytes found the same
postprocessing superclass and field layout on all three retained builds,
but a different implicit UID for the R8-merged algorithm subclass on 0.2.8.
The retained 0.3.4 rollback has the same merged subclass UID as the original
0.3.2 preview. Java deserialization must not interpret the R8 class ordinal
as an algorithm identifier across builds.

This is a rehearsal and a reproducible upgrade defect, not a passed release
checkpoint.

## Compatibility repair retest

A signed, shrunk 0.3.2 build containing the merged-checkpoint repair
(`b0694740ffa76d096c88def4691cb28a86d66233728f781e30c07024d1e5043a`)
updated the preview without resetting the test user or regranting either
folder. It cold-launched and showed the original pending mission again.
It showed **0.00%**, not the baseline's in-memory 1.20%. It could start
writing into the still-authorized folder A. A second pause at 2.36% and
cold launch again showed 0.00%.

The single-thread worker only published its offset after it left the data
loop, while a pause can interrupt it and write the checkpoint immediately.
The follow-up publishes the current offset after each successful write,
before the existing progress checkpoint logic can run. It does not infer an
offset from file size or bypass the existing representation checks. The
signed APK above did not contain this follow-up. Byte-offset continuity and
a compatible rollback are separate acceptance checks.

## Retained rollback: finished downloads and settings

Once the repaired preview finished the restarted sample in A, the retained
0.3.4 rollback (code 1000304, SHA-256
`7664c5542d8339171d71d173ec2d506312f49d521a240452223745d4d272965b`)
installed in place and cold-launched. Without granting either folder again:

- Both persisted Android read/write grants survived, and the app still showed
  A as its video destination. The Maximum retries preference newly set to
  seven on the preview was selected on rollback.
- Both earlier download entries remained finished. The rollback recomputed
  the original file's SHA-1 from folder B; it matched the baseline after
  confirming a fresh clipboard marker had been replaced.
- The rollback wrote a new, finished 12.77 MiB sample into folder A. The
  system picker showed that sample and the repaired preview's completed
  file inside A; the inspection was canceled without confirming a grant.

These are positive read/write and setting results, not a test of an unfinished
mission across the retained rollback. The backported rollback and a new signed
candidate containing the byte-offset fix need their own pending-mission
rehearsal. A controlled origin should show the resumed nonzero Range request
and matching 206 response, not merely a completed download.

Host checks passed: 13 checkpoint and mission lifecycle tests, 46 range
integrity tests, Checkstyle, and ktlint. The Pixel returned to its original
Android user, the temporary user was absent, and the existing owner's
PVCPipe-related package listing was unchanged.

## Controlled host proof of cold byte resume

The upgraded regression pauses the real single-thread worker while its
replacement response is still open. It records the actual pause checkpoint
with Java serialization, reloads it as a new mission, and restores progress
from the saved offset. The JVM fixture adapts Android AtomicFile and storage;
it uses real HTTP requests and real file bytes.

The peer accepts exactly one resumed payload GET, with `Range: bytes=100-`
and the replacement representation's If-Range validator. It returns a matching
206 response. The final file matches the expected bytes. The same test fails
against a worker with only the offset-publication fix removed: the saved
offset is 0 rather than 100. This verifies the regression on the host, not
resumption across either signed APK on the Pixel.

## Signed on-device byte-offset proof

A new run on the physical Pixel 6a (API 37) used a separate disposable
Android user. The retained signed 0.2.8 app's own mission and algorithm
classes serialized a synthetic checkpoint, and its downloader reloaded
the saved 65,536-byte prefix. This was a controlled seed, not an attempt
to recover bytes that 0.2.8 never checkpointed during a live pause.

Both fixed APKs were signed with the production certificate and installed in
place without resetting the test user:

| Build | SHA-256 | First and only payload GET | Saved and verified prefix |
| --- | --- | --- | ---: |
| 0.3.2 preview (1000302) | `fa4bdaefc7d3b87041bb69ed2d03269b9e5d05e82b2b7947e9cc2e5f2546e6a4` | `Range: bytes=65536-` | 131,072 bytes |
| 0.3.4 backported rollback (1000304) | `67a54d8a77cd5c9d5e21a05540435604883280f374640d5ff6071e217ab2868d` | `Range: bytes=131072-` | 196,608 bytes |

Both requests sent the expected If-Range validator and received 206. Each
download paused while the response was still active, persisted the new
offset, and matched the expected on-disk prefix and SHA-256. Neither phase
downloaded from byte zero. An initial probe incorrectly treated the app's
no-error code as a failure and stopped before any observed payload request;
the corrected probe succeeded without changing either production APK.

The probe used per-process trust for a loopback TLS fixture, not a change to
the phone's trust store. Both stages intentionally stopped at a checkpoint;
they did not test full-media completion or postprocessing on these exact
APKs. The 46-case host range suite passed. The normal Android user stayed
active and the temporary test user and loopback connection were removed.
This closes the controlled physical byte-resume check for the tested pair;
it does not certify unverified public-baseline provenance, other upload
candidates, or the rest of the release matrix.

## Finished AAC download and duration follow-up

A separate physical Pixel run used the same signed preview and rollback APKs
and a generated six-second AAC-in-fragmented-MP4 fixture. The retained
0.2.8 writer supplied an 8,192-byte checkpoint. The signed preview requested
byte 8,192 and paused at 16,384. The signed rollback requested byte 16,384,
finished the real nonfragmented M4A remux, and recorded a finished row.
Both payload requests received 206 with the expected validator. Every AAC
packet matched the input and FFmpeg decoded the entire captured output.
The disposable profile and test connection were removed.

The captured M4A nevertheless reported a zero media duration. The old writer
copied the fragmented source's unset `mdhd` duration into the flat file even
though the new sample timing table was complete. The follow-up fills missing
media durations from the emitted sample table, preserves known source
durations, and uses a 64-bit header when the duration cannot fit in version 0.

The local host recurrence with the same fixture reported 0.000 seconds with
the old writer and 6.022 seconds with the repaired one. Both files decoded.
All 49 focused host cases passed, including the real fixture, version-1
duration handling, and the cold resumed-download request. The duration fix
has not yet been tested in a newly signed APK on the Pixel.

## Full-gate compatibility follow-up

The first full JVM pass found that the checkpoint reader did not recognize
the unmerged base descriptor in a writer-generated pre-step9 HLS fixture.
The reader now accepts that known descriptor only when all persisted field
names and types match. Four manager tests had also continued to mock the
old reader; they now use the production reader boundary without removing
their original retention and deletion assertions. The 28 focused reader,
remuxer, and manager tests passed. Full offline CI and the signed-device
duration repeat were still pending at this checkpoint.

See the [December 4 signed Phase 6 checkpoint](2026-12-04-phase-6-checkpoint.md)
for the subsequent candidate and rollback results.
