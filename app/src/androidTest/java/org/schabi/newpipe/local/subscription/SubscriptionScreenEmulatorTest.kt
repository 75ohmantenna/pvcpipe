/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.subscription

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.fragment.app.Fragment
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsJsonHelper

/** Host-staged real screen and default on-disk Room database; empty disposable installs only. */
class SubscriptionScreenEmulatorTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val arguments get() = InstrumentationRegistry.getArguments()
    private val context get() = instrumentation.targetContext
    private val database get() = NewPipeDatabase.getInstance(context)
    private val dao get() = database.subscriptionDAO()
    private val preferences get() = SettingsPreferences.get(context)
    private lateinit var nonce: String
    private lateinit var evidence: File
    private lateinit var case: String
    private var activity: MainActivity? = null
    private val automation get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val listTag = "pvcpipe_subscriptions_list"

    @Before
    fun guard() {
        assumeTrue("Host-controlled disposable emulator only", arguments.getString("subscriptionScreenDisposable") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish")) { "Physical hardware refused" }
        check(context.packageName == "org.seventyfiveohmantenna.pvcpipe.debug")
        nonce = arguments.getString("subscriptionScreenNonce") ?: error("Missing nonce")
        check(nonce.matches(Regex("[a-f0-9]{32}")))
        check(File(context.filesDir, "subscription-screen-allow").readText() == nonce)
        case = arguments.getString("subscriptionScreenCase") ?: error("Missing case")
        check(case.matches(Regex("[a-z-]+")))
        evidence = File(context.filesDir, "subscription-screen-$nonce").apply { mkdirs() }
    }

    @After
    fun finishActivity() {
        activity?.let { started ->
            main { started.finish() }
            await("activity destruction") { main { started.isDestroyed } }
        }
    }

    @Test
    fun runStage() {
        when (arguments.getString("subscriptionScreenPhase")) {
            "seed" -> seed()
            "inspect" -> inspect()
            "delete" -> deleteLastChannel()
            "talkback" -> talkBack()
            "cleanup" -> cleanup()
            else -> error("Unknown phase")
        }
    }

    private fun stateFile() = File(evidence, "state.json")
    private fun state() = JSONObject(stateFile().readText())
    private fun rows() = dao.getAll().blockingFirst().sortedBy { it.uid }
    private fun encode(rows: List<SubscriptionEntity>) = JSONArray(
        rows.map { row ->
            JSONObject().put("uid", row.uid).put("serviceId", row.serviceId)
                .put("url", row.url).put("name", row.name).put("avatarUrl", row.avatarUrl ?: JSONObject.NULL)
                .put("subscriberCount", row.subscriberCount ?: JSONObject.NULL)
                .put("description", row.description ?: JSONObject.NULL).put("notificationMode", row.notificationMode)
        }
    )

    private fun otherCounts(): JSONObject {
        val result = JSONObject()
        database.query("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name", null).use { tables ->
            while (tables.moveToNext()) {
                val name = tables.getString(0)
                if (name in setOf("subscriptions", "room_master_table", "android_metadata", "sqlite_sequence")) continue
                check(name.matches(Regex("[A-Za-z_][A-Za-z_0-9]*")))
                database.query("SELECT COUNT(*) FROM `$name`", null).use { count ->
                    check(count.moveToFirst())
                    result.put(name, count.getLong(0))
                }
            }
        }
        return result
    }

    private fun seed() {
        check(!stateFile().exists()) { "Nonce already used" }
        check(rows().isEmpty()) { "Existing subscriptions refused" }
        val counts = otherCounts()
        check(counts.keys().asSequence().all { counts.getLong(it) == 0L }) { "Existing library records refused: $counts" }
        val saved = JSONObject()
        for (key in preferenceKeys()) saved.put(key, preferences.all[key] ?: JSONObject.NULL)
        val state = JSONObject().put("preferences", saved).put("otherCounts", counts).put("removed", false)
        stateFile().writeText(state.toString(2))
        val ids = listOf(0, 0, 1, 2, 3, 4, 99, Int.MAX_VALUE)
        for ((index, id) in ids.withIndex()) {
            dao.insert(SubscriptionEntity(serviceId = id, url = "https://fixture.invalid/$nonce/$index", name = "Fixture $index service $id", avatarUrl = "", subscriberCount = index.toLong(), description = "Controlled subscription $index", notificationMode = 0))
        }
        state.put("rows", encode(rows()))
        stateFile().writeText(state.toString(2))
        configure("list")
        report(JSONObject().put("rows", encode(rows())).put("otherCounts", counts))
    }

    private fun preferenceKeys() = listOf(R.string.saved_tabs_key, R.string.list_view_mode_key, R.string.disable_error_reports_key, R.string.subscriptions_filter_service_key, R.string.subscriptions_sort_order_key).map(context::getString)

    private fun configure(mode: String) {
        check(mode in setOf("list", "grid"))
        check(
            preferences.edit()
                .putString(context.getString(R.string.saved_tabs_key), TabsJsonHelper.getJsonToSave(listOf(Tab.Type.SUBSCRIPTIONS.tab)))
                .putString(context.getString(R.string.list_view_mode_key), context.getString(if (mode == "grid") R.string.list_view_mode_grid_key else R.string.list_view_mode_list_key))
                .putBoolean(context.getString(R.string.disable_error_reports_key), true)
                .remove(context.getString(R.string.subscriptions_filter_service_key))
                .remove(context.getString(R.string.subscriptions_sort_order_key))
                .commit()
        )
    }

    private fun expected(): JSONArray {
        val state = state()
        val original = state.getJSONArray("rows")
        return JSONArray((0 until original.length()).map(original::getJSONObject).filterNot { state.getBoolean("removed") && it.getInt("serviceId") == 99 })
    }

    private fun assertStored() {
        assertEquals(expected().toString(), encode(rows()).toString())
        assertEquals(state().getJSONObject("otherCounts").toString(), otherCounts().toString())
    }

    private fun open(mode: String) {
        assertStored()
        configure(mode)
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        await("production Compose subscriptions destination") {
            main {
                fun find(f: Fragment): SubscriptionFragment? = if (f is SubscriptionFragment) f else f.childFragmentManager.fragments.firstNotNullOfOrNull(::find)
                val found = activity!!.supportFragmentManager.fragments.firstNotNullOfOrNull(::find)
                found?.let { it.view?.id == R.id.compose_subscriptions_screen && it.isResumed } == true
            } && scroller() != null
        }
    }

    private fun scroller(): AccessibilityNodeInfo? = automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(listTag)?.firstOrNull()

    private fun scrollToStart() {
        repeat(30) {
            if (scroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) != true) return
            SystemClock.sleep(250)
        }
    }

    private fun reveal(text: String, heading: Boolean): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        await("visible subscription content: $text") {
            result = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text)
                ?.firstOrNull { node ->
                    node.isVisibleToUser && AccessibilityNodeInfoCompat.wrap(node).isHeading == heading &&
                        if (heading) node.text?.toString() == text else node.text?.toString()?.contains(text) == true
                }
            if (result == null && scroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true) {
                SystemClock.sleep(350)
            }
            result != null
        }
        return checkNotNull(result)
    }

    private fun serviceLabel(id: Int): String = when (id) {
        0 -> "YouTube"
        1 -> "SoundCloud"
        else -> context.getString(R.string.subscription_unavailable_service, id)
    }

    private fun inspectHeaders(): JSONArray {
        scrollToStart()
        val headings = JSONArray()
        fun capture(label: String) {
            val node = reveal(label, heading = true)
            assertFalse(node.isClickable)
            val bounds = Rect().also(node::getBoundsInScreen)
            headings.put(JSONObject().put("label", label).put("width", bounds.width()).put("height", bounds.height()))
        }
        capture(context.getString(R.string.tab_subscriptions))
        val grouped = rows().groupBy { it.serviceId }.toSortedMap()
        for ((id, channels) in grouped) {
            capture(serviceLabel(id))
            channels.sortedBy { it.name!!.lowercase(Locale.ROOT) }.forEach { row ->
                val node = reveal(checkNotNull(row.name), heading = false)
                assertTrue(node.isVisibleToUser)
            }
        }
        assertStored()
        return headings
    }

    private fun inspect() {
        val mode = arguments.getString("subscriptionScreenMode") ?: "list"
        open(mode)
        val headers = inspectHeaders()
        val large = arguments.getString("subscriptionScreenLarge") == "true"
        scrollToStart()
        reveal(serviceLabel(if (large) Int.MAX_VALUE else 2), heading = true)
        visual(JSONObject().put("headers", headers))
        report(JSONObject().put("headers", headers).put("rows", encode(rows())))
    }

    private fun deleteLastChannel() {
        check(!state().getBoolean("removed"))
        open("list")
        val target = rows().single { it.serviceId == 99 }
        val row = reveal(checkNotNull(target.name), heading = false)
        assertTrue(row.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        visual(JSONObject().put("channel", target.name).put("uid", target.uid).put("action", context.getString(R.string.unsubscribe)))
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        var selected: AccessibilityNodeInfo? = null
        await("visible unsubscribe dialog") {
            val roots = automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }.mapNotNull { it.root }
            selected = roots.filter { it.findAccessibilityNodeInfosByText(target.name).any { node -> node.text?.toString() == target.name } }
                .flatMap { it.findAccessibilityNodeInfosByText(context.getString(R.string.unsubscribe)) }
                .firstOrNull { it.text?.toString() == context.getString(R.string.unsubscribe) && it.isVisibleToUser }
            selected != null
        }
        // Dialog text may be a non-clickable child of a list row. Touch the identified label.
        val bounds = Rect().also(selected!!::getBoundsInScreen)
        assertTrue(bounds.width() > 0 && bounds.height() > 0)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            instrumentation.sendPointerSync(event)
            event.recycle()
            SystemClock.sleep(50)
        }
        await("subscription deleted through UI") { rows().none { it.uid == target.uid } }
        state().put("removed", true).also { stateFile().writeText(it.toString(2)) }
        val headers = inspectHeaders()
        assertFalse(headers.toString().contains("Unavailable service (ID 99)"))
        report(JSONObject().put("headers", headers).put("rows", encode(rows())).put("removedUid", target.uid))
    }

    private fun talkBack() {
        open("list")
        inspectHeaders()
        scrollToStart()
        val heading = reveal(serviceLabel(2), heading = true)
        val bounds = Rect().also(heading::getBoundsInScreen)
        val point = JSONObject().put("x", bounds.centerX()).put("y", bounds.centerY())
        visual(JSONObject().put("focusStart", point))
        val accessibility = context.getSystemService(AccessibilityManager::class.java)
        assertTrue(accessibility.getEnabledAccessibilityServiceList(-1).any { it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback" })
        val focused = JSONArray()
        for (id in listOf(3, 4)) {
            File(evidence, "$case-next-$id").writeText("ready")
            var node: AccessibilityNodeInfo? = null
            val label = context.getString(R.string.subscription_unavailable_service, id)
            await("host TalkBack heading $id", 120_000) {
                node = automation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.takeIf { it.packageName?.toString() == context.packageName && it.text?.toString() == label }
                node != null
            }
            assertTrue(AccessibilityNodeInfoCompat.wrap(node!!).isHeading)
            focused.put(label)
        }
        assertStored()
        report(JSONObject().put("focusedHeadings", focused).put("rows", encode(rows())))
    }

    private fun cleanup() {
        val saved = state().getJSONObject("preferences")
        try {
            for (row in rows().filter { it.url?.startsWith("https://fixture.invalid/$nonce/") == true }) dao.delete(row)
        } finally {
            val editor = preferences.edit()
            for (key in saved.keys()) {
                when (val value = saved.get(key)) {
                    JSONObject.NULL -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    else -> error("Unexpected preference type: $key")
                }
            }
            check(editor.commit())
        }
        assertTrue(rows().isEmpty())
        assertEquals(state().getJSONObject("otherCounts").toString(), otherCounts().toString())
        report(JSONObject().put("remainingSubscriptions", rows().size).put("preferencesRestored", preferenceKeys().all { (preferences.all[it] ?: JSONObject.NULL) == saved.get(it) }))
    }

    private fun visual(payload: JSONObject) {
        if (arguments.getString("subscriptionScreenVisual") != "true") return
        File(evidence, "$case-ready.json").writeText(payload.toString(2))
        await("host visual checkpoint", 180_000) { File(evidence, "$case-release").isFile }
    }

    private fun report(payload: JSONObject) {
        payload.put("case", case).put("pid", Process.myPid()).put("database", context.getDatabasePath("newpipe.db").path)
        File(evidence, "$case.json").writeText(payload.toString(2))
    }

    private fun await(description: String, timeout: Long = 30_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (!condition()) {
            check(SystemClock.uptimeMillis() < deadline) { "Timed out: $description" }
            SystemClock.sleep(100)
        }
    }

    private fun <T> main(action: () -> T): T {
        val result = FutureTask(Callable(action))
        instrumentation.runOnMainSync(result)
        return result.get()
    }
}
