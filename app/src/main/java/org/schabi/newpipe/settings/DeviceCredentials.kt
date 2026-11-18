package org.schabi.newpipe.settings

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.preference.PreferenceManager
import java.io.IOException

/** Device-bound extractor credentials live outside the app settings generation. */
object DeviceCredentials {
    const val ODYSEE_TOKEN_KEY = "pvc_odysee_visitor_token_key"
    const val ODYSEE_PREFERENCES = "odysee_visitor_credentials"

    @JvmStatic
    fun odyseePreferences(context: Context): SharedPreferences = context.getSharedPreferences(ODYSEE_PREFERENCES, Context.MODE_PRIVATE)

    fun migrate(context: Context) {
        val legacy = PreferenceManager.getDefaultSharedPreferences(context)
        move(legacy, CaptchaCookies.prefs(context), CaptchaCookies.LEGACY_KEY)
        move(legacy, odyseePreferences(context), ODYSEE_TOKEN_KEY)
    }

    /** Write the private copy before removing the old key, so an interrupted move can retry. */
    private fun move(legacy: SharedPreferences, privatePrefs: SharedPreferences, key: String) {
        val value = legacy.all[key] ?: return
        if (value is String && !privatePrefs.contains(key) &&
            !privatePrefs.edit().putString(key, value).commit()
        ) {
            throw IOException("Unable to move extractor credentials into private storage")
        }
        if (!legacy.edit().remove(key).commit()) {
            Log.w("DeviceCredentials", "Unable to remove a previous extractor credential entry")
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun clear(context: Context) {
        val clearedCookies = CaptchaCookies.prefs(context).edit().remove(CaptchaCookies.LEGACY_KEY).commit()
        val clearedOdysee = odyseePreferences(context).edit().remove(ODYSEE_TOKEN_KEY).commit()
        if (!clearedCookies || !clearedOdysee) throw IOException("Unable to clear local extractor credentials")
    }
}
