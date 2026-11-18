package org.schabi.newpipe.local.subscription

import android.app.Application
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.NO_SERVICE_ID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SubscriptionImportRouteTest {
    @Test
    fun missingRetiredAndUnsupportedImportServicesPreserveThePreviousScreen() {
        SettingsPreferences.initialize(RuntimeEnvironment.getApplication())
        val services = listOf(NO_SERVICE_ID, 2, ServiceList.Kick.serviceId)
        for (serviceId in services) {
            Robolectric.buildActivity(AppCompatActivity::class.java).use { controller ->
                controller.get().setTheme(R.style.LightTheme)
                val activity = controller.setup().get()
                val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
                activity.setContentView(container)
                val manager = activity.supportFragmentManager
                val previous = Fragment()
                manager.beginTransaction().add(container.id, previous).commitNow()
                val import = SubscriptionsImportFragment.getInstance(serviceId)
                manager.beginTransaction().replace(container.id, import).addToBackStack(null).commit()
                manager.executePendingTransactions()

                assertEquals(R.id.subscription_import_content, import.requireView().id)
                assertFalse(activity.isFinishing)

                activity.onBackPressedDispatcher.onBackPressed()
                manager.executePendingTransactions()
                assertSame(previous, manager.findFragmentById(container.id))
                assertFalse(activity.isFinishing)
            }
        }
    }
}
