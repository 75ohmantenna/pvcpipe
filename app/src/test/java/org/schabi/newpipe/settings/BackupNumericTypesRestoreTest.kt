package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import io.reactivex.rxjava3.schedulers.Schedulers
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.PendingDatabaseRestore

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BackupNumericTypesRestoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @After
    fun closeSettings() {
        SettingsPreferences.closeForTest(RuntimeEnvironment.getApplication())
    }

    @Test
    fun `old unannotated JSON keeps the existing unknown numeric type`() {
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        val versionKey = context.getString(R.string.last_used_preferences_version)
        val settings = SettingsPreferences.get(context)
        settings.edit().putLong("unknown", 8L).commit()

        val archive = temporary.newFile("old.zip").toPath()
        ZipOutputStream(Files.newOutputStream(archive)).use { out ->
            out.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_DB))
            out.write("imported database".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_JSON_PREFS))
            out.write("""{"$versionKey":10,"unknown":9}""".toByteArray())
            out.closeEntry()
        }
        restore(context, archive)
        assertEquals(9L, settings.all["unknown"])
    }

    @Test
    fun `new numeric annotations retain archived values and original types across conflicts`() {
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        val settings = SettingsPreferences.get(context)
        val watchHistory = context.getString(R.string.enable_watch_history_key)
        settings.edit()
            .putLong("restore_as_int", 8L)
            .putInt("restore_as_long", 8)
            .putLong("restore_as_float", 8L)
            .putString("restore_over_text", "8")
            .putBoolean(watchHistory, false)
            .commit()
        val exportedSettings = mapOf(
            context.getString(R.string.last_used_preferences_version) to 10,
            "restore_as_int" to 9,
            "restore_as_long" to 9L,
            "restore_as_float" to 9f,
            "restore_over_text" to 9
        )
        val exporter = BackupTestEnvironment(temporary.newFolder("export").toPath())
        exporter.values.clear()
        exporter.values.putAll(exportedSettings)
        exporter.values[watchHistory] = 1
        val archive = temporary.newFile("new.zip").toPath()
        exporter.archives.exportDatabase(exporter.preferences, exporter.document(exporter.documentUri(archive))) { it.copy() }

        restore(context, archive)
        exportedSettings.forEach { (key, value) ->
            assertEquals("Archived setting $key", value, settings.all[key])
        }
        assertEquals(false, settings.all[watchHistory])
    }

    private fun restore(context: Context, archive: Path) {
        val environment = BackupTestEnvironment(temporary.newFolder("restore").toPath())
        val android = BackupRestore.AndroidPlatform(context)
        val platform = object : BackupRestore.Platform by environment {
            override fun normalizeImportedPreferences(values: MutableMap<String, Any>, explicitNumericTypes: Set<String>) = android.normalizeImportedPreferences(values, explicitNumericTypes)
        }
        val scheduler = Schedulers.trampoline()
        val backups = BackupRestore(
            BackupOperations(scheduler),
            environment.archives,
            SettingsPreferences.get(context),
            "backup_location",
            platform,
            scheduler
        )
        val inspection = backups.inspect(environment.documentUri(archive)).blockingGet()
        backups.restore(inspection, BackupRestore.RestoreChoice.DATABASE_AND_SETTINGS).blockingAwait()
        assertEquals(null, PendingDatabaseRestore.install(environment.database, PendingDatabaseRestore.preferenceStore(context)) { })
    }
}
