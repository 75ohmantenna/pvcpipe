# Library data

PVCPipe stores subscriptions, feeds, playlists, history and settings on the
device. Feed refreshes update the local library; subscription transfers and
backup/restore move data to or from user-selected sources. This guide covers
their behavior and failure boundaries. The implementation defines batch
sizes, delays and file formats.

Local storage is not an exclusive-device privacy guarantee. `AndroidManifest.xml`
sets `android:allowBackup="true"` and declares no app-specific backup exclusions.
Android's backup/transfer behavior depends on the platform, user settings and
transport. The ZIP workflow below is the app's own export/restore mechanism.

## Local playlists

`LocalPlaylistManager` stores ordered stream references, including repeated
entries. The Library editor observes the stored order and applies edits to
the selected occurrence.
Appending, replacing and filtering contents each run in a Room transaction,
with automatic-thumbnail updates in the same transaction.

- Append operations copy the input list and its stream entities; replacement
  and removal operations snapshot their stream ids when requested. Later UI
  edits cannot change those pending operations.
- These mutations use a shared serial write scheduler and cache their result,
  so multiple observers do not repeat the write. Playlist creation instead
  checks for an empty input immediately; for a nonempty input it returns a
  deferred, uncached I/O operation that reads the live list on subscription.
- Duplicate removal keeps the first occurrence. Watched-item removal uses
  both history and saved progress; finished-only removal also checks the
  saved completion state. The Library filters the committed contents. When
  the legacy editor supplies a pending draft, the writer applies it in the
  same transaction before filtering.
- An automatic thumbnail keeps its stream while that stream remains in the
  playlist. Otherwise it uses the first remaining stream, or the default
  image when empty. Permanent thumbnails are not adjusted by content edits.
- Moving or deleting a row checks that the stored order still begins with
  the sequence shown when the action was selected. A later append survives
  the edit. A conflicting reorder requires reloading the current order
  before retrying.

Rumble URL identity: new successful extractions retain a validated full public
watch URL in `StreamInfo.url`, which queues, history, local playlists and download
sources persist. These full links can resolve after restart without the bounded
in-memory ID cache. Existing bare-watch references and database rows stay intact;
their cold replay still depends on the HTML embed lookup and can be challenged.
Database stream identity is `(service_id, url)`, so an old bare link and a newly
resolved full link can coexist rather than being guessed into one history row.

Offline tests exercise queue and library URL replay after resolver-cache
eviction. The
[recorded Rumble playback check](https://github.com/75ohmantenna/pvcpipe/blob/e7cb3f6b25b55cc47b2b409e9b2f621fe9e311bb/docs/playback.md#2026-11-03-verification-follow-up)
covers reopening history after a process restart.

A permanent thumbnail stores a stream ID, not an independent image copy.
`StreamDAO.deleteOrphans` preserves streams referenced by history, playlist
contents, feeds or a stored playlist thumbnail ID. The thumbnail's permanent flag
does not affect that reference check. Removing a stream from playlist contents
therefore does not make its permanent cover collectible.

An old cover becomes eligible for cleanup only after its last reference is gone,
for example after unsetting it to an automatic/default thumbnail or deleting its
last playlist. History orphan cleanup, feed clearing and age-based pruning use
this query; changing the thumbnail does not itself delete stream rows. This
prevents future cleanup loss but does not reconstruct metadata deleted before
the correction.

The Room instrumentation tests live in
`app/src/androidTest/java/org/schabi/newpipe/local/playlist/`. Follow
[the device-safety procedure](building.md#testing-on-an-existing-installation) before running them.

## Bookmarks

The Library combines local playlists and remote bookmarks. Each move reads
the current order inside a Room transaction, finds the selected entry and
its target, and updates the display indices in both tables. A local playlist
and a remote bookmark can have the same numeric ID. The writer uses the
table and ID together. If either entry was removed, the move fails without
rewriting the remaining order.

The legacy bookmark adapter can still submit its captured order and pending
deletions. Its writes and the Library's moves share the serial playlist
writer. Once admitted, an edit continues if the screen closes. New Room
emissions supply the committed names, thumbnails and order.

## Feed refresh

Pull to refresh submits a network-constrained WorkManager request for the
selected group. The app keeps one queued or running manual refresh across
all groups. Pulling again in any group keeps the existing request. Leaving
the screen detaches its observer. Returning to the group shows the active
request again. A refresh of all subscriptions is visible in each group.

The worker selects subscriptions using the original request time and loads
up to three concurrently. Each channel's streams, membership and update
timestamp commit together. A failed lookup leaves that subscription due
for another refresh. If a lookup returns streams alongside extraction
errors, the worker stores those streams and still leaves the channel due
for another refresh. A subscription removed while loading is skipped.
Rows from committed channels become visible as Room publishes them, even
if a later channel fails. Manual refresh reports which channels failed.
A failure in the initial query, a channel's database transaction or the
final trim marks the job as failed. Earlier channel commits remain stored.

Feed visibility controls show or hide watched, partially watched and
upcoming streams. The choices are saved in settings and affect only the
displayed list.

Canceling a queued request removes it from the queue. During a running
refresh, Cancel stops admission and lets the channels already loading
finish their writes. A system stop can interrupt an extraction. WorkManager
can run the same request again when constraints return, using the original
cutoff so successful channels need not be fetched again.

Background notification refreshes use the same per-channel transaction.
They post alerts for new streams while manual progress stays scoped to the
user’s refresh.
Concurrent workers have separate process-local foreground notification IDs;
ordinary stream/channel notifications use stable tags, so their URL-derived
numeric IDs cannot overwrite an untagged foreground slot. Existing notifications
from older versions may remain untagged until Android dismisses them.

`FeedLoadManager` builds the refresh and does its loading and storing. It
leaves out subscriptions of services the app does not have, and it uses a
service's feed extractor in place of loading the channel when the dedicated
feed setting is on and the service has one
(see [services.md](services.md#the-services)).
That setting defaults to off. The channel path loads each tab enabled by the
feed tab preferences, independently of channel-screen tab visibility. It uses
the initial page, or one continuation page when the initial page is empty;
it does not exhaust every tab's pagination (`FeedLoadManager.AndroidOperations.fetch`).

Feed error reports retain each failed subscription's service ID and URL.
The report names a service only when every error belongs to that same
service; mixed or unattributed failures have no shared service. The request
description includes up to ten distinct failed requests, separated by
semicolons on one display line and capped at 4,000 characters. The underlying
exception causes remain available in the traces.

## Subscriptions tab

The default view groups subscribed channels by stored service ID. Within
each service, names retain the database's case-insensitive alphabetical
order. A heading names each service that has rows. Retired IDs keep their
own **Unavailable service** headings. Cross-service feed groups retain
their memberships.

The service filter and sort selection affect presentation. Added order uses
the subscription IDs assigned as imports commit in source order. Manual
order stores the selected IDs in settings. New subscriptions without a
position follow the ordered entries. Switching views or clearing the
filter leaves membership and the stored manual order intact.

## Subscription import and export

[`SubscriptionTransfer`](../app/src/main/java/org/schabi/newpipe/local/subscription/workers/SubscriptionTransfer.kt)
does both. `SubscriptionImportWorker` and `SubscriptionExportWorker` run it
in the background and show its progress in a notification.

- An import reads its source: a channel address, a file exported from a
  service, or an earlier export of this app. It counts and skips channels
  from unsupported services. For every remaining entry it loads the channel
  and tries to load its first tab before writing. Channels with unavailable
  tabs are still saved, and any existing feed entries are kept. Successful
  channel lookups are stored in source order, in batches. The completion
  message reports failed channel lookups and invites the user to retry.
- Each batch is a database transaction. A batch that fails rolls back that
  batch, not the batches stored before it. Import updates existing
  subscriptions as well as inserting new ones; a successful count is the
  number of successful channel lookups, including updates.
- For YouTube Takeout, select the ZIP archive or its subscription CSV. ZIP
  import checks CSV entries in order and uses the first with subscriptions.
- Export writes a snapshot in subscription ID order to the chosen document.
  Reimporting inserts new subscriptions in that order and keeps existing
  subscription IDs.
- Confirming a document import retains read access in Android. Selecting an
  export destination retains write access. The background jobs can use those
  grants after leaving the screen. Android keeps the grants for the app. If
  access cannot be retained, choose the file again.
- A source that cannot be opened, an import where every channel lookup
  fails, and a write that fails come back as `Outcome.Failure`.
  Cancellation propagates to the worker. An empty source, or one containing
  only unsupported services, can succeed with a count of zero.

## Backup and restore

[`BackupRestore`](../app/src/main/java/org/schabi/newpipe/settings/BackupRestore.java)
is the workflow.
[`BackupOperations`](../app/src/main/java/org/schabi/newpipe/settings/BackupOperations.java)
runs it outside the settings screen, so work that was accepted goes on when
the screen closes.
[`ImportExportManager`](../app/src/main/java/org/schabi/newpipe/settings/export/ImportExportManager.kt)
reads and writes the archive.

**Export.** PVCPipe briefly holds database writer admission while making a private
local snapshot. In WAL mode a separate connection must backfill every committed
frame; a pinned older reader that prevents this causes a retryable failure, not an
incomplete snapshot. Rollback-journal databases use the same writer gate without
opening a second checkpoint connection. The gate is released before ZIP compression
or writing to the selected document provider. Failure while preparing the local
snapshot leaves an existing destination untouched. A later output/provider failure
can still leave a partial ZIP in the selected destination. This needs temporary space for one database copy;
writes can wait for that local copy, not for a slow external destination.

The ZIP contains `newpipe.db`, `preferences.json` and `newpipe.settings`
(the legacy serialized form). Both settings encodings come from one snapshot
of the active settings generation with detached sets. If the snapshot contains
numeric settings, the ZIP also records their original Int, Long or Float types in
`preferences.numeric-types`. New readers check that these widths fit the
corresponding JSON values. Older readers can still read the original entries
using their usual type inference. Exports omit reCAPTCHA cookies, the Odysee
visitor token, player-service start token, download file grants and diagnostic
log-capture consent. The export also excludes downloaded media, the separate
finished-downloads database and unfinished-download state.

**Inspection.** Before a restore the app copies the document to a private temporary
directory, opens its ZIP central directory and discovers which form of settings
it holds. Duplicate critical entries and directories in place of the database
or settings entries are rejected. JSON settings are preferred when both formats
are present. JSON settings restore also checks the size, checksum and contents
of any numeric-width entry. This copy is deleted after inspection: the result
is advisory, does not validate the database or entry payloads, and is not a
retained snapshot.
When settings are included in the restore, a change in the preferred settings
format before preparation stops the restore and requires a new inspection.
Database-only restores do not recheck the settings format.

Temporary archive and extracted files share a streamed byte budget derived from
available local storage, leaving a small reserve. Actual bytes are checked before
writing, rather than trusting ZIP entry lengths or imposing a fixed maximum
library size. Free space is rechecked during copying; this is not a reservation
against other apps, and later SQLite validation/migration may require additional
space. IO failures still clean temporary files without publishing a restore.

Before `ZipFile` opens the archive, bounded metadata checks accept ordinary
single-disk ZIP and ZIP64 directories and reject ambiguous/truncated metadata.
There may be at most 4,096 entries, and central-directory bytes are capped at the
smaller of 16 MiB and one thirty-second of the runtime maximum heap. These metadata
limits do not cap the compressed or expanded database payload. Settings input has
the same byte cap when settings are selected; database-only restore remains
available for an archive with oversized settings. This limits input size, not every
possible decoded-object allocation: legacy serialized collection declarations
retain the existing vulnerable-format warning and should only come from trusted
backups.

Copying checks thread interruption between reads and before writes. This does not
promise immediate cancellation of a blocked document-provider read. Closing the
settings screen still only detaches its observer; it does not cancel an accepted
restore or change the transaction/publication ownership described below.

**Restore choices.** The overwrite confirmation still comes first. If the
backup contains settings, **Restore backup** then explains the two actions:

- **Restore without settings** restores the database while keeping current
  settings.
- **Restore with settings** restores the database and replaces portable settings
  with the backup's settings.
- **Cancel**, Back and outside dismissal close the dialog without starting a
  restore. Closing the settings view before choosing also does not start one.

Legacy serialized settings retain their trust/security warning in this dialog.
A backup without settings proceeds with database-only restore after the
overwrite confirmation; it does not show a settings-choice dialog.
Both choices use local reCAPTCHA cookies, Odysee visitor tokens, player-service
credentials, download file grants and the current log-capture choice. Old
archives can include local values, which the importer discards from either
settings encoding. On upgrade the reCAPTCHA cookie and Odysee visitor token move
out of the default settings file into separate private preference files. The
clear-cookie action clears the local cookie. Turning off Odysee counts clears
the local visitor token, including when a settings restore turns off counts.

**Settings types.** The settings registry declares numeric widths and records
historical type changes. Add a declaration when adding a numeric setting or
changing a setting's stored type. Import accepts a numeric value if conversion
to its declared type preserves its value. For keys the app does not know, an
explicitly recorded numeric type takes precedence. When there is no recorded
type, import uses the existing live type if there is one. A value that fails
this check is replaced by a compatible live value or omitted so that the
default applies. Undeclared keys without a live value retain their decoded types.
Older values are checked against the types their version used before the legacy
migrations run through version 10.

**Settings storage.** [`SettingsStartup`](../app/src/main/java/org/schabi/newpipe/settings/SettingsStartup.kt)
opens and validates the authoritative settings store before content providers
start. An absent store can migrate from legacy XML. An existing damaged or
incompatible store blocks normal startup instead of falling back to the XML.
A settings-independent recovery screen preserves the store and explains the
failure. DataStore stages typed settings, checks them, then updates the legacy
projection and active generation. Startup can finish an interrupted settings
write; the projection keeps the previous reader usable for rollback.

**Restore.** Preparation leaves the running database and preferences unchanged:

1. It copies the archive to a private file, extracts the selected entries, checks
   their sizes/CRCs, and opens/migrates the private database with the app's Room
   configuration. Settings are decoded and normalized only when selected.
2. It atomically publishes a private `newpipe.db.restore-transaction` directory
   containing the database and a typed settings intent, then requests restart.
   Both choices stage the remembered backup document URI. Database-only restore
   stages a patch; it keeps the preferences present at activation, including edits
   made after staging. Restore with settings stages a replacement of portable
   settings while keeping the local preferences described above.
3. In the main process's `App.attachBaseContext`, before content providers or
   `Application.onCreate` can open the database,
   settings validation must succeed before
   [`PendingDatabaseRestore`](../app/src/main/java/org/schabi/newpipe/settings/export/PendingDatabaseRestore.kt)
   recovers an interrupted legacy activation or device credentials migrate.
   Once the settings writer is ready, the restore installer verifies and
   revalidates a fresh copy of the queued database. A database-undo failure
   is distinct from a settings-open failure. Phoenix and ACRA helper processes
   skip activation.
4. [`RestoreTransaction`](../app/src/main/java/org/schabi/newpipe/settings/export/RestoreTransaction.java)
   saves the previous settings and database family (main file, journal, WAL
   and shared-memory sidecar) and verifies the staged settings generation.
   It publishes an activation record before changing live data. It atomically
   replaces the main database before removing old sidecars, commits the settings
   generation and legacy projection, then writes a completion record.

The records and snapshots use checksums, forced file writes and directory syncs.
An interrupted activation without a completion record restores the saved pair
before startup returns to consumers. Recovery can itself be retried after an
interruption. If a required undo snapshot is damaged or recovery cannot persist
its changes, startup fails rather than exposing an unresolved pair. A valid
completion record prevents replay over later database or preference edits,
including when transaction cleanup failed. Handled rejection/rollback/cleanup
errors are reported through the application's error-notification path after
normal initialization, unless error reporting is disabled. Notification visibility
also depends on Android notification permission/settings.

Rejected and rolled-back transactions are quarantined in private
`newpipe.db.restore-rejected-<UUID>` paths. They are retained for diagnosis rather
than automatically deleted. Successfully completed transactions are retired
before best-effort deletion; cleanup failure cannot authorize replay. Interrupted
pre-publication and installation temporaries may also remain on disk. These
files can require additional private storage; there is no cleanup UI. Validation
and snapshot copying run synchronously during attach, so launch time and storage
cost grow with the database size.

A successful restore request has staged work and requested restart; it has not
activated the replacement in the running process. Before publication, accepted
work survives screen closure only while its process remains alive. After
publication, the intent survives process termination. If restart fails, it stays
pending; further restores and exports are refused until startup handles it.
Legacy `newpipe.db.restore` files are converted to the same recovery protocol and
validated before replacement. They preserve the preferences present at startup;
old versions did not record enough information to undo an earlier settings
change made before publishing a legacy file.

[`BackupDatabaseValidator`](../app/src/main/java/org/schabi/newpipe/settings/export/BackupDatabaseValidator.kt)
checks the SQLite header, a positive supported schema version, SQLite integrity,
Room migrations/schema and foreign-key consistency. Future or otherwise
unsupported migration paths fail before new ZIP restores are published. The
private copy's Room identity metadata is rebuilt so a matching hash cannot bypass
schema validation. The candidate closes with migrations applied; the original
archive and live database are never migration targets. Startup uses a unique
validation directory so a killed migration's sidecars cannot contaminate a retry.

These checks establish structural compatibility with the current build, not the
authenticity or meaning of every stored value. Ignored archive entries and
settings omitted by database-only restore are not decoded or CRC-checked.
Process-interruption tests and host filesystem syncs do not establish survival
of arbitrary device power loss or storage failure. Future app migrations may
also change compatibility.

## Validation

`make ci` includes JVM tests for local data operations; some use real Room/native
host SQLite, while fragment/rendering and persistence adapters may be controlled
substitutes. Native suites and host drivers remain separate; see
[building.md](building.md#controlled-validation-tools) and inspect isolation before
execution. A process-interruption test does not establish durability under
device power loss.
