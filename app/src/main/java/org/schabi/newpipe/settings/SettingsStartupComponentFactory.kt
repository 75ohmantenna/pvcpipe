/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Service
import android.content.Intent
import androidx.core.app.CoreComponentFactory

/**
 * Gate owned components before their constructors or saved state can touch app data.
 * Keep AndroidX's existing manifest factory behavior for all other components.
 */
@SuppressLint("RestrictedApi") // Delegate to the same AndroidX factory that the manifest used before.
class SettingsStartupComponentFactory internal constructor(
    private val failure: () -> SettingsStartup.Failure?
) : CoreComponentFactory() {
    constructor() : this({ SettingsStartup.failure })

    override fun instantiateActivity(loader: ClassLoader, className: String, intent: Intent?): Activity {
        val blocked = failure()
        return if (blocked != null && className in protectedActivities) {
            SettingsUnavailableActivity(blocked)
        } else {
            super.instantiateActivity(loader, className, intent)
        }
    }

    override fun instantiateService(loader: ClassLoader, className: String, intent: Intent?): Service = if (failure() != null && className in protectedServices) {
        SettingsUnavailableService()
    } else {
        super.instantiateService(loader, className, intent)
    }

    companion object {
        // Persisted component identities are kept in the manifest. Panic/Exit are kept active
        // so users can still clear their task; Exit skips the settings-dependent restart.
        internal val protectedActivities = setOf(
            "org.schabi.newpipe.MainActivity",
            "org.schabi.newpipe.RouterActivity",
            "org.schabi.newpipe.LocalPlayerActivity",
            "org.schabi.newpipe.about.AboutActivity",
            "org.schabi.newpipe.download.DownloadActivity",
            "org.schabi.newpipe.error.ErrorActivity",
            "org.schabi.newpipe.error.ReCaptchaActivity",
            "org.schabi.newpipe.player.PlayQueueActivity",
            "org.schabi.newpipe.settings.SettingsActivity"
        )
        internal val protectedServices = setOf(
            "org.schabi.newpipe.player.PlayerService",
            "us.shandian.giga.service.DownloadManagerService"
        )
    }
}
