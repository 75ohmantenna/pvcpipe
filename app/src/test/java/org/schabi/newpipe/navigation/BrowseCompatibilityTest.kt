package org.schabi.newpipe.navigation

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService.LinkType
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsJsonHelper
import org.schabi.newpipe.util.KEY_LINK_TYPE
import org.schabi.newpipe.util.KEY_SERVICE_ID
import org.schabi.newpipe.util.KEY_URL
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BrowseCompatibilityTest {
    @Test
    fun legacyLinkIntentsKeepTheirServiceAndRawSelector() {
        val context = RuntimeEnvironment.getApplication()
        val url = "https://example.test/channel?tab=videos&sort=asc"
        val intent = Intent()
            .putExtra(KEY_LINK_TYPE, LinkType.CHANNEL)
            .putExtra(KEY_SERVICE_ID, 2)
            .putExtra(KEY_URL, url)

        // Removed service IDs must never silently retarget existing links.
        assertEquals(BrowseDestination.Channel(2, url, ""), BrowseIntents.decode(context, intent))
    }

    @Test
    fun launcherIntentsResolveToTheExportedBrowseActivity() {
        val context = RuntimeEnvironment.getApplication()
        for (category in listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(context.packageName)
            val activities = context.packageManager.queryIntentActivities(intent, 0)
            assertTrue(activities.any { it.activityInfo.exported && it.activityInfo.name == MainActivity::class.java.name })
            assertEquals(BrowseDestination.Home, BrowseIntents.decode(context, intent))
        }
    }

    @Test
    fun shortcutIntentsAndLegacySearchResolveUsingTheInstalledPackageAndSelectedService() {
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        try {
            val serviceId = ServiceList.Kick.serviceId
            ServiceHelper.setSelectedServiceId(context, serviceId)
            val expectations = listOf(
                BrowseIntents.shortcutSearchIntent(context) to BrowseDestination.Search(serviceId, ""),
                BrowseIntents.feedIntent(context) to BrowseDestination.Feed(FeedGroupEntity.GROUP_ALL_ID, null),
                BrowseIntents.downloadsIntent(context) to BrowseDestination.Downloads,
                BrowseIntents.searchIntent(context, 3, "legacy search") to BrowseDestination.Search(serviceId, "legacy search")
            )
            for ((intent, destination) in expectations) {
                assertEquals(context.packageName, intent.component?.packageName)
                assertEquals(MainActivity::class.java.name, intent.component?.className)
                assertTrue(context.packageManager.getActivityInfo(requireNotNull(intent.component), 0).exported)
                assertEquals(destination, BrowseIntents.decode(context, intent))
            }
        } finally {
            SettingsPreferences.closeForTest(context)
        }
    }

    @Test
    fun legacyTabsRetainOrderHiddenTabsAndWideIds() {
        val context = RuntimeEnvironment.getApplication()
        val saved = listOf(
            Tab.ChannelTab(2, "https://retired.example/creator", "Saved creator"),
            Tab.BlankTab(),
            Tab.PlaylistTab(1L shl 36, "Saved playlist"),
            Tab.KioskTab(3, "Trending"),
            Tab.PlaylistTab(4, "https://retired.example/playlist", "Saved remote playlist"),
            Tab.FeedGroupTab(1L shl 37, "Saved group", 123)
        )

        val restored = TabsJsonHelper.getTabsFromJson(TabsJsonHelper.getJsonToSave(saved))

        assertEquals(saved, restored)
        for (index in listOf(0, 3, 4)) {
            assertTrue(restored[index].getFragment(context) is UnavailableServiceFragment)
        }
    }
}
