/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Application
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileOutputStream
import org.acra.ACRA
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.App

/**
 * Device harness for a SIGKILL between durability and publication of the initial settings generation.
 * The fixture runner uses the disposable app's actual files directory and omits production startup.
 */
class Phase3SettingsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val arguments = InstrumentationRegistry.getArguments()

    private fun disposableNonce(): String {
        assumeTrue(arguments.getString("restoreDisposable") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(context.packageName == "org.seventyfiveohmantenna.pvcpipe.debug")
        val nonce = requireNotNull(arguments.getString("restoreNonce"))
        check(nonce.matches(Regex("[a-f0-9]{32}")))
        check(context.filesDir.resolve("restore-emulator-allow").readText() == nonce)
        return nonce
    }

    @Test
    fun migration() {
        val nonce = disposableNonce()
        val phase = requireNotNull(arguments.getString("phase3Phase"))
        val directory = context.filesDir.resolve("restore-emulator-$nonce/migration")
        val store = context.filesDir.resolve("settings.preferences_pb")
        when (phase) {
            "stage" -> {
                check(context.applicationContext.javaClass == Application::class.java)
                check(!store.exists()) { "Disposable fixture already has a settings generation" }
                check(directory.mkdirs())
                SettingsPreferences.initialize(context, afterStage = {
                    check(store.length() > 0)
                    val marker = JSONObject()
                        .put("phase", phase)
                        .put("case", "migration")
                        .put("nonce", nonce)
                        .put("pid", Process.myPid())
                        .put("stagedBytes", store.length())
                    FileOutputStream(directory.resolve("stage.json")).use { output ->
                        output.write(marker.toString().toByteArray())
                        output.fd.sync()
                    }
                    SystemClock.sleep(120_000)
                    error("Host did not SIGKILL the staged migration process")
                })
                error("Initial migration did not reach its durable checkpoint")
            }

            "verify" -> {
                check(context.applicationContext is App)
                check(directory.resolve("stage.json").isFile)
                val preferences = SettingsPreferences.get(context)
                check(preferences.getString("legacy_fixture_note", null) == "synthetic-only")
                check(preferences.getInt("last_used_preferences_version", 0) == 10)
                check(preferences.getLong("screen_brightness_timestamp_key", 0) == 12_345L)
                check(preferences.getFloat("playback_speed_key", 0f) == 1.25f)
                check(preferences.getInt("default_download_threads", 0) == 7)
                check(!preferences.getBoolean("enable_watch_history", true))
                check(preferences.getStringSet("show_search_suggestions", null) == setOf("show_local_search_suggestions"))
            }

            else -> error("Unknown migration phase $phase")
        }
    }

    @Test
    fun enqueueSyntheticCrashReport() {
        disposableNonce()
        check(context.applicationContext is App)
        check(ACRA.isInitialised)
        ACRA.errorReporter.handleSilentException(IllegalStateException("Synthetic Phase 3 ACRA sender smoke report"))
    }
}
