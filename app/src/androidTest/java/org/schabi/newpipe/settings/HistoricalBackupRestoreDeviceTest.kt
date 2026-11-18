/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.platform.app.InstrumentationRegistry
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.Migrations
import org.schabi.newpipe.settings.export.BackupDatabaseValidator
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.settings.export.PendingDatabaseRestore

/** Exercises production restore and startup activation against private test databases on Android. */
class HistoricalBackupRestoreDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @get:Rule
    val temporary = TemporaryFolder(context.cacheDir)

    @Test
    fun restoresSchema1DatabaseAndPreservesLocalSettings() {
        restore(
            fixture = "v0.11.6",
            format = BackupRestore.PreferenceFormat.NONE,
            choice = BackupRestore.RestoreChoice.DATABASE_ONLY,
            expectedPreferences = mapOf(LOCAL_NOTE to "keep")
        ) { db ->
            assertEquals(listOf("11|0|Early channel|0"), db.rows("SELECT uid,service_id,name,notification_mode FROM subscriptions"))
            assertEquals(listOf("0|Newer title|125"), db.rows("SELECT service_id,title,duration FROM streams"))
            assertEquals(
                listOf("1514764801000|1", "1514764802000|1"),
                db.rows("SELECT access_date,repeat_count FROM stream_history ORDER BY access_date")
            )
            assertEquals(listOf("31|older search"), db.rows("SELECT id,search FROM search_history"))
        }
    }

    @Test
    fun restoresSchema3DatabaseAndSerializedSettings() {
        restore(
            fixture = "v0.19.0",
            format = BackupRestore.PreferenceFormat.LEGACY_SERIALIZED,
            choice = BackupRestore.RestoreChoice.DATABASE_AND_SETTINGS,
            expectedPreferences = mapOf(
                "minimize_on_exit_key" to "minimize_on_exit_popup_key",
                "default_download_threads" to 7,
                "enable_watch_history" to false,
                "legacy_fixture_note" to "synthetic intermediate"
            )
        ) { db ->
            assertEquals(
                listOf("21|0|Intermediate A", "22|2|Intermediate retired B"),
                db.rows("SELECT uid,service_id,title FROM streams ORDER BY uid")
            )
            assertEquals(
                listOf("31|Intermediate playlist|21|-1"),
                db.rows("SELECT uid,name,thumbnail_stream_id,display_index FROM playlists")
            )
            assertEquals(
                listOf("31|0|21", "31|1|22", "31|2|21"),
                db.rows("SELECT playlist_id,join_index,stream_id FROM playlist_stream_join ORDER BY join_index")
            )
            assertEquals(listOf("21|17125"), db.rows("SELECT stream_id,progress_time FROM stream_state"))
            assertEquals(listOf("61|intermediate search"), db.rows("SELECT id,search FROM search_history"))
        }
    }

    private fun restore(
        fixture: String,
        format: BackupRestore.PreferenceFormat,
        choice: BackupRestore.RestoreChoice,
        expectedPreferences: Map<String, Any>,
        verifyRows: (SQLiteDatabase) -> Unit
    ) {
        val fixtureAsset = "$fixture/backup.zip"
        val archive = temporary.root.resolve("backup.zip")
        val assets = instrumentation.context.assets
        assets.open(fixtureAsset).use { Files.copy(it, archive.toPath()) }
        val digest = MessageDigest.getInstance("SHA-256").digest(archive.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val expectedDigest = assets.open("$fixtureAsset.sha256").bufferedReader().use { it.readText().trim() }
        assertEquals(expectedDigest, "$digest  backup.zip")

        val preferenceName = "historical-restore-${temporary.root.name}"
        val isolated = object : ContextWrapper(context) {
            override fun getDatabasePath(name: String): File = temporary.root.resolve(name)

            override fun getFilesDir(): File = temporary.root.resolve("files").apply { mkdirs() }

            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = context.getSharedPreferences(preferenceName, mode)
        }
        val preferences = isolated.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
        val versionKey = isolated.getString(R.string.last_used_preferences_version)
        try {
            val locator = BackupFileLocator(isolated)
            val validator = BackupDatabaseValidator(isolated)
            val database = locator.db
            val local = Room.databaseBuilder(context, AppDatabase::class.java, database.toString())
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).build()
            try {
                local.openHelper.writableDatabase.execSQL(
                    "INSERT INTO search_history(service_id,search) VALUES(0,'local search')"
                )
            } finally {
                local.close()
            }
            assertTrue(preferences.edit().putString(LOCAL_NOTE, "keep").putInt(versionKey, 10).commit())
            SettingsPreferences.initialize(isolated)

            // Reuse Android document handling and normalization. The test invokes activation on
            // its isolated context in place of relaunching the application.
            val constructor = Class.forName("org.schabi.newpipe.settings.BackupRestore\$AndroidPlatform")
                .getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
            val delegate = constructor.newInstance(isolated) as BackupRestore.Platform
            var restarts = 0
            val platform = object : BackupRestore.Platform by delegate {
                override fun restart() {
                    restarts++
                }

                override fun reportRestoreFailure(error: Throwable) = Unit
            }
            val pathKey = isolated.getString(R.string.import_export_data_path)
            val scheduler = Schedulers.trampoline()
            val backups = BackupRestore(
                BackupOperations(scheduler),
                ImportExportManager(locator, validator),
                preferences,
                pathKey,
                platform,
                scheduler
            )
            val uri = Uri.fromFile(archive)
            val inspection = backups.inspect(uri).blockingGet()
            assertTrue(inspection.readable())
            assertEquals(format, inspection.preferenceFormat())
            backups.restore(inspection, choice).blockingAwait()

            assertEquals(1, restarts)
            assertTrue(PendingDatabaseRestore.hasPending(database))
            assertEquals(mapOf(LOCAL_NOTE to "keep", versionKey to 10), preferences.all)
            openDatabase(database.toFile()).use { db ->
                assertEquals(listOf("local search"), db.rows("SELECT search FROM search_history"))
            }

            assertNull(PendingDatabaseRestore.install(isolated))
            assertFalse(PendingDatabaseRestore.hasPending(database))
            val expected = expectedPreferences + (pathKey to uri.toString()) + (versionKey to 10)
            val restored = SettingsPreferences.get(isolated).all
            assertEquals(restored, preferences.all)
            if (choice == BackupRestore.RestoreChoice.DATABASE_ONLY) {
                assertEquals(expected, restored)
            } else {
                assertEquals(expected, restored.filterKeys { it in expected })
                assertFalse(restored.containsKey(LOCAL_NOTE))
                assertEquals(
                    isolated.getString(R.string.always_ask_open_action_key),
                    restored[isolated.getString(R.string.preferred_open_action_key)]
                )
            }
            openDatabase(database.toFile()).use { db ->
                assertEquals(Migrations.DB_VER_9, db.version)
                assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
                verifyRows(db)
            }
        } finally {
            context.deleteSharedPreferences(preferenceName)
        }
    }

    private fun openDatabase(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.path,
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
    )

    private fun SQLiteDatabase.rows(sql: String): List<String> = rawQuery(sql, null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) })
            }
        }
    }

    private companion object {
        const val LOCAL_NOTE = "historical_restore_local_note"
    }
}
