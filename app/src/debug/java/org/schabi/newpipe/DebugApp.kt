package org.schabi.newpipe

import leakcanary.LeakCanary
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.settings.SettingsStartup

class DebugApp : App() {
    override fun onCreate() {
        super.onCreate()
        if (isHelperProcess() || SettingsStartup.isBlocked()) return

        LeakCanary.config = LeakCanary.config.copy(
            dumpHeap = SettingsPreferences.get(this).getBoolean(
                getString(
                    R.string.allow_heap_dumping_key
                ),
                false
            )
        )
    }

    override fun isDisposedRxExceptionsReported(): Boolean {
        return SettingsPreferences.get(this)
            .getBoolean(getString(R.string.allow_disposed_exceptions_key), false)
    }
}
