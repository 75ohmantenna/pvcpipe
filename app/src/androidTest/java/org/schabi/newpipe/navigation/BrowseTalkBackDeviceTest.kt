/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.navigation

import android.app.UiAutomation
import android.content.Intent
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
import org.schabi.newpipe.MainActivity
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
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val manager = checkNotNull(context.getSystemService(AccessibilityManager::class.java))
        awaitCondition("TalkBack touch exploration") {
            manager.isTouchExplorationEnabled &&
                manager.getEnabledAccessibilityServiceList(-1).any {
                    it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback"
                }
        }

        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        try {
            fun probe(stage: String, label: Int, heading: Boolean, activate: Boolean = false) {
                val text = context.getString(label)
                fun matches(node: AccessibilityNodeInfo) = node.isVisibleToUser &&
                    node.packageName?.toString() == context.packageName &&
                    (node.text?.toString() == text || node.contentDescription?.toString() == text) &&
                    node.isHeading == heading && (heading || node.isClickable)

                val node = await("visible $text") {
                    automation.rootInActiveWindow?.let { root -> nodes(root).firstOrNull(::matches) }
                }
                val bounds = Rect().also(node::getBoundsInScreen)
                check(!bounds.isEmpty) { "Empty touch-exploration bounds for $text" }
                val target = JSONObject().put("label", text).put("x", bounds.centerX()).put("y", bounds.centerY())
                    .put("activate", activate)
                publish(exchange, "$stage-ready", target)
                val focused = await("TalkBack focus on $text") {
                    automation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                        ?.takeIf(::matches)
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
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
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

    private fun awaitCondition(label: String, condition: () -> Boolean) {
        await(label) { Unit.takeIf { condition() } }
    }

    private fun <T : Any> await(label: String, probe: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + 40_000
        while (SystemClock.uptimeMillis() < deadline) {
            probe()?.let { return it }
            SystemClock.sleep(120)
        }
        error("Timed out waiting for $label")
    }
}
