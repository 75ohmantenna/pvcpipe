/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import androidx.room.RoomDatabase
import com.grack.nanojson.JsonParser
import java.io.ObjectInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.settings.export.BackupDatabaseSnapshot
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.settings.export.ImportedPreferenceTypes
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.FileStream

/** Opt-in provenance harness. Run against the recorded baseline, with a fresh output path. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [26])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Legacy028FixtureGeneratorTest {

    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun exportSyntheticLibrary() {
        val outputPath = System.getenv("PVCPIPE_LEGACY_028_EXPORT")
        assumeNotNull(outputPath)
        val output = Path.of(checkNotNull(outputPath))
        assertTrue(output.isAbsolute)
        Files.createFile(output)

        val context = RuntimeEnvironment.getApplication()
        val source = temporary.root.toPath().resolve("live.db")
        val rawSeed = checkNotNull(javaClass.getResource("/legacy/0.2.8/seed.sql")).readText()
        val statements = rawSeed.split(';').map(String::trim).filter(String::isNotEmpty)
        val expected = mapOf(
            "last_used_preferences_version" to 10,
            "minimize_on_exit_key" to "minimize_on_exit_popup_key",
            "default_download_threads" to 7,
            "screen_brightness_timestamp_key" to 12345L,
            "playback_speed_key" to 1.25f,
            "enable_watch_history" to false,
            "show_search_suggestions" to setOf("show_local_search_suggestions"),
            "legacy_fixture_note" to "synthetic-only"
        )
        val prefs = context.getSharedPreferences("legacy-fixture", Context.MODE_PRIVATE)
        ImportExportManager.replacePreferences(prefs, expected)

        val document = mock(StoredFileHelper::class.java)
        `when`(document.openAndTruncateStream()).thenReturn(FileStream(output.toFile()))
        val locator = mock(BackupFileLocator::class.java)
        `when`(locator.db).thenReturn(source)
        val room =
            NewPipeDatabase.createDatabase(context, source.toString(), RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        try {
            val database = room.openHelper.writableDatabase
            database.beginTransaction()
            try {
                statements.forEach(database::execSQL)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
            database.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
            ImportExportManager(locator) { }.exportDatabase(prefs, document) { copy ->
                BackupDatabaseSnapshot.copy(database, copy)
            }
        } finally {
            room.close()
        }

        ZipFile(output.toFile()).use { zip ->
            assertEquals(
                listOf("newpipe.db", "newpipe.settings", "preferences.json"),
                zip.entries().toList().map { it.name }
            )
            // This stream was written by the exporter immediately above, from synthetic values.
            ObjectInputStream(zip.getInputStream(zip.getEntry("newpipe.settings"))).use {
                assertEquals(expected, it.readObject())
            }
            val json = zip.getInputStream(zip.getEntry("preferences.json")).use {
                JsonParser.`object`().from(it)
            }.mapValuesTo(mutableMapOf<String, Any>()) { (_, value) ->
                when (value) {
                    is List<*> -> value.toSet()
                    is Double -> value.toFloat()
                    else -> requireNotNull(value)
                }
            }
            ImportedPreferenceTypes.conformImport(
                json,
                mapOf(
                    "last_used_preferences_version" to Int::class.javaObjectType,
                    "default_download_threads" to Int::class.javaObjectType,
                    "screen_brightness_timestamp_key" to Long::class.javaObjectType,
                    "playback_speed_key" to Float::class.javaObjectType
                ),
                "last_used_preferences_version",
                mapOf("show_search_suggestions" to 4),
                emptyMap<String, Any>()
            )
            assertEquals(expected, json)
        }
    }
}
