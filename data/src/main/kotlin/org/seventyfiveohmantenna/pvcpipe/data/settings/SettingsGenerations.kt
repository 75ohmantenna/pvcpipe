package org.seventyfiveohmantenna.pvcpipe.data.settings

import androidx.datastore.core.CorruptionException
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
import java.nio.file.Files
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

    suspend fun open(
        beforeActivation: () -> Unit = {},
        validateGeneration: (Map<String, Any>) -> Unit = {},
        initial: () -> Map<String, Any>
    ): Map<String, Any> = writer.withLock {
        val preferences = try {
            store.data.first()
        } catch (failure: CorruptionException) {
            throw UnreadableSettingsStoreException(failure)
        }
        val metadata = preferences.asMap()
        val format = metadata[FORMAT]
        if (format != null && format !is Int) {
            throw InvalidSettingsMetadataException("Invalid settings store format marker")
        }
        if (format != null && format != FORMAT_VERSION) {
            throw UnsupportedSettingsFormatException()
        }
        val pending = metadata[PENDING]
        if (pending != null && pending != true) {
            throw InvalidSettingsMetadataException("Invalid settings store pending marker")
        }
        // The first stage is durable before any active generation or format exists.
        if (pending == true && format == null && metadata.keys.any { it.name.startsWith(ACTIVE) }) {
            throw InvalidSettingsMetadataException("Unversioned settings store contains an active generation")
        }
        if (pending == null && metadata.keys.any { it.name.startsWith(STAGED) }) {
            throw InvalidSettingsMetadataException("Settings store has a staged generation without a pending marker")
        }
        // DataStore can deserialize a zero-byte protobuf as empty. Only a genuinely absent
        // file permits initial migration; the legacy projection may be stale or ahead.
        if (pending == null && format == null &&
            (metadata.isNotEmpty() || !withContext(Dispatchers.IO) { Files.notExists(file.toPath()) })
        ) {
            throw InvalidSettingsMetadataException("Existing settings store has no format or pending marker")
        }
        val existing = when {
            pending == true -> preferences.snapshot(STAGED)
            format != null -> preferences.snapshot(ACTIVE)
            else -> null
        }
        existing?.let(validateGeneration)
        beforeActivation()
        when {
            existing == null -> stageAndPublish(initial())
            pending == true -> publish(existing)
            else -> existing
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

/** A newer or otherwise unsupported writer format must be opened by a compatible app. */
class UnsupportedSettingsFormatException : IOException("Unsupported settings store format")

/** The protobuf was readable, but its generation markers cannot have been written normally. */
class InvalidSettingsMetadataException(message: String) : IOException(message)

/** The serialization could not be read; the original file is not replaced. */
class UnreadableSettingsStoreException(cause: IOException) : IOException("Unreadable settings store", cause)
