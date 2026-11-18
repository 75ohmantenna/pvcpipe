/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.error

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DiagnosticFlagsTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test
    fun `helper reads fresh Android projection after consent changes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "crash-sender-read-test"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val file = File(context.dataDir, "shared_prefs/$name.xml")
        val key = DiagnosticPrivacy.CAPTURE_OPT_IN_KEY

        assertTrue(prefs.edit().putBoolean(key, true).commit())
        assertTrue(DiagnosticFlags.readProjection(file, key, false))
        assertTrue(prefs.edit().putBoolean(key, false).commit())
        assertFalse(DiagnosticFlags.readProjection(file, key, false))
        assertTrue(prefs.edit().putString(key, "true").commit())
        assertFalse(DiagnosticFlags.readProjection(file, key, false))
    }

    @Test
    fun `incomplete projection can neither enable capture nor route a report as foreground`() {
        val file = files.newFile()
        val key = DiagnosticPrivacy.CAPTURE_OPT_IN_KEY
        file.writeText("""<map><boolean name="$key" value="true"/>""")
        assertFalse(DiagnosticFlags.readProjection(file, key, false))
        val previous = File(file.path + ".bak")
        previous.writeText("""<map><boolean name="$key" value="true"/><boolean name="hidden" value="true"/></map>""")
        assertFalse(DiagnosticFlags.readProjection(file, key, false))
        assertTrue(DiagnosticFlags.readProjection(file, "hidden", false))
        assertTrue(DiagnosticFlags.readProjection(file, "background", true))
        assertTrue(previous.isFile)
    }
}
