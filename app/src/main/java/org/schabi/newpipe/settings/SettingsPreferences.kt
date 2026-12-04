package org.schabi.newpipe.settings

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceManager
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import kotlinx.coroutines.runBlocking
import org.schabi.newpipe.error.DiagnosticPrivacy
import org.schabi.newpipe.settings.export.BackupPreferencePrivacy
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.settings.migration.MigrationManager
import org.seventyfiveohmantenna.pvcpipe.data.settings.InvalidSettingsMetadataException
import org.seventyfiveohmantenna.pvcpipe.data.settings.SettingsGenerations
import org.seventyfiveohmantenna.pvcpipe.domain.settings.SettingsRegistry

object SettingsPreferences {
    private const val FILE = "settings.preferences_pb"

    private val installed = ConcurrentHashMap<File, Installed>()

    private data class Installed(
        val preferences: SettingsPreferencesBridge,
        val generations: SettingsGenerations,
        val worker: ScheduledExecutorService,
        val firstRun: Boolean
    )

    /** Run in the main process before content providers get a chance to read the settings. */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun initialize(
        context: Context,
        useLegacyProjectionReads: Boolean = false,
        afterStage: () -> Unit = {},
        beforeActivation: () -> Unit = {}
    ): Boolean {
        val directory = context.filesDir.absoluteFile
        installed[directory]?.let { return it.firstRun }
        val legacy by lazy { PreferenceManager.getDefaultSharedPreferences(context) }
        val registry = LegacySettingsRegistry.create(context)
        var firstRun = false
        val generations = SettingsGenerations.create(
            File(directory, FILE),
            project = { values ->
                // Failed SharedPreferences writes may still mutate the raw in-memory map.
                ImportExportManager.replacePreferences(legacy, values)
            },
            afterStage = afterStage
        )
        fun readProjection(expected: Map<String, Any>): Map<String, Any> {
            val values = legacy.all.detached()
            if (values != expected) throw IOException("Downgrade settings projection does not match")
            return values
        }

        val active = try {
            runBlocking {
                val values = generations.open(
                    beforeActivation = {
                        beforeActivation()
                        firstRun = legacy.all.isEmpty()
                    },
                    validateGeneration = { snapshot ->
                        if (!registry.hasValidStoredTypes(snapshot)) {
                            throw InvalidSettingsMetadataException("Settings generation has invalid value types")
                        }
                    }
                ) { migrate(context, registry, legacy.all, firstRun) }
                // Clearing settings preserves the DataStore format marker, so bootstrap the legacy
                // version again on the next start before assigning defaults.
                if (registry.versionKey !in values) {
                    generations.commit(migrate(context, registry, values, firstRun = values.isEmpty()))
                } else {
                    values
                }
            }.let { values ->
                if (legacy.all != values) ImportExportManager.replacePreferences(legacy, values)
                if (useLegacyProjectionReads) readProjection(values) else values
            }
        } catch (failure: Exception) {
            runBlocking { generations.close() }
            throw failure
        }
        val worker = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "PVCPipe settings").apply { isDaemon = true }
        }
        val writer = SettingsPreferencesBridge(active, worker, ::isSettingsKey) { values ->
            val next = runBlocking { generations.commit(values) }
            if (useLegacyProjectionReads) readProjection(next) else next
        }
        installed[directory] = Installed(writer, generations, worker, firstRun)
        return firstRun
    }

    /** Close hosted test instances. Simulated process death keeps only writes already on disk. */
    @Synchronized
    internal fun closeForTest(context: Context, discardUnflushed: Boolean = false) {
        val store = installed.remove(context.filesDir.absoluteFile) ?: return
        try {
            if (!discardUnflushed) store.preferences.durableSnapshot()
        } finally {
            store.worker.shutdownNow()
            try {
                check(store.worker.awaitTermination(10, TimeUnit.SECONDS)) {
                    "Settings test writer did not terminate"
                }
            } finally {
                runBlocking { store.generations.close() }
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun flush(context: Context) {
        bridge(context).durableSnapshot()
    }

    @JvmStatic
    @Throws(IOException::class)
    fun durableSnapshot(preferences: SharedPreferences): Map<String, *> = (preferences as? SettingsPreferencesBridge)?.durableSnapshot() ?: preferences.all

    internal fun flushOnActivityStop(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPostStopped(activity: Activity) {
                try {
                    flush(activity)
                } catch (e: IOException) {
                    Log.e("SettingsPreferences", "Unable to persist settings before stopping", e)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    @JvmStatic
    fun get(context: Context): SharedPreferences = bridge(context)

    private fun bridge(context: Context): SettingsPreferencesBridge = checkNotNull(installed[context.filesDir.absoluteFile]) { "Settings must be initialized before use" }.preferences

    @JvmStatic
    @JvmOverloads
    fun conformImport(
        context: Context,
        values: MutableMap<String, Any>,
        explicitNumericTypes: Set<String> = emptySet()
    ) {
        LegacySettingsRegistry.create(context).conformImport(values, get(context).all, explicitNumericTypes)
    }

    /** The legacy migration runs on detached state before a restore can activate it. */
    @JvmStatic
    fun migrateImport(context: Context, values: Map<String, *>): Map<String, Any> = migrate(context, LegacySettingsRegistry.create(context), values, firstRun = false)

    @JvmStatic
    fun seedDefaults(context: Context, inflate: Consumer<Context>) {
        bridge(context).seedDefaults { draft ->
            val inflationContext = object : ContextWrapper(context) {
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = if (name == "${context.packageName}_preferences") {
                    draft
                } else {
                    super.getSharedPreferences(name, mode)
                }
            }
            inflate.accept(inflationContext)
        }
    }

    @JvmStatic
    fun preferenceDataStore(context: Context): PreferenceDataStore {
        val prefs = get(context)
        return object : PreferenceDataStore() {
            override fun getString(key: String, defValue: String?) = prefs.getString(key, defValue)

            override fun getStringSet(key: String, defValues: Set<String>?) = prefs.getStringSet(key, defValues)

            override fun getInt(key: String, defValue: Int) = prefs.getInt(key, defValue)

            override fun getLong(key: String, defValue: Long) = prefs.getLong(key, defValue)

            override fun getFloat(key: String, defValue: Float) = prefs.getFloat(key, defValue)

            override fun getBoolean(key: String, defValue: Boolean) = prefs.getBoolean(key, defValue)

            override fun putString(key: String, value: String?) = prefs.edit().putString(key, value).apply()

            override fun putStringSet(key: String, values: Set<String>?) = prefs.edit().putStringSet(key, values).apply()

            override fun putInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()

            override fun putLong(key: String, value: Long) = prefs.edit().putLong(key, value).apply()

            override fun putFloat(key: String, value: Float) = prefs.edit().putFloat(key, value).apply()

            override fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
        }
    }

    private fun migrate(
        context: Context,
        registry: SettingsRegistry,
        values: Map<String, *>,
        firstRun: Boolean
    ): Map<String, Any> {
        val input = values.detached().filterKeys(::isSettingsKey).toMutableMap()
        registry.conformStored(input)
        val draft = SettingsPreferencesBridge(input)
        MigrationManager.migrateForStore(context, draft, firstRun)
        return draft.getAll()
    }

    private fun isSettingsKey(key: String): Boolean = !BackupPreferencePrivacy.isLocalOnly(key) ||
        key == DiagnosticPrivacy.CAPTURE_OPT_IN_KEY || key == "pvc_settings_debug_logcat_dumper_key"
}
