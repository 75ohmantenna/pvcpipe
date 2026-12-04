/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.content.Context
import androidx.annotation.StringRes
import java.io.IOException
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.export.PendingDatabaseRestore
import org.seventyfiveohmantenna.pvcpipe.data.settings.InvalidSettingsMetadataException
import org.seventyfiveohmantenna.pvcpipe.data.settings.UnreadableSettingsStoreException
import org.seventyfiveohmantenna.pvcpipe.data.settings.UnsupportedSettingsFormatException

/** Admission is decided before providers and stays fixed until a new application process. */
internal object SettingsStartup {
    @Volatile
    var failure: Failure? = null
        private set

    @JvmStatic
    fun isBlocked(): Boolean = failure != null

    /** Open settings before allowing legacy recovery/migration to change any app data. */
    fun initialize(context: Context): IOException? {
        var legacyRestoreFailure: IOException? = null
        SettingsPreferences.initialize(context, beforeActivation = {
            legacyRestoreFailure = PendingDatabaseRestore.recoverInterruptedLegacyActivation(context)
            DeviceCredentials.migrate(context)
        })
        val restoreFailure = PendingDatabaseRestore.install(context)
        return legacyRestoreFailure ?: restoreFailure
    }

    fun block(cause: IOException): Failure = classify(cause).also { failure = it }

    fun classify(cause: IOException): Failure = when (cause) {
        is UnsupportedSettingsFormatException -> Failure.INCOMPATIBLE
        is InvalidSettingsMetadataException, is UnreadableSettingsStoreException -> Failure.DAMAGED
        else -> Failure.UNAVAILABLE
    }

    enum class Failure(@StringRes val message: Int) {
        INCOMPATIBLE(R.string.settings_startup_incompatible),
        DAMAGED(R.string.settings_startup_damaged),
        UNAVAILABLE(R.string.settings_startup_unavailable)
    }
}
