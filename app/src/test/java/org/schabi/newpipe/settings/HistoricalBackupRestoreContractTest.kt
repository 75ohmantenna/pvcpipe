/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Application
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.preference.PreferenceManager
import com.jakewharton.processphoenix.ProcessPhoenix
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.util.ReflectionHelpers
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.PendingDatabaseRestore

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HistoricalBackupRestoreContractTest {
    @get:Rule val temporary = TemporaryFolder()

    @After
    fun resetBackupWorkflow() {
        SettingsPreferences.closeForTest(RuntimeEnvironment.getApplication())
        ReflectionHelpers.setStaticField(BackupRestore::class.java, "applicationInstance", null)
    }

    @Test
    fun `schema 1 database and rollback journal export restores watch and search history`() {
        val database = restore(
            "v0.11.6",
            "1",
            "43290917a1e85c0318f7746f7b025f94",
            "newpipe.db-journal",
            BackupRestore.PreferenceFormat.NONE,
            BackupRestore.RestoreChoice.DATABASE_ONLY,
            mapOf("local_fixture_note" to "preserve")
        )
        assertEquals(
            listOf("11|0|Early channel|https://example.invalid/channel/early|0"),
            rows(database, "SELECT uid,service_id,name,url,notification_mode FROM subscriptions")
        )
        assertEquals(
            listOf("0|Newer title|https://example.invalid/early/a|125"),
            rows(database, "SELECT service_id,title,url,duration FROM streams")
        )
        assertEquals(
            listOf("1514764801000|1", "1514764802000|1"),
            rows(
                database,
                "SELECT access_date,repeat_count FROM stream_history JOIN streams ON streams.uid=stream_id ORDER BY access_date"
            )
        )
        assertEquals(listOf("31|older search"), rows(database, "SELECT id,search FROM search_history"))
    }

    @Test
    fun `schema 3 serialized backup restores typed settings and duplicate playlist occurrences`() {
        val database = restore(
            "v0.19.0",
            "3",
            "9f825b1ee281480bedd38b971feac327",
            "newpipe.settings",
            BackupRestore.PreferenceFormat.LEGACY_SERIALIZED,
            BackupRestore.RestoreChoice.DATABASE_AND_SETTINGS,
            mapOf(
                "minimize_on_exit_key" to "minimize_on_exit_popup_key",
                "default_download_threads" to 7,
                "enable_watch_history" to false,
                "legacy_fixture_note" to "synthetic intermediate"
            )
        )
        assertEquals(
            listOf("12|0|Intermediate channel|0"),
            rows(database, "SELECT uid,service_id,name,notification_mode FROM subscriptions")
        )
        assertEquals(
            listOf("21|0|Intermediate A", "22|2|Intermediate retired B"),
            rows(database, "SELECT uid,service_id,title FROM streams ORDER BY uid")
        )
        assertEquals(
            listOf("31|Intermediate playlist|21|-1"),
            rows(database, "SELECT uid,name,thumbnail_stream_id,display_index FROM playlists")
        )
        assertEquals(
            listOf("31|0|21", "31|1|22", "31|2|21"),
            rows(database, "SELECT playlist_id,join_index,stream_id FROM playlist_stream_join ORDER BY join_index")
        )
        assertEquals(listOf("21|1580515201000|2"), rows(database, "SELECT stream_id,access_date,repeat_count FROM stream_history"))
        assertEquals(listOf("21|17125"), rows(database, "SELECT stream_id,progress_time FROM stream_state"))
        assertEquals(
            listOf("41|Intermediate group|1|12"),
            rows(database, "SELECT uid,name,icon_id,subscription_id FROM feed_group JOIN feed_group_subscription_join ON group_id=uid")
        )
        assertEquals(listOf("21|12"), rows(database, "SELECT stream_id,subscription_id FROM feed"))
        assertEquals(listOf("12|1580515202000"), rows(database, "SELECT subscription_id,last_updated FROM feed_last_updated"))
        assertEquals(listOf("51|2|Intermediate bookmark|-1"), rows(database, "SELECT uid,service_id,name,display_index FROM remote_playlists"))
        assertEquals(listOf("61|intermediate search"), rows(database, "SELECT id,search FROM search_history"))
    }

    private fun restore(
        fixture: String,
        sourceVersion: String,
        identity: String,
        otherEntry: String,
        format: BackupRestore.PreferenceFormat,
        choice: BackupRestore.RestoreChoice,
        activatedSettings: Map<String, Any>
    ): Path {
        val source = temporary.root.toPath().resolve("backup.zip")
        val resource = "/legacy/$fixture/backup.zip"
        checkNotNull(javaClass.getResourceAsStream(resource)).use { Files.copy(it, source) }
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source)))
        assertEquals(checkNotNull(javaClass.getResource("$resource.sha256")).readText().trim(), "$hash  backup.zip")
        ZipFile(source.toFile()).use { zip ->
            assertEquals(listOf("newpipe.db", otherEntry), zip.entries().toList().map { it.name })
            val original = temporary.root.toPath().resolve("original.db")
            zip.getInputStream(zip.getEntry("newpipe.db")).use { Files.copy(it, original) }
            assertEquals(listOf(sourceVersion), rows(original, "PRAGMA user_version"))
            assertEquals(listOf(identity), rows(original, "SELECT identity_hash FROM room_master_table WHERE id=42"))
            assertEquals(listOf("ok"), rows(original, "PRAGMA integrity_check"))
            assertTrue(rows(original, "PRAGMA foreign_key_check").isEmpty())
        }

        val context = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val versionKey = context.getString(R.string.last_used_preferences_version)
        assertTrue(preferences.edit().clear().putString("local_fixture_note", "preserve").putInt(versionKey, 10).commit())
        SettingsPreferences.initialize(context)
        val database = BackupFileLocator(context).db
        val backups = BackupRestore.forApplication(context)
        val uri = Uri.fromFile(source.toFile())
        val inspection = backups.inspect(uri).timeout(10, TimeUnit.SECONDS).blockingGet()
        assertTrue(inspection.readable())
        assertEquals(format, inspection.preferenceFormat())
        Mockito.mockStatic(ProcessPhoenix::class.java).use { phoenix ->
            val result = backups.restore(inspection, choice).test()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            do {
                shadowOf(Looper.getMainLooper()).idle()
            } while (!result.await(10, TimeUnit.MILLISECONDS) && System.nanoTime() < deadline)
            result.assertNoErrors().assertComplete()
            phoenix.verify { ProcessPhoenix.triggerRebirth(context) }
        }
        assertTrue(PendingDatabaseRestore.hasPending(database))
        assertEquals(mapOf("local_fixture_note" to "preserve", versionKey to 10), preferences.all)
        SettingsPreferences.closeForTest(context)
        SettingsPreferences.initialize(context)
        assertNull(PendingDatabaseRestore.install(ContextWrapper(context)))
        assertFalse(PendingDatabaseRestore.hasPending(database))
        val expected = activatedSettings + (context.getString(R.string.import_export_data_path) to uri.toString()) + (versionKey to 10)
        val restored = SettingsPreferences.get(context).all
        assertEquals(restored, preferences.all)
        if (choice == BackupRestore.RestoreChoice.DATABASE_ONLY) {
            assertEquals(expected, restored)
        } else {
            assertEquals(expected, restored.filterKeys { it in expected })
            assertFalse(restored.containsKey("local_fixture_note"))
            assertEquals(
                context.getString(R.string.always_ask_open_action_key),
                restored[context.getString(R.string.preferred_open_action_key)]
            )
        }
        assertEquals(listOf("9"), rows(database, "PRAGMA user_version"))
        assertTrue(rows(database, "PRAGMA foreign_key_check").isEmpty())
        return database
    }

    private fun rows(database: Path, sql: String): List<String> = SQLiteDatabase.openDatabase(
        database.toString(),
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
    ).use { db ->
        db.rawQuery(sql, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) })
                }
            }
        }
    }
}
