/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.room.RoomDatabase
import com.grack.nanojson.JsonParser
import com.jakewharton.processphoenix.ProcessPhoenix
import io.reactivex.rxjava3.schedulers.Schedulers
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.export.BackupDatabaseValidator
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.settings.export.PendingDatabaseRestore
import org.schabi.newpipe.settings.export.PreferencesObjectInputStream
import org.schabi.newpipe.settings.export.RestoreTransaction
import us.shandian.giga.get.sqlite.FinishedMissionStore

/** The 0.2.8 exporter fixture restored with native host SQLite and a real local file URI. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Suppress("DEPRECATION") // The serialized 0.2.8 settings entry is part of the contract.
class Legacy028RestoreContractTest {
    @get:Rule val temporary = TemporaryFolder()

    private val fixtureSettings = mapOf(
        "last_used_preferences_version" to 10,
        "minimize_on_exit_key" to "minimize_on_exit_popup_key",
        "default_download_threads" to 7,
        "screen_brightness_timestamp_key" to 12345L,
        "playback_speed_key" to 1.25f,
        "enable_watch_history" to false,
        "show_search_suggestions" to setOf("show_local_search_suggestions"),
        "legacy_fixture_note" to "synthetic-only"
    )

    @After
    fun closeSettings() {
        SettingsPreferences.closeForTest(RuntimeEnvironment.getApplication())
    }

    @Test
    fun `JSON restore preserves the 0_2_8 library and typed settings`() {
        restoreFixture(BackupRestore.PreferenceFormat.JSON, BackupRestore.RestoreChoice.DATABASE_AND_SETTINGS)
    }

    @Test
    fun `serialized fallback preserves the 0_2_8 library and typed settings`() {
        restoreFixture(BackupRestore.PreferenceFormat.LEGACY_SERIALIZED, BackupRestore.RestoreChoice.DATABASE_AND_SETTINGS)
    }

    @Test
    fun `database only restore preserves locally edited settings`() {
        restoreFixture(BackupRestore.PreferenceFormat.JSON, BackupRestore.RestoreChoice.DATABASE_ONLY)
    }

    private fun restoreFixture(format: BackupRestore.PreferenceFormat, choice: BackupRestore.RestoreChoice) {
        val source = copyFixture(serializedOnly = format == BackupRestore.PreferenceFormat.LEGACY_SERIALIZED)
        val context = RuntimeEnvironment.getApplication()
        val database = BackupFileLocator(context).db
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val locationKey = context.getString(R.string.import_export_data_path)
        val downloads = context.getDatabasePath("downloads.db").toPath()
        val media = temporary.newFile("finished.mp4").toPath()
        val mediaBytes = byteArrayOf(0x12, 0x34, 0x56)
        Files.write(media, mediaBytes)
        val mediaUri = Uri.fromFile(media.toFile()).toString()
        val store = FinishedMissionStore(context)
        try {
            store.writableDatabase.execSQL(
                "INSERT INTO finished_missions(path,url,bytes_downloaded,timestamp,kind) VALUES(?,?,?,?,?)",
                arrayOf<Any>(mediaUri, "https://video.example.invalid/watch/download", mediaBytes.size, 17, "v")
            )
        } finally {
            store.close()
        }
        val downloadBytes = Files.readAllBytes(downloads)
        val pending = Files.createDirectories(context.filesDir.toPath().resolve("pending_downloads")).resolve("17")
        val pendingBytes = "Synthetic private checkpoint bytes".toByteArray()
        Files.write(pending, pendingBytes)

        seedLiveLibrary(context, database)
        val browseHideLiveKey = context.getString(R.string.browse_hide_live_key)
        val localSettings = mapOf(
            "local_note" to "local before restore",
            "default_download_threads" to 13,
            "last_used_preferences_version" to 10,
            context.getString(R.string.subscriptions_filter_service_key) to "0",
            context.getString(R.string.subscriptions_sort_order_key) to "Manual",
            context.getString(R.string.subscriptions_manual_order_key) to "11",
            context.getString(R.string.library_history_sort_key) to true,
            browseHideLiveKey to true
        )
        ImportExportManager.replacePreferences(preferences, localSettings)
        SettingsPreferences.initialize(context)
        val scheduler = Schedulers.trampoline()
        val backups = BackupRestore(
            BackupOperations(scheduler),
            ImportExportManager(BackupFileLocator(context), BackupDatabaseValidator(context)),
            SettingsPreferences.get(context),
            locationKey,
            BackupRestore.AndroidPlatform(context),
            scheduler
        )

        val uri = Uri.fromFile(source.toFile())
        val inspection = backups.inspect(uri).blockingGet()
        assertTrue(inspection.readable())
        assertEquals(format, inspection.preferenceFormat())
        Mockito.mockStatic(ProcessPhoenix::class.java).use { phoenix ->
            backups.restore(inspection, choice).blockingAwait()
            phoenix.verify { ProcessPhoenix.triggerRebirth(context) }
        }

        assertTrue(PendingDatabaseRestore.hasPending(database))
        assertEquals(localSettings, preferences.all)
        assertEquals(listOf(listOf("local before restore")), rows(database, "SELECT search FROM search_history"))
        assertEquals(emptyList<List<String>>(), rows(database, "SELECT uid FROM streams"))

        activate(context, database)
        assertLibrary(database)
        assertEquals(emptyList<List<String>>(), rows(database, "SELECT search FROM search_history"))
        val expectedSettings = if (choice == BackupRestore.RestoreChoice.DATABASE_ONLY) localSettings else fixtureSettings
        val activatedSettings = expectedSettings + (locationKey to uri.toString())
        assertEquals(activatedSettings, preferences.all)
        assertEquals(activatedSettings, SettingsPreferences.get(context).all)
        assertDownloads(downloads, downloadBytes, pending, pendingBytes, media, mediaBytes)

        SQLiteDatabase.openDatabase(database.toString(), null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("INSERT INTO search_history(service_id,search) VALUES(0, 'after activation')")
        }
        assertTrue(
            SettingsPreferences.get(context).edit()
                .putInt("default_download_threads", 19)
                .putString("local_note", "after activation")
                .putBoolean(browseHideLiveKey, false).commit()
        )
        activate(context, database)
        val editedSettings = activatedSettings + mapOf("default_download_threads" to 19, "local_note" to "after activation", browseHideLiveKey to false)
        assertEquals(editedSettings, preferences.all)
        assertEquals(editedSettings, SettingsPreferences.get(context).all)
        assertEquals(listOf(listOf("after activation")), rows(database, "SELECT search FROM search_history"))
        assertLibrary(database)
        assertDownloads(downloads, downloadBytes, pending, pendingBytes, media, mediaBytes)
    }

    private fun copyFixture(serializedOnly: Boolean): Path {
        val archive = temporary.root.toPath().resolve("backup.zip")
        checkNotNull(javaClass.getResourceAsStream("/legacy/0.2.8/backup.zip")).use { Files.copy(it, archive) }
        val checksum = checkNotNull(javaClass.getResource("/legacy/0.2.8/backup.zip.sha256")).readText()
        val digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive))
        assertEquals(checksum.trim(), "${HexFormat.of().formatHex(digest)}  backup.zip")

        val dbEntry = BackupFileLocator.FILE_NAME_DB
        val jsonEntry = BackupFileLocator.FILE_NAME_JSON_PREFS
        val serializedEntry = BackupFileLocator.FILE_NAME_SERIALIZED_PREFS
        ZipFile(archive.toFile()).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(3, entries.size)
            assertEquals(setOf(dbEntry, jsonEntry, serializedEntry), entries.map { it.name }.toSet())
            zip.getInputStream(zip.getEntry(serializedEntry)).use { input ->
                assertEquals(fixtureSettings, PreferencesObjectInputStream(input).use { it.readObject() })
            }
            zip.getInputStream(zip.getEntry(jsonEntry)).use { input ->
                val json = JsonParser.`object`().from(input)
                assertEquals(12345, json["screen_brightness_timestamp_key"])
            }
            val sourceDatabase = temporary.root.toPath().resolve("source-version9.db")
            zip.getInputStream(zip.getEntry(dbEntry)).use { Files.copy(it, sourceDatabase) }
            assertEquals(listOf(listOf("9")), rows(sourceDatabase, "PRAGMA user_version"))
            assertEquals(listOf(listOf("ok")), rows(sourceDatabase, "PRAGMA integrity_check"))
            assertLibrary(sourceDatabase)

            if (!serializedOnly) return archive

            // Inspection prefers JSON. Omit it from a throwaway copy to exercise serialized fallback.
            val serializedArchive = temporary.root.toPath().resolve("serialized-only.zip")
            ZipOutputStream(Files.newOutputStream(serializedArchive)).use { output ->
                for (name in listOf(dbEntry, serializedEntry)) {
                    output.putNextEntry(ZipEntry(name))
                    zip.getInputStream(zip.getEntry(name)).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
            return serializedArchive
        }
    }

    private fun seedLiveLibrary(context: Context, database: Path) {
        Files.deleteIfExists(database)
        val room = NewPipeDatabase.createDatabase(context, database.toString(), RoomDatabase.JournalMode.TRUNCATE)
        try {
            room.openHelper.writableDatabase.execSQL("INSERT INTO search_history(service_id,search) VALUES(0, 'local before restore')")
        } finally {
            room.close()
        }
    }

    private fun activate(context: Context, database: Path) {
        // A new startup context runs the same install/recovery entry point as App.attachBaseContext.
        SettingsPreferences.closeForTest(context)
        SettingsPreferences.initialize(context)
        assertNull(PendingDatabaseRestore.install(ContextWrapper(context)))
        assertFalse(PendingDatabaseRestore.hasPending(database))
        assertFalse(Files.exists(RestoreTransaction.transactionPath(database)))
    }

    private fun assertLibrary(database: Path) {
        assertEquals(emptyList<List<String>>(), rows(database, "PRAGMA foreign_key_check"))
        assertEquals(
            listOf(listOf("11", "0", "Fixture channel", "https://video.example.invalid/channel/fixture")),
            rows(database, "SELECT uid, service_id, name, url FROM subscriptions")
        )
        assertEquals(listOf(listOf("21", "Fixture group", "0", "0")), rows(database, "SELECT uid, name, icon_id, sort_order FROM feed_group"))
        assertEquals(listOf(listOf("21", "11")), rows(database, "SELECT group_id, subscription_id FROM feed_group_subscription_join"))
        assertEquals(
            listOf(listOf("31", "0", "Fixture bookmark", "https://video.example.invalid/playlist/remote-fixture", "1")),
            rows(database, "SELECT uid, service_id, name, url, display_index FROM remote_playlists")
        )
        assertEquals(
            listOf(
                listOf("101", "0", "Fixture stream A", "https://video.example.invalid/watch/a"),
                listOf("102", "3", "Fixture stream B", "https://retired.example.invalid/watch/b")
            ),
            rows(database, "SELECT uid, service_id, title, url FROM streams ORDER BY uid")
        )
        assertEquals(
            listOf(listOf("41", "Fixture playlist", "101", "0")),
            rows(database, "SELECT uid, name, thumbnail_stream_id, display_index FROM playlists")
        )
        assertEquals(
            listOf(listOf("41", "0", "101"), listOf("41", "1", "102"), listOf("41", "2", "101")),
            rows(database, "SELECT playlist_id, join_index, stream_id FROM playlist_stream_join ORDER BY playlist_id, join_index")
        )
        assertEquals(listOf(listOf("101", "11")), rows(database, "SELECT stream_id, subscription_id FROM feed"))
        assertEquals(
            listOf(listOf("101", "1700000000000", "3")),
            rows(database, "SELECT stream_id, access_date, repeat_count FROM stream_history")
        )
        assertEquals(listOf(listOf("101", "42000")), rows(database, "SELECT stream_id, progress_time FROM stream_state"))
    }

    private fun assertDownloads(
        database: Path,
        downloadBytes: ByteArray,
        pending: Path,
        pendingBytes: ByteArray,
        media: Path,
        mediaBytes: ByteArray
    ) {
        assertArrayEquals(mediaBytes, Files.readAllBytes(media))
        assertArrayEquals(downloadBytes, Files.readAllBytes(database))
        assertEquals(
            listOf(listOf(Uri.fromFile(media.toFile()).toString(), "https://video.example.invalid/watch/download", mediaBytes.size.toString(), "17", "v")),
            rows(database, "SELECT path, url, bytes_downloaded, timestamp, kind FROM finished_missions")
        )
        assertArrayEquals(pendingBytes, Files.readAllBytes(pending))
    }

    private fun rows(database: Path, sql: String): List<List<String>> = SQLiteDatabase.openDatabase(
        database.toString(),
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
    ).use { db ->
        db.rawQuery(sql, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(List(cursor.columnCount) { cursor.getString(it) })
                }
            }
        }
    }
}
