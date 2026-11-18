package org.schabi.newpipe.settings

import android.content.Context

/** YouTube challenge cookies are private to this installation. */
object CaptchaCookies {
    const val LEGACY_KEY = "recaptcha_cookies_key"
    const val PREFERENCES = "captcha_cookies"

    internal fun prefs(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    @JvmStatic
    fun get(context: Context): String? = prefs(context).getString(LEGACY_KEY, null)

    @JvmStatic
    fun set(context: Context, value: String) {
        prefs(context).edit().putString(LEGACY_KEY, value).apply()
    }
}
