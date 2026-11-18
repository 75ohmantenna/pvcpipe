package org.seventyfiveohmantenna.pvcpipe.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.seventyfiveohmantenna.pvcpipe.domain.settings.SettingType

/**
 * DataStore is authoritative. The pending generation is a redo record for the narrow gap between
 * writing the downgrade projection and making a staged generation visible to readers.
 */
class SettingsGenerations private constructor(
    private val file: File,
    private val store: DataStore<Preferences>,
    private val project: (Map<String, Any>) -> Unit,
    private val job: Job,
    private val afterStage: () -> Unit
) {
    private val writer = Mutex()

    suspend fun open(initial: () -> Map<String, Any>): Map<String, Any> = writer.withLock {
        val preferences = store.data.first()
        val format = preferences[FORMAT]
        if (format != null && format != FORMAT_VERSION) {
            throw IOException("Unsupported settings store format")
        }
        when {
            preferences[PENDING] == true -> publish(preferences.snapshot(STAGED))
            format == null -> stageAndPublish(initial())
            else -> preferences.snapshot(ACTIVE)
        }
    }

    suspend fun commit(values: Map<String, Any>): Map<String, Any> = writer.withLock {
        stageAndPublish(values)
    }

    private suspend fun stageAndPublish(values: Map<String, Any>): Map<String, Any> {
        store.edit { preferences ->
            preferences.removeSnapshot(STAGED)
            preferences.putSnapshot(STAGED, values)
            preferences[PENDING] = true
        }
        val written = withContext(Dispatchers.IO) {
            file.inputStream().use { PreferencesFileSerializer.readFrom(it) }
        }
        val staged = written.snapshot(STAGED)
        if (written[PENDING] != true || staged != values) {
            throw IOException("Staged settings read-back failed")
        }
        afterStage()
        return publish(staged)
    }

    suspend fun close() = job.cancelAndJoin()

    private suspend fun publish(staged: Map<String, Any>): Map<String, Any> {
        project(staged)
        return store.edit { preferences ->
            preferences.removeSnapshot(ACTIVE)
            preferences.putSnapshot(ACTIVE, staged)
            preferences.removeSnapshot(STAGED)
            preferences.remove(PENDING)
            preferences[FORMAT] = FORMAT_VERSION
        }.snapshot(ACTIVE)
    }

    private fun Preferences.snapshot(prefix: String): Map<String, Any> = asMap()
        .filterKeys { it.name.startsWith(prefix) }
        .mapKeys { it.key.name.removePrefix(prefix) }

    private fun MutablePreferences.removeSnapshot(prefix: String) {
        asMap().keys.filter { it.name.startsWith(prefix) }.forEach { remove(it) }
    }

    private fun MutablePreferences.putSnapshot(prefix: String, values: Map<String, Any>) {
        values.forEach { (name, value) ->
            val key = prefix + name
            when (SettingType.of(value)) {
                SettingType.BOOLEAN -> this[booleanPreferencesKey(key)] = value as Boolean
                SettingType.INT -> this[intPreferencesKey(key)] = value as Int
                SettingType.LONG -> this[longPreferencesKey(key)] = value as Long
                SettingType.FLOAT -> this[floatPreferencesKey(key)] = value as Float
                SettingType.STRING -> this[stringPreferencesKey(key)] = value as String
                SettingType.STRING_SET -> this[stringSetPreferencesKey(key)] = (value as Set<*>).map { it as String }.toSet()
            }
        }
    }

    companion object {
        private const val ACTIVE = "active/"
        private const val STAGED = "staged/"
        private const val FORMAT_VERSION = 1
        private val FORMAT = intPreferencesKey("format")
        private val PENDING = booleanPreferencesKey("pending")

        fun create(
            file: File,
            project: (Map<String, Any>) -> Unit,
            afterStage: () -> Unit = {}
        ): SettingsGenerations {
            val job = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.IO + job)
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            return SettingsGenerations(file, store, project, job, afterStage)
        }
    }
}
