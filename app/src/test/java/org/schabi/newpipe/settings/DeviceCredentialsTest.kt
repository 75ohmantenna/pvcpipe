package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.PvcExtractorSettings
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.export.PendingDatabaseRestore

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DeviceCredentialsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @After
    fun closeSettings() {
        SettingsPreferences.closeForTest(RuntimeEnvironment.getApplication())
    }

    @Test
    fun `legacy cookie moves into private storage and explicit clear wins on restart`() {
        val context = RuntimeEnvironment.getApplication()
        val legacy = PreferenceManager.getDefaultSharedPreferences(context)
        val key = "recaptcha_cookies_key"
        assertEquals(null, CaptchaCookies.get(context))
        legacy.edit().putString(key, "legacy-cookie").putString("ordinary", "untouched").commit()

        DeviceCredentials.migrate(context)
        DeviceCredentials.migrate(context)
        assertEquals("legacy-cookie", CaptchaCookies.get(context))
        assertFalse(legacy.contains(key))
        assertEquals("untouched", legacy.getString("ordinary", null))

        CaptchaCookies.set(context, "")
        // Simulate an older projection after the private cookie has already been cleared.
        legacy.edit().putString(key, "stale-cookie").commit()
        DeviceCredentials.migrate(context)
        assertEquals("", CaptchaCookies.get(context))
        assertFalse(legacy.contains(key))
    }

    @Test
    fun `journal activation leaves private credential files and local consent untouched`() {
        val context = RuntimeEnvironment.getApplication()
        val legacy = PreferenceManager.getDefaultSharedPreferences(context)
        val playback = context.getSharedPreferences("player_service_security", Context.MODE_PRIVATE)
        val grants = context.getSharedPreferences("mission_file_grants", Context.MODE_PRIVATE)
        val consent = "pvc_diagnostic_log_capture_opt_in_v1"
        val token = "internal_start_token"
        playback.edit().putString(token, "local-start-token").commit()
        grants.edit().putString("local-grant-id", "local-content-path").commit()
        legacy.edit().putBoolean(consent, true).commit()
        CaptchaCookies.set(context, "local-cookie")

        val database = temporary.newFile("newpipe.db").toPath()
        val candidate = temporary.newFile("candidate").toPath()
        Files.writeString(database, "old database")
        Files.writeString(candidate, "imported database")
        // Exercise a pre-upgrade pending intent that still contains private archive keys.
        PendingDatabaseRestore.publish(
            database,
            candidate,
            mapOf(
                "recaptcha_cookies_key" to "archive-cookie",
                "internal_start_token" to "archive-token",
                "mission_file_grants" to "archive-grants",
                consent to false,
                "ordinary" to "imported-setting"
            ),
            true
        )
        assertEquals(null, PendingDatabaseRestore.install(database, PendingDatabaseRestore.preferenceStore(legacy)) { })

        assertEquals("imported database", Files.readString(database))
        assertEquals(mapOf(consent to true, "ordinary" to "imported-setting"), legacy.all)
        assertEquals("local-cookie", CaptchaCookies.get(context))
        assertEquals(mapOf(token to "local-start-token"), playback.all)
        assertEquals(mapOf("local-grant-id" to "local-content-path"), grants.all)
    }

    @Test
    fun `restoring counts enabled retains the local Odysee token and opt out clears it`() {
        val context = RuntimeEnvironment.getApplication()
        val legacy = PreferenceManager.getDefaultSharedPreferences(context)
        val odysee = DeviceCredentials.odyseePreferences(context)
        val token = "pvc_odysee_visitor_token_key"
        val version = context.getString(R.string.last_used_preferences_version)
        val showCounts = context.getString(R.string.pvc_settings_odysee_counts_key)
        legacy.edit().putInt(version, 10).putString(token, "local-visitor-token").commit()
        DeviceCredentials.migrate(context)
        SettingsPreferences.initialize(context)
        assertFalse(legacy.contains(token))
        val extractorSettings = PvcExtractorSettings(context)

        val database = temporary.newFile("newpipe.db").toPath()
        Files.writeString(database, "old database")
        for (enabled in listOf(true, false)) {
            val candidate = temporary.newFile().toPath()
            Files.writeString(candidate, "imported database")
            PendingDatabaseRestore.publish(
                database,
                candidate,
                mapOf(version to 10, showCounts to enabled, token to "old-archive-visitor-token"),
                true
            )
            assertEquals(null, PendingDatabaseRestore.install(database, PendingDatabaseRestore.preferenceStore(context)) { })
            assertFalse(SettingsPreferences.get(context).contains(token))
            assertEquals("local-visitor-token", odysee.getString(token, null))
            extractorSettings.initExtractorConfig()
            assertEquals(if (enabled) "local-visitor-token" else null, odysee.getString(token, null))
        }
    }
}
