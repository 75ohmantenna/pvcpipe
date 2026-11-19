/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.navigation

import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.R

/** Observes focus set by TalkBack after the guarded host sends touchscreen input. */
class BrowseTalkBackDeviceTest {
    @Test
    fun exploresAndActivatesLibrary() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        val context = instrumentation.targetContext
        val nonce = arguments.getString("phase4AccessibilityNonce")
        assumeTrue("Run through the disposable Phase 4 host driver", nonce != null)
        check(nonce != null && nonce.matches(Regex("[a-f0-9]{32}")))
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(context.packageName == "org.seventyfiveohmantenna.pvcpipe.debug")
        val exchange = File(context.filesDir, "phase4-accessibility-$nonce")
        check(File(exchange, "allow").isFile)
        publish(exchange, "runner-started", JSONObject())
        val manager = checkNotNull(context.getSystemService(AccessibilityManager::class.java))
        awaitCondition("TalkBack touch exploration", timeoutMillis = 120_000) {
            manager.isTouchExplorationEnabled &&
                manager.getEnabledAccessibilityServiceList(-1).any {
                    it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback"
                }
        }

        publish(exchange, "talkback-bound", JSONObject())

        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        publish(exchange, "automation-connected", JSONObject())
        fun probe(stage: String, label: Int, heading: Boolean, activate: Boolean = false) {
            val text = context.getString(label)
            fun matches(node: AccessibilityNodeInfo) = node.isVisibleToUser &&
                node.packageName?.toString() == context.packageName &&
                (node.text?.toString() == text || node.contentDescription?.toString() == text) &&
                node.isHeading == heading && (heading || node.isClickable)

            var window: String? = null
            val node = await("visible $text", failureDetails = { "active window was $window" }) {
                automation.rootInActiveWindow?.let { root ->
                    window = "${root.packageName}/${root.className}"
                    nodes(root).firstOrNull(::matches)
                }
            }
            val bounds = Rect().also(node::getBoundsInScreen)
            check(!bounds.isEmpty) { "Empty touch-exploration bounds for $text" }
            val target = JSONObject().put("label", text).put("x", bounds.centerX()).put("y", bounds.centerY())
                .put("activate", activate)
            publish(exchange, "$stage-ready", target)
            var focus: String? = null
            val focused = await("TalkBack focus on $text", failureDetails = { "last focus was $focus" }) {
                automation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.also {
                    focus = "${it.packageName}/${it.className} text=${it.text} description=${it.contentDescription}"
                }?.takeIf(::matches)
            }
            publish(
                exchange,
                "$stage-focused",
                JSONObject().put("label", text).put("heading", focused.isHeading)
                    .put("accessibilityFocused", focused.isAccessibilityFocused)
            )
        }

        probe("library", R.string.browse_library, heading = false, activate = true)
        probe("bookmarks-heading", R.string.tab_bookmarks, heading = true)
        probe("history-button", R.string.enable_watch_history_title, heading = false, activate = true)
        probe("history-heading", R.string.enable_watch_history_title, heading = true)
    }

    private fun nodes(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { yieldAll(nodes(it)) }
        }
    }

    private fun publish(directory: File, name: String, value: JSONObject) {
        val staged = File(directory, "$name.tmp")
        staged.writeText(value.toString())
        check(staged.renameTo(File(directory, "$name.json")))
    }

    private fun awaitCondition(label: String, timeoutMillis: Long, condition: () -> Boolean) {
        await(label, timeoutMillis) { Unit.takeIf { condition() } }
    }

    private fun <T : Any> await(
        label: String,
        timeoutMillis: Long = 80_000,
        failureDetails: () -> String = { "" },
        probe: () -> T?
    ): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (SystemClock.uptimeMillis() < deadline) {
            probe()?.let { return it }
            SystemClock.sleep(250)
        }
        error("Timed out waiting for $label ${failureDetails()}".trimEnd())
    }
}
