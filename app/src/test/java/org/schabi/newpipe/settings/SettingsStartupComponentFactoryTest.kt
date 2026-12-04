/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Application
import android.content.Intent
import android.net.Uri
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.ExitActivity
import org.schabi.newpipe.PanicResponderActivity
import org.schabi.newpipe.RouterActivity
import org.seventyfiveohmantenna.pvcpipe.data.settings.InvalidSettingsMetadataException
import org.seventyfiveohmantenna.pvcpipe.data.settings.UnsupportedSettingsFormatException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsStartupComponentFactoryTest {
    private val loader = javaClass.classLoader!!
    private val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/blocked"))

    @Test
    fun healthyProcessInstantiatesTheOriginalRouter() {
        val factory = SettingsStartupComponentFactory { null }
        assertTrue(factory.instantiateActivity(loader, RouterActivity::class.java.name, deepLink) is RouterActivity)
    }

    @Test
    fun blockedProcessSubstitutesTheRecoveryScreenForAllSettingsActivities() {
        val factory = SettingsStartupComponentFactory { SettingsStartup.Failure.INCOMPATIBLE }
        for (name in SettingsStartupComponentFactory.protectedActivities) {
            assertTrue(name, factory.instantiateActivity(loader, name, deepLink) is SettingsUnavailableActivity)
        }
        // Neither substituting Panic nor handing a blocked task back to normal startup is safe.
        assertTrue(factory.instantiateActivity(loader, PanicResponderActivity::class.java.name, null) is PanicResponderActivity)
        assertTrue(factory.instantiateActivity(loader, ExitActivity::class.java.name, null) is ExitActivity)
    }

    @Test
    fun blockedServicesExposeNoMediaOrDownloadBinder() {
        val factory = SettingsStartupComponentFactory { SettingsStartup.Failure.DAMAGED }
        for (name in SettingsStartupComponentFactory.protectedServices) {
            val service = factory.instantiateService(loader, name, null)
            assertTrue(name, service is SettingsUnavailableService)
            assertNull(service.onBind(Intent("android.media.browse.MediaBrowserService")))
        }
    }

    @Test
    fun onlyFailuresWithKnownReasonsGetSpecificRecoveryCopy() {
        assertEquals(SettingsStartup.Failure.INCOMPATIBLE, SettingsStartup.classify(UnsupportedSettingsFormatException()))
        assertEquals(SettingsStartup.Failure.DAMAGED, SettingsStartup.classify(InvalidSettingsMetadataException("private")))
        assertEquals(SettingsStartup.Failure.UNAVAILABLE, SettingsStartup.classify(IOException("private")))
    }
}
