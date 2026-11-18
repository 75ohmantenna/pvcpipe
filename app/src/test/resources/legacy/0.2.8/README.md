# PVCPipe 0.2.8 backup fixture

`backup.zip` was exported from baseline `1f9d23d79a138cc1729871008feb0147b17611cf`
with the baseline's `ImportExportManager.exportDatabase` and
`BackupDatabaseSnapshot.copy`. The generator creates the library through
`NewPipeDatabase.createDatabase` (Room schema 9, WAL) and inserts the synthetic
records in [seed.sql](seed.sql). Robolectric 4.17 runs Android API 26 with native
SQLite. A controlled `StoredFileHelper` supplies a real local `FileStream` for
the archive destination. The preferences use Android's host-backed
`SharedPreferences`. All URLs are synthetic and use reserved `.invalid`
domains. The generator uses no device, network data, personal settings, or
credentials.

## Archive expectations

The entries in export order are `newpipe.db`, `newpipe.settings`, and
`preferences.json`. Downloads and pending missions are outside the archive.
Verify the frozen bytes with `sha256sum -c backup.zip.sha256` from this
directory.

The database has `PRAGMA user_version=9` and Room identity
`7591e8039faa74d8c0517dc867af9d3e`. Integrity check returns `ok` and foreign-key
check returns zero rows. [seed.sql](seed.sql) lists the exact stored values.
The restore contract covers these relationships.

| Record | Expected values |
| --- | --- |
| Subscription | ID 11, service 0, Fixture channel |
| Feed group | ID 21, Fixture group, icon 0, sort order 0, linked to subscription 11 |
| Feed entry | Stream 101, subscription 11 |
| Remote playlist bookmark | ID 31, service 0, Fixture bookmark, display index 1 |
| Local playlist | ID 41, Fixture playlist, display index 0, thumbnail stream 101 |
| Playlist occurrences | Stream IDs 101, 102, 101 at indices 0, 1, 2 |
| Streams | ID 101 on service 0, ID 102 on retired service 3 |
| Play history | Stream 101, access time 1700000000000, repeat count 3 |
| Playback state | Stream 101, progress 42000 ms |

Both preference entries represent the following values. The Java-serialized
entry carries the widths directly. The JSON entry matches the types in the
table after `ImportedPreferenceTypes` normalization with the declared numeric
keys.

| Key | Type | Value |
| --- | --- | --- |
| `last_used_preferences_version` | Int | `10` |
| `minimize_on_exit_key` | String | `minimize_on_exit_popup_key` |
| `default_download_threads` | Int | `7` |
| `screen_brightness_timestamp_key` | Long | `12345` |
| `playback_speed_key` | Float | `1.25` |
| `enable_watch_history` | Boolean | `false` |
| `show_search_suggestions` | Set of strings | `["show_local_search_suggestions"]` |
| `legacy_fixture_note` | String | `synthetic-only` |

Preference version 10 matches the baseline's settings migration version and
marks the search suggestions string set as already migrated.

## Reproduce the export

On a checkout of the recorded baseline, place `seed.sql` and
`Legacy028FixtureGeneratorTest.kt` from phase 1 commit
`9f24ea9cd7682acb734bf29e1c4236278b127011` at their corresponding paths. Use a
fresh absolute output path.

```sh
PVCPIPE_LEGACY_028_EXPORT=/tmp/pvcpipe-legacy-028-replay.zip \
  ./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest \
  --tests '*Legacy028FixtureGeneratorTest'
```

The baseline exporter records ZIP entry times, so a fresh export can have a
different ZIP checksum. The checked-in checksum tracks the frozen archive.
