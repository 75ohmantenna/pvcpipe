package org.schabi.newpipe.screenshot

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.viewpager.widget.ViewPager
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.fragments.list.channel.ChannelFragment
import org.schabi.newpipe.fragments.list.channel.ChannelPresentation
import org.schabi.newpipe.fragments.list.channel.ChannelTabFragment
import org.schabi.newpipe.fragments.list.playlist.PlaylistFragment
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.StateSaver
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class ChannelPlaylistScreenshotTest {
    @After
    fun closeDatabase() = NewPipeDatabase.close()

    @Test
    fun channelLight() = capture("channel-light", FixtureChannel(), R.style.LightTheme, R.string.light_theme_key)

    @Test
    fun channelDark() = capture("channel-dark", FixtureChannel(), R.style.DarkTheme, R.string.dark_theme_key)

    @Test
    fun channelLargeText() = capture(
        "channel-large-text",
        FixtureChannel(),
        R.style.LightTheme,
        R.string.light_theme_key,
        fontScale = 2f
    )

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun channelTablet() = capture("channel-black-tablet", FixtureChannel(), R.style.BlackTheme, R.string.black_theme_key)

    @Test
    fun playlistLight() = capture("remote-playlist-light", FixturePlaylist(), R.style.LightTheme, R.string.light_theme_key)

    @Test
    fun playlistDark() = capture("remote-playlist-dark", FixturePlaylist(), R.style.DarkTheme, R.string.dark_theme_key)

    @Test
    fun playlistLargeText() = capture(
        "remote-playlist-large-text",
        FixturePlaylist(),
        R.style.LightTheme,
        R.string.light_theme_key,
        fontScale = 2f
    )

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun playlistTablet() = capture(
        "remote-playlist-black-tablet",
        FixturePlaylist(),
        R.style.BlackTheme,
        R.string.black_theme_key
    )

    private fun capture(name: String, fragment: Fragment, theme: Int, themeKey: Int, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        StateSaver.init(context)
        SettingsPreferences.get(context).edit()
            .putString(context.getString(R.string.theme_key), context.getString(themeKey))
            .putBoolean(context.getString(R.string.use_system_palette_key), false)
            .putBoolean(context.getString(R.string.enable_watch_history_key), false)
            .apply()
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)

        Robolectric.buildActivity(AppCompatActivity::class.java).use { controller ->
            controller.get().setTheme(theme)
            val activity = controller.setup().get()
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val toolbarRoot = activity.layoutInflater.inflate(R.layout.toolbar_layout, root, false)
            root.addView(toolbarRoot)
            val toolbar = toolbarRoot.findViewById<Toolbar>(R.id.toolbar)
            activity.setSupportActionBar(toolbar)
            val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
            root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
            activity.setContentView(root)
            activity.supportFragmentManager.beginTransaction().add(container.id, fragment).commitNow()
            val main = Shadows.shadowOf(Looper.getMainLooper())
            main.idle()
            if (fragment is FixtureChannel) {
                val presentation = ReflectionHelpers.getField<ChannelPresentation>(fragment, "presentation")
                val deadline = System.nanoTime() + 5_000_000_000L
                while (presentation.subscribed == null && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                    main.idle()
                }
                assertEquals(false, presentation.subscribed)
                assertTrue(fragment.requireView().findViewById<View>(R.id.tab_layout) is ComposeView)
                assertEquals(3, fragment.requireView().findViewById<ViewPager>(R.id.view_pager).adapter?.count)
            } else {
                assertTrue(fragment.requireView().findViewById<View>(R.id.items_list) is ComposeView)
            }
            root.captureRoboImage("src/test/screenshots/$name.png")
        }
    }

    class FixtureChannel : ChannelFragment() {
        init {
            serviceId = ServiceList.YouTube.serviceId
            url = CHANNEL_URL
            name = CHANNEL_NAME
        }

        override fun doInitialLoadLogic() {
            handleResult(
                ChannelInfo(serviceId, CHANNEL_ID, url, url, name).apply {
                    subscriberCount = 28_300
                    parentChannelName = "Community Radio Collective"
                    parentChannelUrl = "https://www.youtube.com/@community-radio"
                    description = "Practical repairs and field recordings from the coast."
                    tabs = listOf(ChannelTabs.VIDEOS, ChannelTabs.PLAYLISTS).map {
                        ListLinkHandler(url, url, CHANNEL_ID, listOf(it), emptyList())
                    }
                }
            )
        }

        override fun createChannelTab(handler: ListLinkHandler): ChannelTabFragment = FixtureTab(handler)
    }

    class FixtureTab(handler: ListLinkHandler) : ChannelTabFragment() {
        init {
            serviceId = ServiceList.YouTube.serviceId
            tabHandler = handler
            channelName = CHANNEL_NAME
        }

        override fun doInitialLoadLogic() {
            val result = ChannelTabInfo(serviceId, tabHandler).apply {
                relatedItems = fixtureStreams()
                nextPage = Page("$CHANNEL_URL/videos?page=2")
            }
            currentInfo = result
            currentNextPage = result.nextPage
            handleResult(result)
        }
    }

    class FixturePlaylist : PlaylistFragment() {
        init {
            setInitialData(ServiceList.YouTube.serviceId, PLAYLIST_URL, "Community radio workshop series")
        }

        override fun doInitialLoadLogic() {
            val constructor = PlaylistInfo::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                ListLinkHandler::class.java,
                String::class.java
            ).apply { isAccessible = true }
            val handler = ListLinkHandler(url, url, "PLworkshop", emptyList(), emptyList())
            val result = constructor.newInstance(serviceId, handler, name).apply {
                uploaderUrl = CHANNEL_URL
                uploaderName = CHANNEL_NAME
                streamCount = 3
                description = Description(
                    "A short series on repairing tabletop radios, testing antennas, and recording everyday sounds from the harbor.",
                    Description.PLAIN_TEXT
                )
                relatedItems = fixtureStreams()
            }
            currentInfo = result
            handleResult(result)
        }
    }

    companion object {
        private const val CHANNEL_ID = "UC1234567890123456789012"
        private const val CHANNEL_URL = "https://www.youtube.com/channel/$CHANNEL_ID"
        private const val CHANNEL_NAME = "Harbor Workshop and Field Notes"
        private const val PLAYLIST_URL = "https://www.youtube.com/playlist?list=PLworkshop"

        private fun fixtureStreams() = listOf(
            "Restoring a tabletop radio",
            "Field recording from the harbor",
            "Building a portable receiving antenna"
        ).mapIndexed { index, title ->
            StreamInfoItem(0, "https://www.youtube.com/watch?v=preview000$index", title, StreamType.VIDEO_STREAM)
                .apply {
                    uploaderName = CHANNEL_NAME
                    duration = 742L - 120 * index
                }
        }
    }
}
