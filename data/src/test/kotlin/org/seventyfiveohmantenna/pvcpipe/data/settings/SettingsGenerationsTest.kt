package org.seventyfiveohmantenna.pvcpipe.data.settings

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsGenerationsTest {
    @get:Rule
    val folder = TemporaryFolder()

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
