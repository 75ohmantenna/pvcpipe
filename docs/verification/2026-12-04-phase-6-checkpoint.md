# Phase 6 signed upgrade checkpoint (2026-12-04 UTC)

The Phase 6 work-in-progress checkpoint passed. These are test results for
the identified APKs, not a release announcement or evidence that the baseline
was publicly distributed. The [upgrade procedure](../release-upgrade-checkpoint.md)
describes the required checks; implementation and build configuration define
the app's behavior.

| APK | Version code | Tested source | APK SHA-256 |
| --- | ---: | --- | --- |
| Retained signed 0.2.8 baseline | 1000208 | Retained APK | `dc1fb8fc9d04a1e0a3fd7d41f5448a1089459257139ebfdea8ab9730c8d6e871` |
| Signed 0.3.7 candidate | 1000307 | `d6ba14e1a4b77cc38c75cd8c80115d2e3092d522` | `2c3da5827d56369f16173f213a87463408b742c24502536dd9e6c9c9db52d209` |
| Signed 0.3.8 rollback | 1000308 | `d885870a74950acff2f99980ba4ef1574d918a91` | `b2e1c7814fef465bce80f813fc2749ab524a867a05b32e0f8ba84f4b1823be6c` |

The candidate and rollback passed offline `make ci`. Preflight confirmed
the production package, matching signing certificates, and increasing version
codes. The rollback deliberately uses the preceding implementation with the
compatible download fix; its higher version is a rehearsal artifact, not
the version to select for ongoing development.

- **Library, settings and folder access:** Disposable Android 14 and 17
  emulator runs retained the seeded library, ordered playlist duplicates,
  history and settings across the in-place update and rollback. Both
  previously selected document folders retained their grants; the older
  download stayed readable and the active destination stayed writable
  without regranting access.
- **Download resume:** The controlled download resumed at byte 8,192 on the
  candidate and at byte 16,384 after rollback, with matching HTTP 206 ranges
  and validators. This was also verified on a physical Android 17 device.
  The finished M4A contained all 283 expected AAC packets, decoded end to end,
  and reported a duration of 6.022 seconds.
- **Settings recovery:** The normal signed candidate handled healthy startup,
  damaged and incompatible settings, a restored Android task, player and
  download service starts, an interrupted restore, and queued notification
  work. In the Android 14 queued-work check, the same work item and period
  were retained, its attempt count increased from zero to one, and protected
  files stayed unchanged. The damaged-settings startup did not activate the
  interrupted restore; healthy startup subsequently recovered it.
- **Playback from saved history:** On a physical Android 17 device, the
  retained signed baseline paused a public video at 41.942 seconds. After
  stopping the process and installing the signed candidate in place, opening
  the same video through in-app search started normal Details autoplay.
  The first playing readback was 45.238 seconds and a later playing
  readback was 49.888 seconds. Decoded frames showed the same scene and then
  advanced. No explicit timestamp or manual seek was used. The fresh test
  install was then removed.
- **Supplemental coverage:** Three Android 14 debug instrumentation suites
  passed 32 controlled player/history tests. They are separate from the
  signed playback observation and do not establish live provider behavior.

This closes the Phase 6 verification gate for the retained WIP baseline. It
does not qualify another APK or generalize the results to other providers,
receivers, or end-user data.
