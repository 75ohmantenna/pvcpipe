package org.schabi.newpipe.settings.preferencesearch

import android.app.Application
import android.content.res.Configuration
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.BackupRestoreSettingsFragment
import org.schabi.newpipe.settings.SettingsActivity
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.settings.SettingsResourceRegistry
import org.schabi.newpipe.settings.VideoAudioSettingsFragment

@RunWith(RobolectricTestRunner::class)
@Config(application = SettingsSearchTestApplication::class, sdk = [34])
class SettingsSearchIntegrationTest {
    @get:Rule
    val compose = createAndroidComposeRule<SettingsActivity>()

    @After
    fun closeSettings() {
        SettingsPreferences.closeForTest(ApplicationProvider.getApplicationContext<Application>())
    }

    @Test
    fun exactRouteIsHighlightedAndBackRestoresQueryAfterRecreation() {
        val activity = compose.activity
        val title = activity.getString(R.string.start_main_player_fullscreen_title)
        val query = "fullscreen"
        compose.runOnUiThread {
            activity.findViewById<Toolbar>(R.id.toolbar).menu
                .performIdentifierAction(R.id.action_search, 0)
        }

        compose.onNode(hasSetTextAction()).performTextReplacement(query)
        compose.onNodeWithText(title).assertIsDisplayed().performClick()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()

        val restored = compose.activity
        compose.runOnUiThread {
            val destination = restored.supportFragmentManager
                .findFragmentById(R.id.settings_fragment_holder) as VideoAudioSettingsFragment
            val key = restored.getString(R.string.start_main_player_fullscreen_key)
            val target = requireNotNull(destination.findPreference<Preference>(key))
            assertNotNull(target.icon)
            val list = destination.listView
            val adapter = list.adapter as PreferenceGroup.PreferencePositionCallback
            assertNotNull(list.findViewHolderForAdapterPosition(adapter.getPreferenceAdapterPosition(target)))
            restored.onBackPressedDispatcher.onBackPressed()
        }

        compose.onNodeWithText(query).assertIsDisplayed()
        compose.onNodeWithText(title).assertIsDisplayed()
    }

    @Test
    fun categoriesAndResourceAliasesResolveWithTurkishLocaleAndEnglishFallback() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val context = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag("tr-TR")) }
        )
        val index = buildSettingsSearchIndex(context)
        val registry = SettingsResourceRegistry.getInstance()

        val resolution = index.searchFor("VIDEO QUALITY").first()
        assertEquals(context.getString(R.string.default_resolution_key), resolution.key)
        assertEquals(VideoAudioSettingsFragment::class.java, registry.getFragmentClass(resolution.searchIndexItemResId))
        assertEquals(context.getString(R.string.default_resolution_title), resolution.title)

        val restore = index.searchFor("restore backup").first()
        assertEquals(context.getString(R.string.import_data), restore.key)
        assertEquals(BackupRestoreSettingsFragment::class.java, registry.getFragmentClass(restore.searchIndexItemResId))

        val category = context.getString(R.string.settings_category_player_behavior_title)
        assertTrue(index.searchFor(category).any { it.breadcrumbs.endsWith(category) })
        assertTrue(index.searchFor("     ").isEmpty())
        assertTrue(index.searchFor("qzxqzxqzx").isEmpty())
    }
}

class SettingsSearchTestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsPreferences.initialize(this)
    }
}
