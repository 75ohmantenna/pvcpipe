# Released NewPipe v0.19.0 · Room schema 3

The source is local Git tag `v0.19.0`, commit
`dd682013f94d50884abbaa1f04af92761a198e64`. This release still exports Java
serialized settings and has Room schema 3. The isolated host build used
OpenJDK 17.0.21 on Linux x86-64.

Python SQLite 3.45.1 executed the table, index and setup SQL from the exact
release's Room 2.1.0 export at
`app/schemas/org.schabi.newpipe.database.AppDatabase/3.json`. It added the
platform version and locale metadata and applied [the synthetic seed](seed.sql).
The database passed integrity and foreign key checks. The committed schema and
seed started in WAL with auto-checkpoint disabled and the seed connection open.

For regeneration, extract the named schema at the recorded commit. Its SHA-256
is `57af9dda9dcd3c169424120e28487d57e3fc82f6b0abc047521aee43dfe7a5a8`.
Execute each entity's `createSql` and each index's `createSql`, replacing
`${TABLE_NAME}` with the entity's name, then execute `setupQueries`. Set
`PRAGMA user_version` to the schema version and apply the supplied seed.
Initialize `android_metadata(locale TEXT)` with `en_US` before enabling
WAL. Turn off auto-checkpoint and keep the seeding connection open through
export to reproduce the pending-WAL condition. ZIP entry timestamps can
differ on reruns.

The unchanged historical `ContentSettingsFragment.exportDatabase`,
`saveSharedPreferencesToFile`, `NewPipeDatabase.checkpoint` method bodies
and `ZipHelper` ran together on the host. Boundary shims provided paths,
suppressed the Android toast, supplied a synthetic shared-preferences map and
marshaled the checkpoint status from SQLite JDBC 3.20.1. The main file had
version 0 while 391,432 WAL bytes were pending. After the historical checkpoint
the exported main file had version 3 and included all seeded rows. The schema
came from the release's checked-in compiler output. The full historical
Android application was outside this host build.

Archive entry SHA-256:

| Entry | SHA-256 |
| --- | --- |
| `newpipe.db` | `984294b842f7b89d10c460a1f472d6057269f470a1c97933c651e833db71de12` |
| `newpipe.settings` | `8a78b4bd97849eb9058b78e13354cc708a10824c5f1e6b0556a955f5afeb1780` |

The original Room identity is `9f825b1ee281480bedd38b971feac327`. The settings
map contains popup exit mode, integer download threads `7`, disabled watch
history and the inert string `legacy_fixture_note = synthetic intermediate`.

On 0.2.8 restore, the subscription, feed, group, bookmark, playback history
and progress remain. Playlist 31 retains occurrences `[21, 22, 21]`
and uses stream 21 for its thumbnail. The retired service ID 2 survives in
stream 22 and bookmark 51. Search migration retains row 61 and normalizes
its term. On 2026-11-18, the host regression passed against the 0.2.8
reader at `1f9d23d79a138cc1729871008feb0147b17611cf` through a file URI,
Robolectric API 26 native SQLite and startup activation.
Run it with `./gradlew --no-daemon :app:testDebugUnitTest --tests '*HistoricalBackupRestoreContractTest'`.
