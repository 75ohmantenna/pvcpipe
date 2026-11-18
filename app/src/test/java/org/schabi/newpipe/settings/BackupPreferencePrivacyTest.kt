package org.schabi.newpipe.settings

import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.FileStream

class BackupPreferencePrivacyTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val archiveCredentials = mapOf(
        "recaptcha_cookies_key" to "archive-cookie",
        "recaptcha_cookies" to "archive-cookie-alias",
        "captcha_cookies" to "archive-private-cookies",
        "pvc_odysee_visitor_token_key" to "archive-odysee-token",
        "odysee_visitor_credentials" to "archive-private-odysee",
        "player_service_security" to "archive-private-playback",
        "internal_start_token" to "archive-start-token",
        "mission_file_grants" to "archive-file-grants",
        "pvc_diagnostic_log_capture_opt_in_v1" to true,
        "pvc_settings_debug_logcat_dumper_key" to true
    )

    @Test
    fun `both export encodings exclude private keys and agree on a detached unknown set`() {
        val directory = temporary.root.toPath()
        val environment = BackupTestEnvironment(directory)
        val unknown = hashSetOf("initial")
        environment.values.putAll(archiveCredentials)
        environment.values["unknown_set"] = unknown
        val archive = directory.resolve("export.zip")
        val document = mock(StoredFileHelper::class.java)
        `when`(document.openAndTruncateStream()).thenAnswer {
            unknown.add("edited-after-snapshot")
            FileStream(archive.toFile())
        }
        environment.archives.exportDatabase(environment.preferences, document) { it.copy() }

        ZipFile(archive.toFile()).use { zip ->
            assertEquals(3, zip.size())
            val json = zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_JSON_PREFS)).use {
                JsonParser.`object`().from(it)
            }
            val serialized = ObjectInputStream(zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_SERIALIZED_PREFS))).use {
                it.readObject() as Map<*, *>
            }
            assertEquals(mapOf("original" to "settings", "unknown_set" to listOf("initial")), json)
            assertEquals(mapOf("original" to "settings", "unknown_set" to setOf("initial")), serialized)
        }
        assertEquals(setOf("initial", "edited-after-snapshot"), environment.values["unknown_set"])
        assertEquals(archiveCredentials, environment.values.filterKeys { it in archiveCredentials })
    }

    @Test
    fun `full restore ignores archive credentials and honors edits made before activation`() {
        for (encoding in listOf(BackupRestore.PreferenceFormat.JSON, BackupRestore.PreferenceFormat.LEGACY_SERIALIZED)) {
            val directory = temporary.newFolder(encoding.name).toPath()
            val environment = BackupTestEnvironment(directory)
            val source = environment.documentUri(writeArchive(directory, encoding))
            environment.values["recaptcha_cookies_key"] = "cookie-when-staged"
            environment.values["pvc_diagnostic_log_capture_opt_in_v1"] = true
            val backups = backups(environment)
            val inspection = backups.inspect(source).blockingGet()
            assertEquals(encoding, inspection.preferenceFormat())
            backups.restore(inspection, BackupRestore.RestoreChoice.DATABASE_AND_SETTINGS).blockingAwait()
            val currentCookie = "cookie-changed-before-activation"
            environment.values["recaptcha_cookies_key"] = currentCookie
            environment.values["pvc_diagnostic_log_capture_opt_in_v1"] = false
            assertEquals(null, environment.activate())

            assertEquals("imported database", Files.readString(environment.database))
            assertEquals(
                mapOf(
                    "recaptcha_cookies_key" to currentCookie,
                    "pvc_diagnostic_log_capture_opt_in_v1" to false,
                    "unknown_set" to setOf("imported"),
                    "location" to source.toString()
                ),
                environment.values
            )
        }
    }

    @Test
    fun `database only restore leaves local values and absent consent untouched`() {
        for (encoding in listOf(BackupRestore.PreferenceFormat.NONE, BackupRestore.PreferenceFormat.JSON, BackupRestore.PreferenceFormat.LEGACY_SERIALIZED)) {
            val directory = temporary.newFolder(encoding.name).toPath()
            val environment = BackupTestEnvironment(directory)
            val source = environment.documentUri(writeArchive(directory, encoding))
            val backups = backups(environment)
            val inspection = backups.inspect(source).blockingGet()
            assertEquals(encoding, inspection.preferenceFormat())
            backups.restore(inspection, BackupRestore.RestoreChoice.DATABASE_ONLY).blockingAwait()
            environment.values["recaptcha_cookies_key"] = "local-cookie"
            environment.values["unknown_set"] = setOf("local")
            assertEquals(null, environment.activate())

            assertEquals("imported database", Files.readString(environment.database))
            assertEquals(
                mapOf(
                    "original" to "settings",
                    "recaptcha_cookies_key" to "local-cookie",
                    "unknown_set" to setOf("local"),
                    "location" to source.toString()
                ),
                environment.values
            )
            assertFalse(environment.values.containsKey("pvc_diagnostic_log_capture_opt_in_v1"))
        }
    }

    private fun backups(environment: BackupTestEnvironment): BackupRestore {
        val scheduler = Schedulers.trampoline()
        return BackupRestore(BackupOperations(scheduler), environment.archives, environment.preferences, "location", environment, scheduler)
    }

    private fun writeArchive(directory: Path, encoding: BackupRestore.PreferenceFormat): Path {
        val source = directory.resolve("incoming.zip")
        val settings = HashMap<String, Any>(archiveCredentials).apply { put("unknown_set", hashSetOf("imported")) }
        ZipOutputStream(Files.newOutputStream(source)).use { zip ->
            zip.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_DB))
            zip.write("imported database".toByteArray())
            zip.closeEntry()
            when (encoding) {
                BackupRestore.PreferenceFormat.JSON -> {
                    zip.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_JSON_PREFS))
                    zip.write(JsonWriter.string(settings).toByteArray())
                    zip.closeEntry()
                }

                BackupRestore.PreferenceFormat.LEGACY_SERIALIZED -> {
                    zip.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_SERIALIZED_PREFS))
                    val serialized = ByteArrayOutputStream()
                    ObjectOutputStream(serialized).use { it.writeObject(settings) }
                    zip.write(serialized.toByteArray())
                    zip.closeEntry()
                }

                BackupRestore.PreferenceFormat.NONE -> Unit
            }
        }
        return source
    }
}
