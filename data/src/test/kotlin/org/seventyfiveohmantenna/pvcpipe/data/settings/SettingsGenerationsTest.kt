package org.seventyfiveohmantenna.pvcpipe.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsGenerationsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun rejectsUnreadableProtobufWithoutUsingLegacyProjection() = runBlocking {
        val path = folder.root.resolve("broken.preferences_pb")
        val original = byteArrayOf(0x0a)
        path.writeBytes(original)

        assertTrue(assertRejectedWithoutWrites(path, original) is UnreadableSettingsStoreException)
    }

    @Test
    fun rejectsTruncatedStoreInsteadOfReimportingLegacyProjection() = runBlocking {
        val path = folder.newFile("empty.preferences_pb")

        assertTrue(assertRejectedWithoutWrites(path, byteArrayOf()) is InvalidSettingsMetadataException)
    }

    @Test
    fun rejectsNewerFormatEvenWithPendingGeneration() = runBlocking {
        val path = folder.root.resolve("future.preferences_pb")
        val original = writeFixture(
            path,
            preferencesOf(
                intPreferencesKey("format") to 2,
                booleanPreferencesKey("pending") to true,
                stringPreferencesKey("staged/setting") to "newer writer"
            )
        )

        assertTrue(assertRejectedWithoutWrites(path, original) is UnsupportedSettingsFormatException)
    }

    @Test
    fun rejectsInvalidMetadataWithoutPublishingAnyGeneration() = runBlocking {
        val path = folder.root.resolve("metadata.preferences_pb")
        val cases = listOf(
            preferencesOf(stringPreferencesKey("format") to "1"),
            preferencesOf(intPreferencesKey("format") to 1, stringPreferencesKey("pending") to "true"),
            preferencesOf(stringPreferencesKey("active/setting") to "missing format"),
            preferencesOf(intPreferencesKey("format") to 1, stringPreferencesKey("staged/setting") to "missing pending flag"),
            preferencesOf(booleanPreferencesKey("pending") to true, stringPreferencesKey("active/setting") to "impossible first stage"),
            preferencesOf(intPreferencesKey("format") to 1, booleanPreferencesKey("pending") to false)
        )
        cases.forEach {
            assertTrue(assertRejectedWithoutWrites(path, writeFixture(path, it)) is InvalidSettingsMetadataException)
        }
    }

    @Test
    fun replaysInterruptedInitialMigrationWithoutReadingLegacyAgain() = runBlocking {
        val path = folder.root.resolve("initial.preferences_pb")
        val values = mapOf("setting" to false)
        val first = SettingsGenerations.create(
            path,
            project = { error("projection cannot run before initial staging succeeds") },
            afterStage = { throw IOException("interrupted before initial publication") }
        )
        try {
            assertTrue(runCatching { first.open { values } }.exceptionOrNull() is IOException)
        } finally {
            first.close()
        }

        var projection = emptyMap<String, Any>()
        val second = SettingsGenerations.create(path, project = { projection = it })
        try {
            assertEquals(values, second.open { error("initial snapshot is already staged") })
            assertEquals(values, projection)
        } finally {
            second.close()
        }
    }

    @Test
    fun opensAnEmptyStagedGenerationAndThenAnEmptyCommittedGeneration() = runBlocking {
        val path = folder.root.resolve("cleared.preferences_pb")
        val empty = emptyMap<String, Any>()
        writeFixture(path, preferencesOf(booleanPreferencesKey("pending") to true))
        var publication: Map<String, Any>? = null
        val first = SettingsGenerations.create(path, project = { publication = it })
        try {
            assertEquals(empty, first.open { error("empty stage is still a generation") })
            assertEquals(empty, publication)
        } finally {
            first.close()
        }
        val second = SettingsGenerations.create(path, project = { error("empty commit already published") })
        try {
            assertEquals(empty, second.open { error("empty commit is still a generation") })
        } finally {
            second.close()
        }
    }

    @Test
    fun runsLegacyRecoveryBeforeConsumingTheInitialProjection() = runBlocking {
        val path = folder.root.resolve("first.preferences_pb")
        var legacy: Map<String, Any> = mapOf("interrupted" to true)
        val recovered = mapOf("interrupted" to false)
        val store = SettingsGenerations.create(path, project = { assertEquals(recovered, it) })
        try {
            assertEquals(recovered, store.open(beforeActivation = { legacy = recovered }) { legacy })
        } finally {
            store.close()
        }
    }

    @Test
    fun failedPreActivationLeavesPendingStageForTheNextStartup() = runBlocking {
        val path = folder.root.resolve("redo.preferences_pb")
        val original = writeFixture(
            path,
            preferencesOf(booleanPreferencesKey("pending") to true, stringPreferencesKey("staged/setting") to "saved")
        )
        val order = mutableListOf<String>()
        val store = SettingsGenerations.create(path, project = { order.add("publish") })
        try {
            val failure = IOException("recovery failed before settings activation")
            assertEquals(
                failure,
                runCatching {
                    store.open(beforeActivation = { throw failure }) { error("stage already exists") }
                }.exceptionOrNull()
            )
            assertArrayEquals(original, path.readBytes())
            assertTrue(order.isEmpty())
            val values = store.open(beforeActivation = { order.add("recover") }) { error("stage already exists") }
            assertEquals(mapOf("setting" to "saved"), values)
            assertEquals(listOf("recover", "publish"), order)
        } finally {
            store.close()
        }
    }

    @Test
    fun rejectedTypedSnapshotDoesNotRunStartupWritesOrPublishThePendingGeneration() = runBlocking {
        val path = folder.root.resolve("typed.preferences_pb")
        val original = writeFixture(
            path,
            preferencesOf(
                intPreferencesKey("format") to 1,
                booleanPreferencesKey("pending") to true,
                stringPreferencesKey("active/theme") to "dark",
                intPreferencesKey("staged/theme") to 12
            )
        )
        val store = SettingsGenerations.create(path, project = { error("rejected stage must not be projected") })
        try {
            val failure = InvalidSettingsMetadataException("invalid typed setting")
            val observed = runCatching {
                store.open(
                    beforeActivation = { error("rejected stage must not run startup writes") },
                    validateGeneration = {
                        assertEquals(mapOf("theme" to 12), it)
                        throw failure
                    }
                ) { error("rejected stage must not read legacy") }
            }.exceptionOrNull()
            assertEquals(failure, observed)
            assertArrayEquals(original, path.readBytes())
        } finally {
            store.close()
        }
    }

    private suspend fun writeFixture(path: File, values: Preferences): ByteArray {
        path.outputStream().use { PreferencesFileSerializer.writeTo(values, it) }
        return path.readBytes()
    }

    private suspend fun assertRejectedWithoutWrites(path: File, original: ByteArray): Throwable? {
        var readLegacy = false
        var beforeActivation = false
        var wroteProjection = false
        val store = SettingsGenerations.create(path, project = { wroteProjection = true })
        try {
            val error = runCatching {
                store.open(beforeActivation = { beforeActivation = true }) {
                    readLegacy = true
                    mapOf("setting" to "stale projection")
                }
            }.exceptionOrNull()
            assertTrue("Expected IOException; got $error", error is IOException)
            assertFalse(readLegacy)
            assertFalse(beforeActivation)
            assertFalse(wroteProjection)
            assertArrayEquals(original, path.readBytes())
            return error
        } finally {
            store.close()
        }
    }

    @Test
    fun keepsTypedValuesAndCurrentDowngradeProjectionOnReopen() = runBlocking {
        val path = folder.root.resolve("settings.preferences_pb")
        val initial = mapOf(
            "active/extra" to true,
            "format" to 0,
            "staged/extra" to 0L,
            "unknownFloat" to -0.0f,
            "name" to "設定",
            "emptyStringSet" to emptySet<String>(),
            "options" to setOf("new", "old")
        )
        var projection = emptyMap<String, Any>()
        val first = SettingsGenerations.create(path, project = { projection = it })
        val edited = initial.minus("name").plus("options" to setOf("new"))
        try {
            assertEquals(initial, first.open { initial })
            assertEquals(edited, first.commit(edited))
            assertEquals(edited, projection)
        } finally {
            first.close()
        }
        val second = SettingsGenerations.create(path, project = { projection = it })
        try {
            assertEquals(edited, second.open { error("legacy input consumed again") })
            assertEquals(edited, projection)
        } finally {
            second.close()
        }
    }

    @Test
    fun replaysDurableStageAfterInterruptionBeforeProjection() = runBlocking {
        val path = folder.root.resolve("recover.preferences_pb")
        val initial = mapOf("before" to 1)
        val latest = mapOf("before" to 2)
        var projection = emptyMap<String, Any>()
        var interrupt = false
        val first = SettingsGenerations.create(
            path,
            project = { projection = it },
            afterStage = { if (interrupt) throw IOException("simulated interruption") }
        )
        try {
            first.open { initial }
            interrupt = true
            assertTrue(runCatching { first.commit(latest) }.exceptionOrNull() is IOException)
            assertEquals(initial, projection)
        } finally {
            first.close()
        }
        val second = SettingsGenerations.create(path, project = { projection = it })
        try {
            assertEquals(latest, second.open { error("legacy input consumed again") })
            assertEquals(latest, projection)
        } finally {
            second.close()
        }
    }

    @Test
    fun forcedRollbackSupersedesFailedPublication() = runBlocking {
        val path = folder.root.resolve("restore.preferences_pb")
        val original = mapOf("setting" to setOf("original"))
        val imported = mapOf("setting" to setOf("imported"))
        var projection = emptyMap<String, Any>()
        var fail = false
        val first = SettingsGenerations.create(
            path,
            project = {
                projection = it
                if (fail) throw IOException("simulated projection failure")
            }
        )
        try {
            first.open { original }
            fail = true
            assertTrue(runCatching { first.commit(imported) }.exceptionOrNull() is IOException)
            assertEquals(imported, projection)
            fail = false
            assertEquals(original, first.commit(original))
            assertEquals(original, projection)
        } finally {
            first.close()
        }
        val second = SettingsGenerations.create(path, project = { projection = it })
        try {
            assertEquals(original, second.open { error("legacy input consumed again") })
        } finally {
            second.close()
        }
    }
}
