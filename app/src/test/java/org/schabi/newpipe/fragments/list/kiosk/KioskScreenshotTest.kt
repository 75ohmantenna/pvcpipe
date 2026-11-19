package org.schabi.newpipe.fragments.list.kiosk

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.fragment.app.FragmentContainerView
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.settings.SettingsPreferences

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class KioskScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun light() = capture("kiosk-light", R.style.LightTheme, R.string.light_theme_key)

    @Test
    fun dark() = capture("kiosk-dark", R.style.DarkTheme, R.string.dark_theme_key)

    @Test
    fun largeText() = capture("kiosk-large-text", R.style.LightTheme, R.string.light_theme_key, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun blackTablet() = capture("kiosk-black-tablet", R.style.BlackTheme, R.string.black_theme_key)

    private fun capture(name: String, theme: Int, themeKey: Int, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        SettingsPreferences.get(context).edit()
            .putString(context.getString(R.string.theme_key), context.getString(themeKey))
            .putBoolean(context.getString(R.string.use_system_palette_key), false)
            .putBoolean(context.getString(R.string.browse_hide_live_key), false)
            .apply()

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
            val fixture = FixtureKiosk()
            activity.supportFragmentManager.beginTransaction()
                .add(container.id, fixture)
                .commitNow()
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(activity.getString(R.string.trending), toolbar.title)
            assertTrue(fixture.requireView().findViewById<View>(R.id.items_list) is ComposeView)
            compose.onNodeWithText("Antenna workshop").assertIsDisplayed()
            compose.onNodeWithText(activity.getString(R.string.browse_hide_live)).assertIsDisplayed()
            root.captureRoboImage("src/test/screenshots/$name.png")
        }
    }

    /** Exercises the actual destination while supplying deterministic offline extractor results. */
    class FixtureKiosk : KioskFragment() {
        init {
            kioskId = "Trending"
            setInitialData(ServiceList.YouTube.serviceId, "https://www.youtube.com/feed/trending", kioskId)
        }

        override fun doInitialLoadLogic() {
            val constructor = KioskInfo::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                ListLinkHandler::class.java,
                String::class.java
            )
            constructor.isAccessible = true
            val link = ListLinkHandler(url, url, kioskId, emptyList(), emptyList())
            val fixture = constructor.newInstance(serviceId, link, kioskId).apply {
                relatedItems = listOf(
                    stream("Harbor field recordings", "Field Notes", 1, StreamType.LIVE_STREAM),
                    stream("Antenna workshop", "Community Repair", 2, StreamType.VIDEO_STREAM),
                    stream("Railway history archive", "Local History", 3, StreamType.VIDEO_STREAM)
                )
                nextPage = Page("https://www.youtube.com/feed/trending?page=2")
            }
            currentInfo = fixture
            currentNextPage = fixture.nextPage
            handleResult(fixture)
        }

        private fun stream(title: String, creator: String, id: Int, type: StreamType) = StreamInfoItem(serviceId, "https://www.youtube.com/watch?v=preview000$id", title, type).apply {
            uploaderName = creator
            duration = if (type == StreamType.LIVE_STREAM) -1L else 742L
        }
    }
}
