package org.schabi.newpipe.fragments.list.search

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.fragment.app.FragmentContainerView
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Duration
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
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.RequestBlockedException
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.settings.SettingsPreferences

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class SearchScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun light() = capture("search-light")

    @Test
    fun dark() = capture("search-dark", R.style.DarkTheme, R.string.dark_theme_key)

    @Test
    fun largeText() = capture("search-large-text", fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun tablet() = capture("search-tablet")

    @Test
    fun empty() = capture("search-empty", result = Result.Empty)

    @Test
    fun refused() = capture("search-refused", result = Result.Refused)

    private fun capture(
        name: String,
        theme: Int = R.style.LightTheme,
        themeKey: Int = R.string.light_theme_key,
        fontScale: Float = 1f,
        result: Result = Result.Results
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        SettingsPreferences.get(context).edit()
            .putString(context.getString(R.string.theme_key), context.getString(themeKey))
            .putBoolean(context.getString(R.string.use_system_palette_key), false)
            .putStringSet(context.getString(R.string.show_search_suggestions_key), emptySet())
            .apply()

        Robolectric.buildActivity(AppCompatActivity::class.java).use { controller ->
            controller.get().setTheme(theme)
            val activity = controller.setup().get()
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val toolbarRoot = activity.layoutInflater.inflate(R.layout.toolbar_layout, root, false)
            root.addView(toolbarRoot)
            activity.setSupportActionBar(toolbarRoot.findViewById<Toolbar>(R.id.toolbar))
            val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
            root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
            activity.setContentView(root)

            val fixture = FixtureSearch().apply { this.result = result }
            activity.supportFragmentManager.beginTransaction()
                .add(container.id, fixture)
                .commitNow()
            fixture.presentResponse()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))

            val view = fixture.requireView()
            assertTrue(view.findViewById<View>(R.id.search_controls) is ComposeView)
            assertTrue(view.findViewById<View>(R.id.items_list) is ComposeView)
            assertEquals(
                if (result == Result.Refused) View.VISIBLE else View.GONE,
                view.findViewById<View>(R.id.error_panel).visibility
            )
            when (result) {
                Result.Results -> compose.onNodeWithText("Harbor field recordings").assertIsDisplayed()

                Result.Empty -> compose.onNodeWithText(activity.getString(R.string.search_no_results))
                    .assertIsDisplayed()

                Result.Refused -> {
                    val error = view.findViewById<TextView>(R.id.error_message_view)
                    assertTrue(error.isShown)
                    assertEquals(activity.getString(R.string.too_many_requests, "YouTube"), error.text.toString().trimEnd())
                }
            }
            root.captureRoboImage("src/test/screenshots/$name.png")
        }
    }

    enum class Result { Results, Empty, Refused }

    /** The production destination with only the extractor response supplied offline. */
    class FixtureSearch : SearchFragment() {
        var result = Result.Results

        init {
            serviceId = ServiceList.YouTube.serviceId
            searchString = "Harbor recordngs"
        }

        override fun startLoading(forceLoad: Boolean) = Unit

        fun presentResponse() {
            val query = ServiceList.YouTube.searchQHFactory.fromQuery(searchString)
            val info = SearchInfo(serviceId, query, searchString).apply {
                relatedItems = emptyList()
                when (result) {
                    Result.Results -> {
                        searchSuggestion = "Harbor recordings"
                        relatedItems = listOf(
                            stream("Harbor field recordings", "Coastline Audio", 1),
                            stream("Restoring an old field recorder", "Community Repair", 2),
                            stream("A guide to portable microphones", "Field Notes", 3)
                        )
                    }

                    Result.Empty -> addError(SearchExtractor.NothingFoundException("No matches"))

                    Result.Refused -> addError(RequestBlockedException())
                }
            }
            handleResult(info)
        }

        private fun stream(title: String, creator: String, id: Int) = StreamInfoItem(
            serviceId,
            "https://www.youtube.com/watch?v=preview000$id",
            title,
            StreamType.VIDEO_STREAM
        ).apply {
            uploaderName = creator
            duration = 742L
        }
    }
}
