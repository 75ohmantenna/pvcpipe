package org.schabi.newpipe.settings

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsPreferencesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val legacy = PreferenceManager.getDefaultSharedPreferences(context)
    private val version = context.getString(R.string.last_used_preferences_version)

    @After
    fun close() {
        SettingsPreferences.closeForTest(context)
    }

    @Test
    fun migratesLegacyValuesAndPreservesUnknownsAndExplicitEmptySet() {
        val suggestions = context.getString(R.string.show_search_suggestions_key)
        val initial = legacy.edit()
            .putInt(version, 3)
            .putBoolean(suggestions, false)
            .putLong("unknownWidth", 1L)
            .putStringSet("unknownSet", setOf("value", "another"))
        assertTrue(initial.commit())

        assertFalse(SettingsPreferences.initialize(context))
        val settings = SettingsPreferences.get(context)
        assertEquals(10, settings.getInt(version, 0))
        assertEquals(emptySet<String>(), settings.getStringSet(suggestions, null))
        assertEquals(1L, settings.getLong("unknownWidth", 0L))
        assertFalse(settings.contains("absent"))
        assertEquals(settings.all, legacy.all)

        @Suppress("UNCHECKED_CAST")
        val detachedSet = settings.all["unknownSet"] as MutableSet<String>
        detachedSet.add("outside writer")
        assertEquals(setOf("value", "another"), settings.getStringSet("unknownSet", null))
    }

    @Test
    fun protectsProgrammaticReadersAndHonorsUnknownArchiveWidths() {
        SettingsPreferences.initialize(context)
        val cutOffSilence = context.getString(R.string.playback_skip_silence_key)
        val mediaType = context.getString(R.string.last_used_download_type)
        val settings = SettingsPreferences.get(context)
        assertTrue(
            settings.edit()
                .putBoolean(cutOffSilence, true)
                .putString(mediaType, "video")
                .putLong("unknownJson", 1L)
                .putString("unknownTyped", "old")
                .commit()
        )
        val imported = mutableMapOf<String, Any>(
            version to 10,
            cutOffSilence to 1,
            mediaType to 2,
            "unknownJson" to 3,
            "unknownTyped" to 4
        )

        SettingsPreferences.conformImport(context, imported, setOf(cutOffSilence, mediaType, "unknownTyped"))

        assertEquals(true, imported[cutOffSilence])
        assertEquals("video", imported[mediaType])
        assertEquals(3L, imported["unknownJson"])
        assertEquals(4, imported["unknownTyped"])
    }

    @Test
    fun concurrentEditorsKeepEachOthersChangesAndRollbackReadsThemAfterReopen() {
        SettingsPreferences.initialize(context)
        val settings = SettingsPreferences.get(context)
        val editors = (1..8).map { settings.edit().putInt("writer$it", it) }
        val workers = Executors.newFixedThreadPool(4)
        try {
            val commits = editors.map { editor -> workers.submit<Boolean> { editor.commit() } }
            commits.forEach { assertTrue(it.get(10, TimeUnit.SECONDS)) }
        } finally {
            workers.shutdownNow()
        }

        val latest = settings.all
        (1..8).forEach { assertEquals(it, latest["writer$it"]) }
        assertEquals(latest, legacy.all)
        SettingsPreferences.closeForTest(context)
        SettingsPreferences.initialize(context, useLegacyProjectionReads = true)
        assertEquals(latest, SettingsPreferences.get(context).all)
    }

    @Test
    fun applyReadsImmediatelyAndCommitDrainsEarlierEditsTogether() {
        val worker = Executors.newSingleThreadScheduledExecutor()
        val release = CountDownLatch(1)
        worker.submit { release.await() }
        val generations = mutableListOf<Map<String, Any>>()
        val bridge = SettingsPreferencesBridge(emptyMap(), worker) { values ->
            generations.add(values)
            values
        }
        try {
            bridge.edit().putInt("first", 1).apply()
            bridge.edit().putLong("second", 2L).apply()
            assertEquals(1, bridge.getInt("first", 0))
            assertEquals(2L, bridge.getLong("second", 0L))
            assertTrue(generations.isEmpty())

            assertTrue(bridge.edit().putBoolean("third", true).commit())
            assertEquals(listOf(mapOf("first" to 1, "second" to 2L, "third" to true)), generations)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun equalFullReplacementRetriesFailedPendingGeneration() {
        val original = mapOf("setting" to 1)
        var attempts = 0
        val bridge = SettingsPreferencesBridge(original) { values ->
            if (++attempts == 1) throw IOException("simulated failure after staging")
            values
        }
        assertFalse(bridge.edit().clear().putInt("setting", 1).commit())
        assertTrue(bridge.edit().clear().putInt("setting", 1).commit())
        assertEquals(2, attempts)
        assertEquals(original, bridge.durableSnapshot())
    }

    @Test
    fun resettingSettingsRecreatesVersionBeforeDefaults() {
        SettingsPreferences.initialize(context)
        val settings = SettingsPreferences.get(context)
        assertTrue(settings.edit().putBoolean("old", true).commit())
        assertTrue(settings.edit().clear().commit())
        SettingsPreferences.closeForTest(context)

        assertTrue(SettingsPreferences.initialize(context))
        assertEquals(mapOf(version to 10), SettingsPreferences.get(context).all)
        assertEquals(mapOf(version to 10), legacy.all)
    }
}
