package org.schabi.newpipe.settings.export

import org.schabi.newpipe.error.DiagnosticPrivacy
import org.schabi.newpipe.settings.CaptchaCookies
import org.schabi.newpipe.settings.DeviceCredentials

/** Local settings and private preference file names are reserved in both backup formats. */
object BackupPreferencePrivacy {
    private val consentKeys = setOf(
        DiagnosticPrivacy.CAPTURE_OPT_IN_KEY,
        "pvc_settings_debug_logcat_dumper_key"
    )
    private val localKeys = consentKeys + setOf(
        CaptchaCookies.LEGACY_KEY,
        CaptchaCookies.PREFERENCES,
        DeviceCredentials.ODYSEE_TOKEN_KEY,
        DeviceCredentials.ODYSEE_PREFERENCES,
        "recaptcha_cookies",
        "player_service_security",
        "internal_start_token",
        "mission_file_grants"
    )

    fun isLocalOnly(key: String): Boolean = key in localKeys

    fun isLocalConsent(key: String): Boolean = key in consentKeys

    fun portable(values: Map<String, *>): HashMap<String, Any> = HashMap<String, Any>().apply {
        values.forEach { (key, value) ->
            if (!isLocalOnly(key) && value != null) put(key, detached(value))
        }
    }

    @JvmStatic
    fun preserveLocal(target: MutableMap<String, Any>, current: Map<String, *>) {
        target.keys.removeAll(localKeys)
        for (key in localKeys) {
            current[key]?.let { target[key] = detached(it) }
        }
    }

    private fun detached(value: Any): Any = if (value is Set<*>) HashSet(value) else value
}
