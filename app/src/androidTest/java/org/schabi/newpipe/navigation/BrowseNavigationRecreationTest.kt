/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.list.search.SearchFragment
import org.schabi.newpipe.local.playlist.LocalPlaylistFragment

@RunWith(AndroidJUnit4::class)
class BrowseNavigationRecreationTest {
    @Test
    fun switchedRootRestoresItsDestinationAndCompatibilityStateAfterRecreation() {
        assumeNotificationsGranted()
        val playlist = BrowseDestination.LocalPlaylist(Long.MAX_VALUE, "null")
        val search = BrowseDestination.Search(0, "")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val homeTag = awaitDestination(scenario, BrowseDestination.Home)
            scenario.onActivity { it.browseNavigation.selectRoot(BrowseDestination.Library) }
            val libraryTag = awaitDestination(scenario, BrowseDestination.Library, homeTag)
            scenario.onActivity { it.browseNavigation.navigate(playlist) }
            val playlistTag = awaitDestination(scenario, playlist, libraryTag)

            scenario.onActivity { it.browseNavigation.selectRoot(search) }
            val searchTag = awaitDestination(scenario, search, playlistTag)
            scenario.recreate()
            assertEquals(searchTag, awaitDestination(scenario, search))

            scenario.onActivity { it.browseNavigation.selectRoot(BrowseDestination.Library) }
            assertEquals(playlistTag, awaitDestination(scenario, playlist, searchTag))
            scenario.onActivity { activity ->
                assertEquals(0, activity.supportFragmentManager.backStackEntryCount)
                assertTrue(activity.browseNavigation.popBackStack())
            }
            assertEquals(libraryTag, awaitDestination(scenario, BrowseDestination.Library, playlistTag))
        }
    }

    @Test
    fun restoresOldFragmentManagerStackAndContinuesInNavigationCompose() {
        assumeNotificationsGranted()
        val playlistId = Int.MAX_VALUE.toLong() + 987L
        val playlistName = "Saved playlist"
        val search = BrowseDestination.Search(1, "")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitDestination(scenario, BrowseDestination.Home)
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                manager.beginTransaction()
                    .setReorderingAllowed(true)
                    .replace(R.id.fragment_holder, SearchFragment.getInstance(search.serviceId, search.query))
                    .addToBackStack("search_fragment_tag")
                    .commit()
                manager.beginTransaction()
                    .setReorderingAllowed(true)
                    .replace(R.id.fragment_holder, LocalPlaylistFragment.getInstance(playlistId, playlistName))
                    .addToBackStack(null)
                    .commit()
                manager.executePendingTransactions()
                assertEquals(2, manager.backStackEntryCount)
            }
            scenario.recreate()

            awaitDestination(scenario, BrowseDestination.LocalPlaylist(playlistId, playlistName))
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                assertEquals(0, manager.backStackEntryCount)
                assertTrue(manager.findFragmentById(R.id.fragment_holder) is LocalPlaylistFragment)
                assertTrue(activity.browseNavigation.popBackStack())
            }
            awaitDestination(scenario, search)
            scenario.onActivity { it.browseNavigation.selectRoot(BrowseDestination.Library) }
            awaitDestination(scenario, BrowseDestination.Library)
            scenario.onActivity { it.browseNavigation.selectRoot(BrowseDestination.Home) }
            awaitDestination(scenario, search)
        }
    }

    @Test
    fun toolbarRetainsItsAttachedComposeActionsWhenOptionsMenuIsRebuilt() {
        assumeNotificationsGranted()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitDestination(scenario, BrowseDestination.Home)
            lateinit var original: ComposeView
            scenario.onActivity { activity ->
                original = activity.findViewById(R.id.browse_toolbar_actions)
                assertTrue(original.isAttachedToWindow)
                assertSame(activity.findViewById<Toolbar>(R.id.toolbar), original.parent)
                activity.invalidateOptionsMenu()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertSame(original, activity.findViewById<ComposeView>(R.id.browse_toolbar_actions))
                assertTrue(original.isAttachedToWindow)
            }
        }
    }

    private fun assumeNotificationsGranted() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(
            "Grant notifications to the disposable app installation before running this test",
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }

    private fun awaitDestination(
        scenario: ActivityScenario<MainActivity>,
        expected: BrowseDestination,
        previousTag: String? = null
    ): String {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var tag: String? = null
        while (tag == null && SystemClock.elapsedRealtime() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                if (activity.browseNavigation.currentDestination == expected) {
                    val mounted = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder)
                    if (mounted?.view != null && mounted.tag != previousTag) {
                        tag = mounted.tag
                    }
                }
            }
            if (tag == null) {
                SystemClock.sleep(20)
            }
        }
        assertNotNull("The browse host did not mount $expected", tag)
        return requireNotNull(tag)
    }
}
