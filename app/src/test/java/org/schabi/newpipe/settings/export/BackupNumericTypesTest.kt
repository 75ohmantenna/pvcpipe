package org.schabi.newpipe.settings.export

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.settings.BackupTestEnvironment

class BackupNumericTypesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `current JSON restores unknown numeric widths and values on a clean installation`() {
        val directory = temporary.root.toPath()
        val exporter = BackupTestEnvironment(temporary.newFolder("export").toPath())
        val values = mapOf(
            "small_int" to 12,
            "lowest_int" to Int.MIN_VALUE,
            "highest_int" to Int.MAX_VALUE,
            "small_long" to 12L,
            "lowest_long" to Long.MIN_VALUE,
            "highest_long" to Long.MAX_VALUE,
            "whole_float" to 12f,
            "negative_zero" to -0f,
            "largest_float" to Float.MAX_VALUE
        )
        exporter.values.clear()
        exporter.values.putAll(values)
        val privateKey = "pvc_odysee_visitor_token_key"
        exporter.values[privateKey] = 123L
        val archive = directory.resolve("new.zip")
        exporter.archives.exportDatabase(exporter.preferences, exporter.document(exporter.documentUri(archive))) { it.copy() }
        ZipFile(archive.toFile()).use { zip ->
            val metadata = zip.getInputStream(zip.getEntry(BackupNumericTypes.ENTRY)).use { it.readBytes() }
            assertFalse(BackupNumericTypes.read(metadata).containsKey(privateKey))
        }

        val importer = BackupTestEnvironment(temporary.newFolder("import").toPath())
        val source = importer.document(importer.documentUri(archive))
        val inspection = importer.archives.inspect(source)
        assertEquals(BackupFileLocator.FILE_NAME_JSON_PREFS, inspection.settingsEntry)
        importer.archives.prepareRestore(source, inspection.settingsEntry).use { prepared ->
            assertEquals(values, prepared.preferences)
            assertEquals(values.keys, prepared.explicitNumericTypes)
            prepared.publish(checkNotNull(prepared.preferences), true)
        }
        assertEquals(null, importer.activate())
        assertEquals(values, importer.values)
    }

    @Test
    fun `JSON without numeric types follows the old inference rules`() {
        val environment = BackupTestEnvironment(temporary.root.toPath())
        val archive = archive(environment.directory, """{"int":12,"float":12.0,"long":2147483648}""")
        val source = environment.document(environment.documentUri(archive))
        environment.archives.prepareRestore(source, BackupFileLocator.FILE_NAME_JSON_PREFS).use {
            assertEquals(mapOf("int" to 12, "float" to 12f, "long" to 2147483648L), it.preferences)
            assertEquals(emptySet<String>(), it.explicitNumericTypes)
        }
    }

    @Test
    fun `invalid and conflicting annotations fail settings restore while allowing database only`() {
        for ((index, types) in listOf(
            RestorePreferences.encode(mapOf("number" to "double")),
            RestorePreferences.encode(mapOf("number" to 5)),
            RestorePreferences.encode(mapOf("number" to "long")) + byteArrayOf(0),
            RestorePreferences.encode(mapOf("number" to "long")).dropLast(1).toByteArray(),
            duplicateKeys("long"),
            duplicateKeys("int"),
            RestorePreferences.encode(mapOf("missing" to "long")),
            RestorePreferences.encode(mapOf("float" to "long")),
            RestorePreferences.encode(mapOf("number" to "float")),
            RestorePreferences.encode(mapOf("bad_float" to "float")),
            RestorePreferences.encode(mapOf("string" to "int")),
            RestorePreferences.encode(mapOf("wide" to "int")),
            RestorePreferences.encode(mapOf("out_of_range" to "long"))
        ).withIndex()) {
            val environment = BackupTestEnvironment(temporary.newFolder("invalid-$index").toPath())
            val archive = archive(
                environment.directory,
                """{"number":12,"float":12.0,"bad_float":3.5e38,"string":"12","wide":2147483648,"out_of_range":9223372036854775808}""",
                BackupNumericTypes.ENTRY to types
            )
            val source = environment.document(environment.documentUri(archive))
            assertThrows(IOException::class.java) {
                environment.archives.prepareRestore(source, BackupFileLocator.FILE_NAME_JSON_PREFS)
            }
            environment.archives.prepareRestore(source, null).use { assertEquals(null, it.preferences) }
        }
    }

    @Test
    fun `duplicate numeric types members fail settings restore and are ignored for database only`() {
        val environment = BackupTestEnvironment(temporary.root.toPath())
        val name = BackupNumericTypes.ENTRY
        val alias = name.replace("types", "typxs")
        val archive = archive(
            environment.directory,
            """{"number":12}""",
            name to RestorePreferences.encode(mapOf("number" to "long")),
            alias to RestorePreferences.encode(mapOf("number" to "int"))
        )
        val bytes = Files.readAllBytes(archive)
        replaceBytes(bytes, alias.toByteArray(), name.toByteArray())
        Files.write(archive, bytes)

        val source = environment.document(environment.documentUri(archive))
        assertThrows(IOException::class.java) {
            environment.archives.prepareRestore(source, BackupFileLocator.FILE_NAME_JSON_PREFS)
        }
        environment.archives.prepareRestore(source, null).use { assertEquals(null, it.preferences) }
    }

    @Test
    fun `numeric types metadata is subject to the settings limit`() {
        val environment = BackupTestEnvironment(temporary.root.toPath())
        val archive = archive(
            environment.directory,
            """{"number":12}""",
            BackupNumericTypes.ENTRY to RestorePreferences.encode(mapOf("a".repeat(256) to "long"))
        )
        val source = environment.document(environment.documentUri(archive))
        val archives = ImportExportManager(environment.locator, { }, BackupCopyPolicy({ 1024L * 1024 }, settingsLimit = 64))
        assertThrows(BackupResourceException::class.java) {
            archives.prepareRestore(source, BackupFileLocator.FILE_NAME_JSON_PREFS)
        }
        archives.prepareRestore(source, null).use { assertEquals(null, it.preferences) }
    }

    private fun duplicateKeys(secondType: String): ByteArray = RestorePreferences.encode(linkedMapOf("aa" to "long", "bb" to secondType)).apply {
        replaceBytes(this, "bb".toByteArray(Charsets.UTF_16BE), "aa".toByteArray(Charsets.UTF_16BE))
    }

    private fun replaceBytes(bytes: ByteArray, from: ByteArray, to: ByteArray) {
        for (index in 0..bytes.size - from.size) {
            if (bytes.copyOfRange(index, index + from.size).contentEquals(from)) {
                to.copyInto(bytes, index)
            }
        }
    }

    private fun archive(directory: Path, preferences: String, vararg extras: Pair<String, ByteArray>): Path {
        val path = directory.resolve("source.zip")
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            for ((key, value) in listOf(
                BackupFileLocator.FILE_NAME_DB to "imported database".toByteArray(),
                BackupFileLocator.FILE_NAME_JSON_PREFS to preferences.toByteArray(),
                *extras
            )) {
                zip.putNextEntry(ZipEntry(key))
                zip.write(value)
                zip.closeEntry()
            }
        }
        return path
    }
}
