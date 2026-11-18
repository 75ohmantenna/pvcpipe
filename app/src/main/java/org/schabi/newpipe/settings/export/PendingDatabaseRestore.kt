/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings.export

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import java.io.IOException
import java.nio.file.Path
import org.schabi.newpipe.settings.SettingsPreferences

/** Coordinates queued restore intents and pre-provider startup recovery. */
object PendingDatabaseRestore {
    @JvmStatic
    fun hasPending(database: Path): Boolean = RestoreTransaction.hasPending(database)

    @JvmStatic
    fun pendingDatabase(database: Path): Path = RestoreTransaction.pendingDatabase(database)

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun publish(database: Path, prepared: Path, values: Map<String, *> = emptyMap<String, Any>(), replaceAll: Boolean = false) {
        RestoreTransaction(database, null, null, RestoreTransaction.FileSystem()).publish(prepared, values, replaceAll)
    }

    @JvmStatic
    fun preferenceStore(preferences: SharedPreferences): RestoreTransaction.Preferences = preferenceStore(preferences, null)

    @JvmStatic
    fun preferenceStore(context: Context): RestoreTransaction.Preferences = preferenceStore(SettingsPreferences.get(context), context)

    private fun preferenceStore(
        preferences: SharedPreferences,
        context: Context?
    ): RestoreTransaction.Preferences = object : RestoreTransaction.Preferences {
        override fun read(): Map<String, *> = preferences.all

        override fun replace(values: Map<String, Any>) {
            ImportExportManager.replacePreferences(preferences, values)
            if (preferences.all != values) {
                throw IOException("Committed settings did not match the restore snapshot")
            }
        }

        override fun normalizeTarget(
            target: MutableMap<String, Any>,
            current: MutableMap<String, Any>,
            replaceAll: Boolean
        ) {
            BackupPreferencePrivacy.preserveLocal(target, current)
            if (replaceAll && context != null) {
                val migrated = SettingsPreferences.migrateImport(context, target)
                target.clear()
                target.putAll(migrated)
                BackupPreferencePrivacy.preserveLocal(target, current)
            }
        }

        override fun usesDataStore(): Boolean = context != null
    }

    @JvmStatic
    @Throws(IOException::class)
    fun install(database: Path, preferences: RestoreTransaction.Preferences, validator: RestoreTransaction.Validator): IOException? = RestoreTransaction(database, preferences, validator, RestoreTransaction.FileSystem()).recover()

    /** Undo a pre-DataStore interrupted activation before reading the legacy projection. */
    @JvmStatic
    @Throws(IOException::class)
    fun recoverInterruptedLegacyActivation(context: Context): IOException? = RestoreTransaction(
        BackupFileLocator(context).db,
        preferenceStore(PreferenceManager.getDefaultSharedPreferences(context)),
        null,
        RestoreTransaction.FileSystem()
    ).recoverLegacyActivation()

    /** The base context is usable before Application.applicationContext has been assigned. */
    @JvmStatic
    @Throws(IOException::class)
    fun install(context: Context): IOException? = install(
        BackupFileLocator(context).db,
        preferenceStore(context),
        BackupDatabaseValidator(context)::validate
    )
}
