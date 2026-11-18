# Released NewPipe v0.11.6 · Room schema 1

The source is local Git tag `v0.11.6`, commit
`7d4c45c4c03cbbd0ab15846d54ff677bde56dd86`. It contains only the subscriptions,
watch history and search history tables. The release disabled Room schema export.

The host fixture build used OpenJDK 17.0.21 on Linux x86-64. The original Room
1.0.0 processor compiled the unchanged historical database classes and DAOs.
Compile-time shims supplied the extractor types referenced by constructors and
converters that the fixture does not call. The generated `AppDatabase_Impl`
and Room 1.0.0 executed their actual database creation callback against a
`SupportSQLiteDatabase` boundary that delegated SQL to SQLite JDBC 3.20.1.
The host connection supplied Android's database version and locale metadata.
Python SQLite 3.45.1 applied [the synthetic seed](seed.sql) in persistent
rollback journal mode with an integrity check and foreign key check.

For regeneration, extract the commit's `app/src/main/java/org/schabi/newpipe/database`
sources with `git archive`. Compile with the release's Room compiler,
runtime, and RxJava adapter at 1.0.0, Support Library 27.0.2 and RxJava 2.1.7.
Use the Android SDK as the compile-only API. The generated
`AppDatabase_Impl.java` used for this fixture hashed to
`cce3b3cc7ddf9833e2ea15c73da16f094099857e19b742bc43f5bb3561c2e4f4`.
Call the captured SQLite open helper's creation callback before seeding and
use its version as `PRAGMA user_version`. Insert locale `en_US` into
`android_metadata(locale TEXT)` before applying the seed. Run the historical
export method with the resulting main file and persistent journal. ZIP entry
timestamps and the rollback journal's internal nonce can differ on reruns.

The unchanged historical `ContentSettingsFragment.exportDatabase` method
body ran with the historical `ZipHelper` and JVM file I/O. Host shims supplied
the private file paths and intercepted Android's completion toast and error
reporting. This was an isolated host build of the writer slice. It did not
require an APK or an Android device.

Archive entry SHA-256:

| Entry | SHA-256 |
| --- | --- |
| `newpipe.db` | `15781cd104d4738056d3d96977188a873d59d6f3f33347cc22d3795f72be7de9` |
| `newpipe.db-journal` | `23fef1697085364cd961833a4bc9b8de6ad7238609427b711de05e979037e6bf` |

The database version is 1 and the original Room identity is
`43290917a1e85c0318f7746f7b025f94`. The rollback journal belongs to a committed
transaction and has a zeroed header.

On 0.2.8 restore, subscription 11 survives with notifications disabled. Two
visits to the same video remain separate watch-history timestamps against one
stream with the newer title and duration. Search migration retains row 31,
trims its term and removes row 32 as a duplicate. The database-only restore
preserves existing preferences. On 2026-11-18, the host regression passed
against the 0.2.8 reader at `1f9d23d79a138cc1729871008feb0147b17611cf`
through a file URI, Robolectric API 26 native SQLite and startup activation.
Run it with `./gradlew --no-daemon :app:testDebugUnitTest --tests '*HistoricalBackupRestoreContractTest'`.
