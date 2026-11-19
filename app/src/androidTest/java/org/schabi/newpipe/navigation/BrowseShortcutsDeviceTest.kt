/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.navigation

import android.content.ComponentName
import android.content.pm.ShortcutManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R

@RunWith(AndroidJUnit4::class)
class BrowseShortcutsDeviceTest {
    @Test
    fun mainActivityPublishesLauncherShortcutsForTheInstalledVariant() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val manager = requireNotNull(context.getSystemService(ShortcutManager::class.java))
        val target = ComponentName(context.packageName, MainActivity::class.java.name)
        val expected = listOf(
            RegisteredShortcut("browse-search", context.getString(R.string.search), ACTION_PREFIX + "OPEN_SEARCH", target),
            RegisteredShortcut("browse-feed", context.getString(R.string.fragment_feed_title), ACTION_PREFIX + "OPEN_FEED", target),
            RegisteredShortcut("browse-downloads", context.getString(R.string.downloads), ACTION_PREFIX + "OPEN_DOWNLOADS", target)
        ).sortedBy(RegisteredShortcut::id)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertRegisteredShortcuts(manager, expected)
            scenario.recreate()
            assertRegisteredShortcuts(manager, expected)
        }
    }

    private fun assertRegisteredShortcuts(manager: ShortcutManager, expected: List<RegisteredShortcut>) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var actual: List<RegisteredShortcut>
        do {
            actual = manager.dynamicShortcuts.map { shortcut ->
                val intent = shortcut.intent
                RegisteredShortcut(shortcut.id, shortcut.shortLabel.toString(), intent?.action, intent?.component)
            }.sortedBy(RegisteredShortcut::id)
            if (actual == expected) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)

        assertEquals("Launcher shortcuts registered with Android", expected, actual)
    }

    private data class RegisteredShortcut(
        val id: String,
        val label: String,
        val action: String?,
        val component: ComponentName?
    )

    private companion object {
        const val ACTION_PREFIX = "org.schabi.newpipe.action."
    }
}
