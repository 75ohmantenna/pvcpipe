package org.schabi.newpipe.pvc.feature.logcat

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.IntentCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsActivity

@RunWith(AndroidJUnit4::class)
class ForegroundLogcatDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun settingsShowsAndSharesFilteredAppLogWithoutOverlayPermission() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName.contains(".verification."))
        val marker = "ForegroundLogcat-${UUID.randomUUID()}"
        val chooser = AtomicReference<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                chooser.set(Intent(intent))
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    assertFalse(Settings.canDrawOverlays(activity))
                    Log.i("PVCPipeFixture", marker)
                    val fragments = activity.supportFragmentManager
                    fragments.executePendingTransactions()
                    val root = fragments.findFragmentById(R.id.settings_fragment_holder) as PreferenceFragmentCompat
                    val preferences = root.preferenceScreen
                    (0 until preferences.preferenceCount)
                        .map(preferences::getPreference)
                        .single { it.title == activity.getString(R.string.pvc_settings) }
                        .performClick()
                    fragments.executePendingTransactions()
                    val settings = fragments.findFragmentById(R.id.settings_fragment_holder) as PreferenceFragmentCompat
                    checkNotNull(
                        settings.findPreference<Preference>(
                            activity.getString(R.string.pvc_settings_debug_logcat_viewer_key)
                        )
                    ).performClick()
                }
                compose.onNode(hasSetTextAction()).performTextReplacement(marker)
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasText(marker, substring = true) and !hasSetTextAction())
                        .fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(context.getString(R.string.share)).performClick()
                compose.waitUntil(10_000) { chooser.get() != null }
                val share = checkNotNull(
                    IntentCompat.getParcelableExtra(
                        chooser.get(),
                        Intent.EXTRA_INTENT,
                        Intent::class.java
                    )
                )
                assertEquals(Intent.ACTION_SEND, share.action)
                val line = checkNotNull(share.getStringExtra(Intent.EXTRA_TEXT))
                assertTrue(line.contains(marker))
                assertFalse(line.contains('\n'))
                assertNull(share.clipData)
                compose.onNodeWithText(context.getString(R.string.close)).performClick()
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }
}
