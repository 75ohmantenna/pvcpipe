# PVCPipe 0.2.8 pending downloads

These synthetic snapshots use production writers from
`1f9d23d79a138cc1729871008feb0147b17611cf` in an isolated host test with
Robolectric 4.17 at Android API 26. The generator uses reserved
`download.fixture.invalid` URLs, fixed synthetic timestamps and file URIs.
It uses no live requests, user media, device data or credentials.

| File | Expected state |
| --- | --- |
| `1700000001000` | Stopped fallback checkpoint on resource index 1, with file offset 16, declared resource length 128, saved resource offset 37 and raw progress 61. The strong ETag is `"pvcpipe-fixture-b1"`. |
| `partial.bin` | Bytes 0–15 are the complete first resource, 16–52 are the committed prefix of the second resource and 53–60 are unsaved bytes. |
| `1700000002000` | Pending deletion with media deletion recorded, checkpoint cleanup outstanding and no media file in the fixture. |

The partial generator seeds worker state and a synthetic response header,
then uses `DownloadMission.writeThisToFile`, which serializes the checkpoint
through Android's `AtomicFile`. The media bytes are independently synthetic.
After readback, `restoreProgress` derives 53 committed bytes from the
positions. The next range starts at byte 37 in the second resource and writes
at file position 53, overwriting the unsaved window.

The deletion generator calls the production `DownloadMission.delete` on a
temporary local file and injects failure at checkpoint cleanup. This retains a
checkpoint after the file has been deleted. It sets a fixed synthetic storage
URI and writes the resulting state again for portability. The test never
operates on the synthetic absolute paths.

These snapshots cover serialization, logical resume positions and pending
deletion retry. The existing cold-restart and deletion-crash device tests
exercise worker and process death, including Android storage grants.

## Reproduce

Copy `Legacy028DownloadFixtureTest.java` from phase 1 commit
`9f24ea9cd7682acb734bf29e1c4236278b127011` to the same source path on the
recorded baseline. Run the generator with a fresh absolute directory.

```sh
PVCPIPE_LEGACY_028_DOWNLOADS=/tmp/pvcpipe-legacy-028-downloads \
  ./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest \
  --tests '*Legacy028DownloadFixtureTest.generateFrozenCheckpoints'
```

Verify the frozen bytes with `sha256sum -c SHA256SUMS` from this directory.
