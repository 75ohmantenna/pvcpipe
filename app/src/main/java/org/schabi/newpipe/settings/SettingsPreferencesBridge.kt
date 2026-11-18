package org.schabi.newpipe.settings

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Serializes durable generations while keeping legacy apply() reads immediate. */
internal class SettingsPreferencesBridge(
    initial: Map<String, Any>,
    private val worker: ScheduledExecutorService? = null,
    private val accept: (String) -> Boolean = { true },
    private val persist: (Map<String, Any>) -> Map<String, Any> = { it }
) : SharedPreferences {
    private val monitor = Any()
    private val ioLock = ReentrantLock()
    private val listeners = WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, Unit>()

    @Volatile
    private var state = initial.detached()

    private var durableState = state
    private var revision = 0L
    private var durableRevision = 0L
    private var scheduled = false

    override fun getAll(): Map<String, Any> = state.detached()

    /** Capture the same state that has crossed the DataStore and rollback projection barrier. */
    fun durableSnapshot(): Map<String, Any> = ioLock.withLock {
        val (target, values) = synchronized(monitor) { revision to state }
        if (target != durableRevision) {
            val persisted = persist(values).detached()
            durableState = persisted
            synchronized(monitor) {
                durableRevision = target
                if (revision == target) state = persisted
            }
        }
        durableState.detached()
    }

    fun seedDefaults(inflate: (SharedPreferences) -> Unit) {
        val before = state
        val draft = SettingsPreferencesBridge(before)
        inflate(draft)
        val defaults = draft.getAll().filterKeys { it !in before }
        val change = update(defaults, reset = false, onlyMissing = true)
        durableSnapshot()
        change.notifyListeners()
    }

    override fun getString(key: String, defValue: String?): String? = read(key, defValue)

    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        read(key, defValues)?.toSet()

    override fun getBoolean(key: String, defValue: Boolean): Boolean = read(key, defValue)

    override fun getInt(key: String, defValue: Int): Int = read(key, defValue)

    override fun getLong(key: String, defValue: Long): Long = read(key, defValue)

    override fun getFloat(key: String, defValue: Float): Float = read(key, defValue)

    private inline fun <reified T> read(key: String, default: T): T = state[key]?.let { it as T } ?: default

    override fun contains(key: String): Boolean = state.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        synchronized(monitor) { listeners[listener] = Unit }
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        synchronized(monitor) { listeners.remove(listener) }
    }

    private fun update(edits: Map<String, Any?>, reset: Boolean, onlyMissing: Boolean = false): Change =
        synchronized(monitor) {
            val before = state
            val after = if (reset) mutableMapOf() else before.toMutableMap()
            edits.forEach { (key, value) ->
                if (accept(key) && (!onlyMissing || key !in before)) {
                    if (value == null) {
                        after.remove(key)
                    } else {
                        after[key] = value
                    }
                }
            }
            val changed = edits.keys.filter { before[it] != after[it] }
            // A full replacement also supersedes a pending generation from a failed commit.
            if (reset || changed.isNotEmpty()) {
                revision++
                state = after
            }
            Change(changed, reset && before.isNotEmpty(), listeners.keys.toList())
        }

    private fun schedule() {
        val executor = worker ?: return
        synchronized(monitor) {
            if (scheduled || revision == durableRevision) return
            scheduled = true
            executor.schedule(
                {
                    synchronized(monitor) { scheduled = false }
                    try {
                        durableSnapshot()
                    } catch (e: IOException) {
                        // Leave it dirty so the next edit or synchronous barrier can retry.
                        Log.e(TAG, "Unable to persist settings", e)
                    }
                },
                WRITE_DELAY_MILLIS,
                TimeUnit.MILLISECONDS
            )
        }
    }

    private inner class Change(
        private val keys: List<String>,
        private val cleared: Boolean,
        private val callbacks: List<SharedPreferences.OnSharedPreferenceChangeListener>
    ) {
        fun notifyListeners() {
            if ((!cleared && keys.isEmpty()) || callbacks.isEmpty()) return
            val notify = Runnable {
                if (cleared) {
                    callbacks.forEach { it.onSharedPreferenceChanged(this@SettingsPreferencesBridge, null) }
                }
                keys.forEach { key ->
                    callbacks.forEach { it.onSharedPreferenceChanged(this@SettingsPreferencesBridge, key) }
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                notify.run()
            } else {
                Handler(Looper.getMainLooper()).post(notify)
            }
        }
    }

    private inner class Editor : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?) = put(key, value)

        override fun putStringSet(key: String, values: Set<String>?) = put(key, values?.toSet())

        override fun putBoolean(key: String, value: Boolean) = put(key, value)

        override fun putInt(key: String, value: Int) = put(key, value)

        override fun putLong(key: String, value: Long) = put(key, value)

        override fun putFloat(key: String, value: Float) = put(key, value)

        override fun remove(key: String) = put(key, null)

        @Synchronized
        override fun clear(): SharedPreferences.Editor = apply { clear = true }

        @Synchronized
        private fun put(key: String, value: Any?): SharedPreferences.Editor = apply {
            changes[key] = value
        }

        override fun commit(): Boolean {
            val change = admit()
            return try {
                durableSnapshot()
                true
            } catch (e: IOException) {
                Log.e(TAG, "Unable to persist settings", e)
                false
            } finally {
                change.notifyListeners()
            }
        }

        override fun apply() {
            val change = admit()
            if (worker == null) durableSnapshot() else schedule()
            change.notifyListeners()
        }

        @Synchronized
        private fun admit(): Change = update(changes, clear).also {
            clear = false
            changes.clear()
        }
    }

    private companion object {
        const val TAG = "SettingsPreferences"
        const val WRITE_DELAY_MILLIS = 50L
    }
}

internal fun Map<String, *>.detached(): Map<String, Any> = mapValues { (_, value) ->
    if (value is Set<*>) value.toSet() else requireNotNull(value)
}
